"""Fabrique le journal d'une journée : dix fiches pour la France, dix pour le monde, une seule par événement."""
from __future__ import annotations

import hashlib
import json
import logging
from collections.abc import Sequence
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import date, datetime, timezone

from .articles import Photo, Presse
from .ia import ErreurIA, Ia, PlafondAtteint
from .lieux import situer
from .presse_france import FRANCE
from .redaction import Evenement, choisir_photo, code_pays, doublons, ecrire, suites
from .youtube import YouTube

VERSION = 1
FICHES = 10  # par liste
TOURS = 8  # une fiche écartée est remplacée au tour suivant
PARALLELE = 4
LIEUX = 3  # pays nommés sur une fiche

journal = logging.getLogger(__name__)


@dataclass
class Edition:
    evenements: list[Evenement]
    ecartes: list[dict] = field(default_factory=list)
    fiches: dict[int, dict] = field(default_factory=dict)  # id(événement) -> fiche
    veille: dict[str, list[int | None]] | None = None  # par liste, la place de chaque sujet la veille ; None : inconnue

    def france(self) -> list[Evenement]:
        return sorted((e for e in self.evenements if not e.monde), key=lambda e: -e.journaux)[:FICHES]

    def monde(self) -> list[Evenement]:
        """Un sujet par pays, du meilleur score au moins bon."""
        par_pays: dict[str, Evenement] = {}
        for e in sorted(self.evenements, key=lambda e: -e.score):
            if e.monde:
                par_pays.setdefault(e.pays, e)
        return list(par_pays.values())[:FICHES]

    def choisis(self) -> list[Evenement]:
        return list({id(e): e for e in self.france() + self.monde()}.values())

    def ecarter(self, e: Evenement, raison: str) -> None:
        journal.info("Écarté : %s (%s).", e.nom, raison)
        self.evenements = [autre for autre in self.evenements if autre is not e]
        self.fiches.pop(id(e), None)
        self.ecartes.append({"nom": e.nom, "volume": e.journaux, "raison": raison})


def preparer(ia: Ia, presse: Presse, evenements: Sequence[Evenement], jour: date, maintenant: datetime, youtube: YouTube | None = None) -> Edition:
    """`evenements` : les sujets des deux listes, plus nombreux que les fiches voulues."""
    edition = Edition(list(evenements))
    for _ in range(TOURS):
        a_ecrire = [e for e in edition.choisis() if id(e) not in edition.fiches]
        if not a_ecrire:
            break
        with ThreadPoolExecutor(PARALLELE) as equipe:
            resultats = list(equipe.map(lambda e: _fiche(ia, presse, youtube, e, jour, maintenant), a_ecrire))
        for e, resultat in zip(a_ecrire, resultats):
            if isinstance(resultat, str):
                edition.ecarter(e, resultat)
            else:
                edition.fiches[id(e)] = resultat
        _fusionner(ia, edition)
    # Retirer un sujet en ferait monter un autre, sans fiche lui aussi : seuls restent les sujets écrits.
    for e in [e for e in edition.choisis() if id(e) not in edition.fiches]:
        edition.ecarter(e, "pas eu le temps d'écrire la fiche")
    edition.evenements = [e for e in edition.evenements if id(e) in edition.fiches]
    return edition


def _fiche(ia: Ia, presse: Presse, youtube: YouTube | None, e: Evenement, jour: date, maintenant: datetime) -> dict | str:
    """La fiche, ou la raison pour laquelle il n'y en a pas."""
    articles = presse.lire(e.requetes, maintenant, e.liens, e.pays if e.monde else "")
    if not articles:
        return "aucun article lisible"
    videos = []
    if youtube is not None:
        videos = youtube.proposer(e.requetes[0][0] if e.requetes else e.nom, [n for a in articles for n in a.videos], maintenant)
    try:
        fiche = ecrire(ia, e, articles, jour, videos)
    except ErreurIA as erreur:
        journal.warning("Fiche « %s » impossible : %s.", e.nom, erreur)
        return "fiche inutilisable"
    if not fiche["actualite"]:
        return fiche["raison"]
    lieux = _lieux(fiche["lieux"])
    if e.monde and lieux and e.pays not in lieux:
        return "le fait se passe ailleurs"
    utiles = [articles[n - 1] for n in dict.fromkeys(fiche["sources_utilisees"]) if 1 <= n <= len(articles)]
    video = videos[fiche["video"] - 1] if 1 <= fiche["video"] <= len(videos) else None
    if choisie := choisir_photo(ia, fiche, presse.photos(utiles)):
        photo = {"url": choisie.url, "site": choisie.site}
    elif video:
        photo = {"url": video.vignette, "site": "YouTube"}
    elif choisie := _illustration(ia, presse, fiche):
        photo = {"url": choisie.url, "site": choisie.site}
    else:
        return "aucune photo"
    journal.info(
        "Écrite : %s (%d article(s) lu(s), %d utile(s), %s, %s).", fiche["titre"], len(articles), len(utiles),
        f"photo de {photo['site']}", f"vidéo de {video.duree} s « {video.titre} »" if video else f"aucune des {len(videos)} vidéo(s)",
    )
    return {
        "categorie": fiche["categorie"], "titre": fiche["titre"].strip(), "en_bref": fiche["en_bref"].strip(),
        "pourquoi": fiche["pourquoi"].strip(), "article": [p.strip() for p in fiche["article"] if p.strip()],
        "lieux": lieux, "position": situer(fiche["endroit"], lieux),
        "sources": [{"site": a.site, "titre": a.titre, "url": a.url} for a in utiles],
        "image": photo,
        "video": video and {"url": video.url, "titre": video.titre, "site": "YouTube", "vignette": video.vignette, "duree": video.duree, "verticale": video.verticale},
    }


def _illustration(ia: Ia, presse: Presse, fiche: dict) -> Photo | None:
    """Une photo libre de droits : sur le thème précis, sinon sur le thème plus large."""
    themes = [t.strip() for t in fiche["illustration"].split(";") if t.strip()] or [fiche["categorie"]]
    return next(filter(None, (choisir_photo(ia, fiche, presse.illustrations(t), archives=True) for t in themes[:2])), None)


def _lieux(codes: list[str]) -> list[str]:
    """Codes de pays à deux lettres, sans répétition ; le reste est ignoré."""
    return list(dict.fromkeys(filter(None, map(code_pays, codes))))[:LIEUX]


def _resume(fiche: dict) -> str:
    return f"{fiche['titre']} — {fiche['en_bref']}"


def _fusionner(ia: Ia, edition: Edition) -> None:
    """Réunit les fiches qui racontent la même histoire ; celle de « France » est gardée, sinon la mieux classée de « Monde »."""
    ecrits = [e for e in edition.choisis() if id(e) in edition.fiches]
    resumes = [_resume(edition.fiches[id(e)]) for e in ecrits]
    try:
        groupes = doublons(ia, resumes)
    except ErreurIA as erreur:
        journal.warning("Recherche des doublons impossible : %s.", erreur)
        return
    for groupe in groupes:
        garde, *autres = sorted((ecrits[i] for i in groupe), key=lambda e: (e.monde, -e.journaux, -e.score))
        for autre in autres:
            edition.evenements = [e for e in edition.evenements if e is not autre]
            del edition.fiches[id(autre)]
            journal.info("Réunis : « %s » et « %s ».", garde.nom, autre.nom)


def classement(edition: Edition) -> dict[str, list[str]]:
    """Titre et résumé des sujets de chaque liste, dans l'ordre : de quoi les reconnaître le lendemain."""
    def resumer(liste: list[Evenement]) -> list[str]:
        return [_resume(edition.fiches[id(e)]) for e in liste]

    return {"france": resumer(edition.france()), "monde": resumer(edition.monde())}


def comparer(ia: Ia, edition: Edition, hier: dict[str, list[str]]) -> None:
    """Note la place que chaque sujet avait la veille dans la même liste. Le journal paraît même sans cette comparaison."""
    aujourdhui = classement(edition)
    try:
        veille = {}
        for liste, resumes in aujourdhui.items():
            liens = suites(ia, hier[liste], resumes)
            veille[liste] = [liens[i] + 1 if i in liens else None for i in range(len(resumes))]
    except (ErreurIA, PlafondAtteint) as erreur:
        journal.warning("Comparaison avec la veille impossible : %s.", erreur)
        return
    edition.veille = veille


# --- Fichiers pour l'application --------------------------------------------


def en_json(donnees: dict) -> bytes:
    return json.dumps(donnees, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def fichier_jour(edition: Edition, jour: date, pays_lus: int, maintenant: datetime) -> tuple[str, bytes]:
    """(nom, contenu) du journal. Le nom contient une empreinte : un fichier n'est jamais modifié."""
    numeros, fiches = {}, []
    for i, e in enumerate(edition.choisis()):
        numeros[id(e)] = i
        fiches.append(edition.fiches[id(e)] | {
            "journaux": e.journaux,
            "pays_echo": e.pays_echo,
            "courbe_france": {"pays": FRANCE, "mots": e.mots} if e.mots and not e.monde else None,
            "courbe_monde": {"pays": e.pays, "mots": e.mots} if e.mots and e.monde else None,
        })
    contenu = en_json({
        "version": VERSION, "jour": jour.isoformat(), "genere_le": f"{maintenant.astimezone(timezone.utc):%Y-%m-%dT%H:%M:%SZ}",
        "pays_lus": pays_lus, "fiches": fiches,
        "france": [numeros[id(e)] for e in edition.france()], "monde": [numeros[id(e)] for e in edition.monde()],
        "ecartes": sorted(edition.ecartes, key=lambda x: -x["volume"]),
    } | ({"veille": edition.veille} if edition.veille else {}))
    return f"{jour.isoformat()}_journal-{hashlib.sha256(contenu).hexdigest()[:12]}.json", contenu


def fichier_index(jours: dict[str, str], maintenant: datetime, alerte: dict | None = None) -> tuple[str, bytes]:
    """Liste de tous les journaux ; l'application lit l'index le plus récent, et affiche son alerte s'il en a une."""
    instant = maintenant.astimezone(timezone.utc)
    liste = [{"jour": j, "fichier": f} for j, f in sorted(jours.items(), reverse=True)]
    return f"index-{instant:%Y%m%dT%H%M%SZ}.json", en_json({"version": VERSION, "jours": liste} | ({"alerte": alerte} if alerte else {}))
