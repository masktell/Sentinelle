"""Classe les 195 pays, de la journée la plus anormale à la plus ordinaire.

Deux mesures, comparées aux 42 jours d'avant : les lectures de la page du pays sur Wikipédia, en neuf langues, et le nombre
d'articles de presse qui y situent un fait (GDELT). Un pays n'est comparé qu'à lui-même : petit ou grand, il a la même chance.
"""
from __future__ import annotations

import gzip
import http.client
import io
import json
import logging
import math
import os
import re
import time
import urllib.error
import urllib.request
import zipfile
from collections import Counter, defaultdict
from collections.abc import Callable, Iterable
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from statistics import median

AGENT = "news-coverage/1.0"
# Code du pays -> son code chez GDELT et le titre de sa page Wikipédia dans chaque langue.
PAYS: dict[str, dict[str, str]] = json.loads(Path(__file__).with_name("pays.json").read_text(encoding="utf-8"))
LANGUES = ("en", "fr", "es", "de", "ru", "ar", "pt", "ja", "it")
HABITUDE = 42  # jours avant le jour mesuré
HABITUDE_MINIMUM = 21  # en dessous, on ne sait pas ce qui est ordinaire
HEURES_MINIMUM = 18  # à 3 h du matin, les deux dernières heures de la veille manquent encore
QUARTS_MINIMUM = 80  # sur les 96 relevés de presse d'une journée
PARALLELE_WIKIPEDIA = 2  # Wikimedia demande de ne pas ouvrir plus de connexions
PARALLELE_PRESSE = 8
BORNES = (-3.0, 8.0)  # une mesure extrême n'écrase pas l'autre
PAGE_ORDINAIRE = 30  # lectures par jour ; en dessous, une page ne dit rien de la tendance de sa langue
ADRESSES = 400  # adresses d'articles gardées par pays

journal = logging.getLogger(__name__)


class ErreurMesures(Exception):
    """Les mesures du jour manquent."""


@dataclass(frozen=True)
class Mesures:
    """Une journée : lectures par langue et par pays, articles par pays, et total des articles du jour."""

    lectures: dict[str, dict[str, int]]
    articles: dict[str, int]
    total: int


@dataclass(frozen=True)
class Rang:
    pays: str
    indice: float
    lectures: float  # par rapport à l'habitude : 2 = deux fois plus
    articles: int
    articles_habitude: float


def nom(pays: str, langue: str) -> str:
    """Le nom du pays, sans la précision que Wikipédia ajoute parfois : « Géorgie (pays) »."""
    return re.sub(r" \(.*\)$", "", PAYS[pays].get(langue, PAYS[pays]["en"]))


def telecharger(url: str) -> bytes:
    requete = urllib.request.Request(url, headers={"User-Agent": AGENT})
    with urllib.request.urlopen(requete, timeout=120) as reponse:
        return reponse.read()


def _obtenir(url: str, lire: Callable[[str], bytes], attendre: Callable[[float], None]) -> bytes | None:
    """Le contenu, ou rien si le fichier n'existe pas ou reste inaccessible."""
    for attente in (5, 20, None):
        try:
            return lire(url)
        except urllib.error.HTTPError as e:
            e.close()
            if e.code == 404:
                return None
        except (OSError, http.client.HTTPException):
            pass
        if attente is not None:
            attendre(attente)
    return None


# --- Wikipédia --------------------------------------------------------------


def compter_lectures(contenu: bytes) -> Counter[tuple[str, str]]:
    """(langue, pays) -> lectures d'une heure, ordinateur et mobile réunis. Une ligne : « en.m Cuba 456 0 »."""
    pages = {f"{langue} {titres[langue].replace(' ', '_')}".encode(): (langue, pays) for pays, titres in PAYS.items() for langue in LANGUES if langue in titres}
    prefixes = tuple(f"{langue}{suite}".encode() for langue in LANGUES for suite in (" ", ".m "))
    comptes: Counter[tuple[str, str]] = Counter()
    with gzip.open(io.BytesIO(contenu)) as lignes:
        for ligne in lignes:
            if ligne.startswith(prefixes):
                site, titre, nombre, _ = ligne.split(b" ", 3)
                if page := pages.get(site.removesuffix(b".m") + b" " + titre):
                    comptes[page] += int(nombre)
    return comptes


def lire_lectures(jour: date, lire: Callable[[str], bytes] = telecharger, attendre: Callable[[float], None] = time.sleep) -> dict[str, dict[str, int]]:
    def heure(h: int) -> Counter | None:
        contenu = _obtenir(f"https://dumps.wikimedia.org/other/pageviews/{jour:%Y/%Y-%m}/pageviews-{jour:%Y%m%d}-{h:02}0000.gz", lire, attendre)
        return compter_lectures(contenu) if contenu else None

    total: Counter[tuple[str, str]] = Counter()
    with ThreadPoolExecutor(PARALLELE_WIKIPEDIA) as equipe:
        heures = [h for h in equipe.map(heure, range(24)) if h]
    if len(heures) < HEURES_MINIMUM:
        raise ErreurMesures(f"Lectures Wikipédia du {jour} : {len(heures)} heures sur 24.")
    for h in heures:
        total.update(h)
    journal.info("Lectures Wikipédia du %s : %d heures sur 24.", jour, len(heures))
    return {langue: {pays: total[langue, pays] for pays in PAYS} for langue in LANGUES}


# --- Presse -----------------------------------------------------------------


def lire_presse(
    jour: date, lire: Callable[[str], bytes] = telecharger, attendre: Callable[[float], None] = time.sleep,
) -> tuple[dict[str, int], int, dict[str, list[str]]]:
    """(articles par pays, total des articles, adresses par pays, les plus reprises d'abord)."""
    codes = {fiche["gdelt"].encode(): pays for pays, fiche in PAYS.items() if fiche["gdelt"]}
    debut = datetime(jour.year, jour.month, jour.day, tzinfo=timezone.utc)
    instants = [debut + timedelta(minutes=15 * (i + 1)) for i in range(96)]
    adresses = [f"https://data.gdeltproject.org/gdeltv2/{i:%Y%m%d%H%M%S}.export.CSV.zip" for i in instants]
    with ThreadPoolExecutor(PARALLELE_PRESSE) as equipe:
        releves = [r for r in equipe.map(lambda url: _obtenir(url, lire, attendre), adresses) if r]
    if len(releves) < QUARTS_MINIMUM:
        raise ErreurMesures(f"Presse mondiale du {jour} : {len(releves)} relevés sur 96.")
    tous: set[bytes] = set()
    par_pays: dict[str, Counter[bytes]] = defaultdict(Counter)
    for releve in releves:
        with zipfile.ZipFile(io.BytesIO(releve)) as archive:
            for ligne in archive.read(archive.namelist()[0]).splitlines():
                colonnes = ligne.split(b"\t")
                url = colonnes[60]
                tous.add(url)
                if pays := codes.get(colonnes[53]):  # pays où le fait est situé
                    par_pays[pays][url] += int(colonnes[33])  # articles qui le rapportent
    journal.info("Presse mondiale du %s : %d articles, %d pays.", jour, len(tous), len(par_pays))
    return (
        {pays: len(urls) for pays, urls in par_pays.items()}, len(tous),
        {pays: [u.decode("utf-8", "replace") for u, _ in urls.most_common(ADRESSES)] for pays, urls in par_pays.items()},
    )


# --- Classement -------------------------------------------------------------


def _ecart(jour: float, avant: list[float], plancher: float) -> float:
    """Écart à l'habitude, en écarts types. La médiane ignore les jours exceptionnels déjà passés."""
    habitude = median(math.log(v) for v in avant)
    dispersion = 1.4826 * median(abs(math.log(v) - habitude) for v in avant)
    return min(BORNES[1], max(BORNES[0], (math.log(jour) - habitude) / math.hypot(dispersion, plancher)))


def classer(jour: Mesures, avant: list[Mesures]) -> list[Rang]:
    """Tous les pays, du plus anormal au plus ordinaire."""
    if len(avant) < HABITUDE_MINIMUM:
        raise ErreurMesures(f"{len(avant)} jours connus : il en faut {HABITUDE_MINIMUM}.")
    jours = [jour, *avant]
    lectures = {pays: [0.0] * len(jours) for pays in PAYS}
    for langue in LANGUES:
        series = {pays: [j.lectures.get(langue, {}).get(pays, 0) for j in jours] for pays in PAYS}
        ordinaires = {pays: median(s[1:]) for pays, s in series.items()}
        for i in range(len(jours)):
            # Noël, le week-end ou des heures manquantes touchent tous les pays : cette part commune est retirée.
            commun = median(series[p][i] / o for p, o in ordinaires.items() if o > PAGE_ORDINAIRE) or 1.0
            for pays, serie in series.items():
                lectures[pays][i] += serie[i] / commun
    volume = median(j.total for j in avant)
    rangs = []
    for pays, lues in lectures.items():
        parus = [j.articles.get(pays, 0) for j in jours]
        ramenes = [(n + 0.5) * volume / j.total for n, j in zip(parus, jours)]
        habitude = median(ramenes[1:])
        lus = [max(n, 1.0) for n in lues]
        ecarts = _ecart(lus[0], lus[1:], 0.05), _ecart(ramenes[0], ramenes[1:], max(0.1, 1 / math.sqrt(habitude)))
        rangs.append(Rang(pays, sum(ecarts) / 2, lus[0] / median(lus[1:]), parus[0], median(parus[1:])))
    return sorted(rangs, key=lambda r: (-r.indice, r.pays))


# --- Mesures gardées d'un jour à l'autre ------------------------------------


class Historique:
    """Un petit fichier par jour, pour connaître l'habitude de chaque pays."""

    def __init__(self, dossier: Path) -> None:
        self._dossier = dossier

    def lire(self, jour: date) -> Mesures | None:
        try:
            lu = json.loads(self._fichier(jour).read_text(encoding="utf-8"))
        except FileNotFoundError:
            return None
        return Mesures({langue: dict(zip(sorted(PAYS), nombres)) for langue, nombres in lu["lectures"].items()}, lu["articles"], lu["total"])

    def garder(self, jour: date, m: Mesures) -> None:
        self._dossier.mkdir(parents=True, exist_ok=True)
        contenu = {"lectures": {langue: [m.lectures[langue].get(p, 0) for p in sorted(PAYS)] for langue in m.lectures}, "articles": m.articles, "total": m.total}
        provisoire = self._fichier(jour).with_suffix(".tmp")
        provisoire.write_text(json.dumps(contenu, sort_keys=True, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
        os.replace(provisoire, self._fichier(jour))
        for ancien in sorted(self._dossier.glob("*.json"))[: -(HABITUDE + 14)]:
            ancien.unlink()

    def avant(self, jour: date) -> list[Mesures]:
        """Les jours connus parmi ceux qui précèdent."""
        return [m for i in range(1, HABITUDE + 1) if (m := self.lire(jour - timedelta(i)))]

    def _fichier(self, jour: date) -> Path:
        return self._dossier / f"{jour.isoformat()}.json"


def mesurer(jour: date, historique: Historique) -> tuple[list[Rang], dict[str, list[str]]]:
    """(classement des pays, adresses des articles par pays). Les mesures du jour sont gardées."""
    articles, total, adresses = lire_presse(jour)
    connues = historique.lire(jour)
    if connues is None:
        connues = Mesures(lire_lectures(jour), articles, total)
        historique.garder(jour, connues)
    rangs = classer(connues, historique.avant(jour))
    journal.info("Pays les plus anormaux du %s : %s.", jour, ", ".join(f"{r.pays} {r.indice:.1f}" for r in rangs[:20]))
    return rangs, adresses
