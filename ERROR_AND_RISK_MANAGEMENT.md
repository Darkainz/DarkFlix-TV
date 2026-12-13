# Gestion des erreurs et des risques

## Principe

Une erreur réseau ou une donnée manquante ne doit jamais faire quitter LiliWatch ni remplacer silencieusement une donnée réelle par une donnée fictive.

## Gestion des erreurs

### Erreurs réseau

- Timeout de connexion : 10 secondes maximum
- Timeout de lecture : 10 secondes maximum
- Timeout total d’appel : 15 secondes maximum
- Une seule requête HTTP active
- Délai de 3 secondes entre deux requêtes Anime-Sama
- Fallback vers le cache ou les données locales
- Message compréhensible sur l’écran concerné
- Bouton ou action de nouvel essai uniquement après autorisation utilisateur

### Erreurs de parsing

- Tout sélecteur HTML peut échouer
- Tous les résultats doivent être filtrés avant création d’un objet Anime
- Les URL sont vérifiées avec l’hôte exact autorisé
- Les champs absents restent `null` ou gardent une valeur locale sûre
- Les saisons ne sont pas inventées
- Les épisodes manquants ne sont pas inventés
- Les scans ne sont jamais considérés comme des épisodes
- Les saisons sont extraites des déclarations catalogue `panneauAnime(...)`; les URL de version proviennent des liens de langue réels
- Après un changement de langue, seules les saisons dont l’URL retournée confirme cette langue sont conservées
- Kitsu identifie d’abord les titres canoniques et alternatifs; il ne constitue jamais une preuve de disponibilité Anime-Sama
- Normaliser les titres sans perdre les caractères non latins; ne jamais fabriquer un slug ou une URL Anime-Sama
- Tout résultat Kitsu non vérifié doit rester visuellement distinct et non ouvrable jusqu’à confirmation Anime-Sama
- Un titre secondaire Kitsu peut guider la recherche, mais ne sert jamais de preuve de saison ou d’épisode
- Le synopsis Kitsu testé n’est pas localisé en français; ne pas le présenter comme une traduction française
- Les résultats ne sont annoncés disponibles qu’après confirmation de références d’épisodes réelles; les fiches scan-only restent exclues
- Le cache Room distingue réponses Kitsu, correspondances Anime-Sama vérifiées et absences expirables; ne jamais convertir une erreur réseau en résultat absent
- Debounce de 350 ms, annulation et déduplication des recherches; garder la cadence Anime-Sama de trois secondes et borner les détails vérifiés
- La recherche accepte deux caractères minimum; éviter les appels répétés sur les variantes de titre
- Les miniatures TMDB sont liées par correspondance exacte de titre, saison catalogue et numéro d’épisode; une recherche ambiguë ne doit pas fournir une image
- Sans jeton TMDB, garder le repli Kitsu puis l’affiche catalogue Anime-Sama; ne pas bloquer l’affichage de la liste
- L’affiche catalogue Anime-Sama est un dernier recours de série, pas une capture d’épisode; conserver l’icône « miniature introuvable » si aucune source ne répond
- Le jeton Read Access est chargé depuis `local.properties` (`tmdb.readAccessToken`) ou `TMDB_READ_ACCESS_TOKEN`; il est inclus dans l’APK Android et n’est donc pas un secret de production

### Erreurs Room

- La migration de base doit être testée depuis la version précédente
- Toute nouvelle table/colonne nécessite une migration SQL explicite
- Les valeurs primaires doivent respecter SQLite
- Les accès Room se font hors du thread principal
- Un cache invalide est ignoré, jamais utilisé comme vérité catalogue

### Erreurs Media3

- Afficher une erreur si le MP4 échoue
- Tester un autre lecteur disponible
- Garder l’URL provenant du provider existant; l’UI ne doit pas introduire d’URL de lecture par défaut ou de remplacement
- Ne pas conserver l’URL dans l’historique
- Ne pas journaliser l’URL complète
- Ne pas télécharger ou mettre en cache le fichier vidéo
- Garder WebView comme solution de secours jusqu’à validation de Media3
- Ne proposer que les résolutions présentes dans les pistes vidéo prises en charge; Auto retire la surcharge de sélection
- Afficher la position courante et la durée totale; distinguer un flux à piste unique d’un flux avec plusieurs qualités
- N’afficher les choix de qualité et de piste audio que s’ils sont fournis par les pistes Media3 du flux
- Ne pas afficher d’options de sous-titres, le texte étant incrusté dans la vidéo
- Ne proposer le passage à l’épisode précédent/suivant que pour un épisode voisin présent dans la saison catalogue
- Ne pas afficher de commande de saut d’intro sans marqueur de temps confirmé
- Confirmer le rendu réel sur l’écran TV : une capture ADB noire ne permet pas de distinguer une limite de capture SurfaceView d’une vidéo non rendue

### Erreurs de navigation

- Toutes les actions TV doivent respecter D-pad, OK, Retour
- Aucun élément ne doit capturer seul toute la bannière
- Les écrans restent accessibles au clavier/back de la TV
- Les écrans avec données en chargement gardent un focus stable

## Registre des risques

| Risque | Probabilité | Impact | Mesure |
|---|---|---|---|
| Changement HTML Anime-Sama | Élevée | Élevé | Parsing tolérant, sélecteurs isolés, test sur plusieurs fiches |
| Jeton ou URL temporaire | Moyenne | Élevé | Résolution à la demande, aucune URL stockée |
| Recherche ou fiche interrompue par une erreur réseau/JSON | Moyenne | Élevé | Capturer l’erreur à la frontière UI, annuler proprement, délai total HTTP et message de reprise |
| Crash sur migration Room | Faible après correction | Élevé | Migration versionnée et test depuis une ancienne base |
| Flux tiers incompatible | Élevée | Élevé | Fallback WebView, Media3 seulement après test |
| Lags Android TV | Moyenne | Élevé | LazyList, peu d’animations, affiches statiques |
| Données fictives confondues avec données réelles | Faible | Élevé | Démonstrations retirées du runtime; champs absents restent vides |
| Dépassement du périmètre légal | Faible | Critique | Aucun contournement, aucun téléchargement, aucune copie |
| Lecture non autorisée | Faible | Critique | Sources uniquement explicitement autorisées |
| URL sensible dans les logs | Moyenne | Élevé | Logs sans jeton, référence ou URL complète |
| Page WebView noire ou blanche | Élevée | Élevé | Distinguer une page non chargée d’un lecteur visible dans une iframe; proposer un autre lecteur uniquement si la page est vide ou échoue |
| Résolution différente du flux | Élevée | Moyen | Options compatibles avec les pistes Media3 disponibles |
| Tiroir de réglages impossible à parcourir ou fermer à la télécommande | Moyenne | Élevé | Focus initial explicite, Retour ferme d’abord le tiroir, options et boutons avec état focus visible; valider sur TV |
| Option audio/qualité non supportée par un flux | Moyenne | Moyen | Construire les choix uniquement depuis les pistes compatibles de Media3 et garder Auto disponible |
| Capture ADB noire sur le lecteur | Moyenne | Élevé | Vérifier les images sur la TV; ne pas considérer une capture noire comme preuve suffisante de lecture visible |
| Langue VF/VOSTFR non disponible ou repliée vers une autre version | Moyenne | Élevé | Utiliser le lien de langue publié; filtrer les saisons selon la langue de leur URL et signaler l’absence de saison correspondante |
| Alias de recherche trop large ou métadonnée Kitsu mal associée | Moyenne | Élevé | Garder le catalogue comme source de vérité; correspondance stricte des saisons et tests des saisons manquantes |
| Vérification des pages catalogue ralentit la recherche | Moyenne | Moyen | Kitsu d’abord, debounce de 350 ms, trois fiches Anime-Sama maximum par recherche, cadence réglementaire et cache Room expirant |
| Miniature absente ou URL d’image non disponible | Élevée | Faible | Afficher un pictogramme « introuvable » explicite; ne jamais substituer l’image d’un autre anime |
| Jeton TMDB absent/invalide ou correspondance titre/saison divergente | Moyenne | Moyen | Repli Kitsu/Anime-Sama, rapprochement exact seulement, ne jamais créer de vignette arbitraire |
| Jeton TMDB extractible d’un APK client | Élevée si intégré | Élevé | Ne pas committer le jeton, limiter ses permissions/usage et migrer vers un proxy serveur avant diffusion publique |
| Animations de chargement pénalisant une TV peu puissante | Faible | Moyen | Animer uniquement les états actifs, utiliser une animation simple et arrêter dès la réponse |
| Affiche de série Anime-Sama confondue avec un still d’épisode | Moyenne | Faible | Utiliser l’affiche uniquement en dernier recours visuel; garder la provenance/fallback explicite et ne pas la présenter comme still |
| Synopsis Kitsu affiché dans une langue inattendue | Moyenne | Moyen | Préférer le synopsis catalogue; signaler l’indisponibilité française plutôt que prétendre traduire |
| Vidéo prête mais non lancée | Moyenne | Élevé | `playWhenReady = true` dès la préparation Media3 |
| Curseur absent ou non visible | Moyenne | Moyen | Barre continue avec position et durée |
| Buffering sans feedback | Moyenne | Moyen | Loader animé et message de chargement |
| Bouton Play imposé par l’hébergeur iframe | Élevée | Élevé | Autoplay WebView quand autorisé; fallback via choix d’un autre lecteur |
| Contrôles iframe bloqués par cross-origin | Élevée | Élevé | Ne pas injecter de commandes parent dans une iframe tierce; transmettre les touches au player Web et réserver les contrôles LiliWatch à Media3 |
| Stremio reste au premier plan pendant les tests | Moyenne | Moyen | Relancer LiliWatch depuis son launcher et vérifier le mFocusedApp |
| Curseur visible dans le player | Faible | Moyen | Curseur personnalisé supprimé; lecture automatique directe |

## Tests obligatoires

Avant chaque modification :

- Compilation Gradle du module app
- Vérification des imports et des routes Navigation 3
- Vérification des migrations Room
- Test des états chargement, vide, erreur et succès
- Vérifier le repli d’image Kitsu → TMDB → Anime-Sama et l’icône si toutes les sources échouent
- Vérifier que les états asynchrones présentent un indicateur animé et qu’une erreur de saison permet un nouvel essai

Après chaque modification :

- Installation APK sur la TCL
- Test démarrage
- Test D-pad
- Test Retour
- Capture des écrans modifiés
- Vérification des logs crash

## Format obligatoire pour les prochaines modifications

Chaque réponse de modification doit contenir :

1. Plan : fichiers concernés et comportement visé
2. Risques : impacts identifiés et mesures prises
3. Tests : compilation, APK, captures, navigation TCL
