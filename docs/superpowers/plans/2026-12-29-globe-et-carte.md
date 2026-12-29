# Globe et carte : plan

**But :** ouvrir « France » et « Monde » sur une carte, la liste restant à un bouton.
**Conception :** `docs/superpowers/specs/2026-12-29-globe-et-carte-design.md`

## Points à surveiller

- Une ville au nom partagé par plusieurs communes : la bonne est choisie.
- Une position fausse (hors du pays, 0/0) : le point va sur le pays.
- Un journal sans champ `position` : il s'ouvre quand même.
- Plusieurs sujets au même endroit : tous accessibles.
- Un journal où aucun sujet n'a de lieu : les pop-ups défilent sans point.

## 1. Robot

`preparateur/sentinelle/lieux.py` : `situer(endroit: dict, pays: list[str]) -> dict | None`, qui donne `{"nom", "latitude", "longitude"}`. Champ `endroit` dans `SCHEMA_FICHE`, champ `position` dans le journal. Essai : `pytest -q -W error`.

## 2. Images et table des pays

`outils/images-terre.py` produit `terre_jour`, `terre_nuit`, `france_jour`, `france_nuit` (webp) et `assets/pays.json`.

## 3. Application

- `donnees/Lieux.kt` : `Position`, `Pays`, `endroit(fiche, rubrique, pays): Endroit` (nom et point facultatif).
- `ui/Tour.kt` : choix du sujet montré, sans affichage, donc testable.
- `ui/Sphere.kt` : calculs de la sphère. `ui/Globe.kt` : dessin OpenGL. `ui/Carte.kt` : écrans, gestes, pop-up.
- `ui/Application.kt` : la carte par défaut, bouton « Voir la liste » / « Voir la carte ».
- Essais : `CarteTest.kt`, puis `outils/compiler.sh` ; globe vérifié sur un émulateur.

## 4. Publication

Guides à jour, version 0.18, envoi sur `main`, journal du 28 décembre refait, version publiée.
