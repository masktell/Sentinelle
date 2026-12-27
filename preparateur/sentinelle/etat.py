"""État du préparateur, conservé d'une exécution à l'autre : dépenses et journaux déjà déposés."""
from __future__ import annotations

import json
import os
from dataclasses import asdict, dataclass, field, fields
from pathlib import Path


@dataclass
class Etat:
    depenses: dict[str, float] = field(default_factory=dict)  # "2026-12" (mois) et "2026-12-23" (dernier jour) -> dollars
    jours: dict[str, str] = field(default_factory=dict)  # "2026-12-23" -> fichier déposé


def charger(chemin: Path) -> Etat:
    """État enregistré, ou état vide si le fichier manque. Un fichier abîmé lève ValueError."""
    try:
        donnees = json.loads(chemin.read_text(encoding="utf-8"))
    except FileNotFoundError:
        return Etat()
    if not isinstance(donnees, dict) or set(donnees) != {f.name for f in fields(Etat)}:
        raise ValueError(f"État illisible : {chemin}")
    return Etat(**donnees)


def enregistrer(etat: Etat, chemin: Path) -> None:
    """Écriture atomique : une coupure laisse l'ancien fichier intact."""
    chemin.parent.mkdir(parents=True, exist_ok=True)
    provisoire = chemin.with_name(chemin.name + ".tmp")
    provisoire.write_text(json.dumps(asdict(etat), ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8", newline="\n")
    os.replace(provisoire, chemin)
