"""Fabrique le journal d'une journée : dix fiches pour la France, dix pour le monde, une seule par événement."""
from __future__ import annotations

import hashlib
import json
import logging
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import date, datetime, timezone

from .actualites import integrer, lister, relier
from .articles import Photo, Presse
from .baidu import CHINE
from .ia import ErreurIA, Ia, PlafondAtteint
from .lieux import situer
from .redaction import Evenement, choisir_photo, code_pays, doublons, ecrire, enqueter, piste, regrouper, sans_preuve, suites
from .tendances import FRANCE, Sujet, a_classer, a_classer_monde, hors_france, total
from .youtube import YouTube

VERSION = 1
FICHES = 10  # par liste
FINALISTES = 30  # sujets les plus cherchés par internaute, départagés ensuite par les recherches faites à l'étranger
TOURS = 8  # une fiche écartée est remplacée au tour suivant
PARALLELE = 4
LIEUX = 3  # pays nommés sur une fiche
MOTS_COURBE = 3  # mots comparés sur le graphique Google Trends

journal = logging.getLogger(__name__)


@dataclass
class Edition:
    evenements: list[Evenement]
    ecartes: list[dict]
    fiches: dict[int, dict] = field(default_factory=dict)  # id(événement) -> fiche
    veille: dict[str, list[int | None]] | None = None  # par liste, la place de chaque sujet la veille ; None : inconnue

    def france(self) -> list[Evenement]:
        return sorted((e for e in self.evenements if e.france), key=lambda e: -e.france)[:FICHES]

    def monde(self) -> list[Evenement]:
        """Les sujets les plus cherchés hors du pays où ils se passent, sans ceux de la liste France.

        Concourent les 30 sujets les plus cherchés par internaute, tous pays additionnés, et l'actualité des pays sans statistiques.
        """
        deja = {id(e) for e in self.france()}
        libres = [e for e in self.evenements if id(e) not in deja]
        finalistes = sorted((e for e in libres if hors_france(e.tete)), key=lambda e: -e.par_internaute)[:FINALISTES]
        finalistes += [e for e in libres if e.actualite and e.etranger and all(e is not f for f in finalistes)]
        return sorted(finalistes, key=lambda e: (-e.etranger, -e.par_internaute))[:FICHES]

    def choisis(self) -> list[Evenement]:
        return list({id(e): e for e in self.france() + self.monde()}.values())

    def ecarter(self, e: Evenement, raison: str) -> None:
        journal.info("Écarté : %s (%s).", e.nom, raison)
        self.evenements = [autre for autre in self.evenements if autre is not e]
        self.fiches.pop(id(e), None)
        self.ecartes.append({"nom": e.nom, "volume": e.total, "raison": raison})


def preparer(
    ia: Ia, presse: Presse, tous: list[Sujet], jour: date, maintenant: datetime, youtube: YouTube | None = None,
    titres: dict[str, list[str]] | None = None,
) -> Edition:
    """`titres` : la presse du jour sur les pays sans statistiques de recherche."""
    france = a_classer(tous)
    deja = {id(s) for s in france}
    sujets = france + [s for s in a_classer_monde(tous) if id(s) not in deja]
    soumis = {id(s) for s in sujets}
    evenements, ecartes = regrouper(ia, sujets, jour, [s for s in tous if id(s) not in soumis])
    if titres:
        integrer(evenements, relier(ia, lister(ia, titres, jour), tous, jour))
    edition = Edition(evenements, ecartes)
    journal.info("%d recherches réunies en %d événements ; %d pratiques écartées.", len(sujets), len(evenements), len(ecartes))
    for _ in range(TOURS):
        a_ecrire = [e for e in edition.choisis() if id(e) not in edition.fiches]
        if not a_ecrire:
            break
        with ThreadPoolExecutor(PARALLELE) as equipe:
            resultats = list(equipe.map(lambda e: _fiche(ia, presse, youtube, e, jour, maintenant), a_ecrire))
            premiers = {id(e): r for e, r in zip(a_ecrire, resultats)}
            refus = {id(e): r for e, r in zip(a_ecrire, resultats) if isinstance(r, str)}
            refus |= _sans_preuve(ia, [(e, r) for e, r in zip(a_ecrire, resultats) if isinstance(r, dict)], jour)
            en_france = {id(e) for e in edition.france()}
            a_revoir = [e for e in a_ecrire if id(e) in refus]
            seconds = dict(zip(map(id, a_revoir), equipe.map(
                lambda e: _seconde_enquete(ia, presse, youtube, e, id(e) in en_france, refus[id(e)], jour, maintenant), a_revoir,
            )))
        for e in a_ecrire:
            # Un sujet est dans les tendances pour une raison : sans meilleure explication, la première fiche reste.
            choisie = next((r for r in (seconds.get(id(e)), premiers[id(e)]) if isinstance(r, dict)), None)
            if choisie is None:
                edition.ecarter(e, premiers[id(e)])
            else:
                edition.fiches[id(e)] = choisie
                e.pays = next(iter(choisie["lieux"]), e.pays)  # les articles situent le fait mieux que les seuls mots tapés
        _fusionner(ia, edition)
    # Retirer un sujet en ferait monter un autre, sans fiche lui aussi : seuls restent les sujets écrits.
    for e in [e for e in edition.choisis() if id(e) not in edition.fiches]:
        edition.ecarter(e, "pas eu le temps d'écrire la fiche")
    edition.evenements = [e for e in edition.evenements if id(e) in edition.fiches]
    return edition


def _fiche(
    ia: Ia, presse: Presse, youtube: YouTube | None, e: Evenement, jour: date, maintenant: datetime, recherches: list | None = None, piste: str = "",
) -> dict | str:
    """La fiche, ou la raison pour laquelle il n'y en a pas."""
    recherches = recherches or e.requetes
    articles = presse.lire(recherches, maintenant)
    if not articles:
        return "aucun article lisible"
    videos = []
    if youtube is not None:
        videos = youtube.proposer(recherches[0][0], [n for a in articles for n in a.videos], maintenant)
    try:
        fiche = ecrire(ia, e, articles, jour, videos, piste)
    except ErreurIA as erreur:
        journal.warning("Fiche « %s » impossible : %s.", e.nom, erreur)
        return "fiche inutilisable"
    if not fiche["actualite"]:
        return fiche["raison"]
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
    lieux = _lieux(fiche["lieux"])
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


def _sans_preuve(ia: Ia, ecrits: list[tuple[Evenement, dict]], jour: date) -> dict[int, str]:
    """id(événement) -> l'article refusé et ce qui manque, quand rien ne prouve le lien avec les mots tapés."""
    try:
        manques = sans_preuve(ia, [(e, _resume(fiche)) for e, fiche in ecrits], jour)
    except ErreurIA as erreur:
        journal.warning("Vérification des liens impossible : %s.", erreur)
        return {}
    return {id(ecrits[i][0]): f"{ecrits[i][1]['titre']} ({manque})" for i, manque in manques.items()}


def _seconde_enquete(
    ia: Ia, presse: Presse, youtube: YouTube | None, e: Evenement, en_france: bool, refuse: str, jour: date, maintenant: datetime,
) -> dict | str:
    """Cherche pourquoi le mot a grimpé dans la presse du pays où il a le plus grimpé."""
    pays = FRANCE if en_france else e.foyers[0]
    journal.info("Seconde enquête : %s, %s (%s).", ", ".join(e.recherches[:3]), pays, refuse)
    try:
        recherches = enqueter(ia, e, pays, refuse, jour)
    except ErreurIA as erreur:
        return f"seconde enquête impossible : {erreur}"
    return _fiche(ia, presse, youtube, e, jour, maintenant, recherches, piste(pays, refuse)) if recherches else "aucune recherche proposée"


def _resume(fiche: dict) -> str:
    return f"{fiche['titre']} — {fiche['en_bref']}"


def _fusionner(ia: Ia, edition: Edition) -> None:
    """Réunit les fiches qui racontent la même histoire ; la plus cherchée est gardée."""
    ecrits = [e for e in edition.choisis() if id(e) in edition.fiches]
    resumes = [_resume(edition.fiches[id(e)]) for e in ecrits]
    try:
        groupes = doublons(ia, resumes)
    except ErreurIA as erreur:
        journal.warning("Recherche des doublons impossible : %s.", erreur)
        return
    for groupe in groupes:
        garde, *autres = sorted((ecrits[i] for i in groupe), key=lambda e: -e.total)
        for autre in autres:
            garde.absorber(autre)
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


def _courbe(e: Evenement, pays: list[str]) -> dict | None:
    """Les mots à montrer sur Google Trends, dans le premier de ces pays que Google couvre."""
    lieu = next((p for p in pays if p != CHINE and p in e.mots), None)
    return lieu and {"pays": lieu, "mots": sorted(e.mots[lieu], key=lambda m: -e.mots[lieu][m])[:MOTS_COURBE]}


def fichier_jour(edition: Edition, jour: date, pays_lus: int, maintenant: datetime) -> tuple[str, bytes]:
    """(nom, contenu) du journal. Le nom contient une empreinte : un fichier n'est jamais modifié."""
    numeros, fiches = {}, []
    monde = {id(e) for e in edition.monde()}
    for i, e in enumerate(edition.choisis()):
        numeros[id(e)] = i
        volumes = hors_france(e.volumes) if id(e) in monde else e.volumes
        fiches.append(edition.fiches[id(e)] | {
            "recherches": e.recherches[:8],
            "volume_france": e.france,
            "volume_monde": total(volumes),
            "score_baidu": e.volumes.get(CHINE, 0),
            "recherches_etranger": e.etranger,
            "courbe_france": _courbe(e, [FRANCE]),
            "courbe_monde": _courbe(e, e.foyers),
            "pays": sorted(volumes, key=lambda p: (-volumes[p], p)),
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
