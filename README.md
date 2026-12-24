# Actualités

**De quoi tout le monde parle, et pourquoi.**

Chaque nuit, un robot relève les recherches Google les plus fréquentes de la veille, lit la presse sur ces sujets et écrit une fiche courte pour chacun. Une application Android affiche le résultat.

## Dans l'application

- **France** : les 10 sujets les plus cherchés en France.
- **Monde** : les 10 sujets les plus cherchés dans l'ensemble des pays couverts par Google Trends.
- **Une fiche** : le fait en bref, pourquoi on en parle, un article de deux minutes, et les sources à ouvrir.
- **Un événement = une fiche** : un match cherché sous vingt noms et en dix langues n'apparaît qu'une fois.
- **Sujets écartés** : la liste des recherches sans actualité (météo, loterie, programme télé…), avec la raison.
- Les journaux déjà reçus se lisent sans réseau.

Les fiches sont écrites par une intelligence artificielle à partir des articles cités. Une erreur reste possible.

## Mise en route

1. Dans pCloud, créer un dossier pour les journaux, puis deux liens : un **lien de dépôt** (pour y ajouter des fichiers) et un **lien de lecture**.
2. Sur GitHub : Settings, Secrets and variables, Actions, « New repository secret ». Créer `PCLOUD_LIEN_DEPOT` (le lien de dépôt) et `ANTHROPIC_API_KEY` (une clé de la Console Claude).
3. Onglet Actions, « Préparateur », « Run workflow » : lancer `essai-pcloud`, puis `normal`.
4. Dans l'application : Réglages, coller le lien de lecture.

Le fonctionnement détaillé est dans le [guide technique](docs/technique.md).
