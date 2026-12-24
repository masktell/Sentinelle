# Sentinelle : le guide technique

## Contenu du dépôt

- `preparateur/` : le robot, en Python, lancé par GitHub Actions ;
- `android/` : l'application, en Kotlin et Compose ;
- `donnees/etat.json` : les dépenses du mois et la liste des journaux déposés ;
- `outils/compiler.sh` : teste et compile l'application.

Le dépôt ne contient ni clé, ni lien pCloud.

## Le trajet d'un journal

```
Google Trends (page publique de chaque pays, tendances nées la veille)
   |  tendances.py : une page toutes les 4 secondes, volumes de recherche
   v
Regroupement par événement (redaction.py, Claude)
   |  toutes langues réunies, volumes additionnés, recherches pratiques écartées
   v
Presse (articles.py) : Bing Actualités donne les liens, le robot lit les articles
   |  5 articles au plus, de sites différents
   v
Fiches (redaction.py, Claude), puis recherche des doublons (edition.py)
   |  un sujet écarté est remplacé par le suivant
   v
pCloud (lien de dépôt)  -->  application (lien de lecture)
```

## Les règles

**Classement.** France : volume de recherches en France. Monde : volume total multiplié par le nombre de pays, pour les événements cherchés dans au moins 3 pays. Un événement présent dans les deux listes n'a qu'une fiche.

**Regroupement.** L'IA reçoit environ 250 recherches : les plus fréquentes en France, les plus fréquentes dans le monde, celles présentes dans le plus de pays, et les expressions communes à beaucoup de pays. Pour chaque événement, elle donne des mots-clés ; le robot y rattache ensuite les formulations trop rares pour lui avoir été soumises. Après la rédaction, une seconde vérification réunit les fiches qui racontent la même histoire.

**Tri.** Seules les recherches de service sont écartées d'office (météo courante, horaires, loterie, programme télé). Pour le reste, la presse tranche : un sujet n'est écarté que si aucun article n'explique l'intérêt du jour. Chaque sujet écarté est noté avec sa raison dans le fichier du journal (`ecartes`) ; l'application ne l'affiche pas.

**Articles.** Les liens de moins de 3 jours sont essayés dans l'ordre, jusqu'à 40, d'abord avec la recherche en français, puis dans la langue d'origine, puis avec les mots tapés par les gens. Un site qui refuse les robots (`robots.txt` ou réponse 403) n'est pas lu. Un seul article assez long suffit ; la fiche indique alors « Une seule source ».

**Photos.** Chaque fiche prend la photo de partage (`og:image`) du premier article utile dont l'image s'affiche vraiment. Les logos et les images minuscules sont ignorés. Le journal ne contient que l'adresse de la photo et le nom du site : l'application la charge depuis ce site, affiche son nom et la garde dans son cache. Sans photo de presse, la vignette de la vidéo la remplace.

**Vidéos.** Le robot relève les vidéos YouTube et Dailymotion présentes dans les articles et demande leur titre à ces deux services, gratuitement. L'IA retient celle qui montre le sujet, ou aucune. L'application affiche sa vignette et l'ouvre dans YouTube ou Dailymotion.

**Intelligence artificielle.** Elle n'a accès à aucun outil et ne fait aucune recherche web : elle écrit à partir des articles fournis. Le modèle est `MODELE` dans `ia.py`. Le plafond est de 5 $ par mois (`PLAFOND`) : aucune demande n'est envoyée si elle risque de le dépasser.

## Lancer le robot

Onglet Actions, « Préparateur », « Run workflow », depuis `main` :

| Mode | Ce qu'il fait | Dépense |
|---|---|---|
| `essai-tendances` | vérifie que Google répond | aucune |
| `essai-pcloud` | dépose un petit fichier d'essai | aucune |
| `normal` | prépare et dépose le journal | oui |

Un journal déjà déposé n'est pas refait, sauf si « refaire » est coché. Le journal est toujours celui de la veille, de minuit à minuit, heure de Paris.

## Les fichiers déposés

Un fichier n'est jamais modifié : son nom contient une empreinte de son contenu.

- `index-AAAAMMJJTHHMMSSZ.json` : la liste des journaux. Le plus récent fait foi.
- `AAAA-MM-JJ_journal-EMPREINTE.json` : un journal. `france` et `monde` donnent le classement, sous forme de places dans `fiches`. Dans une fiche, `image` et `video` peuvent être nuls.

## Essais sur le PC

Robot, depuis `preparateur/` (Python 3.13) :

```
python -m venv .venv
.venv/Scripts/python -m pip install -e ".[dev]"
.venv/Scripts/python -m pytest -q -W error
```

Application, depuis Git Bash : `outils/compiler.sh`. L'APK est placé dans `android/app/build/`. La compilation se fait dans `~/.compilation/sentinelle`, car les outils Android refusent les accents dans un chemin.
