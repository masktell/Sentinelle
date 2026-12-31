"""Les titres parus dans le monde un jour donné, avec le pays du journal et celui du fait.

GDELT publie tous les quarts d'heure un relevé de la presse, en anglais d'un côté, dans les autres langues de l'autre.
"""
from __future__ import annotations

import html
import http.client
import io
import json
import logging
import re
import time
import urllib.error
import urllib.request
import zipfile
from collections import Counter, defaultdict
from collections.abc import Callable, Iterator
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

AGENT = "news-coverage/1.0"
# Code du pays -> son code chez GDELT et son nom dans plusieurs langues.
PAYS: dict[str, dict[str, str]] = json.loads(Path(__file__).with_name("pays.json").read_text(encoding="utf-8"))
JOURNAUX: dict[str, str] = {
    site: pays for pays, sites in json.loads(Path(__file__).with_name("journaux.json").read_text(encoding="utf-8")).items() for site in sites.split()
}
RELEVES_MINIMUM = 160  # sur les 192 d'une journée
PARALLELE = 6
JOURNAUX_PAYS = 30  # journaux lus par pays, les plus actifs : un grand pays n'a pas plus de voix qu'un petit
TITRES_JOURNAL = 40
PART_LIEU = 0.4  # part des lieux cités qui doit revenir au même pays
LONGUEUR_MIN, LONGUEUR_MAX = 15, 180  # caractères

journal = logging.getLogger(__name__)


class ErreurPresse(Exception):
    """La presse du jour manque."""


@dataclass(frozen=True)
class Titre:
    texte: str
    site: str
    url: str
    lecteur: str  # pays du journal
    lieu: str = ""  # pays où le fait se passe ; vide si aucun ne s'impose


def nom(pays: str, langue: str) -> str:
    """Le nom du pays, sans précision entre parenthèses : « Géorgie (pays) »."""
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


def pays_du_journal(site: str) -> str:
    return JOURNAUX.get(site) or JOURNAUX.get(".".join(site.split(".")[-2:]), "")


_TITRE = re.compile(r"<PAGE_TITLE>(.*?)</PAGE_TITLE>")
_NOM_DU_SITE = re.compile(r"\s[|–—-]\s[^|–—-]{2,35}$")
_CODES = {fiche["gdelt"]: pays for pays, fiche in PAYS.items() if fiche["gdelt"]}


def nettoyer(titre: str) -> str:
    """Le titre seul, sans le nom du journal ajouté à la fin."""
    return _NOM_DU_SITE.sub("", " ".join(html.unescape(html.unescape(titre)).split()))[:LONGUEUR_MAX]


def _lieu(cites: str) -> str:
    """Le pays le plus cité dans l'article, s'il domine. Un lieu : « type#nom#pays#… »."""
    comptes = Counter(parties[2] for lieu in cites.split(";") if len(parties := lieu.split("#")) > 6 and parties[2])
    if not comptes:
        return ""
    [(code, nombre)] = comptes.most_common(1)
    return _CODES.get(code, "") if nombre >= PART_LIEU * comptes.total() else ""


def lire_releve(contenu: bytes) -> Iterator[Titre]:
    with zipfile.ZipFile(io.BytesIO(contenu)) as archive, archive.open(archive.namelist()[0]) as lignes:
        for ligne in lignes:
            colonnes = ligne.decode("utf-8", "replace").split("\t")
            if len(colonnes) < 27 or not (lecteur := pays_du_journal(colonnes[3])) or not (trouve := _TITRE.search(colonnes[26])):
                continue
            texte = nettoyer(trouve[1])
            if len(texte) >= LONGUEUR_MIN and colonnes[4].startswith("http"):
                yield Titre(texte, colonnes[3], colonnes[4], lecteur, _lieu(colonnes[10]))


def collecter(jour: date, lire: Callable[[str], bytes] = telecharger, attendre: Callable[[float], None] = time.sleep) -> list[Titre]:
    """Tous les titres du jour, en heure universelle. Un titre repris mot pour mot n'est gardé qu'une fois : une dépêche ne vote pas pour chaque pays."""
    debut = datetime(jour.year, jour.month, jour.day, tzinfo=timezone.utc)
    adresses = [
        f"https://data.gdeltproject.org/gdeltv2/{debut + timedelta(minutes=15 * i):%Y%m%d%H%M%S}{langues}.gkg.csv.zip" for i in range(96) for langues in ("", ".translation")
    ]

    def un(url: str) -> list[Titre] | None:
        contenu = _obtenir(url, lire, attendre)
        return None if contenu is None else list(lire_releve(contenu))

    with ThreadPoolExecutor(PARALLELE) as equipe:
        releves = [r for r in equipe.map(un, adresses) if r is not None]
    if len(releves) < RELEVES_MINIMUM:
        raise ErreurPresse(f"Presse mondiale du {jour} : {len(releves)} relevés sur {len(adresses)}.")
    uniques: dict[tuple[str, str], Titre] = {}
    for t in (t for r in releves for t in r):
        uniques.setdefault((t.lieu, re.sub(r"\W", "", t.texte.lower())[:70]), t)
    journal.info("Presse mondiale du %s : %d relevés, %d titres différents.", jour, len(releves), len(uniques))
    return list(uniques.values())


def equilibrer(titres: list[Titre]) -> list[Titre]:
    """Autant de voix pour chaque pays : ses journaux les plus actifs, et des titres répartis sur toute la journée."""
    par_pays: dict[str, dict[str, list[Titre]]] = defaultdict(lambda: defaultdict(list))
    for t in titres:
        if t.lieu:
            par_pays[t.lecteur][t.site].append(t)
    gardes = []
    for sites in par_pays.values():
        for site in sorted(sites, key=lambda s: (-len(sites[s]), s))[:JOURNAUX_PAYS]:
            liste = sites[site]
            pas = max(1.0, len(liste) / TITRES_JOURNAL)
            gardes += [liste[int(i * pas)] for i in range(min(len(liste), TITRES_JOURNAL))]
    return gardes
