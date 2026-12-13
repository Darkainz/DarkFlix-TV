# Plan du projet LiliWatch

## Objectif

LiliWatch est une application Android TV native destinée à rechercher des œuvres, afficher leurs fiches, saisons et épisodes, puis lancer les lectures autorisées sans faire de l’application un proxy ni un serveur vidéo.

## Progression

### Étape 1 — Prototype interface

Statut : terminée

- Interface sombre Android TV
- Accueil, recherche, fiche, saisons, épisodes
- Sélection de lecteur simulée
- Navigation D-pad, OK, Retour et focus visible
- Direction visuelle proche de la maquette fournie
- Optimisations du rendu et des animations
- Les animes fictifs ont été retirés des écrans de production; l’accueil est vide jusqu’à une recherche réelle

### Étape 2 — Tests complets sur TCL

Statut : en cours — recherche, fiche, VF et épisodes vérifiés sur TCL; contrôles Media3 testés sur un flux HLS multi-qualités, mais parcours lecteur Anime-Sama et rendu vidéo réel encore à confirmer

- Parcours Accueil → Recherche → Fiche
- Parcours Fiche → Saisons → Épisodes
- Parcours Épisode → Lecteur
- Vérification du focus et des touches TV
- Vérification des états de chargement et d’erreur
- Parcours One Piece réel : recherche, fiche, changement VF et liste d’épisodes vérifiés sur TCL
- Test TCL du lecteur Media3 avec un HLS de test public : Pause, Vivid, choix d’une piste 720p et affichage position/durée vérifiés
- La fiche Anime-Sama n’ayant pas chargé pendant le test, le parcours d’un épisode réel jusqu’au lecteur reste à refaire

Critère de sortie :

- Aucun crash sur un parcours complet
- Tous les éléments essentiels sont accessibles au D-pad
- Les écrans restent lisibles sur une TV 1920 × 1080
- Les erreurs ne bloquent pas la navigation

### Étape 3 — Métadonnées et catalogue réel

Statut : moteur Kitsu → Anime-Sama implémenté et testé unitairement; validation TV restante

- Provider Kitsu préparé
- Recherche avec alias courants (par ex. JJK, DBZ) sans remplacer le catalogue de référence
- Affiches d’anime et miniatures d’épisode enrichies par Kitsu; ces données ne créent jamais de saisons ou d’épisodes
- Miniatures d’épisodes avec repli Kitsu → image fixe TMDB → affiche catalogue Anime-Sama; les images TMDB sont associées uniquement après correspondance exacte du titre
- TMDB activable par jeton API Read Access configuré hors dépôt; sans jeton, les sources Kitsu et Anime-Sama restent utilisables
- Images Kitsu de taille `large` privilégiées pour limiter le poids et le délai de chargement
- États de chargement animés sur la recherche, la fiche, les saisons/épisodes, les miniatures et les lecteurs
- Commande lecture/pause recentrée, redimensionnée et symétrique même en l’absence d’épisode précédent/suivant
- Kitsu identifie les œuvres et leurs titres alternatifs avant toute requête Anime-Sama; aucun résultat Kitsu n’est réputé disponible sans confirmation du catalogue
- Normalisation Unicode des titres et score de similarité; slugs et URLs proviennent des liens Anime-Sama réellement retournés
- Résultats Kitsu visibles pendant la vérification; état distinct pour vérification en cours, disponibilité confirmée, absence d’épisodes et erreur
- Vérification Anime-Sama plafonnée aux trois meilleures correspondances; cadence de trois secondes par requête préservée
- Debounce de 350 ms, annulation d’une saisie remplacée, déduplication des requêtes identiques et cache Room expirant pour les succès et les absences
- Correspondance Kitsu resserrée pour éviter qu’un titre partageant un seul mot fournisse une fausse affiche
- Affiches Kitsu en résolution originale; icône « introuvable » si l’affiche ou la miniature manque ou échoue
- Résumés du catalogue privilégiés; Kitsu ne fournit pas de résumé français dans la réponse API vérifiée
- Correspondance des saisons Kitsu stricte : une entrée au titre secondaire ne devient pas artificiellement la saison 1
- Fiche complète consultable dans une fenêtre défilante
- Provider HTML Anime-Sama préparé
- Recherche publique Anime-Sama fonctionnelle
- Fiches, saisons, langues et épisodes Anime-Sama parsés depuis les déclarations et liens réellement présents
- Sélecteur de langue alimenté par des liens de version réels; les saisons de remplacement sont filtrées par la langue effectivement retournée
- Cache des métadonnées via Room
- Les erreurs réseau de recherche et de fiche sont affichées au lieu de terminer l’application
- L’API TMDB des détails de saisons enrichit les miniatures uniquement si le jeton Read Access est configuré; le jeton injecté dans l’APK est extractible et doit être restreint, ou remplacé par un proxy serveur avant une diffusion publique
- Aucun titre, saison, année, résumé ou durée fictifs ne doit compléter une fiche réelle
- Les titres Kitsu identifient les œuvres mais ne déterminent jamais les saisons/épisodes Anime-Sama disponibles
- La recherche accepte deux caractères minimum; les erreurs réseau ne sont pas mises en cache comme des absences

Critères de sortie :

- Un épisode appartient bien à une saison réellement retournée
- Les scans ne sont pas affichés comme des épisodes anime
- Les films, OAV, VF, VOSTFR et autres langues sont séparés
- Le changement VF/VOSTFR ne fabrique pas d’URL et ne conserve pas les saisons d’une autre langue
- Les données manquantes restent inconnues et sont affichées comme telles
- Les miniatures sont essayées dans l’ordre des sources; l’affiche Anime-Sama peut servir de dernier recours visuel mais n’est pas présentée comme une image fixe propre à l’épisode
- Les images d’épisode TMDB ne sont utilisées qu’avec une correspondance exacte de titre et un numéro de saison confirmé

### Étape 4 — Catalogue autorisé complet

Statut : bloqué jusqu’à confirmation technique finale

- Connecteur HTML officiel autorisé
- Gestion centralisée des requêtes
- Une seule requête active
- Délai minimum de 3 secondes entre deux requêtes
- Cache de titres/synopsis : 24 heures
- Cache de fiches : 24 heures
- Cache de saisons/épisodes : 8 heures
- Cache d’affiches : 14 jours
- Délai total maximal par requête et état d’erreur visible

Critères de sortie :

- Aucun endpoint JSON ou HTML non autorisé
- Aucun contournement CAPTCHA, DRM ou anti-bot
- Aucun stockage massif ou déclenchement automatique répétitif
- Actualisation manuelle uniquement

### Étape 5 — Bibliothèque locale

Statut : terminé

- Favoris Room
- Historique Room
- Écrans Ma liste et Historique
- Reprise de navigation

À poursuivre :

- Nettoyage des anciennes entrées
- Gestion des doublons
- Synchronisation des affiches locales

### Étape 6 — Lecture intégrée

Statut : interface Stitch intégrée; parcours sur flux réel et focus D-pad du panneau restent à valider

- Media3 / ExoPlayer ajouté
- WebView alternative conservée
- Résolution des références de lecteur Anime-Sama préparée
- Aucun flux réel enregistré en base
- Aucun fichier vidéo téléchargé ou hébergé
- Commandes -10 s, +30 s, pause et reprise disponibles dans le player Media3
- Détection des pistes vidéo prises en charge par le flux Media3
- Sélection Auto ou d’une résolution réellement présente dans les pistes du flux
- Interface Media3 alignée sur Stitch : vidéo plein écran, scrims, identité de l’épisode, barre temporelle et transport centré
- Panneau de réglages latéral adaptatif : vitesse, qualité réelle, piste audio seulement si plusieurs pistes existent, et Vivid
- Saut précédent/suivant relié au parcours de sélection d’un lecteur pour les épisodes réellement voisins
- États de buffering, pause, fin et erreur intégrés au même langage visuel
- Animation de chargement partagée pour recherche, fiche, liste de lecteurs, saisons/épisodes, images et pages WebView; reprise possible après erreur de chargement des épisodes
- Commande centrale lecture/pause de taille réduite et strictement centrée; emplacements symétriques maintenus pour les épisodes adjacents absents
- Aucune option de sous-titres (ils sont incrustés dans la vidéo); pas de saut d’intro sans marqueurs de temps de catalogue
- La route Media3 conserve l’URL résolue par le provider; aucune URL de lecture remplacée ou simulée
- Mode Vivid local non destructif
- Barre de progression affichant la position courante et la durée totale
- WebView avec message si la page reste vide ou ne charge pas
- Les touches D-pad sont transmises au player Web; les contrôles du player restent responsables de sa lecture
- Une iframe cross-origin ne peut pas être pilotée par le JavaScript de la page parente
- Sélection des langues et résolution des lecteurs non encore validées de bout en bout
- Lecture Media3 démarrée automatiquement à l’ouverture du lecteur
- Curseur de progression visible
- Animation de chargement pendant le buffering
- Bouton Rejouer à la fin
- Aucun curseur de lecture personnalisé affiché
- Autoplay Media3 activé dès la préparation
- Tentative d’autoplay WebView uniquement sur les pages qui le permettent; non garantie
- Sur TCL, Pause, Vivid et sélection de qualité ont été actionnés au D-pad sur un HLS multi-qualités; la barre affiche position et durée
- Le parcours depuis un épisode Anime-Sama reste bloqué par une erreur réseau de fiche
- Sur cette itération, le build et l’installation TV ont réussi, mais le provider de lecteurs n’a pas retourné de lecteurs pendant le smoke test; l’interface Media3 n’a donc pas pu être inspectée sur un flux réel
- Les captures ADB du test HLS ont une zone vidéo noire; elles ne permettent pas de confirmer si le rendu des images est visible à l’écran ou seulement absent de la capture

Critères de sortie :

- MP4 direct lisible avec Media3
- Iframe autorisée lisible avec WebView
- Pause, reprise, avance/recul, plein écran et Retour testés
- D-pad testé sur les commandes, timeline et réglages avec un flux réel accessible
- Réglages vitesse, audio multi-pistes et qualité testés uniquement quand le flux fournit les options correspondantes
- Erreur réseau affichée avec possibilité de choix d’un autre lecteur
- Pas d’URL sensible dans les logs
- Validation sur une source de test libre/autorisée avant toute activation d’un lecteur tiers

## Priorités

1. Stabiliser les erreurs réseau et les crashs
2. Valider les flux réellement autorisés
3. Ajouter uniquement les données réelles confirmées
4. Poursuivre la stabilité Android TV
5. Améliorer ensuite l’aspect graphique

## Règle pour chaque modification

Toute modification doit être accompagnée de :

- Plan : ce qui est changé et pourquoi
- Risques : impact technique, réseau, légal, performance ou navigation
- Tests : validation automatisée, build, capture et test TCL
- Retour : résultat obtenu ou point encore à valider
