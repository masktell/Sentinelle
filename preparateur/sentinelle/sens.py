"""Réunit les titres qui racontent le même fait, quelle que soit leur langue.

Un petit modèle gratuit, exécuté sur place, transforme chaque titre en une suite de nombres : deux titres de même sens sont proches.
"""
from __future__ import annotations

import hashlib
import logging
import time
import urllib.request
from collections.abc import Sequence
from pathlib import Path

import numpy as np

SOURCE = "https://huggingface.co/Qdrant/paraphrase-multilingual-MiniLM-L12-v2-onnx-Q/resolve/faf4aa4225822f3bc6376869cb1164e8e3feedd0/"
FICHIERS = {  # nom -> empreinte attendue
    "config.json": "c8ec081fdad2df991bf5abbf18418fec7a5cdaa421f60ffb060a30040b8c376f",
    "model_optimized.onnx": "634d0f66c29dc934c8fa72b8a4fe91dd4d420a22f1d82a241058d4316e659a99",
    "special_tokens_map.json": "8c785abebea9ae3257b61681b4e6fd8365ceafde980c21970d001e834cf10835",
    "tokenizer.json": "fa685fc160bbdbab64058d4fc91b60e62d207e8dc60b9af5c002c5ab946ded00",
    "tokenizer_config.json": "0666eebf692422757e1dddf3c9fb1ded73ba3dc726c5828671fc89e45bf3609f",
}
DOSSIER = Path.home() / ".cache" / "sentinelle-modele"
PROCHE = 0.62  # ressemblance à partir de laquelle un titre rejoint un groupe
FUSION = 0.80  # ressemblance à partir de laquelle deux groupes n'en font qu'un
LOT = 256
TITRES_PAR_LOT = 64
DIMENSIONS = 384

journal = logging.getLogger(__name__)


def installer(dossier: Path = DOSSIER) -> Path:
    """Télécharge le modèle s'il manque, et vérifie que c'est bien le fichier attendu."""
    dossier.mkdir(parents=True, exist_ok=True)
    for nom, empreinte in FICHIERS.items():
        chemin = dossier / nom
        if chemin.exists() and _empreinte(chemin) == empreinte:
            continue
        provisoire = chemin.with_suffix(".tmp")
        with urllib.request.urlopen(SOURCE + nom, timeout=120) as reponse, provisoire.open("wb") as sortie:
            while bloc := reponse.read(1 << 20):
                sortie.write(bloc)
        if _empreinte(provisoire) != empreinte:
            provisoire.unlink()
            raise OSError(f"Le fichier {nom} du modèle n'est pas celui attendu.")
        provisoire.replace(chemin)
    return dossier


def _empreinte(chemin: Path) -> str:
    with chemin.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


class Modele:
    """Donne le sens de chaque titre : une ligne de nombres, de longueur 1."""

    def __init__(self) -> None:
        self._session = self._decoupe = None

    def __call__(self, titres: Sequence[str]) -> np.ndarray:
        if self._session is None:
            import onnxruntime
            from tokenizers import Tokenizer

            dossier = installer()
            self._decoupe = Tokenizer.from_file(str(dossier / "tokenizer.json"))
            self._session = onnxruntime.InferenceSession(str(dossier / "model_optimized.onnx"), providers=["CPUExecutionProvider"])
        debut = time.monotonic()
        # Des titres de même longueur ensemble : le calcul est plus rapide.
        ordre = sorted(range(len(titres)), key=lambda i: len(titres[i]))
        sens = np.zeros((len(titres), DIMENSIONS), "float32")
        for i in range(0, len(ordre), TITRES_PAR_LOT):
            lot = ordre[i:i + TITRES_PAR_LOT]
            decoupes = self._decoupe.encode_batch([titres[j] for j in lot])
            mots, masque = (np.array([getattr(d, champ) for d in decoupes], "int64") for champ in ("ids", "attention_mask"))
            [sortie] = self._session.run(None, {"input_ids": mots, "attention_mask": masque, "token_type_ids": np.zeros_like(mots)})
            sens[lot] = (sortie * masque[..., None]).sum(axis=1)  # moyenne des mots, ramenée ensuite à la longueur 1
        journal.info("Sens de %d titres calculé en %d s.", len(titres), time.monotonic() - debut)
        return sens / np.maximum(np.linalg.norm(sens, axis=1, keepdims=True), 1e-9)


def grouper(sens: np.ndarray, proche: float = PROCHE, fusion: float = FUSION) -> list[list[int]]:
    """Places des titres de chaque groupe, le plus représentatif d'abord. Plus `proche` et `fusion` sont hauts, plus le tri est strict."""
    n = len(sens)
    sommes, centres, membres = np.zeros_like(sens), np.zeros_like(sens), []
    for debut in range(0, n, LOT):
        lot, connus = sens[debut:debut + LOT], len(membres)
        proches = lot @ centres[:connus].T
        for j, titre in enumerate(lot):
            scores = np.concatenate([proches[j], centres[connus:len(membres)] @ titre])
            g = int(scores.argmax()) if len(scores) else -1
            if g < 0 or scores[g] < proche:
                g = len(membres)
                membres.append([])
            membres[g].append(debut + j)
            sommes[g] += titre
            centres[g] = sommes[g] / max(float(np.linalg.norm(sommes[g])), 1e-9)
    gros = sorted((g for g in range(len(membres)) if len(membres[g]) > 1), key=lambda g: -len(membres[g]))
    if gros:
        proches = centres[gros] @ centres[gros].T
        for i, g in enumerate(gros):
            if membres[g]:
                for k in np.nonzero(proches[i, i + 1:] > fusion)[0]:
                    autre = gros[i + 1 + int(k)]
                    membres[g] += membres[autre]
                    membres[autre] = []
    groupes = [m for m in membres if m]
    return [sorted(m, key=lambda i, c=sens[m].sum(axis=0): -float(sens[i] @ c)) for m in groupes]
