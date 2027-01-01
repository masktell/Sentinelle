# Sentinelle : le guide technique

## Contenu du dépôt

- `preparateur/` : le robot, en Python, lancé par GitHub Actions ;
- `android/` : l'application, en Kotlin et Compose ;
- `donnees/etat.json` : les dépenses du mois et la liste des journaux déposés ;
- `donnees/attente/` : les titres des flux français des jours dont le journal reste à faire ;
- `donnees/echos/` : pour chacun des derniers jours, l'écho du plus grand événement de chaque pays ;
- `donnees/classements/` : les classements des 7 derniers jours, pour la comparaison avec la veille ;
- `outils/images-terre.py` : fabrique les images du globe ;
- `outils/station.py` : modélise avec Blender la pièce de l'ISS où se voient les directs ;
- `outils/traces.py` : fabrique le contour des territoires français et les câbles sous-marins ;
- `outils/satellites.py` : fabrique les modèles 3D des satellites, avec Blender ;
- `outils/compiler.sh` : teste et compile l'application ;
- `outils/publier-apk.sh` : publie la version sur GitHub.

Le dépôt ne contient ni clé, ni lien pCloud.

## Le trajet d'un journal

```
FRANCE                                          MONDE
Media Cloud, flux RSS, GDELT                    GDELT : la presse du monde entier
   |  presse_france.py                             |  presse_mondiale.py, 30 journaux par pays
   v                                               v
      Regroupement des titres de même sens, toutes langues confondues (sens.py)
   |                                               |
   v                                               v
Nombre de journaux indépendants                 Score de chaque événement (monde.py)
   +-----------------------+-----------------------+
                           v
Noms, doublons, tri (tri.py, Claude)
                           v
Presse (articles.py) : les articles du groupe, puis Bing Actualités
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

**France.** Les 10 sujets dont parlent le plus de journaux français. Trois sources sont réunies : [Media Cloud](https://www.mediacloud.org) (collection « France - National »), une centaine de flux RSS (`flux_france.txt`) et GDELT. Les journaux d'un même groupe de presse partagent leurs articles et comptent pour un seul (`GROUPES` dans `presse_france.py`). Sans la clé Media Cloud ou si le service ne répond pas, les deux autres sources suffisent.

**Monde.** Les 195 pays (membres de l'ONU, Vatican et Palestine), France comprise. [GDELT](https://www.gdeltproject.org) relève la presse du monde tous les quarts d'heure ; `journaux.json` donne le pays de chaque journal. Pour que les grands pays n'aient pas plus de voix, seuls comptent les 30 journaux les plus actifs de chaque pays et 40 titres par journal. Une dépêche reprise mot pour mot n'est comptée qu'une fois. Pour un événement situé dans un pays X :

```
C = d / (D + 3)                    d : journaux de X qui en parlent ; D : journaux de X actifs ce jour-là
F = log2(1 + E) / log2(1 + N)      E : autres pays qui en parlent ; N : autres pays lus
B = log2((E + 3) / (H + 3)) / 2    H : écho habituel du plus grand événement de X ; B reste entre 0 et 1
Score = 0,30 C + 0,30 F + 0,40 B
```

Un pays compte dans E si au moins 1 % de ses journaux en parlent. H est la médiane des 28 derniers jours connus, trois au moins. Le mode `habitude` mesure des jours passés pour l'établir.

La liste suit le score, un sujet par pays, jusqu'à 10. Un sujet déjà dans la liste France n'y figure pas. Si l'actualité d'un pays n'a pas d'article lisible ou se révèle située ailleurs, la suivante prend sa place.

**Regroupement.** Un modèle multilingue gratuit (`paraphrase-multilingual-MiniLM-L12-v2`), exécuté sur la machine de GitHub, donne le sens de chaque titre. Deux titres proches se rejoignent, même dans deux langues. Le regroupement est plus strict pour la France, où presque tout est dans la même langue. Le modèle est téléchargé à chaque passage et son empreinte vérifiée.

**Tri.** L'IA reçoit les 50 premiers sujets français et 110 événements du monde, quatre par pays au plus. Elle réunit ceux qui racontent le même fait, les nomme et écarte ce qui n'est pas un événement : rubrique, horoscope, programme télé, rétrospective. Elle note l'importance de 1 à 5. Pour « France », seule la note 1, une anecdote, est écartée : le nombre de journaux décide de l'ordre. Deux groupes ne sont réunis que si leurs titres se ressemblent ; sinon le groupe mis à part est soumis une seconde fois à l'IA, qui le nomme. Pour « Monde », il faut au moins 3, et une simple réaction à l'événement d'un autre pays n'est pas retenue.

**Comparaison avec la veille.** Une fois les fiches écrites, l'IA rapproche les titres du jour de ceux de la veille, chaque liste à part. Le journal reçoit `veille` : la place de chaque sujet la veille dans la même liste, ou `null`. L'application en tire la pastille au coin des articles : « New » en bleu pour un sujet absent de cette liste la veille, places gagnées en vert, perdues en rouge, « = » en gris. Sans classement de la veille, ou si la comparaison échoue, `veille` est absent et aucune pastille ne s'affiche.

**Langue.** Le robot mesure la part de petits mots français dans chaque fiche. Une fiche écrite dans une autre langue est refaite ; si elle ne l'est toujours pas en français, le sujet suivant prend sa place.

**Lieux.** L'IA donne les pays où le fait se passe, trois au plus (`lieux`). Une carte de « Monde » les affiche à côté de la catégorie. Les journaux faits avant le 29 décembre 2026 donnent aussi un nombre de recherches (`recherches_etranger`, `ratio_internautes` ou `ratio_monde`), que l'application affiche encore.

**Position.** L'IA donne aussi la ville du fait et ses coordonnées, dans la même demande que la fiche (`position` : nom, latitude, longitude). Un fait qui concerne tout un pays est placé dans sa capitale ; un fait international sans pays précis, dans la ville où il est décidé, sinon au siège de l'organisation dont il s'agit. `position` est `null` si aucune ville ne convient. Pour une ville française, `lieux.py` prend la position officielle sur geo.api.gouv.fr, service public gratuit et sans clé ; entre communes du même nom, la plus proche de celle de l'IA. L'application remplace une position hors du pays par le centre du pays (`assets/pays.json`), ou par Paris pour la France. Un sujet sans ville ni pays est placé au point Nemo, l'endroit de l'océan le plus éloigné de toute terre.

**Articles.** Les articles du groupe sont lus d'abord. Pour « France », la presse française passe en tête. Pour « Monde », les journaux du pays où le fait se passe viennent avant tous les autres : ceux du groupe, puis ceux que Bing trouve dans ce pays et dans sa langue ; la presse française puis étrangère ne fait que compléter. Un journal est rattaché à un pays par `journaux.json`, sinon par la fin de son adresse (`du_pays` dans `articles.py`). L'IA sait quels articles viennent du pays et s'appuie d'abord sur eux. S'il en manque, les liens de moins de 3 jours donnés par Bing sont essayés, jusqu'à 40 par série de recherches. Un site qui refuse les robots (`robots.txt` ou réponse 403) n'est pas lu. Un seul article assez long suffit ; la fiche indique alors « Une seule source ».

**Courbe des recherches.** Elle ne sert qu'à l'affichage : le choix des sujets n'en dépend pas. L'IA propose une ou deux recherches par sujet : celles d'un Français pour « France » (`courbe_france`), celles d'un habitant du pays, dans sa langue, pour « Monde » (`courbe_monde`). Le téléphone charge, chez Google, le graphique que Google Trends propose d'intégrer. Pour « Monde », si le pays n'a pas assez de recherches, les mêmes mots sont essayés sur le monde entier. Tant qu'aucune courbe n'est dessinée, rien n'apparaît dans la fiche : `ClientGraphique` interroge la page, qui contient `.widget-error` quand les données sont insuffisantes. Google refuse parfois la première visite : l'application réessaie une fois. Elle exécute dans la page `assets/courbe.js`, qui l'habille aux couleurs de l'application : aires dégradées sous les courbes, grille allégée, dates courtes et moment du pic, sans le logo ni le lien ; la source est citée dans les réglages. Le titre donne le pays et la période, la légende les mots cherchés. Le graphique est placé avant l'article ; s'il arrive quand on lit déjà plus bas, le texte ne bouge pas.

**Recherche et favoris.** Tout se passe sur le téléphone. La recherche (`Recherche.kt`) lit les journaux reçus, ignore accents et majuscules, et demande que tous les mots soient présents. Les favoris (`Favoris.kt`) sont des copies entières des fiches, dans `favoris.json` : ils restent si un journal est refait ou si le lien pCloud change. Les photos restent chargées depuis leur site.

**Globe.** L'application s'ouvre sur la planète ; la barre du bas mène à la liste et aux favoris. « France » et « Monde » sont un filtre : il change les sujets, sans déplacer ni agrandir la vue. Le globe (`Globe.kt`) est dessiné en OpenGL ES 3, sans bibliothèque ni clé. De loin, une seule image suffit ; de près, `Tuiles.kt` charge des tuiles fines lues dans l'APK (`terre_jour.tuiles` et `terre_nuit.tuiles`, 47 Mo en tout), de la même finesse sur toute la planète et sans réseau. `Carte.kt` gère les gestes et la pop-up, `Tour.kt` choisit l'endroit montré : le plus proche du centre de l'écran. Un point touché, ou une pop-up touchée, reste affiché douze secondes, globe arrêté. Un toucher dans le vide masque les pop-up, jusqu'à ce qu'un point soit touché. Les sujets trop proches pour être distingués (`reunir` dans `Sphere.kt`) partagent un point, qui porte leur nombre (dessiné avec lui par la puce graphique), et une pop-up, qui en donne la liste ; ils se séparent quand la vue s'approche. Les images viennent de la NASA (Blue Marble le jour, Black Marble la nuit) et les frontières de Natural Earth, libres de droits. Pour les refaire : `uv run --with pillow --with numpy outils/images-terre.py DOSSIER_DE_TRAVAIL`. Si les animations d'Android sont coupées, rien ne bouge seul. Le fond de la pop-up est un voile (`voile` dans `Theme.kt`) de 60 % en mode sombre et de 50 % en mode clair, la plus faible opacité qui garde le texte lisible, sur la neige au soleil comme sur l'océan la nuit.

**Jour et nuit.** `Soleil.kt` calcule, d'après l'heure du téléphone, l'endroit où le Soleil est au zénith : la face éclairée, la durée des jours et les nuits polaires suivent donc l'heure et la saison. Le globe mêle les deux images là où le Soleil se lève ou se couche, jusqu'à la fin du crépuscule civil. Il est le même en mode clair et en mode sombre. De près, seules les tuiles utiles sont lues : de jour, de nuit, ou les deux.

**Lune et Soleil.** `Ciel.kt` calcule leur place d'après l'heure (formules de Jean Meeus, à quelques centièmes de degré près). Un appareil photo virtuel, tourné vers le centre de la Terre, les voit à leur vraie distance : 60 et 23 500 rayons de la Terre. Ils passent donc loin derrière elle, qui les cache, et ne se voient que lorsque la vue tourne vers eux. Leurs diamètres apparents sont égaux, comme dans le ciel, mais agrandis douze fois pour être reconnaissables. La Lune est éclairée par le Soleil à sa vraie place, ce qui donne sa phase, et montre à la Terre sa face visible ; son image vient de la sonde LRO de la NASA. Les éclipses suivent les vraies tailles et distances : chaque point calcule la part du Soleil qui lui est cachée. L'ombre de la Lune et sa pénombre traversent ainsi la Terre à l'heure et à l'endroit exacts, à une centaine de kilomètres près, et la Lune s'assombrit puis rougit dans l'ombre de la Terre. Pendant une éclipse, `Eclipse.kt` affiche son nom et son pourcentage, et trace autour de l'ombre les lignes où 25, 50 et 75 % du Soleil sont cachés ; toucher le bandeau tourne la vue vers elle. Pincer pour reculer la vue jusqu'à 0,4 fois dégage le ciel autour de la planète.

**Bordure de la France.** Avec le filtre « France », un trait bleu entoure la métropole, la Corse, l'outre-mer, les Terres australes et antarctiques françaises (îles Éparses et terre Adélie comprises) et Clipperton. L'épaisseur du trait est fixée à l'écran, de 0,6 à 1,6 dp selon l'agrandissement (`Traits.kt`), et une île trop petite pour être vue est grossie jusqu'à un rayon de 3,5 dp.

**Câbles sous-marins.** Des lumières avancent le long des câbles. Une partie des tracés est relevée par les contributeurs d'OpenStreetMap (licence ODbL, à citer). Les autres grandes liaisons relient leurs villes d'atterrissage par un chemin en mer calculé par `outils/traces.py` : il est vraisemblable, pas exact. Contours et câbles sont dans `assets/traces.json` ; pour les refaire : `uv run --with shapely --with numpy --with pillow outils/traces.py DOSSIER_DE_TRAVAIL`.

**Satellites.** L'ISS, les deux Syracuse 4 et les trois CSO tournent autour du globe en trois dimensions et échangent des données avec des antennes au sol (`Satellites.kt`). Le modèle de l'ISS vient de la NASA (NASA 3D Resources, libre de droits), allégé ; Syracuse 4 et CSO sont construits d'après des images. Ils sont dans `assets/satellites.bin` ; pour les refaire : `blender -b --factory-startup -P outils/satellites.py -- DOSSIER_DE_TRAVAIL`. Chacun est au-dessus du point qu'il survole vraiment à cet instant (`Orbites.kt`) : l'ISS fait le tour de la Terre en 93 minutes, et les Syracuse 4, géostationnaires, restent au-dessus du même point de l'équateur. Les orbites viennent de CelesTrak, toutes les deux heures au plus ; celles des CSO, militaires, viennent d'observateurs amateurs (mmccants.org), une fois par jour au plus, et leur place sur l'orbite est une estimation. Elles sont gardées sur le téléphone ; sans réseau, les dernières reçues servent, sinon celles inscrites dans `Satellites.kt`. Le calcul (Kepler, renflement de la Terre, freinage de l'air) s'écarte de moins d'un demi-degré du calcul de référence SGP4 pour un relevé de quelques jours ; l'écart grandit ensuite. Les tailles et les altitudes sont adaptées à l'écran et les satellites sont penchés pour montrer leur forme. Le Soleil les éclaire du même côté que la Terre, qui les cache quand ils passent derrière. Les satellites s'effacent sous la pop-up et quand la vue s'approche.

**Voyage vers l'ISS.** Toucher l'ISS y emmène : elle quitte sa place au-dessus de la planète, présente sa porte d'amarrage, qui s'ouvre sur l'intérieur d'un module, et l'on s'arrête devant deux hublots, où passent deux directs de la NASA. En partant, le même chemin se fait à l'envers ; si l'ISS est passée derrière la Terre, la planète tourne pour la remettre devant. `Voyage.kt` calcule le trajet, `VueStation.kt` dessine l'ISS et la pièce en OpenGL ES 3, `Hublots.kt` relie le tout aux gestes et aux vidéos. Le doigt fait tourner la pièce tout autour de soi ; deux touches de suite ramènent devant les hublots. Les photos de la pièce et les lecteurs vidéo se préparent pendant l'approche, pour que la pièce soit prête quand la porte s'ouvre. Sans animations sur le téléphone, on arrive directement.

La pièce est Columbus, le laboratoire européen, modélisé d'après des photos de la NASA ; les deux hublots sont ajoutés. Cycles, le moteur de Blender, la photographie une fois pour toutes depuis l'endroit où l'on se tient (six images autour de l'œil, plus une image fine des hublots) et depuis l'entrée. Le téléphone projette ces photos sur la vraie forme de la pièce (`assets/station.bin`, 350 000 triangles) : le détail et la lumière viennent des photos, le relief et la perspective de la forme. Chaque sommet sait s'il est visible depuis ces deux endroits, pour choisir la bonne photo pendant la traversée. L'ISS vue de près est dans `assets/iss.bin`. Pour refaire la pièce (une demi-heure) : `blender -b --factory-startup -P outils/station.py -- DOSSIER_DE_TRAVAIL` ; ajouter `essai` donne de petites images en quelques minutes. Si les hublots bougent, recopier dans `TROUS` (`Hublots.kt`) les mesures affichées.

Les directs sont lus par le lecteur de YouTube, sans ses commandes, sous une vue transparente dans les hublots ; ils sont placés dans la perspective de la pièce. Les bandes noires d'une image étroite sont reconnues et cachées derrière le cadre, et un écran noir couvre le lecteur tant que YouTube montre le titre et le bouton pause. Si la NASA change l'adresse d'un direct, elle est à corriger dans `DIRECTS` (`Hublots.kt`).

**Interface.** Planète, liste et favoris sont dans une barre en bas de l'écran, avec icône et nom ; le filtre « France » ou « Monde » est en haut. La liste est rangée par catégories : d'abord celle du sujet le plus repris, et dans chacune, du plus repris au moins repris ; « Article suivant » suit cet ordre. Une fiche va de l'essentiel au détail : titre, durée de lecture (240 mots par minute), résumé, « Pourquoi on en parle », courbe, article, sources. Les boutons font au moins 48 dp. Chaque texte a un contraste d'au moins 4,5 pour 1 avec son fond, en mode sombre comme en mode clair ; un test le vérifie pour toutes les couleurs de `Theme.kt`. La taille du texte s'ajoute à celle d'Android. Les articles ouverts sont notés dans `lus.json` (`Lectures.kt`), les 3 000 derniers au plus.

**Photos.** Chaque fiche a le choix entre les photos de partage (`og:image`) de ses articles utiles. L'IA les regarde, écarte les logos, les visuels passe-partout et les images sans rapport, puis garde la meilleure. Les images minuscules ou qui ne s'affichent pas sont ignorées d'avance. Le journal ne contient que l'adresse de la photo et le nom du site : l'application la charge depuis ce site, affiche son nom et la garde dans son cache. Sans photo de presse, la vignette de la vidéo la remplace, ou une photo libre de Wikimedia Commons sur le thème, puis sur un thème plus large, choisie de la même façon, avec son auteur et sa licence. L'application donne son nom en chargeant les photos, sinon Wikimedia les refuse. Un sujet sans aucune photo laisse sa place au suivant : tous les articles ont une image.

**Vidéos.** La plupart des fiches n'en ont pas. Le robot réunit les vidéos YouTube des articles et celles d'une recherche par sujet (30 derniers jours), et garde celles d'une minute au plus (`DUREE_MAX` dans `youtube.py`) que YouTube permet de lire ailleurs que chez lui. L'IA en retient une seulement si l'événement lui-même a été filmé et que la vidéo montre ces images. L'application la lit dans la fiche avec le lecteur officiel, au format de la vidéo.

**Clé YouTube.** La recherche passe par l'API YouTube Data v3 : gratuite, 100 recherches par jour, une vingtaine par journal. Si YouTube demande de ralentir (réponse 429), le robot attend et réessaie, pendant dix minutes en tout au plus. Les demandes passent une par une. La limite du jour se remet à zéro à 9 h, heure de Paris ; une fois atteinte, seules les vidéos des articles sont encore proposées. Sans clé, le journal se fait sans vidéo. La clé se crée sur `console.cloud.google.com` : nouveau projet, activer « YouTube Data API v3 », puis Identifiants, créer une clé d'API limitée à cette API. Aucune facturation n'est à activer.

**Intelligence artificielle.** Elle n'a accès à aucun outil et ne fait aucune recherche web : elle écrit à partir des articles fournis. Le modèle est `MODELE` dans `ia.py`. Les plafonds sont de 1 $ par jour, tous passages réunis (`PLAFOND_JOUR`), et de 5 $ par mois (`PLAFOND`) : aucune demande n'est envoyée si elle risque d'en dépasser un. Une demande est essayée deux fois au plus, et GitHub arrête un passage au bout de 65 minutes.

## Lancer le robot

Le script tourne sur GitHub Actions. Chaque nuit à 3 h, heure de Paris, le Worker Cloudflare `sentinelle-declencheur` (dossier `declencheur/`) le lance une seule fois, en mode `normal`. Cloudflare compte en heure UTC : le Worker est réveillé à 1 h et à 2 h UTC, et n'agit que s'il est 3 h à Paris, été comme hiver. Si GitHub ne répond pas, il fait trois essais au plus.

Le Worker a besoin d'un secret `GITHUB_JETON` : un jeton GitHub limité à ce dépôt, avec la seule permission « Actions : Read and write ». Il est à remplacer avant son expiration (tableau de bord Cloudflare, Workers, `sentinelle-declencheur`, Settings, Variables and Secrets). Pour mettre le Worker en ligne : `npm run deploy`, depuis `declencheur/`.

Pour un lancement à la main : onglet Actions, « Préparateur », « Run workflow », depuis `main` :

| Mode | Ce qu'il fait | Dépense |
|---|---|---|
| `essai-presse` | vérifie que la presse répond et montre les deux classements bruts | aucune |
| `habitude` | mesure l'écho de chaque pays pour des jours passés (`jours`) | aucune |
| `essai-pcloud` | dépose un petit fichier d'essai | aucune |
| `essai-youtube` | montre les vidéos proposées pour les sujets écrits dans « recherche » | aucune |
| `normal` | prépare et dépose le journal | oui |

Un journal déjà déposé n'est pas refait, sauf si « refaire » est coché. « jours » refait des jours précis, parmi les six derniers (deux ou trois à la fois, pour finir dans le temps permis), du plus ancien au plus récent. Le journal est toujours celui de la veille, de minuit à minuit, heure de Paris.

**Jours ratés.** Un flux RSS ne garde que ses derniers articles. Les titres des flux de la veille sont donc enregistrés dans `donnees/attente/` avant toute demande à l'IA. Si le journal échoue (crédit Claude épuisé, plafond atteint, panne), ce fichier reste, et le passage suivant fait la veille puis tous les jours en attente, du plus récent au plus ancien. Au bout de 25 minutes, aucun autre journal n'est commencé : le reste attend le passage d'après. Un journal rattrapé longtemps après trouve moins d'articles de presse. L'exécution est marquée en échec, et GitHub peut prévenir par courriel. Le robot dépose aussi un index avec une `alerte` (`raison` : `credit`, `plafond` pour le mois, `plafond_jour` ou `panne` ; `jours` : ceux qui attendent), que l'application affiche en haut de l'accueil jusqu'au prochain journal réussi.

## Publier une version de l'application

Augmenter `versionCode` et `versionName` dans `android/app/build.gradle.kts`, envoyer le code sur `main`, puis lancer `outils/publier-apk.sh "Les nouveautés"`. À chaque ouverture, l'application lit la dernière version publiée sur GitHub et la signale si elle est plus récente que la sienne.

## Les fichiers déposés

Un fichier n'est jamais modifié : son nom contient une empreinte de son contenu.

- `index-AAAAMMJJTHHMMSSZ.json` : la liste des journaux. Le plus récent fait foi.
- `AAAA-MM-JJ_journal-EMPREINTE.json` : un journal. `france` et `monde` donnent le classement, sous forme de places dans `fiches`. Dans une fiche, `video` peut être nul ; `journaux` est le nombre de journaux français qui en parlent (« France »), `pays_echo` le nombre d'autres pays (« Monde »).

## Essais sur le PC

Robot, depuis `preparateur/` (Python 3.13) :

```
python -m venv .venv
.venv/Scripts/python -m pip install -e ".[dev]"
.venv/Scripts/python -m pytest -q -W error
```

Application, depuis Git Bash : `outils/compiler.sh`. L'APK est placé dans `android/app/build/`. La compilation se fait dans `~/.compilation/sentinelle`, car les outils Android refusent les accents dans un chemin.
