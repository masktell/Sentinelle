"""Tendances de recherche d'une journée, pays par pays, lues sur la page publique de Google Trends."""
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

from . import baidu
from .population import COMPTES

# Les pays les plus peuplés d'abord : si Google finit par refuser de répondre, ce sont les petits qui manquent.
PAYS = (
    "FR US IN GB BR ID JP DE MX RU NG PK BD PH VN TR EG IT ZA KR ES CO AR UA PL CA DZ MA SA IQ PE MY AU TH TW NL CL RO KE "
    "GH BE SE PT CZ GR HU IL CH AT AE HK SG DK FI NO IE NZ VE EC GT CI CM SN TN IR LK MM ET TZ UG KZ UZ AO MZ BO DO HN "
    "CU NP KH ZM ZW PY SV NI CR PA UY PR JM HT BY AZ RS BG SK HR LT SI LV EE BA AL MK GE AM MD KG LB JO KW QA OM BH YE LY "
    "ML BF BJ TG GN CD CG GA MG RW LU CY MT IS"
).split()
FRANCE = "FR"
PARIS = ZoneInfo("Europe/Paris")
PAUSE = 4.0  # secondes entre deux pays : Google bloque les demandes trop rapprochées
REPOS = 60.0  # secondes d'attente après un refus
REFUS_MAX = 3  # refus de suite avant d'arrêter la collecte
PAYS_MINIMUM = 25  # en dessous, le classement mondial n'aurait pas de sens
TETE = 10  # recherches de chaque pays qui comptent pour le classement du monde
PREMIERES = 100  # recherches retenues par pays, les plus fréquentes
PAYS_COMMUNS = 6  # une expression présente dans autant de pays mérite d'être classée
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
    """Une même recherche, réunie pour tous les pays où elle ressort."""

    nom: str
    volumes: dict[str, int] = field(default_factory=dict)  # pays -> volume
    tete: dict[str, int] = field(default_factory=dict)  # les mêmes, seulement là où la recherche est dans les 10 premières
    requetes: list[str] = field(default_factory=list)

    @property
    def total(self) -> int:
        return total(self.volumes)

    @property
    def par_internaute(self) -> float:
        return par_internaute(self.tete)


def total(volumes: dict[str, int]) -> int:
    """Nombre de recherches. La Chine n'y est pas : Baidu donne un score, pas un nombre de recherches."""
    return sum(v for pays, v in volumes.items() if pays != baidu.CHINE)


def hors_france(volumes: dict[str, int]) -> dict[str, int]:
    """Les recherches faites à l'étranger, seules à compter pour « Monde »."""
    return {pays: v for pays, v in volumes.items() if pays != FRANCE}


def par_internaute(tete: dict[str, int]) -> float:
    """Recherches par million d'internautes, additionnées sur tous les pays sauf la France.

    Seuls comptent les internautes du moteur lu : 27 % des Russes sur Internet utilisent Google. Un petit pays, un pays où
    peu de gens ont Internet ou un pays où Google est peu utilisé pèse ainsi autant qu'un autre.
    """
    return sum(v / COMPTES[pays] for pays, v in hors_france(tete).items())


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


def collecter(
    jour: date, attendre: Callable[[float], None], lire: Callable[[str], str] = lire_page, lire_baidu: Callable[[], str] = baidu.lire_page,
) -> dict[str, list[Tendance]]:
    """Tendances du jour dans tous les pays."""
    return collecter_jours([jour], jour, attendre, lire, lire_baidu)[jour]


def collecter_jours(
    jours: list[date], jour_chine: date, attendre: Callable[[float], None],
    lire: Callable[[str], str] = partial(lire_page, heures=168), lire_baidu: Callable[[], str] = baidu.lire_page,
) -> dict[date, dict[str, list[Tendance]]]:
    """Tendances de plusieurs jours, en une seule lecture par pays.

    Un pays en panne est laissé de côté ; la France est indispensable. Baidu ne connaît que le moment présent : sa liste
    va à `jour_chine` seulement.
    """
    resultats: dict[date, dict[str, list[Tendance]]] = {jour: {} for jour in jours}
    refus = 0
    for pays in PAYS:
        while True:
            try:
                page = lire(pays)
                for jour, resultat in resultats.items():
                    if tendances := extraire(page, pays, jour):
                        resultat[pays] = tendances
                refus = 0
            except Refus as e:
                refus += 1
                if refus < REFUS_MAX:
                    journal.warning("Google demande de ralentir (%s), pays %s : nouvel essai.", e, pays)
                    attendre(REPOS * refus)
                    continue
            except (OSError, ValueError, LookupError, TypeError, ErreurTendances) as e:
                journal.warning("Pays %s laissé de côté (%s : %s).", pays, type(e).__name__, e)
            break
        if refus >= REFUS_MAX:
            journal.warning("Google ne répond plus : collecte arrêtée à %s.", pays)
            break
        attendre(PAUSE)
    for jour, resultat in resultats.items():
        if FRANCE not in resultat or len(resultat) < PAYS_MINIMUM:
            raise ErreurTendances(f"Collecte insuffisante : {len(resultat)} pays, France {'lue' if FRANCE in resultat else 'absente'}.")
        if jour == jour_chine:
            try:
                resultat[baidu.CHINE] = [Tendance(baidu.CHINE, nom, score) for nom, score in baidu.extraire(lire_baidu())]
            except (OSError, ValueError, LookupError, TypeError) as e:
                journal.warning("Chine laissée de côté (%s : %s).", type(e).__name__, e)
        journal.info("Tendances du %s lues dans %d pays%s.", jour, len(resultat), ", dont la Chine" if baidu.CHINE in resultat else "")
    return resultats


def cle(nom: str) -> str:
    """Forme commune d'une recherche : sans accent, majuscule ni ponctuation."""
    sans_accent = "".join(c for c in unicodedata.normalize("NFKD", nom.casefold()) if not unicodedata.combining(c))
    return " ".join(re.findall(r"\w+", sans_accent)) or nom


def reunir(tendances: dict[str, list[Tendance]]) -> list[Sujet]:
    """Rassemble les recherches écrites pareil dans plusieurs pays, parmi les 100 premières de chacun ; toutes pour la France."""
    sujets: dict[str, Sujet] = {}
    for pays, liste in tendances.items():
        classees = sorted(liste, key=lambda t: -t.volume)
        for i, t in enumerate(classees if pays == FRANCE else classees[:PREMIERES]):
            s = sujets.setdefault(cle(t.nom), Sujet(t.nom))
            s.volumes[pays] = max(s.volumes.get(pays, 0), t.volume)
            if i < TETE:
                s.tete[pays] = max(s.tete.get(pays, 0), t.volume)
            s.requetes += [r for r in t.requetes if r not in s.requetes and r != s.nom]
    return list(sujets.values())


def _paires(nom: str) -> set[str]:
    mots = cle(nom).split()
    return {f"{a} {b}" for a, b in zip(mots, mots[1:]) if len(a) > 2 and len(b) > 2}


def a_classer(sujets: list[Sujet], nombre: int = 90) -> list[Sujet]:
    """Les recherches les plus fréquentes en France."""
    return sorted((s for s in sujets if FRANCE in s.volumes), key=lambda s: -s.volumes[FRANCE])[:nombre]


def a_classer_monde(sujets: list[Sujet], nombre: int = 120, nombre_communs: int = 40) -> list[Sujet]:
    """Les recherches les plus fréquentes par internaute, parmi les 10 premières de chaque pays étranger.

    S'y ajoutent les expressions communes à beaucoup de pays (« clint eastwood »), dont chaque formulation est rare.
    """
    etrangers = [s for s in sujets if hors_france(s.volumes)]
    par_volume = sorted(etrangers, key=lambda s: -total(hors_france(s.volumes)))
    pays_de: dict[str, set[str]] = {}
    meilleur: dict[str, Sujet] = {}
    for s in par_volume:
        for paire in _paires(s.nom):
            pays_de.setdefault(paire, set()).update(hors_france(s.volumes))
            meilleur.setdefault(paire, s)
    communs = sorted((p for p in pays_de if len(pays_de[p]) >= PAYS_COMMUNS), key=lambda p: -len(pays_de[p]))
    choisis = {id(s): s for s in (meilleur[p] for p in communs[:nombre_communs])}
    for s in sorted((s for s in etrangers if hors_france(s.tete)), key=lambda s: -s.par_internaute):
        if len(choisis) >= nombre:
            break
        choisis.setdefault(id(s), s)
    return list(choisis.values())
