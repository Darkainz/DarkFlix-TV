# Choix intelligent des sources : étude et proposition

Statut : **proposition, à valider**. Aucun code n'a été modifié. Base : `main` à `93a85d6` (0.3.8).
Établi par lecture du code ; rien n'a été exécuté sur un appareil ni demandé aux fournisseurs.

## Objectif

Une seule entrée par fournisseur au lieu d'une longue liste de lecteurs, un choix automatique
déterministe et explicable, et un changement de fournisseur, de serveur ou de lecteur sans quitter
la lecture. Aucun fournisseur n'est retiré ; Anime-Sama reste activé par défaut.

Trois notions à garder séparées :

- **Fournisseur** : Movix, BingeBang, StreamBert, Anime-Sama, Jellyfin, Internet Archive.
- **Serveur** : l'hébergeur d'un flux. Chez BingeBang, la liste n'existe qu'à l'intérieur de sa page.
- **Lecteur** : natif, natif après capture de la page, ou page web affichée.

## L'existant

| Fournisseur | Ce qu'il rend aujourd'hui | Connu avant lecture |
|---|---|---|
| Movix | des dizaines d'entrées (catalogue × serveur) | langue et qualité parfois, d'après l'amont ou le nom du fichier |
| Anime-Sama | jusqu'à 8 lecteurs par version | langue ; pas de qualité |
| StreamBert | 10 routes, les indisponibles avec leur raison | langue supposée d'après le catalogue ; pas de qualité |
| BingeBang | 1 page « Multi-serveurs » | rien |
| Jellyfin | direct et transcodé par version | qualité et sous-titres ; pas la langue |
| Internet Archive | jusqu'à 3 fichiers | hauteurs réelles |

- `StreamSource` n'a ni champ serveur ni champ lecteur : ces notions vivent dans les libellés.
- Le classement de « Lecture auto » (`SourceRanking`) existe et teste les liens avec des limites
  (10 pages vérifiées, 6 résolutions). Il ne dit pas pourquoi il a choisi.
- La mémoire de fiabilité (`SourceMemory`) est rangée sous `fournisseur|libellé`, tous titres confondus.
- Le changement de source dans le lecteur existe sur Windows. Sur Android, il renvoie à la liste.

### Défauts trouvés en passant (à corriger avec la fonctionnalité)

1. Le lecteur natif passe avant la langue : un VOSTFR natif est préféré à toutes les VF en page web.
2. Choisir une piste audio dans le lecteur change la préférence de langue pour **tous** les titres.
3. La liste des solutions de secours est figée au lancement ; après l'épisode suivant automatique,
   elle peut ne contenir qu'un fournisseur.
4. Après « Recommencer », puis « changer de source » sur Android, la lecture peut repartir de zéro.
5. La chaîne de secours n'a pas de nombre maximal d'essais et passe d'un fournisseur à l'autre.
6. La mémoire confond les versions VF et VOSTFR d'un même libellé.

## Approches

| | Contenu | Avantage | Limite |
|---|---|---|---|
| A. Affichage seul | une carte par fournisseur avec le classement actuel | petit, peu risqué | garde les défauts 1 à 6 ; choix non expliqué |
| **B. Cœur partagé** (recommandée) | champs fournisseur/serveur/lecteur, sélection pure et expliquée, liste vivante partagée avec le lecteur | un seul comportement TV, mobile, tablette et PC ; testable | plus long, en 4 PR |
| C. Tout sonder d'avance | B, plus une résolution de chaque lecteur avant le choix | choix mieux informé | des dizaines de requêtes : exclu par la demande |

## Proposition (approche B)

### Affichage
Une carte par fournisseur : son état (recherche, prêt, rien trouvé, en échec, tout indisponible),
la langue et la qualité **connues** du meilleur candidat, et « Voir tous les lecteurs » pour la liste
complète actuelle.

### Choix automatique dans un fournisseur
Critères appliqués dans cet ordre, le premier qui départage gagne :

1. disponible et compatible avec l'appareil (pas de DASH sur Windows) ;
2. pas en échec récent ;
3. langue demandée ;
4. lecteur natif avant page web ;
5. qualité connue la plus proche du maximum réglé ;
6. a déjà fonctionné ;
7. ordre stable par nom, indépendant de l'ordre d'arrivée.

Une langue ou une qualité inconnue reste « inconnue » : aucun score inventé. Le critère décisif est
affiché (« VF », « a déjà fonctionné »). Un seul candidat est résolu à la fois, 3 essais au plus chez
le même fournisseur, puis l'app propose de changer de fournisseur au lieu de le faire seule.

### Changement pendant la lecture
Un panneau dans le lecteur, sur toutes les plateformes : Fournisseur, puis Serveur (seulement s'il est
connu), puis Lecteur. La position, la langue audio, les sous-titres et la qualité voyagent avec la
session, sans modifier les réglages généraux. Quand le nouveau lecteur ne peut pas reprendre un choix,
l'app le dit. La durée est comparée avant de reprendre la position.

Les vérifications « humain » restent à la main de l'utilisateur, et l'attente n'est pas comptée
comme un échec.

### Compatibilité

| | Lecteur natif | Page web |
|---|---|---|
| Android TV, mobile, tablette | position, audio, sous-titres, qualité | position ; serveur et qualité si la page les annonce |
| Windows | position, sous-titres ; audio et qualité à vérifier | position ; le reste non garanti |

## Découpage

1. Sélection partagée et tests (ex æquo, inconnues, langue, mémoire, ordre d'arrivée), défauts 1, 5, 6.
2. Une carte par fournisseur, Android et Windows.
3. Panneau de changement sur Android TV, mobile et tablette, défauts 2, 3, 4.
4. Même panneau sur Windows.

## Risques et limites

- Changer la clé de mémoire fait perdre l'historique, sauf reprise de l'ancienne clé en secours.
- La qualité et la langue restent souvent inconnues avant lecture pour les pages web.
- Les serveurs de BingeBang ne sont connus qu'une fois sa page chargée.
- Le changement de piste audio BingeBang n'est pas validé sur un appareil réel.
- Garder la position entre fournisseurs suppose le même montage et le même numéro d'épisode.

## Laissé au réalisateur

Noms des champs et des types, forme exacte du panneau par plateforme, migration de la mémoire.
