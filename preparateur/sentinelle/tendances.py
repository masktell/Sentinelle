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
from zoneinfo import ZoneInfo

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
    requetes: list[str] = field(default_factory=list)
    importance: int = 0  # 3 : sans doute majeur, 2 : peut-être important, 0 : pas repéré

    @property
    def total(self) -> int:
        return sum(self.volumes.values())


class _SansRedirection(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_args, **_kwargs):
        return None


def lire_page(pays: str) -> str:
    """Page des tendances d'un pays. `Refus` si Google renvoie vers sa page de blocage."""
    requete = urllib.request.Request(
        f"https://trends.google.com/trending?geo={pays}&hours=48&hl=fr", headers={"User-Agent": "Mozilla/5.0"}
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


def collecter(jour: date, attendre: Callable[[float], None], lire: Callable[[str], str] = lire_page) -> dict[str, list[Tendance]]:
    """Tendances du jour dans tous les pays. Un pays en panne est laissé de côté ; la France est indispensable."""
    resultat: dict[str, list[Tendance]] = {}
    refus = 0
    for pays in PAYS:
        while True:
            try:
                resultat[pays] = extraire(lire(pays), pays, jour)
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
    resultat = {p: t for p, t in resultat.items() if t}
    if FRANCE not in resultat or len(resultat) < PAYS_MINIMUM:
        raise ErreurTendances(f"Collecte insuffisante : {len(resultat)} pays, France {'lue' if FRANCE in resultat else 'absente'}.")
    journal.info("Tendances lues dans %d pays.", len(resultat))
    return resultat


def cle(nom: str) -> str:
    """Forme commune d'une recherche : sans accent, majuscule ni ponctuation."""
    sans_accent = "".join(c for c in unicodedata.normalize("NFKD", nom.casefold()) if not unicodedata.combining(c))
    return " ".join(re.findall(r"\w+", sans_accent)) or nom


def reunir(tendances: dict[str, list[Tendance]]) -> list[Sujet]:
    """Rassemble les recherches écrites pareil dans plusieurs pays."""
    sujets: dict[str, Sujet] = {}
    for pays, liste in tendances.items():
        for t in liste:
            s = sujets.setdefault(cle(t.nom), Sujet(t.nom))
            s.volumes[pays] = max(s.volumes.get(pays, 0), t.volume)
            s.requetes += [r for r in t.requetes if r not in s.requetes and r != s.nom]
    return list(sujets.values())


def _paires(nom: str) -> set[str]:
    mots = cle(nom).split()
    return {f"{a} {b}" for a, b in zip(mots, mots[1:]) if len(a) > 2 and len(b) > 2}


def a_classer(sujets: list[Sujet], nombre: int = 90) -> list[Sujet]:
    """Les recherches les plus fréquentes en France."""
    return sorted((s for s in sujets if FRANCE in s.volumes), key=lambda s: -s.volumes[FRANCE])[:nombre]


def a_reperer(sujets: list[Sujet], par_pays: int = 10, nombre_monde: int = 150, nombre_communs: int = 40) -> list[Sujet]:
    """Recherches où chercher un fait important à l'étranger, la mieux placée dans son pays d'abord.

    Chaque pays a ses places, pour qu'un petit pays ne disparaisse pas derrière les grands. S'y ajoutent les plus gros
    volumes et les expressions communes à beaucoup de pays (« clint eastwood »), dont chaque formulation est rare.
    """
    place: dict[int, int] = {}
    par_volume = sorted(sujets, key=lambda s: -s.total)
    for pays in {p for s in sujets for p in s.volumes if p != FRANCE}:
        for i, s in enumerate(sorted((s for s in sujets if pays in s.volumes), key=lambda s: -s.volumes[pays])[:par_pays]):
            place[id(s)] = min(place.get(id(s), i), i)
    for s in par_volume[:nombre_monde]:
        place.setdefault(id(s), par_pays)

    pays_de: dict[str, set[str]] = {}
    meilleur: dict[str, Sujet] = {}
    for s in par_volume:
        for paire in _paires(s.nom):
            pays_de.setdefault(paire, set()).update(s.volumes)
            meilleur.setdefault(paire, s)
    communs = sorted((p for p in pays_de if len(pays_de[p]) >= PAYS_COMMUNS), key=lambda p: -len(pays_de[p]))
    for paire in communs[:nombre_communs]:
        place[id(meilleur[paire])] = 0
    choisis = [s for s in par_volume if id(s) in place and s.volumes.keys() != {FRANCE}]
    return sorted(choisis, key=lambda s: place[id(s)])
