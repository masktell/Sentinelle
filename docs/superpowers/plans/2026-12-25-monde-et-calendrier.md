# « Monde » et calendrier : plan de réalisation

**But :** « Monde » montre les faits importants des autres pays ; l'application ouvre n'importe quel journal passé.

**Architecture :** le robot ajoute un repérage par l'IA avant le regroupement et une note d'importance dans chaque fiche. L'application tire la liste des jours des noms de fichiers et n'ouvre que le journal affiché.

**Description :** `docs/superpowers/specs/2026-12-25-monde-et-calendrier-design.md`

## Contraintes

- Plafond de 5 $ par mois, aucune recherche web payante.
- Format des journaux inchangé pour l'application (`VERSION = 1`).
- Dix fiches « Monde » au plus, notes 2 et 3 seulement, aucune déjà dans la liste France.

## Points à surveiller

- Repérage en panne : la liste France paraît quand même.
- Aucun sujet important : « Monde » vide, avec un message clair.
- Un nouveau journal arrive pendant la lecture d'une fiche : la fiche ne change pas.
- Journal ancien abîmé sur le téléphone : il est repris au prochain téléchargement.
- Téléphone resté fermé longtemps : le calendrier passe d'un mois et d'une année à l'autre.

## Tâche 1 : le robot

Fichiers : `tendances.py`, `redaction.py`, `edition.py`, `tests/test_robot.py`, `docs/technique.md`.

- [ ] Tests : sujet d'un seul petit pays repéré, note 1 absente, ordre note puis pays puis volume, pas de répétition avec la France, panne du repérage.
- [ ] `tendances.a_reperer(sujets) -> list[Sujet]` et `tendances.a_classer(sujets, nombre_france=90) -> list[Sujet]`.
- [ ] `redaction.reperer(ia, sujets, jour) -> list[Sujet]` : lots soumis à l'IA, `Sujet.importance` à 3 ou 2.
- [ ] `importance` (1 à 3) dans `SCHEMA_FICHE` et `Evenement` ; `Edition.monde()`.
- [ ] Tests au vert, guide technique à jour, enregistrement.

## Tâche 1 bis : les jours ratés

Fichiers : `attente.py` (nouveau), `cli.py`, `articles.py`, `preparateur.yml`, `tests/test_robot.py`.

- [ ] Tests : trois jours sans crédit puis recharge, un jour impossible parmi d'autres, Google muet, temps écoulé.
- [ ] `Attente.jours()`, `garder(jour, tendances)`, `lire(jour)`, `retirer(jour)`.
- [ ] `cli.preparer_journaux(depot, modele, refaire, donnees, maintenant)`.

## Tâche 2 : l'application

Fichiers : `Kiosque.kt`, `Journal.kt`, `JournalViewModel.kt`, `Application.kt`, `Calendrier.kt` (nouveau), `MainActivity.kt`, tests.

- [ ] Tests : 70 journaux gardés, jour ancien ouvert depuis le calendrier, jour sans journal inactif, fiche stable pendant une actualisation, nom des pays.
- [ ] `Kiosque.jours(): List<String>` et `Kiosque.ouvrir(jour: String): Journal?`.
- [ ] `JournalViewModel.choisir(jour)`, `commencerFiche()`, `finirFiche()`.
- [ ] `Calendrier(jours: List<String>, choisi: String, onJour: (String) -> Unit, onFermer: () -> Unit)`.
- [ ] `lieux(pays: List<String>): String` : « Brésil », « Brésil et 3 autres pays ».
- [ ] Tests au vert, captures relues, README à jour, enregistrement.

## Tâche 3 : essai réel et publication

- [ ] Journal refait sur GitHub, fiches relues, coût mesuré.
- [ ] Essai sur le téléphone, puis version 0.5.
