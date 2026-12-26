"""Vidéos très courtes, par le service officiel de YouTube : gratuit, limité à 100 recherches par jour."""
from __future__ import annotations

import http.client
import json
import logging
import re
import time
import urllib.error
import urllib.request
from collections.abc import Callable, Iterable
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from threading import Lock
from urllib.parse import urlencode

from .articles import DELAI

ADRESSE = "https://www.googleapis.com/youtube/v3/"
DUREE_MAX = 60  # secondes
RESULTATS = 40  # par recherche ; la plupart sont trop longs
PROPOSEES = 8  # vidéos soumises à l'IA pour un sujet
PAUSES = (20, 40, 60)  # secondes d'attente avant un nouvel essai, quand YouTube demande de ralentir
ATTENTE_MAX = 600  # secondes d'attente en tout, pour un passage du robot
AGE_MAX = timedelta(days=30)  # une bande-annonce précède souvent la sortie du film

journal = logging.getLogger(__name__)


@dataclass(frozen=True)
class Video:
    url: str
    titre: str
    auteur: str
    vignette: str
    date: str  # AAAA-MM-JJ
    duree: int  # secondes
    verticale: bool


def interroger(url: str, cle: str) -> str:
    # La clé voyage dans un en-tête : elle n'apparaît ainsi dans aucune adresse ni aucun message d'erreur.
    requete = urllib.request.Request(url, headers={"X-Goog-Api-Key": cle, "Accept": "application/json"})
    with urllib.request.urlopen(requete, timeout=DELAI) as reponse:
        return reponse.read().decode("utf-8")


class YouTube:
    def __init__(self, cle: str, interroger=interroger, attendre: Callable[[float], None] = time.sleep) -> None:
        self._cle, self._interroger, self._attendre = cle, interroger, attendre
        self._verrou, self._attendu = Lock(), 0  # une demande à la fois : YouTube refuse celles qui arrivent ensemble
        self._fermees = {"search", "videos"} if not cle else set()  # chaque méthode a sa propre limite

    def proposer(self, requete: str, numeros: Iterable[str], maintenant: datetime) -> list[Video]:
        """Vidéos d'une minute au plus : celles des articles (`numeros`), puis celles d'une recherche. Vide en cas de panne."""
        trouves = self._demander("search", {
            "part": "id", "type": "video", "q": requete, "maxResults": RESULTATS, "relevanceLanguage": "fr", "safeSearch": "strict",
            "videoDuration": "short", "videoEmbeddable": "true", "videoSyndicated": "true",
            "publishedAfter": f"{(maintenant - AGE_MAX).astimezone(timezone.utc):%Y-%m-%dT%H:%M:%SZ}",
        }) if requete.strip() else []
        tous = list(dict.fromkeys([*numeros, *(r["id"]["videoId"] for r in trouves if "videoId" in r.get("id", {}))]))[:50]
        if not tous:
            return []
        # `maxHeight` fait donner les dimensions du lecteur, donc le format de la vidéo.
        details = self._demander("videos", {"part": "snippet,contentDetails,status,player", "id": ",".join(tous), "maxHeight": 720})
        videos = {r.get("id"): v for r in details if (v := _video(r)) is not None}
        return [videos[n] for n in tous if n in videos][:PROPOSEES]

    def _demander(self, methode: str, parametres: dict) -> list[dict]:
        with self._verrou:
            return self._demander_seul(methode, parametres)

    def _demander_seul(self, methode: str, parametres: dict) -> list[dict]:
        if methode in self._fermees:
            return []
        for pause in (*PAUSES, None):
            try:
                return json.loads(self._interroger(f"{ADRESSE}{methode}?{urlencode(parametres)}", self._cle))["items"]
            except urllib.error.HTTPError as e:
                journal.warning("YouTube refuse la demande « %s » (HTTP %d, %s).", methode, e.code, _raison(e))
                if e.code == 429 and pause is not None and self._attendu + pause <= ATTENTE_MAX:
                    self._attendu += pause
                    self._attendre(pause)  # trop de demandes à la fois : un refus passager
                    continue
                if e.code in (400, 401, 403, 429):
                    self._fermees.add(methode)  # clé refusée ou limite du jour atteinte : les mêmes demandes échoueraient aussi
            except (OSError, http.client.HTTPException, ValueError, KeyError, TypeError) as e:
                journal.warning("Demande « %s » à YouTube impossible (%s).", methode, type(e).__name__)
            break
        return []


def _raison(e: urllib.error.HTTPError) -> str:
    """Le motif court donné par YouTube, par exemple « quotaExceeded »."""
    try:
        return str(json.loads(e.read())["error"]["errors"][0]["reason"])[:60]
    except (OSError, ValueError, LookupError, TypeError, AttributeError):
        return "sans motif"
    finally:
        e.close()


_DUREE = re.compile(r"PT(?:(\d+)M)?(?:(\d+)S)?")


def _video(detail: dict) -> Video | None:
    """La vidéo, ou rien si elle est trop longue, en direct, ou réservée au site de YouTube."""
    try:
        infos, lecteur = detail["snippet"], detail["player"]
        duree = _DUREE.fullmatch(detail["contentDetails"]["duration"])
        secondes = int(duree[1] or 0) * 60 + int(duree[2] or 0) if duree else 0
        if not 0 < secondes <= DUREE_MAX or not detail["status"]["embeddable"] or infos.get("liveBroadcastContent", "none") != "none":
            return None
        return Video(
            f"https://www.youtube.com/watch?v={detail['id']}", infos["title"].strip(), infos["channelTitle"],
            infos["thumbnails"]["high"]["url"], infos["publishedAt"][:10], secondes,
            int(lecteur.get("embedHeight", 0)) > int(lecteur.get("embedWidth", 0)),
        )
    except (KeyError, TypeError, ValueError):
        return None
