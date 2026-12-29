# Globe et carte de France

## But

Voir d'un coup d'œil où se passe chaque actualité. « France » et « Monde » s'ouvrent sur une carte ; la liste reste à un bouton, en haut de l'écran.

## Affichage

- **Monde** : la Terre en 3D, vue de l'espace. De jour en mode clair, de nuit avec les lumières des villes en mode sombre. Elle tourne seule, lentement ; le doigt la fait tourner ou l'agrandit ; elle repart un peu après.
- **France** : le même globe, vu de près, avec le pays mis en valeur. La vue reste sur la France ; pour un sujet qui se passe ailleurs, elle recule jusqu'à montrer le lieu, puis revient. Les sujets étrangers se suivent, pour ne quitter la France qu'une fois par tour. Le doigt déplace, agrandit ou recule jusqu'à la Terre entière.
- **Points** : un par sujet qui a un lieu, à la couleur de son genre.
- **Pop-up** : une seule à la fois, reliée à son point : petite photo, lieu, titre, résumé. La toucher ouvre l'article. Toucher un point affiche sa pop-up ; toucher de nouveau des points superposés passe au suivant.
- **Défilement** : chaque sujet reste au moins six secondes, puis vient le moins récemment montré. Sur le globe, seuls les points de la face visible défilent.
- **Sans lieu précis** : la pop-up défile sans point, avec « France » ou « Sans lieu précis ».
- Si les animations du téléphone sont coupées, le globe ne tourne pas seul.
- L'image a la même finesse partout sur la planète, et la même limite d'agrandissement.
- Tout fonctionne sans réseau, sauf les photos.

## Lieu d'un sujet

- L'IA donne la ville et ses coordonnées en écrivant la fiche, sans demande supplémentaire.
- Pour une ville française, geo.api.gouv.fr (service public gratuit) donne la position officielle ; entre communes du même nom, la plus proche de celle de l'IA. Sans réponse, la position de l'IA est gardée.
- Dans l'application, une position hors de son pays est remplacée par le centre du pays. Sans ville, le point va sur le pays, sauf pour la France dans la liste « France ».
- Les anciens journaux n'ont que le pays.

## Classement de « Monde »

Les recherches de chaque pays sont divisées par son nombre d'internautes qui utilisent le moteur lu : habitants × part d'internautes (Union internationale des télécommunications) × part de Google, ou de Baidu en Chine (StatCounter). Une carte affiche « recherches / million d'internautes » ; un ancien journal garde « million d'hab. ».

## Technique

- Globe : OpenGL ES 3, dessiné par l'application, sans bibliothèque ni clé.
- Images : NASA (Blue Marble, Black Marble) ; frontières : Natural Earth. Libres de droits, fabriquées par `outils/images-terre.py`.
