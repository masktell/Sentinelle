"""Classe les événements du monde sans favoriser les pays qui ont beaucoup de journaux.

Pour un événement situé dans un pays X :
  C = d / (D + 3)                          part des journaux de X qui en parlent
  F = log2(1 + E) / log2(1 + N)            part des autres pays qui en parlent, une voix chacun
  B = log2((E + 3) / (H + 3)) / 2          bond par rapport à l'habitude, ramené entre 0 et 1
  score = 0,30 C + 0,30 F + 0,40 B
H est l'écho médian du plus grand événement de X, un jour ordinaire.
"""
from __future__ import annotations

import json
import logging
import os
from collections import defaultdict
from collections.abc import Callable, Sequence
from dataclasses import dataclass
from datetime import date, timedelta
from math import log2
from pathlib import Path
from statistics import median

import numpy as np

from .presse_mondiale import PAYS, ErreurPresse, Titre
from .sens import grouper

POIDS_CHEZ_LUI, POIDS_PORTEE, POIDS_BOND = 0.30, 0.30, 0.40
LISSAGE = 3  # évite qu'un pays de deux journaux atteigne 100 %
VOIX = 0.01  # part de ses journaux qui doit en parler pour qu'un pays compte
HABITUDE = 28  # jours
HABITUDE_MINIMUM = 3

journal = logging.getLogger(__name__)


@dataclass(frozen=True)
class Fait:
    pays: str
    score: float
    journaux: int  # du pays lui-même
    etranger: int  # autres pays qui en parlent
    titres: tuple[Titre, ...]  # du plus au moins représentatif


def score(chez_lui: int, actifs: int, etranger: int, pays_lus: int, habitude: float) -> float:
    c = chez_lui / (actifs + LISSAGE)
    f = log2(1 + etranger) / log2(1 + pays_lus)
    b = min(1.0, max(0.0, log2((etranger + LISSAGE) / (habitude + LISSAGE)) / 2))
    return POIDS_CHEZ_LUI * c + POIDS_PORTEE * f + POIDS_BOND * b


def classer(titres: Sequence[Titre], sens: Callable[[Sequence[str]], np.ndarray], habitudes: dict[str, float]) -> tuple[list[Fait], dict[str, int]]:
    """(événements, du plus au moins marquant ; écho du plus grand événement de chaque pays)."""
    actifs: dict[str, set[str]] = defaultdict(set)
    par_pays: dict[str, list[int]] = defaultdict(list)
    for i, t in enumerate(titres):
        actifs[t.lecteur].add(t.site)
        par_pays[t.lieu].append(i)
    valeurs = sens([t.texte for t in titres])
    faits, echos = [], dict.fromkeys(PAYS, 0)
    for pays, places in par_pays.items():
        lus = len(actifs.keys() - {pays})
        for groupe in grouper(valeurs[places]):
            membres = [titres[places[i]] for i in groupe]
            voix: dict[str, set[str]] = defaultdict(set)
            for t in membres:
                voix[t.lecteur].add(t.site)
            chez_lui = len(voix.pop(pays, ()))
            etranger = sum(len(sites) >= VOIX * len(actifs[p]) for p, sites in voix.items())
            echos[pays] = max(echos[pays], etranger)
            if len(membres) > 1:
                note = score(chez_lui, len(actifs.get(pays, ())), etranger, lus, habitudes.get(pays, 0))
                faits.append(Fait(pays, note, chez_lui, etranger, tuple(membres)))
    journal.info("%d titres, %d pays lecteurs, %d événements.", len(titres), len(actifs), len(faits))
    return sorted(faits, key=lambda f: (-f.score, f.pays)), echos


class Echos:
    """Un petit fichier par jour : l'écho du plus grand événement de chaque pays."""

    def __init__(self, dossier: Path) -> None:
        self._dossier = dossier

    def garder(self, jour: date, echos: dict[str, int]) -> None:
        self._dossier.mkdir(parents=True, exist_ok=True)
        fichier = self._dossier / f"{jour.isoformat()}.json"
        provisoire = fichier.with_suffix(".tmp")
        provisoire.write_text(json.dumps(echos, sort_keys=True, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
        os.replace(provisoire, fichier)
        for ancien in sorted(self._dossier.glob("*.json"))[: -(HABITUDE + 14)]:
            ancien.unlink()

    def habitudes(self, jour: date) -> dict[str, float]:
        """L'écho médian de chaque pays, sur les jours connus avant celui-ci."""
        fichiers = (self._dossier / f"{(jour - timedelta(i)).isoformat()}.json" for i in range(1, HABITUDE + 1))
        connus = [json.loads(f.read_text(encoding="utf-8")) for f in fichiers if f.exists()]
        if len(connus) < HABITUDE_MINIMUM:
            raise ErreurPresse(f"{len(connus)} jours connus : il en faut {HABITUDE_MINIMUM}.")
        return {pays: median(j.get(pays, 0) for j in connus) for pays in PAYS}
