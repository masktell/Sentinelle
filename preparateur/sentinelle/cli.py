"""Une exécution du préparateur : tendances, articles, fiches, dépôt sur pCloud."""
from __future__ import annotations

import argparse
import logging
import os
import sys
import time
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

import anthropic

from .articles import Presse
from .edition import en_json, fichier_index, fichier_jour, preparer
from .etat import charger, enregistrer
from .ia import MODELE, TARIFS, Compteur, ErreurIA, IaClaude, PlafondAtteint
from .pcloud import DepotPcloud, ErreurDepot
from .tendances import PARIS, ErreurTendances, collecter, reunir
from .youtube import YouTube

RACINE = Path(__file__).resolve().parents[2]
MODES = ("essai-pcloud", "essai-tendances", "essai-youtube", "normal")

journal = logging.getLogger(__name__)


class ErreurConfiguration(Exception):
    """Un secret manque."""


def jour_couvert(maintenant: datetime) -> date:
    """La veille, heure de Paris."""
    return maintenant.astimezone(PARIS).date() - timedelta(days=1)


def _secret(nom: str) -> str:
    valeur = os.environ.get(nom, "").strip()
    if not valeur:
        raise ErreurConfiguration(f"Le secret {nom} manque : l'ajouter dans Settings, Secrets and variables, Actions.")
    return valeur


def essayer_tendances(jour: date) -> None:
    """Vérifie, sans dépense, que Google répond à cette machine."""
    tendances = collecter(jour, time.sleep)
    sujets = sorted(reunir(tendances), key=lambda s: -s.total)
    journal.info("%d recherches différentes. Les plus fréquentes : %s.", len(sujets), " ; ".join(s.nom for s in sujets[:15]))


def executer(mode: str, modele: str, refaire: bool, racine: Path = RACINE, recherche: str = "") -> None:
    maintenant = datetime.now(timezone.utc)
    if mode == "essai-tendances":
        essayer_tendances(jour_couvert(maintenant))
        return
    if mode == "essai-youtube":
        youtube = YouTube(_secret("YOUTUBE_CLE"))
        for sujet in [s.strip() for s in recherche.split(";") if s.strip()] or ["actualité du jour"]:
            videos = youtube.proposer(sujet, [], maintenant)
            journal.info("%s : %d vidéo(s).", sujet, len(videos))
            for v in videos:
                journal.info("    %d s | %s | %s | %s", v.duree, v.date, v.auteur, v.titre)
        return
    depot = DepotPcloud(_secret("PCLOUD_LIEN_DEPOT"))
    if mode == "essai-pcloud":
        nom = f"essai-{maintenant:%Y%m%dT%H%M%SZ}.json"
        depot.deposer(nom, en_json({"message": "Essai de dépôt réussi."}))
        journal.info("Fichier %s déposé sur pCloud.", nom)
        return

    chemin = racine / "donnees" / "etat.json"
    etat = charger(chemin)
    jour = jour_couvert(maintenant)
    if jour.isoformat() in etat.jours and not refaire:
        journal.info("Le journal du %s est déjà déposé.", jour)
        return
    mois = f"{maintenant:%Y-%m}"
    avant = etat.depenses.get(mois, 0.0)

    def noter(total: float) -> None:
        etat.depenses[mois] = round(total, 6)
        enregistrer(etat, chemin)

    cle_youtube = os.environ.get("YOUTUBE_CLE", "").strip()
    if not cle_youtube:
        journal.warning("Le secret YOUTUBE_CLE manque : aucune vidéo ne sera proposée.")
    ia = IaClaude(anthropic.Anthropic(api_key=_secret("ANTHROPIC_API_KEY")), Compteur(avant, noter), modele)
    try:
        tendances = collecter(jour, time.sleep)
        edition = preparer(ia, Presse(), reunir(tendances), jour, maintenant, YouTube(cle_youtube))
        if not edition.choisis():
            raise ErreurTendances("Aucune fiche n'a pu être écrite.")
        nom, contenu = fichier_jour(edition, jour, len(tendances), maintenant)
        depot.deposer(nom, contenu)
        jours = etat.jours | {jour.isoformat(): nom}
        depot.deposer(*fichier_index(jours, datetime.now(timezone.utc)))
        etat.jours = jours
        enregistrer(etat, chemin)
        journal.info("Journal du %s déposé : %d fiches France, %d Monde.", jour, len(edition.france()), len(edition.monde()))
    finally:
        total = etat.depenses.get(mois, 0.0)
        journal.info("Bilan : %.4f $ pour cette exécution, %.4f $ ce mois-ci.", total - avant, total)


def main() -> int:
    analyse = argparse.ArgumentParser(description=__doc__)
    analyse.add_argument("--mode", choices=MODES, default="essai-tendances")
    analyse.add_argument("--modele", choices=sorted(TARIFS), default=MODELE)
    analyse.add_argument("--refaire", action="store_true", help="refait le journal du jour même s'il est déjà déposé")
    analyse.add_argument("--recherche", default="", help="essai-youtube : sujets à chercher, séparés par des points-virgules")
    options = analyse.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", stream=sys.stdout)
    logging.getLogger("httpx").setLevel(logging.WARNING)
    try:
        executer(options.mode, options.modele, options.refaire, recherche=options.recherche)
    except (ErreurConfiguration, ErreurDepot, ErreurTendances, ErreurIA, PlafondAtteint, anthropic.APIError) as e:
        journal.error("%s : %s", type(e).__name__, e)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
