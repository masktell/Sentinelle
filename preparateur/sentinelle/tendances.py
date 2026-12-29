"""Tendances de recherche d'une journée en France, lues sur la page publique de Google Trends."""
from __future__ import annotations

import json
import logging
import re
import unicodedata
import urllib.error
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import date, datetime
from functools import partial
from zoneinfo import ZoneInfo

FRANCE = "FR"
PARIS = ZoneInfo("Europe/Paris")
REPOS = 60.0  # secondes d'attente après un refus
REFUS_MAX = 3  # refus de suite avant d'abandonner
REQUETES_GARDEES = 8  # autres recherches liées, par tendance

_DONNEES = re.compile(r"AF_initDataCallback\(\{key: 'ds:0'.*?data:(.*?), sideChannel", re.DOTALL)

journal = logging.getLogger(__name__)


class ErreurTendances(Exception):
    """Google Trends n'a pas donné de quoi faire un classement."""


class Refus(Exception):
    """Google demande de ralentir."""


@dataclass(frozen=True)
class Tendance:
    pays: str
    nom: str
    volume: int  # nombre de recherches, arrondi par Google
    requetes: tuple[str, ...] = ()


@dataclass
class Sujet:
    """Une recherche, sous toutes ses écritures."""

    nom: str
    volumes: dict[str, int] = field(default_factory=dict)  # pays -> volume
    requetes: list[str] = field(default_factory=list)

    @property
    def total(self) -> int:
        return sum(self.volumes.values())


class _SansRedirection(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_args, **_kwargs):
        return None


def lire_page(pays: str, heures: int = 48) -> str:
    """Page des tendances d'un pays, sur 48 heures ou 7 jours (168). `Refus` si Google renvoie vers sa page de blocage."""
    requete = urllib.request.Request(
        f"https://trends.google.com/trending?geo={pays}&hours={heures}&hl=fr", headers={"User-Agent": "Mozilla/5.0"}
    )
    try:
        with urllib.request.build_opener(_SansRedirection).open(requete, timeout=40) as reponse:
            return reponse.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        e.close()
        if e.code in (302, 429, 503):
            raise Refus(f"HTTP {e.code}") from None
        raise


def extraire(page: str, pays: str, jour: date) -> list[Tendance]:
    """Tendances de la page nées ce jour-là, heure de Paris ; liste vide si Google n'en a pas pour ce pays."""
    trouve = _DONNEES.search(page)
    if trouve is None:
        raise ErreurTendances("La page de Google Trends a changé de forme.")
    lignes = (json.loads(trouve[1]) or [None, None])[1] or []
    return [
        Tendance(pays, str(ligne[0]), int(ligne[6] or 0), tuple(str(r) for r in (ligne[9] or [])[:REQUETES_GARDEES]))
        for ligne in lignes if ligne and ligne[0] and datetime.fromtimestamp(ligne[3][0], PARIS).date() == jour
    ]


def collecter_jours(
    jours: list[date], attendre: Callable[[float], None], lire: Callable[[str], str] = partial(lire_page, heures=168),
) -> dict[date, dict[str, list[Tendance]]]:
    """Tendances de plusieurs jours en France, en une seule lecture."""
    for refus in range(1, REFUS_MAX + 1):
        try:
            page = lire(FRANCE)
            break
        except (Refus, OSError) as e:
            journal.warning("Google Trends ne répond pas (%s), essai %d sur %d.", e, refus, REFUS_MAX)
            if refus < REFUS_MAX:
                attendre(REPOS * refus)
    else:
        raise ErreurTendances("Google Trends ne répond pas.")
    resultats = {}
    for jour in jours:
        if not (tendances := extraire(page, FRANCE, jour)):
            raise ErreurTendances(f"Google Trends n'a aucune recherche pour le {jour}.")
        resultats[jour] = {FRANCE: tendances}
        journal.info("Tendances du %s : %d recherches.", jour, len(tendances))
    return resultats


def collecter(jour: date, attendre: Callable[[float], None], lire: Callable[[str], str] = lire_page) -> dict[str, list[Tendance]]:
    return collecter_jours([jour], attendre, lire)[jour]


def cle(nom: str) -> str:
    """Forme commune d'une recherche : sans accent, majuscule ni ponctuation."""
    sans_accent = "".join(c for c in unicodedata.normalize("NFKD", nom.casefold()) if not unicodedata.combining(c))
    return " ".join(re.findall(r"\w+", sans_accent)) or nom


def reunir(tendances: dict[str, list[Tendance]]) -> list[Sujet]:
    """Rassemble les recherches qui ne diffèrent que par un accent ou une majuscule."""
    sujets: dict[str, Sujet] = {}
    for pays, liste in tendances.items():
        for t in sorted(liste, key=lambda t: -t.volume):
            s = sujets.setdefault(cle(t.nom), Sujet(t.nom))
            s.volumes[pays] = max(s.volumes.get(pays, 0), t.volume)
            s.requetes += [r for r in t.requetes if r not in s.requetes and r != s.nom]
    return list(sujets.values())


def a_classer(sujets: list[Sujet], nombre: int = 90) -> list[Sujet]:
    """Les recherches les plus fréquentes en France."""
    return sorted((s for s in sujets if FRANCE in s.volumes), key=lambda s: -s.volumes[FRANCE])[:nombre]
