"""La position d'un sujet sur la carte : celle que donne l'IA, corrigée par le service public pour une commune française."""
from __future__ import annotations

import json
import logging
import re
import unicodedata
from math import cos, hypot, radians
from urllib.parse import quote

from .articles import telecharger
from .presse_france import FRANCE

COMMUNES = "https://geo.api.gouv.fr/communes?fields=nom,centre&boost=population&limit=30&nom="


def cle(nom: str) -> str:
    """Forme commune d'un nom : sans accent, majuscule ni ponctuation."""
    sans_accent = "".join(c for c in unicodedata.normalize("NFKD", nom.casefold()) if not unicodedata.combining(c))
    return " ".join(re.findall(r"\w+", sans_accent)) or nom


journal = logging.getLogger(__name__)


def situer(endroit: dict, pays: list[str]) -> dict | None:
    """{nom, latitude, longitude}, ou rien si le sujet n'a pas de lieu précis. `pays` : le principal d'abord."""
    nom, latitude, longitude = endroit["nom"].strip(), endroit["latitude"], endroit["longitude"]
    if not nom or not (-90 <= latitude <= 90 and -180 <= longitude <= 180) or latitude == longitude == 0:
        return None
    position = {"nom": nom, "latitude": latitude, "longitude": longitude}
    return (_commune(position) if pays[:1] == [FRANCE] else None) or position


def _commune(position: dict) -> dict | None:
    """La commune de ce nom la plus proche ; rien si le nom n'est pas celui d'une commune ou si le service ne répond pas."""
    try:
        trouvees = json.loads(telecharger(COMMUNES + quote(position["nom"])))
        memes = [
            {"nom": c["nom"], "latitude": c["centre"]["coordinates"][1], "longitude": c["centre"]["coordinates"][0]}
            for c in trouvees if cle(c["nom"]) == cle(position["nom"])
        ]
    except (OSError, ValueError, KeyError, TypeError) as e:
        journal.warning("Position de %s non vérifiée : %s.", position["nom"], e)
        return None
    return min(memes, key=lambda c: _ecart(c, position), default=None)


def _ecart(a: dict, b: dict) -> float:
    return hypot(a["latitude"] - b["latitude"], (a["longitude"] - b["longitude"]) * cos(radians(b["latitude"])))
