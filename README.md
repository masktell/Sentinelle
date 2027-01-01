# Sentinelle

**De quoi tout le monde parle, et pourquoi.**

Un robot lit les titres de la presse du monde entier, repère les sujets les plus repris la veille, lit les articles et écrit une fiche courte pour chacun. Une application Android affiche le résultat.

## Dans l'application

- **France** : les 10 sujets dont parlent le plus de journaux français. Les journaux d'un même groupe comptent pour un seul.
- **Monde** : les 10 événements les plus marquants, un par pays, France comprise. Un petit pays a sa chance : le classement regarde la part de ses journaux qui en parlent, le nombre de pays où l'on en parle, une voix chacun, et le bond par rapport à son écho habituel. Un sujet déjà dans la liste France n'y figure pas.
- **Globe** : l'application s'ouvre sur une Terre en 3D qui tourne seule et suit le doigt. Le jour et la nuit y sont à leur vraie place, selon l'heure et la saison, avec les lumières des villes du côté de la nuit. La Lune et le Soleil passent derrière elle, à leur place du moment ; la Lune montre sa vraie phase, et les éclipses de Soleil et de Lune se voient en temps réel, avec leur pourcentage. Un filtre montre les sujets de « France », dont tous les territoires sont alors entourés de bleu, ou de « Monde ». Une pop-up présente chaque sujet à l'endroit où il se passe, ou la liste des sujets d'un même endroit ; la toucher ouvre l'article. Toucher le vide masque les pop-up, toucher un point les ramène. Des lumières parcourent les câbles sous-marins, et six engins spatiaux en 3D sont à leur place du moment : l'ISS, les deux Syracuse 4 et les trois CSO. Toucher l'ISS y emmène : on vole jusqu'à elle, on entre dans un module modélisé en 3D, que le doigt fait tourner, et ses deux hublots montrent les directs de la NASA filmés depuis la station. « Liste » affiche les sujets l'un sous l'autre, rangés par catégories.
- **Évolution** : un nouvel article porte une pastille « New » bleue ; un article déjà présent la veille, une pastille avec les places gagnées (+2, en vert) ou perdues (−1, en rouge). La fiche l'explique en toutes lettres. France et Monde sont comptés à part.
- **Une fiche** : une photo, le fait en bref, pourquoi on en parle, un article de deux minutes, parfois une vidéo d'une minute au plus à regarder sur place, et les sources à ouvrir.
- **Lecture suivie** : le retour, l'étoile et la place dans la liste (« France · 3 sur 10 ») restent à l'écran. En bas d'une fiche, « Article suivant » mène au sujet d'après, jusqu'à la fin de la liste.
- **Déjà lu** : un article ouvert porte la mention « Lu » et un titre plus pâle ; l'accueil compte les articles lus.
- **Confort** : mode sombre, clair ou identique au téléphone, et trois tailles de texte, dans les réglages.
- **Un événement = une fiche** : un match raconté par vingt journaux en dix langues n'apparaît qu'une fois.
- **Recherche** : la loupe cherche dans tous les journaux reçus, dans les titres, les textes et les pays.
- **Favoris** : l'étoile d'un article le garde en entier sur le téléphone ; l'onglet « Favoris » les réunit.
- **Calendrier** : toucher la date pour ouvrir n'importe quel journal passé.
- **Alerte** : un message prévient quand le robot n'a pas pu préparer un journal, par exemple quand le crédit Claude est épuisé.
- Les journaux déjà reçus se lisent sans réseau. Une photo demande Internet la première fois qu'elle s'affiche.

Les fiches sont écrites par une intelligence artificielle à partir des articles cités. Une erreur reste possible.

## Installer l'application

Sur un téléphone Android, télécharger [sentinelle.apk](https://github.com/masktell/Sentinelle/releases/latest/download/sentinelle.apk), puis l'ouvrir.

Quand une nouvelle version existe, un bandeau orange s'affiche en haut de l'accueil. Toucher « Télécharger », ouvrir le fichier, puis « Mettre à jour ». Les réglages sont gardés. Le navigateur peut prévenir que le fichier est « potentiellement dangereux », car il ne vient pas du Play Store.

## Mise en route

1. Dans pCloud, créer un dossier pour les journaux, puis deux liens : un **lien de dépôt** (pour y ajouter des fichiers) et un **lien de lecture**.
2. Sur GitHub : Settings, Secrets and variables, Actions, « New repository secret ». Créer `PCLOUD_LIEN_DEPOT` (le lien de dépôt) et `ANTHROPIC_API_KEY` (une clé de la Console Claude). Pour les vidéos, ajouter `YOUTUBE_CLE` (une clé gratuite de l'API YouTube Data, voir le guide technique). Pour mieux couvrir la presse française, ajouter `MEDIACLOUD_CLE` (la clé d'un compte gratuit [Media Cloud](https://search.mediacloud.org)).
3. Onglet Actions, « Préparateur », « Run workflow » : lancer `essai-pcloud`, puis `normal`.
4. Dans l'application : Réglages, coller le lien de lecture.

Le fonctionnement détaillé est dans le [guide technique](docs/technique.md).

## Soutenir le projet

Sentinelle est gratuite et sans publicité. Chaque journal coûte environ 5 centimes d'intelligence artificielle. Pour aider : [m'offrir un café sur Buy Me a Coffee](https://buymeacoffee.com/masktell). Le lien est aussi dans l'application, en bas des réglages.
