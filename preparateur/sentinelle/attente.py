"""Recherches relevées, gardées jusqu'au dépôt de leur journal.

Google n'affiche que les deux derniers jours : sans ce relevé, un jour raté (crédit épuisé, panne) serait perdu.
"""
from __future__ import annotations

import gzip
import json
import os
from datetime import date
from pathlib import Path

from .tendances import Tendance

SUFFIXE = ".json.gz"


class Attente:
    def __init__(self, dossier: Path) -> None:
        self._dossier = dossier

    def jours(self) -> list[date]:
        """Jours dont le journal reste à faire, le plus récent d'abord."""
        return sorted((date.fromisoformat(f.name.removesuffix(SUFFIXE)) for f in self._dossier.glob(f"*{SUFFIXE}")), reverse=True)

    def garder(self, jour: date, tendances: dict[str, list[Tendance]]) -> None:
        self._dossier.mkdir(parents=True, exist_ok=True)
        donnees = {pays: [[t.nom, t.volume, list(t.requetes)] for t in liste] for pays, liste in tendances.items()}
        provisoire = self._fichier(jour).with_suffix(".tmp")
        provisoire.write_bytes(gzip.compress(json.dumps(donnees, ensure_ascii=False, separators=(",", ":")).encode("utf-8"), mtime=0))
        os.replace(provisoire, self._fichier(jour))

    def lire(self, jour: date) -> dict[str, list[Tendance]]:
        donnees = json.loads(gzip.decompress(self._fichier(jour).read_bytes()))
        return {pays: [Tendance(pays, nom, volume, tuple(requetes)) for nom, volume, requetes in liste] for pays, liste in donnees.items()}

    def retirer(self, jour: date) -> None:
        self._fichier(jour).unlink(missing_ok=True)

    def _fichier(self, jour: date) -> Path:
        return self._dossier / f"{jour.isoformat()}{SUFFIXE}"
