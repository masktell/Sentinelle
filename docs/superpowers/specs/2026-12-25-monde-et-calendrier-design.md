# « Monde » plus pertinent et calendrier des journaux

## But

- « Monde » apprend au lecteur ce qui s'est passé d'important dans les autres pays et qui n'est pas dans sa liste France.
- Le lecteur revient à n'importe quel journal passé.

## Monde

Source : les recherches Google Trends de tous les pays disponibles.

1. **Repérage.** Les recherches les plus fréquentes de chaque pays sont soumises à l'IA avec leurs recherches liées, y compris celles qui ressortent dans un seul pays. Elle garde celles qui peuvent correspondre à un fait important. Dans le doute, elle garde.
2. **Regroupement.** Les recherches gardées rejoignent celles de la France dans le regroupement par événement.
3. **Importance.** Après lecture des articles, chaque fiche reçoit une note :
   - 3, majeur : guerre, catastrophe, attentat, changement de pouvoir, décision qui touche des millions de personnes ;
   - 2, important : fait marquant pour tout un pays, mort d'une figure mondiale, découverte, finale mondiale ;
   - 1, secondaire : match ordinaire, vie des célébrités, sortie de film ou de série, fait divers local, météo ordinaire.
4. **Classement.** Seules les notes 2 et 3 entrent dans « Monde ». Ordre : la note, puis le nombre de pays, puis le nombre de recherches.
5. **Pas de répétition.** Un événement présent dans la liste France n'est pas dans « Monde ».
6. **Dix fiches au plus.** S'il y a moins de sujets importants, la liste est plus courte.

La liste France ne change pas : ni son classement, ni la place du sport.

Sur la carte, le nombre de pays est remplacé par leur nom : « Brésil », ou « Brésil et 3 autres pays ».

Limite : un fait grave que personne n'a cherché sur Google reste absent.

## Calendrier

- Toucher la date en haut de l'accueil ouvre un calendrier par mois, placé sur le jour affiché.
- Un jour qui a un journal se touche et s'ouvre ; les autres sont grisés.
- Les flèches ‹ › restent.
- Tous les journaux sont gardés sur le téléphone. L'application n'ouvre que celui qu'elle affiche, pour rester rapide.
- Le premier journal est celui du 23 décembre 2026.

## Jours ratés

- Les recherches de la veille sont enregistrées dès leur relevé, avant toute demande à l'IA.
- Si le crédit Claude est épuisé, ou en cas de panne, le jour reste en attente.
- Au passage suivant, le robot fait la veille puis tous les jours en attente.

## Contraintes

- Aucune recherche web payante ; plafond de 5 $ par mois inchangé.
- Le format des journaux reste lisible par la version 0.4, et les anciens journaux restent lisibles.
- Une panne du repérage n'empêche pas la liste France de paraître.

## Vérification

- Tests du robot : repérage, notes, absence de répétition avec la France, liste courte.
- Tests de l'application : jours grisés, ouverture d'un jour ancien, plus de 60 journaux gardés.
- Un journal réel relu en entier, avec son coût, puis un essai de l'application sur le téléphone avant de publier la version 0.5.
