"""Classements des derniers jours, gardés pour dire quels sujets étaient déjà là la veille."""
from __future__ import annotations

import json
import os
from datetime import date
from pathlib import Path

GARDES = 7  # jours


class Classements:
    def __init__(self, dossier: Path) -> None:
        self._dossier = dossier

    def lire(self, jour: date) -> dict[str, list[str]] | None:
        try:
            return json.loads(self._fichier(jour).read_text(encoding="utf-8"))
        except FileNotFoundError:
            return None

    def garder(self, jour: date, classement: dict[str, list[str]]) -> None:
        self._dossier.mkdir(parents=True, exist_ok=True)
        provisoire = self._fichier(jour).with_suffix(".tmp")
        provisoire.write_text(json.dumps(classement, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
        os.replace(provisoire, self._fichier(jour))
        for ancien in sorted(self._dossier.glob("*.json"))[:-GARDES]:
            ancien.unlink()

    def _fichier(self, jour: date) -> Path:
        return self._dossier / f"{jour.isoformat()}.json"
