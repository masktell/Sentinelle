"""Demandes à Claude : réponse JSON conforme à un schéma, coût suivi et plafonné. Aucun outil, aucune recherche web."""
from __future__ import annotations

import base64
import json
import logging
from collections.abc import Callable, Sequence
from threading import Lock
from typing import Protocol

import anthropic

TARIFS = {  # dollars par million de tokens (entrée, sortie)
    "claude-haiku-5-5": (0.10, 0.50),
    "claude-sonnet-5-6": (2.00, 10.00),
}
MODELE = "claude-haiku-5-5"
PLAFOND = 5.00  # dollars par mois civil
PLAFOND_JOUR = 1.00  # dollars par jour, tous passages réunis : un journal en coûte environ 0,10
MAX_TOKENS = 80_000  # le regroupement de 200 recherches en demande parfois plus de 40 000
EFFORT = "low"
ESSAIS = 2
TOKENS_IMAGE = 4_784  # borne haute ; une image plus grande est réduite par Claude

journal = logging.getLogger(__name__)


class ErreurIA(Exception):
    """Réponse absente ou inutilisable."""


class PlafondAtteint(Exception):
    """Le budget du mois ou du jour ne permet plus de demande. `raison` : le mot transmis à l'application."""

    def __init__(self, message: str, raison: str = "plafond") -> None:
        super().__init__(message)
        self.raison = raison


class Ia(Protocol):
    def demander(self, systeme: str, message: str, schema: dict, images: Sequence[tuple[str, bytes]] = ()) -> dict: ...


class Compteur:
    """Dépenses du mois et du jour. `noter` est appelé avec les deux nouveaux totaux après chaque réponse."""

    def __init__(self, depense: float, noter: Callable[[float, float], None], depense_jour: float = 0.0) -> None:
        self.depense = depense
        self.depense_jour = depense_jour
        self._reserve = 0.0
        self._noter = noter
        self._verrou = Lock()

    def reserver(self, maximum: float) -> None:
        with self._verrou:
            limites = ((self.depense, PLAFOND, "mois", "plafond"), (self.depense_jour, PLAFOND_JOUR, "jour", "plafond_jour"))
            for depense, plafond, duree, raison in limites:
                if depense + self._reserve + maximum > plafond:
                    raise PlafondAtteint(f"Plafond de {plafond:.2f} $ par {duree} atteint ({depense:.2f} $ dépensés).", raison)
            self._reserve += maximum

    def regler(self, maximum: float, reel: float) -> None:
        with self._verrou:
            self._reserve -= maximum
            self.depense += reel
            self.depense_jour += reel
            self._noter(self.depense, self.depense_jour)


class IaClaude:
    def __init__(self, client: anthropic.Anthropic, compteur: Compteur, modele: str = MODELE) -> None:
        if modele not in TARIFS:
            raise ValueError(f"Modèle sans tarif connu : {modele}")
        self._client, self._compteur, self._modele = client, compteur, modele

    def demander(self, systeme: str, message: str, schema: dict, images: Sequence[tuple[str, bytes]] = ()) -> dict:
        """`images` : (format, contenu), numérotées à partir de 1 avant le message."""
        for essai in range(1, ESSAIS + 1):
            try:
                return self._demander(systeme, message, schema, images)
            except ErreurIA as e:
                journal.warning("Réponse de Claude inutilisable (%s), essai %d sur %d.", e, essai, ESSAIS)
                derniere = e
        raise derniere

    def _demander(self, systeme: str, message: str, schema: dict, images: Sequence[tuple[str, bytes]]) -> dict:
        tarif_entree, tarif_sortie = TARIFS[self._modele]
        # Un token fait au moins un caractère et demi dans les langues rencontrées : c'est une borne haute.
        maximum = (((len(systeme) + len(message)) / 1.5 + len(images) * TOKENS_IMAGE) * tarif_entree + MAX_TOKENS * tarif_sortie) / 1e6
        self._compteur.reserver(maximum)
        reel = maximum  # une réponse perdue en route a pu être facturée
        try:
            with self._client.messages.stream(
                model=self._modele,
                max_tokens=MAX_TOKENS,
                system=systeme,
                messages=[{"role": "user", "content": _contenu(message, images)}],
                output_config={"effort": EFFORT, "format": {"type": "json_schema", "schema": schema}},
            ) as flux:
                reponse = flux.get_final_message()
            usage = reponse.usage
            entree = usage.input_tokens + (usage.cache_creation_input_tokens or 0) + (usage.cache_read_input_tokens or 0)
            reel = (entree * tarif_entree + usage.output_tokens * tarif_sortie) / 1e6
        except anthropic.APIStatusError as e:
            reel = 0.0  # demande refusée : rien n'est facturé
            if images and e.status_code in (400, 413) and not credit_epuise(e):
                raise ErreurIA("images refusées") from e
            raise
        except json.JSONDecodeError as e:
            raise ErreurIA("JSON illisible") from e
        finally:
            self._compteur.regler(maximum, reel)
        if reponse.stop_reason != "end_turn":
            raise ErreurIA(f"réponse interrompue : {reponse.stop_reason}")
        texte = next((b.text for b in reponse.content if b.type == "text"), "")
        return lire_json(texte, schema)


def _contenu(message: str, images: Sequence[tuple[str, bytes]]) -> str | list[dict]:
    if not images:
        return message
    blocs = []
    for i, (genre, contenu) in enumerate(images, 1):
        source = {"type": "base64", "media_type": genre, "data": base64.b64encode(contenu).decode()}
        blocs += [{"type": "text", "text": f"Image {i} :"}, {"type": "image", "source": source}]
    return [*blocs, {"type": "text", "text": message}]


def credit_epuise(e: Exception) -> bool:
    return isinstance(e, anthropic.APIStatusError) and (e.status_code == 402 or "credit balance" in str(e).lower())


def lire_json(texte: str, schema: dict) -> dict:
    try:
        valeur = json.loads(texte)
    except ValueError as e:
        raise ErreurIA("JSON illisible") from e
    if not respecte(valeur, schema):
        raise ErreurIA("JSON différent du schéma")
    return valeur


_TYPES = {"object": dict, "array": list, "string": str, "boolean": bool, "integer": int, "number": float}


def respecte(valeur, schema: dict) -> bool:
    """Types, clés et valeurs permises, pour les seules formes de schéma employées ici."""
    if type(valeur) is not _TYPES[schema["type"]] and not (schema["type"] == "number" and type(valeur) is int):
        return False
    if schema["type"] == "object":
        proprietes = schema["properties"]
        return valeur.keys() == proprietes.keys() and all(respecte(valeur[c], s) for c, s in proprietes.items())
    if schema["type"] == "array":
        return all(respecte(v, schema["items"]) for v in valeur)
    return "enum" not in schema or valeur in schema["enum"]
