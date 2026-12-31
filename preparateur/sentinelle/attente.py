"""Titres des flux français, gardés jusqu'au dépôt de leur journal.

Un flux RSS ne garde que ses derniers articles : sans ce relevé, un jour raté (crédit épuisé, panne) en serait privé.
"""
from __future__ import annotations

import gzip
import json
import os
from dataclasses import astuple
from datetime import date
from pathlib import Path

from .presse_mondiale import Titre

SUFFIXE = ".titres.json.gz"


class Attente:
    def __init__(self, dossier: Path) -> None:
        self._dossier = dossier

    def jours(self) -> list[date]:
        """Jours dont le journal reste à faire, le plus récent d'abord."""
        return sorted((date.fromisoformat(f.name.removesuffix(SUFFIXE)) for f in self._dossier.glob(f"*{SUFFIXE}")), reverse=True)

    def garder(self, jour: date, titres: list[Titre]) -> None:
        self._dossier.mkdir(parents=True, exist_ok=True)
        provisoire = self._fichier(jour).with_suffix(".tmp")
        provisoire.write_bytes(gzip.compress(json.dumps([astuple(t) for t in titres], ensure_ascii=False, separators=(",", ":")).encode("utf-8"), mtime=0))
        os.replace(provisoire, self._fichier(jour))

    def lire(self, jour: date) -> list[Titre]:
        return [Titre(*t) for t in json.loads(gzip.decompress(self._fichier(jour).read_bytes()))]

    def retirer(self, jour: date) -> None:
        self._fichier(jour).unlink(missing_ok=True)

    def _fichier(self, jour: date) -> Path:
        return self._dossier / f"{jour.isoformat()}{SUFFIXE}"
