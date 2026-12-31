"""Les sujets dont parlent le plus de journaux français.

Trois sources réunies, car aucune ne contient tous les grands titres : Media Cloud, les flux RSS des journaux et GDELT.
"""
from __future__ import annotations

import http.client
import json
import logging
import re
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from collections.abc import Callable, Iterable, Sequence
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import date, datetime
from email.utils import parsedate_to_datetime
from pathlib import Path
from urllib.parse import urlencode, urlsplit
from zoneinfo import ZoneInfo

import numpy as np

from .articles import Presse, telecharger
from .presse_mondiale import AGENT, LONGUEUR_MIN, Titre, nettoyer
from .sens import grouper

FRANCE = "FR"
PARIS = ZoneInfo("Europe/Paris")
FLUX = Path(__file__).with_name("flux_france.txt").read_text(encoding="utf-8").split()
MEDIA_CLOUD = "https://search.mediacloud.org/api/search/story-list"
COLLECTION = "34412146"  # « France - National »
PAUSE = 31.0  # secondes ; Media Cloud accepte deux demandes par minute
PAGES_MAX = 10  # de mille articles
PARALLELE = 8
# Les journaux d'un même groupe partagent leurs articles : ils comptent pour un seul.
GROUPES = {site: groupe for groupe, sites in {
    "EBRA": "bienpublic.com dna.fr estrepublicain.fr lalsace.fr ledauphine.com lejsl.com leprogres.fr republicain-lorrain.fr vosgesmatin.fr",
    "La Dépêche": "centrepresseaveyron.fr ladepeche.fr lindependant.fr midilibre.fr petitbleu.fr rugbyrama.fr nrpyrenees.fr",
    "Sud Ouest": "charentelibre.fr larepubliquedespyrenees.fr sudouest.fr",
    "Ouest-France": "ouest-france.fr actu.fr courrierdelouest.fr lemainelibre.fr presseocean.fr",
    "Rossel": "lavoixdunord.fr lunion.fr courrier-picard.fr lest-eclair.fr lardennais.fr paris-normandie.fr nordlittoral.fr",
    "Centre France": "lamontagne.fr leberry.fr lechorepublicain.fr lepopulaire.fr larep.fr lejdc.fr lyonne.com leveil.fr",
    "Nice-Matin": "nicematin.com varmatin.com monacomatin.mc",
    "Radio France": "radiofrance.fr francebleu.fr ici.fr franceinfo.fr francetvinfo.fr",
    "TF1": "tf1info.fr lci.fr tf1.fr",
    "BFM": "bfmtv.com rmc.fr tradingsat.com",
}.items() for site in sites.split()}

journal = logging.getLogger(__name__)

PROCHE, FUSION = 0.75, 0.88  # plus stricts que pour le monde : presque tout est en français


@dataclass(frozen=True)
class Sujet:
    journaux: int  # journaux indépendants qui en parlent
    titres: tuple[Titre, ...]  # du plus au moins représentatif
    centre: np.ndarray | None = field(default=None, compare=False, repr=False)  # sens moyen des titres, de longueur 1


def _site(adresse: str) -> str:
    """« feeds.leparisien.fr » -> « leparisien.fr »."""
    return ".".join((urlsplit(adresse).hostname or "").lower().split(".")[-2:])


def _titre(texte: str, url: str) -> Titre | None:
    texte = nettoyer(texte)
    return Titre(texte, _site(url), url, FRANCE) if len(texte) >= LONGUEUR_MIN and _site(url) else None


# --- Flux RSS ---------------------------------------------------------------


def lire_flux(contenu: str) -> list[tuple[Titre, date]]:
    """Titres d'un flux RSS ou Atom, avec leur jour de parution à Paris."""
    trouves = []
    for item in ET.fromstring(contenu.lstrip("\ufeff \r\n")).iter():
        if item.tag.rpartition("}")[2] not in ("item", "entry"):
            continue
        champs = {enfant.tag.rpartition("}")[2]: enfant for enfant in reversed(item)}
        texte = lambda nom: (champs[nom].text or "").strip() if nom in champs else ""  # noqa: E731
        lien = texte("link") or (champs["link"].get("href", "") if "link" in champs else "")
        paru = _instant(texte("pubDate") or texte("published") or texte("date") or texte("updated"))
        if paru and (titre := _titre(texte("title"), lien)):
            trouves.append((titre, paru.astimezone(PARIS).date()))
    return trouves


def _instant(texte: str) -> datetime | None:
    for lire in (parsedate_to_datetime, datetime.fromisoformat):
        try:
            instant = lire(texte)
        except (ValueError, TypeError):
            continue
        return instant if instant.tzinfo else instant.replace(tzinfo=PARIS)
    return None


def collecter_flux(jours: Iterable[date], presse: Presse | None = None, lire: Callable[[str], str] = telecharger) -> dict[date, list[Titre]]:
    """Titres des flux, par jour. Un flux ne garde que ses derniers articles : il se lit dès le lendemain."""
    presse = presse or Presse(lire)

    def un(url: str) -> list[tuple[Titre, date]]:
        try:
            return lire_flux(lire(url)) if presse.permis(url) else []
        except (OSError, http.client.HTTPException, ET.ParseError, ValueError) as e:
            journal.info("Flux illisible : %s (%s).", url, type(e).__name__)
            return []

    resultat: dict[date, list[Titre]] = {j: [] for j in jours}
    with ThreadPoolExecutor(PARALLELE) as equipe:
        for titre, paru in (t for liste in equipe.map(un, FLUX) for t in liste):
            if paru in resultat:
                resultat[paru].append(titre)
    for jour, titres in resultat.items():
        journal.info("Flux français du %s : %d titres.", jour, len(titres))
    return resultat


# --- Media Cloud ------------------------------------------------------------


def collecter_media_cloud(jour: date, cle: str, attendre: Callable[[float], None] = time.sleep, ouvrir: Callable = urllib.request.urlopen) -> list[Titre]:
    """Titres de la presse française selon Media Cloud. Une panne en cours de route laisse les pages déjà lues."""
    if not cle:
        journal.warning("Le secret MEDIACLOUD_CLE manque : la presse française est lue sans Media Cloud.")
        return []
    parametres = {
        "q": "*", "start": jour.isoformat(), "end": jour.isoformat(), "cs": COLLECTION, "page_size": 1000, "p": "onlinenews-mediacloud", "platform": "onlinenews-mediacloud",
    }
    titres: list[Titre] = []
    for page in range(PAGES_MAX):
        requete = urllib.request.Request(f"{MEDIA_CLOUD}?{urlencode(parametres)}", headers={"Authorization": f"Token {cle}", "Accept": "application/json", "User-Agent": AGENT})
        for reste in (1, 0):
            try:
                with ouvrir(requete, timeout=60) as reponse:
                    lu = json.load(reponse)
                break
            except (OSError, http.client.HTTPException, ValueError) as e:
                journal.warning("Media Cloud, page %d : %s.", page + 1, f"HTTP {e.code}" if isinstance(e, urllib.error.HTTPError) else type(e).__name__)
                attendre(PAUSE)
                if not reste:
                    return titres
        titres += filter(None, (_titre(a.get("title") or "", a.get("url") or "") for a in lu.get("stories", [])))
        suite = lu.get("pagination_token")
        if not suite or not lu.get("stories"):
            break
        parametres["pagination_token"] = suite
        attendre(PAUSE)
    journal.info("Media Cloud, France du %s : %d titres.", jour, len(titres))
    return titres


# --- Classement -------------------------------------------------------------


def classer(titres: Iterable[Titre], sens: Callable[[Sequence[str]], np.ndarray]) -> list[Sujet]:
    """Les sujets, de celui dont parlent le plus de journaux au moins repris."""
    uniques: dict[tuple[str, str], Titre] = {}
    for t in titres:
        uniques.setdefault((_site(t.url), re.sub(r"\W", "", t.texte.lower())[:70]), t)
    liste = list(uniques.values())
    if not liste:
        return []
    valeurs = sens([t.texte for t in liste])
    sujets = []
    for g in grouper(valeurs, PROCHE, FUSION):
        somme = valeurs[g].sum(axis=0)
        sujets.append(Sujet(compter(liste[i] for i in g), tuple(liste[i] for i in g), somme / max(float(np.linalg.norm(somme)), 1e-9)))
    journal.info("Presse française : %d titres de %d journaux.", len(liste), compter(liste))
    return sorted(sujets, key=lambda s: (-s.journaux, -len(s.titres)))


def compter(titres: Iterable[Titre]) -> int:
    """Journaux indépendants : ceux d'un même groupe comptent une fois."""
    return len({GROUPES.get(site := _site(t.url), site) for t in titres})
