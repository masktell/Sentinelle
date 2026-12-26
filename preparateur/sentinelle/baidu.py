"""Sujets du moment en Chine, lus sur la liste publique de Baidu : Google Trends ne couvre pas ce pays."""
from __future__ import annotations

import json
import re
import urllib.request

ADRESSE = "https://top.baidu.com/board?tab=realtime"
CHINE = "CN"
_DONNEES = re.compile(r"<!--s-data:(.*?)-->", re.DOTALL)


def lire_page() -> str:
    requete = urllib.request.Request(ADRESSE, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(requete, timeout=40) as reponse:
        return reponse.read().decode("utf-8", "replace")


def extraire(page: str) -> list[tuple[str, int]]:
    """(sujet, score) du plus au moins suivi. Le score est calculé par Baidu : ce n'est pas un nombre de recherches."""
    trouve = _DONNEES.search(page)
    if trouve is None:
        raise ValueError("la page de Baidu a changé de forme")
    [carte] = json.loads(trouve[1])["data"]["cards"]
    # Le sujet épinglé en tête par Baidu n'est pas là pour son nombre de recherches.
    sujets = [(str(s["word"]).strip(), int(s["hotScore"])) for s in carte["content"] if not s.get("isTop")]
    if not sujets:
        raise ValueError("la liste de Baidu est vide")
    return sorted(sujets, key=lambda s: -s[1])
