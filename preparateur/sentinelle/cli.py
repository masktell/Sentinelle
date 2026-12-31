"""Une exécution du préparateur : presse, classement, fiches, dépôt sur pCloud."""
from __future__ import annotations

import argparse
import logging
import os
import sys
import time
from collections.abc import Sequence
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

import anthropic

from . import monde, presse_france, presse_mondiale
from .articles import Presse
from .attente import Attente
from .classements import Classements
from .edition import classement, comparer, en_json, fichier_index, fichier_jour, preparer
from .etat import charger, enregistrer
from .ia import MODELE, TARIFS, Compteur, ErreurIA, IaClaude, PlafondAtteint, credit_epuise
from .pcloud import DepotPcloud, ErreurDepot
from .presse_france import PARIS, collecter_flux
from .presse_mondiale import ErreurPresse, Titre
from .sens import Modele
from .tri import trier_france, trier_monde
from .youtube import YouTube

RACINE = Path(__file__).resolve().parents[2]
TEMPS_MAX = 25 * 60  # secondes ; passé ce délai, aucun autre journal n'est commencé
MODES = ("essai-pcloud", "essai-presse", "essai-youtube", "habitude", "normal")

journal = logging.getLogger(__name__)


class ErreurConfiguration(Exception):
    """Un secret manque."""


def jour_couvert(maintenant: datetime) -> date:
    """La veille, heure de Paris."""
    return maintenant.astimezone(PARIS).date() - timedelta(days=1)


def lire_jours(texte: str, veille: date, anciennete: int = 5) -> list[date]:
    """Les jours écrits « 2026-12-23;2026-12-24 ». Bing ne retrouve plus les articles trop anciens."""
    try:
        jours = sorted({date.fromisoformat(j.strip()) for j in texte.split(";") if j.strip()})
    except ValueError:
        raise ErreurConfiguration("Les jours s'écrivent AAAA-MM-JJ, séparés par des points-virgules.") from None
    if jours and not veille - timedelta(days=anciennete) <= jours[0] <= jours[-1] <= veille:
        raise ErreurConfiguration(f"Les jours à refaire vont du {veille - timedelta(days=anciennete)} au {veille}.")
    return jours


def _secret(nom: str) -> str:
    valeur = os.environ.get(nom, "").strip()
    if not valeur:
        raise ErreurConfiguration(f"Le secret {nom} manque : l'ajouter dans Settings, Secrets and variables, Actions.")
    return valeur


def classer(jour: date, flux: list[Titre], echos: monde.Echos) -> tuple[list[presse_france.Sujet], list[monde.Fait]]:
    """(sujets de la presse française, événements du monde), avant l'avis de l'IA. L'écho du jour est gardé pour les suivants."""
    habitudes = echos.habitudes(jour)
    with ThreadPoolExecutor(1) as equipe:
        media_cloud = equipe.submit(presse_france.collecter_media_cloud, jour, os.environ.get("MEDIACLOUD_CLE", "").strip())
        titres = presse_mondiale.collecter(jour)
        france = [*flux, *media_cloud.result(), *(t for t in titres if t.lecteur == presse_france.FRANCE)]
    sens = Modele()
    sujets = presse_france.classer(france, sens)
    faits, echo = monde.classer(presse_mondiale.equilibrer(titres), sens, habitudes)
    echos.garder(jour, echo)
    return sujets, faits


def apprendre_habitude(jours: Sequence[date], echos: monde.Echos) -> None:
    """Mesure, sans dépense, l'écho de chaque pays pour des jours passés : de quoi connaître un jour ordinaire."""
    for jour in jours:
        _, echo = monde.classer(presse_mondiale.equilibrer(presse_mondiale.collecter(jour)), Modele(), {})
        echos.garder(jour, echo)
        journal.info("Écho du %s : %s.", jour, ", ".join(f"{p} {n}" for p, n in sorted(echo.items(), key=lambda x: -x[1])[:15]))


def essayer_presse(jour: date) -> None:
    """Vérifie, sans dépense, que la presse répond à cette machine, et montre les deux classements bruts."""
    sujets, faits = classer(jour, collecter_flux([jour])[jour], monde.Echos(RACINE / "donnees" / "echos"))
    for s in sujets[:30]:
        journal.info("France : %d journaux | %s", s.journaux, s.titres[0].texte)
    for f in faits[:40]:
        journal.info("Monde : %.2f %s | %d journaux du pays, %d autres pays | %s", f.score, f.pays, f.journaux, f.etranger, f.titres[0].texte)


def executer(mode: str, modele: str, refaire: bool, racine: Path = RACINE, recherche: str = "", jours: str = "") -> None:
    maintenant = datetime.now(timezone.utc)
    veille = jour_couvert(maintenant)
    if mode == "habitude":
        apprendre_habitude(lire_jours(jours, veille, monde.HABITUDE), monde.Echos(racine / "donnees" / "echos"))
        return
    choisis = lire_jours(jours, veille)
    if mode == "essai-presse":
        essayer_presse(veille)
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

    preparer_journaux(depot, modele, refaire, racine / "donnees", maintenant, choisis)


def preparer_journaux(
    depot: DepotPcloud, modele: str, refaire: bool, donnees: Path, maintenant: datetime, choisis: Sequence[date] = (),
) -> None:
    """Prépare les journaux. Un échec est signalé à l'application, par une alerte que le prochain journal réussi efface."""
    try:
        _preparer_journaux(depot, modele, refaire, donnees, maintenant, choisis)
    except Exception as e:
        raison = "credit" if credit_epuise(e) else e.raison if isinstance(e, PlafondAtteint) else "panne"
        alerte = {"raison": raison, "jours": [j.isoformat() for j in Attente(donnees / "attente").jours()]}
        try:
            depot.deposer(*fichier_index(charger(donnees / "etat.json").jours, datetime.now(timezone.utc), alerte))
        except ErreurDepot as erreur:
            journal.warning("Alerte impossible à déposer : %s", erreur)
        raise


def _preparer_journaux(
    depot: DepotPcloud, modele: str, refaire: bool, donnees: Path, maintenant: datetime, choisis: Sequence[date],
) -> None:
    """Le journal de la veille, puis ceux des jours ratés, du plus récent au plus ancien.

    Les jours choisis sont refaits du plus ancien au plus récent : chacun se compare ainsi à sa veille.
    Les titres des flux de la veille sont mis à l'abri avant toute demande à l'IA. Un jour raté reste en attente.
    """
    debut, echos = time.monotonic(), monde.Echos(donnees / "echos")
    chemin, attente, classements = donnees / "etat.json", Attente(donnees / "attente"), Classements(donnees / "classements")
    etat = charger(chemin)
    veille = jour_couvert(maintenant)
    erreur: Exception | None = None
    if not choisis and veille.isoformat() in etat.jours and not refaire:
        journal.info("Le journal du %s est déjà déposé.", veille)
    elif a_lire := [j for j in choisis or [veille] if j not in attente.jours()]:
        for jour, titres in collecter_flux(a_lire).items():
            attente.garder(jour, titres)
    jours = [*sorted(choisis), *(j for j in attente.jours() if j not in choisis)]
    if jours:
        mois, aujourdhui = f"{maintenant:%Y-%m}", maintenant.astimezone(PARIS).date().isoformat()
        avant = etat.depenses.get(mois, 0.0)

        def noter(total: float, total_jour: float) -> None:
            autres_mois = {m: d for m, d in etat.depenses.items() if len(m) == len(mois)}
            etat.depenses = autres_mois | {mois: round(total, 6), aujourdhui: round(total_jour, 6)}
            enregistrer(etat, chemin)

        cle_youtube = os.environ.get("YOUTUBE_CLE", "").strip()
        if not cle_youtube:
            journal.warning("Le secret YOUTUBE_CLE manque : aucune vidéo ne sera proposée.")
        ia = IaClaude(anthropic.Anthropic(api_key=_secret("ANTHROPIC_API_KEY")), Compteur(avant, noter, etat.depenses.get(aujourdhui, 0.0)), modele)
        presse, youtube = Presse(), YouTube(cle_youtube)
        try:
            for jour in jours:
                if time.monotonic() - debut > TEMPS_MAX:
                    journal.warning("Temps écoulé : les jours restants seront faits au prochain passage.")
                    break
                try:
                    nom, contenu, places = _journal(ia, presse, youtube, jour, attente.lire(jour), echos, maintenant, classements.lire(jour - timedelta(days=1)))
                except (PlafondAtteint, anthropic.APIError):
                    raise
                except Exception as e:  # propre à ce jour : les autres peuvent réussir
                    journal.error("Journal du %s impossible.", jour, exc_info=e)
                    erreur = e
                    continue
                depot.deposer(nom, contenu)
                faits = etat.jours | {jour.isoformat(): nom}
                depot.deposer(*fichier_index(faits, datetime.now(timezone.utc)))
                etat.jours = faits
                enregistrer(etat, chemin)
                classements.garder(jour, places)
                attente.retirer(jour)
                journal.info("Journal du %s déposé.", jour)
        finally:
            total = etat.depenses.get(mois, 0.0)
            journal.info("Bilan : %.4f $ pour cette exécution, %.4f $ ce mois-ci.", total - avant, total)
            if restants := attente.jours():
                journal.warning("Journaux en attente, à faire au prochain passage : %s.", ", ".join(map(str, restants)))
    if erreur is not None:
        raise erreur


def _journal(
    ia: IaClaude, presse: Presse, youtube: YouTube, jour: date, flux: list[Titre], echos: monde.Echos, maintenant: datetime,
    hier: dict[str, list[str]] | None,
) -> tuple[str, bytes, dict[str, list[str]]]:
    """(nom, contenu, classement) du journal d'un jour, écrit comme si l'on était au plus tard à la fin du lendemain."""
    lendemain = datetime.combine(jour + timedelta(days=2), datetime.min.time(), PARIS)
    sujets, faits = classer(jour, flux, echos)
    evenements = [*trier_france(ia, sujets, jour), *trier_monde(ia, faits, jour)]
    edition = preparer(ia, presse, evenements, jour, min(maintenant, lendemain), youtube)
    if not edition.choisis():
        raise ErreurPresse("Aucune fiche n'a pu être écrite.")
    journal.info("Journal du %s : %d fiches France, %d Monde.", jour, len(edition.france()), len(edition.monde()))
    if hier is not None:
        comparer(ia, edition, hier)
    return *fichier_jour(edition, jour, len({t.lecteur for f in faits for t in f.titres}), maintenant), classement(edition)


def main() -> int:
    analyse = argparse.ArgumentParser(description=__doc__)
    analyse.add_argument("--mode", choices=MODES, default="essai-presse")
    analyse.add_argument("--modele", choices=sorted(TARIFS), default=MODELE)
    analyse.add_argument("--refaire", action="store_true", help="refait le journal du jour même s'il est déjà déposé")
    analyse.add_argument("--jours", default="", help="normal : jours à refaire, séparés par des points-virgules")
    analyse.add_argument("--recherche", default="", help="essai-youtube : sujets à chercher, séparés par des points-virgules")
    options = analyse.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", stream=sys.stdout)
    logging.getLogger("httpx").setLevel(logging.WARNING)
    try:
        executer(options.mode, options.modele, options.refaire, recherche=options.recherche, jours=options.jours)
    except (ErreurConfiguration, ErreurDepot, ErreurPresse, ErreurIA, PlafondAtteint, anthropic.APIError) as e:
        if credit_epuise(e):
            journal.error("Le crédit Claude est épuisé. Une fois rechargé, les journaux en attente seront faits au prochain passage.")
        else:
            journal.error("%s : %s", type(e).__name__, e)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
