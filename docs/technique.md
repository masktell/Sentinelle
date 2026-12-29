# Sentinelle : le guide technique

## Contenu du dépôt

- `preparateur/` : le robot, en Python, lancé par GitHub Actions ;
- `android/` : l'application, en Kotlin et Compose ;
- `donnees/etat.json` : les dépenses du mois et la liste des journaux déposés ;
- `donnees/attente/` : les recherches des jours dont le journal reste à faire ;
- `donnees/classements/` : les classements des 7 derniers jours, pour la comparaison avec la veille ;
- `outils/images-terre.py` : fabrique les images du globe et de la carte ;
- `outils/compiler.sh` : teste et compile l'application ;
- `outils/publier-apk.sh` : publie la version sur GitHub.

Le dépôt ne contient ni clé, ni lien pCloud.

## Le trajet d'un journal

```
Google Trends (page publique de chaque pays, tendances nées la veille)
   |  tendances.py : une page toutes les 4 secondes, volumes de recherche
   |  attente.py : recherches gardées jusqu'au dépôt du journal
   v
Regroupement par événement (redaction.py, Claude)
   |  toutes langues réunies, volumes additionnés, recherches pratiques écartées
   v
Actualité des 73 pays sans statistiques (actualites.py) : titres de Bing Actualités, liste faite par Claude
   |  chaque actualité reçoit les recherches qu'elle a provoquées dans les 125 autres pays
   v
Presse (articles.py) : Bing Actualités donne les liens, le robot lit les articles
   |  5 articles au plus, de sites différents
   v
Fiches (redaction.py, Claude), puis recherche des doublons (edition.py)
   |  un sujet écarté est remplacé par le suivant
   v
Comparaison avec le classement de la veille (redaction.py, Claude)
   v
pCloud (lien de dépôt)  -->  application (lien de lecture)
```

## Les règles

**Classement.** France : volume de recherches en France. Monde, en quatre étapes, sans les recherches faites en France :

1. Pour chaque pays étranger, le robot prend les 10 recherches les plus fréquentes et calcule `recherches ÷ (habitants × part d'internautes × part de Google)`. Un petit pays, un pays où peu de gens ont Internet ou un pays où Google est peu utilisé (27 % en Russie, 48 % en Corée du Sud) pèse ainsi autant qu'un autre. Les 30 sujets les plus cherchés, tous pays additionnés, sont retenus.
2. Pour chacun, il additionne les recherches de tous les pays, sauf la France et celui où l'événement se passe. Sans pays connu, il retire celui qui l'a le plus cherché.
3. Il ajoute l'actualité des pays sans statistiques, mesurée de la même façon.
4. Les 10 premiers sont gardés, sans les événements de la liste France. À égalité, le chiffre de l'étape 1 départage.

L'IA donne le pays de l'événement en regroupant les recherches ; une fois la fiche écrite, le premier de ses `lieux` le remplace. `population.py` contient les habitants (Banque mondiale), la part d'internautes (Union internationale des télécommunications, indicateur `IT.NET.USER.ZS` de la Banque mondiale ; Taïwan : TWNIC) et la part de chaque moteur ([StatCounter Global Stats](https://gs.statcounter.com/search-engine-market-share), licence CC BY-SA 3.0, moyenne de 12 mois).

**Pays sans statistiques.** Google Trends donne des recherches pour 125 pays et territoires (`PAYS`), dont la Russie. Pour les 73 autres, dont la Chine et la Corée du Nord, `actualites.py` lit sur Bing Actualités les titres parus la veille, 150 par pays au plus. Il cherche le nom du pays en français, en anglais et dans sa langue, puis interroge les journaux de `JOURNAUX` (`absents.py`) : 205 journaux de 65 pays, rangés en deux groupes, publics ou proches du pouvoir d'un côté, privés, d'opposition ou en exil de l'autre. Les titres sont pris à tour de rôle dans chaque groupe et dans la recherche par nom : aucun bord ne prend toute la place. Dans 17 pays, Bing connaît des journaux des deux groupes. L'IA tire de ces titres la liste des actualités que des gens d'autres pays ont pu chercher, y compris celles d'un seul bord, avec les mots que des gens ont pu taper, du nom précis au thème vague. Le robot cherche ces mots dans les recherches en hausse des 125 pays, puis l'IA garde celles que l'actualité a provoquées ; une recherche ne compte que pour une seule actualité. Une actualité dont les recherches sont déjà dans un événement du jour le rejoint. Une actualité sans aucune recherche ailleurs n'entre pas dans le classement.

**Comparaison avec la veille.** Une fois les fiches écrites, l'IA rapproche les titres du jour de ceux de la veille, chaque liste à part. Le journal reçoit `veille` : la place de chaque sujet la veille dans la même liste, ou `null`. L'application en tire la pastille au coin des articles : « New » en bleu pour un sujet absent de cette liste la veille, places gagnées en vert, perdues en rouge, « = » en gris. Sans classement de la veille, ou si la comparaison échoue, `veille` est absent et aucune pastille ne s'affiche.

**Langue.** Le robot mesure la part de petits mots français dans chaque fiche. Une fiche écrite dans une autre langue est refaite ; si elle ne l'est toujours pas en français, le sujet suivant prend sa place.

**Seconde enquête.** Un mot est dans les tendances parce qu'il a été tapé plus que d'habitude. Une fois les fiches écrites, l'IA compare chaque article aux mots tapés, aux recherches liées données par Google et aux pays. Si rien ne prouve le lien, ou si aucune fiche n'a pu être écrite, le robot cherche la raison dans la presse du pays où le mot a le plus grimpé, par internaute, puis refait la fiche : « terremoto » mène ainsi aux séismes de Colombie. Sans meilleure explication, la première fiche reste. Un sujet n'est écarté que si aucune des deux enquêtes ne donne de fiche.

**Lieux et ampleur.** L'IA donne les pays où le fait se passe, trois au plus (`lieux`). Une carte de « Monde » les affiche à côté de la catégorie, et en dessous le chiffre du classement (`recherches_etranger`) : les recherches faites hors de France et du pays de l'événement. Google arrondit ses volumes : ce chiffre est un ordre de grandeur. Le journal du 28 décembre 2026 a pu donner un chiffre par million d'internautes (`ratio_internautes`), ceux d'avant un chiffre par million d'habitants (`ratio_monde`), ou aucun. Le total des recherches (`volume_monde`), calculé sur toutes les recherches en hausse des pays étrangers, et la liste des pays sont dans le volet « Recherches et pays ».

**Position.** L'IA donne aussi la ville du fait et ses coordonnées, dans la même demande que la fiche (`position` : nom, latitude, longitude ; `null` si le fait concerne tout un pays). Pour une ville française, `lieux.py` prend la position officielle sur geo.api.gouv.fr, service public gratuit et sans clé ; entre communes du même nom, la plus proche de celle de l'IA. L'application remplace une position hors du pays par le centre du pays (`assets/pays.json`).

**Regroupement.** L'IA reçoit 210 recherches au plus : les 90 plus fréquentes en France et 120 du monde, c'est-à-dire les plus fréquentes par internaute et les expressions communes à beaucoup de pays (« clint eastwood »). Pour chaque événement, elle donne des mots-clés ; le robot y rattache ensuite les formulations trop rares pour lui avoir été soumises. Après la rédaction, une seconde vérification réunit les fiches qui racontent la même histoire.

**Tri.** Seules les recherches de service sont écartées d'office (météo courante, horaires, loterie, programme télé). Pour le reste, la presse tranche : un sujet n'est écarté que si aucun article n'explique l'intérêt du jour. Chaque sujet écarté est noté avec sa raison dans le fichier du journal (`ecartes`) ; l'application ne l'affiche pas.

**Articles.** Les liens de moins de 3 jours sont essayés dans l'ordre, jusqu'à 40, d'abord avec la recherche en français, puis dans la langue d'origine, puis avec les mots tapés par les gens. Un site qui refuse les robots (`robots.txt` ou réponse 403) n'est pas lu. Un seul article assez long suffit ; la fiche indique alors « Une seule source ».

**Courbe des recherches.** Chaque fiche montre le graphique que Google Trends propose d'intégrer, pour les mots les plus tapés (trois au plus) : en France, ou, pour « Monde », dans le pays où le sujet pèse le plus par internaute. C'est le téléphone qui le charge, chez Google. Google refuse parfois la première visite : l'application réessaie une fois. Elle ajoute à la page une feuille de style (`STYLE` dans `Graphique.kt`) aux couleurs de l'application ; si Google change sa page, le graphique reprend son aspect d'origine.

**Recherche et favoris.** Tout se passe sur le téléphone. La recherche (`Recherche.kt`) lit les journaux reçus, ignore accents et majuscules, et demande que tous les mots soient présents. Les favoris (`Favoris.kt`) sont des copies entières des fiches, dans `favoris.json` : ils restent si un journal est refait ou si le lien pCloud change. Les photos restent chargées depuis leur site.

**Globe et carte.** « Monde » s'ouvre sur le globe, « France » sur la liste ; un bouton passe de l'une à l'autre vue, et chaque rubrique garde la sienne. Le globe (`Globe.kt`) est dessiné en OpenGL ES 3, sans bibliothèque ni clé. De loin, une seule image suffit ; de près, `Tuiles.kt` charge des tuiles fines lues dans l'APK (`terre_jour.tuiles` et `terre_nuit.tuiles`, 47 Mo en tout), de la même finesse sur toute la planète et sans réseau. « France » montre le même globe de près, avec le pays mis en valeur. Les sujets de France passent d'abord, puis ceux de l'étranger : la vue recule et glisse jusqu'au lieu (`Sphere.kt`), puis revient. Après un geste du lecteur, elle attend dix secondes avant de suivre de nouveau les sujets. `Carte.kt` gère les gestes et la pop-up, `Tour.kt` choisit le sujet montré : sur « Monde », et sur « France » après un geste du lecteur, le plus proche du centre de l'écran, sans attendre ; sinon, chacun à son tour, six secondes au moins. Un point touché reste affiché jusqu'au prochain geste, douze secondes au plus. Les images viennent de la NASA (Blue Marble le jour, Black Marble la nuit) et les frontières de Natural Earth, libres de droits. Pour les refaire : `uv run --with pillow --with numpy outils/images-terre.py DOSSIER_DE_TRAVAIL`. Si les animations d'Android sont coupées, le globe ne tourne pas seul. Le globe occupe tout l'écran, derrière les barres du téléphone ; les bandeaux du haut et du bas sont un voile (`voile` dans `Theme.kt`) de 25 % en mode sombre et de 50 % en mode clair, la plus faible opacité qui garde le texte lisible sur les images de la Terre. Les sujets et les pop-ups restent entre les bandeaux.

**Interface.** Les trois listes sont dans une barre en bas de l'écran, avec icône et nom. Une fiche va de l'essentiel au détail : titre, durée de lecture (240 mots par minute), résumé, « Pourquoi on en parle », article, courbe, sources. Les boutons font au moins 48 dp. Chaque texte a un contraste d'au moins 4,5 pour 1 avec son fond, en mode sombre comme en mode clair ; un test le vérifie pour toutes les couleurs de `Theme.kt`. La taille du texte s'ajoute à celle d'Android. Les articles ouverts sont notés dans `lus.json` (`Lectures.kt`), les 3 000 derniers au plus.

**Photos.** Chaque fiche a le choix entre les photos de partage (`og:image`) de ses articles utiles. L'IA les regarde, écarte les logos, les visuels passe-partout et les images sans rapport, puis garde la meilleure. Les images minuscules ou qui ne s'affichent pas sont ignorées d'avance. Le journal ne contient que l'adresse de la photo et le nom du site : l'application la charge depuis ce site, affiche son nom et la garde dans son cache. Sans photo de presse, la vignette de la vidéo la remplace, ou une photo libre de Wikimedia Commons sur le thème, puis sur un thème plus large, choisie de la même façon, avec son auteur et sa licence. L'application donne son nom en chargeant les photos, sinon Wikimedia les refuse. Un sujet sans aucune photo laisse sa place au suivant : tous les articles ont une image.

**Vidéos.** La plupart des fiches n'en ont pas. Le robot réunit les vidéos YouTube des articles et celles d'une recherche par sujet (30 derniers jours), et garde celles d'une minute au plus (`DUREE_MAX` dans `youtube.py`) que YouTube permet de lire ailleurs que chez lui. L'IA en retient une seulement si l'événement lui-même a été filmé et que la vidéo montre ces images. L'application la lit dans la fiche avec le lecteur officiel, au format de la vidéo.

**Clé YouTube.** La recherche passe par l'API YouTube Data v3 : gratuite, 100 recherches par jour, une vingtaine par journal. Si YouTube demande de ralentir (réponse 429), le robot attend et réessaie, pendant dix minutes en tout au plus. Les demandes passent une par une. La limite du jour se remet à zéro à 9 h, heure de Paris ; une fois atteinte, seules les vidéos des articles sont encore proposées. Sans clé, le journal se fait sans vidéo. La clé se crée sur `console.cloud.google.com` : nouveau projet, activer « YouTube Data API v3 », puis Identifiants, créer une clé d'API limitée à cette API. Aucune facturation n'est à activer.

**Intelligence artificielle.** Elle n'a accès à aucun outil et ne fait aucune recherche web : elle écrit à partir des articles fournis. Le modèle est `MODELE` dans `ia.py`. Les plafonds sont de 1 $ par jour, tous passages réunis (`PLAFOND_JOUR`), et de 5 $ par mois (`PLAFOND`) : aucune demande n'est envoyée si elle risque d'en dépasser un. Une demande est essayée deux fois au plus, et GitHub arrête un passage au bout de 45 minutes.

## Lancer le robot

Le script tourne sur GitHub Actions. Chaque nuit à 3 h, heure de Paris, le Worker Cloudflare `sentinelle-declencheur` (dossier `declencheur/`) le lance une seule fois, en mode `normal`. Cloudflare compte en heure UTC : le Worker est réveillé à 1 h et à 2 h UTC, et n'agit que s'il est 3 h à Paris, été comme hiver. Si GitHub ne répond pas, il fait trois essais au plus.

Le Worker a besoin d'un secret `GITHUB_JETON` : un jeton GitHub limité à ce dépôt, avec la seule permission « Actions : Read and write ». Il est à remplacer avant son expiration (tableau de bord Cloudflare, Workers, `sentinelle-declencheur`, Settings, Variables and Secrets). Pour mettre le Worker en ligne : `npm run deploy`, depuis `declencheur/`.

Pour un lancement à la main : onglet Actions, « Préparateur », « Run workflow », depuis `main` :

| Mode | Ce qu'il fait | Dépense |
|---|---|---|
| `essai-tendances` | vérifie que Google et la presse des pays sans statistiques répondent | aucune |
| `essai-pcloud` | dépose un petit fichier d'essai | aucune |
| `essai-youtube` | montre les vidéos proposées pour les sujets écrits dans « recherche » | aucune |
| `normal` | prépare et dépose le journal | oui |

Un journal déjà déposé n'est pas refait, sauf si « refaire » est coché. « jours » refait des jours précis, parmi les six derniers, du plus ancien au plus récent. Le journal est toujours celui de la veille, de minuit à minuit, heure de Paris.

**Jours ratés.** Google n'affiche que les deux derniers jours. Les recherches de la veille sont donc enregistrées dans `donnees/attente/` avant toute demande à l'IA. Si le journal échoue (crédit Claude épuisé, plafond atteint, panne), ce fichier reste, et le passage suivant fait la veille puis tous les jours en attente, du plus récent au plus ancien. Au bout de 25 minutes, aucun autre journal n'est commencé : le reste attend le passage d'après. Un journal rattrapé longtemps après trouve moins d'articles de presse. L'exécution est marquée en échec, et GitHub peut prévenir par courriel. Le robot dépose aussi un index avec une `alerte` (`raison` : `credit`, `plafond` pour le mois, `plafond_jour` ou `panne` ; `jours` : ceux qui attendent), que l'application affiche en haut de l'accueil jusqu'au prochain journal réussi.

## Publier une version de l'application

Augmenter `versionCode` et `versionName` dans `android/app/build.gradle.kts`, envoyer le code sur `main`, puis lancer `outils/publier-apk.sh "Les nouveautés"`. À chaque ouverture, l'application lit la dernière version publiée sur GitHub et la signale si elle est plus récente que la sienne.

## Les fichiers déposés

Un fichier n'est jamais modifié : son nom contient une empreinte de son contenu.

- `index-AAAAMMJJTHHMMSSZ.json` : la liste des journaux. Le plus récent fait foi.
- `AAAA-MM-JJ_journal-EMPREINTE.json` : un journal. `france` et `monde` donnent le classement, sous forme de places dans `fiches`. Dans une fiche, `video` peut être nul.

## Essais sur le PC

Robot, depuis `preparateur/` (Python 3.13) :

```
python -m venv .venv
.venv/Scripts/python -m pip install -e ".[dev]"
.venv/Scripts/python -m pytest -q -W error
```

Application, depuis Git Bash : `outils/compiler.sh`. L'APK est placé dans `android/app/build/`. La compilation se fait dans `~/.compilation/sentinelle`, car les outils Android refusent les accents dans un chemin.
