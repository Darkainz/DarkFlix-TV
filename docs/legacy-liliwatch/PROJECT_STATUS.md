# LiliWatch project status

Updated: December 13, 2026

## Miniatures, chargements et commandes — implémentés

- Les miniatures tentent les images Kitsu, puis les stills TMDB, puis l’image catalogue Anime-Sama; chaque échec d’image passe à la source suivante. L’icône « Miniature introuvable » reste le dernier état.
- La source TMDB recherche uniquement un titre correspondant exactement (titre normalisé ou titre alternatif), puis récupère les stills de la saison confirmée. L’identifiant de série et les images de saison sont mis en cache pendant la session.
- Les images Kitsu `large` sont préférées aux originaux pour réduire le volume téléchargé.
- Le jeton TMDB est absent de la configuration de cette machine; l’appel TMDB est donc désactivé jusqu’à configuration de `tmdb.readAccessToken` dans `local.properties` ou de la variable Gradle `TMDB_READ_ACCESS_TOKEN`. Aucun jeton n’est inclus dans le dépôt.
- Le jeton client est extractible depuis un APK Android : restreindre son usage et préférer un proxy serveur avant une diffusion publique.
- Indicateurs animés ajoutés aux chargements de recherche, fiche, miniatures, saisons/épisodes, lecteur WebView et choix de lecteur. Une erreur de chargement de saison permet de réessayer.
- Le contrôle lecture/pause est plus compact et centré de façon stable; les boutons précédent/suivant absents ne décalent plus le centre. La barre d’icônes a un padding nul pour éviter les cadres/surfaces surdimensionnés.
- L’attribution TMDB officielle est visible dans les réglages. L’affiche Anime-Sama de série reste un fallback visuel, pas un still d’épisode.

## Vérification de cette itération

- `:app:testDebugUnitTest :app:assembleDebug` : réussi.
- Tests TMDB ajoutés pour la correspondance exacte de titres et le filtrage des chemins d’images non valides.
- APK installé sur la Smart TV (`192.168.137.196:5555`); `MainActivity` est restée au premier plan sans crash observé.
- Validation visuelle détaillée des nouvelles miniatures et de la commande Media3 non effectuée; les vraies images TMDB ne peuvent pas être vérifiées sans jeton configuré.

## Lecteur Media3 — UI Stitch implémentée, parcours réel à revalider

- Remplacement de la rangée de boutons générique par un lecteur cinéma plein écran : scrims haut/bas, en-tête anime/saison/épisode, timeline avec temps courant/durée et commandes de transport au centre.
- Panneau de réglages latéral animé et adapté à la largeur : vitesses Media3, qualité issue des pistes vidéo réelles, sélection audio uniquement si plusieurs pistes compatibles sont disponibles, et Vivid.
- Les boutons épisode précédent/suivant apparaissent quand l’épisode voisin existe dans la saison chargée; ils ouvrent son parcours normal de sélection de lecteur.
- États de buffering, pause, fin de lecture et erreur/retry traités dans le même style.
- Aucune commande ou option de sous-titres ajoutée (incrustés dans le flux). Aucun bouton « skip intro » sans marqueurs de temps vérifiés.
- La route transmet les métadonnées de l’épisode, sans remplacer le backend ni l’URL résolue.

## Vérification de l’UI lecteur

- `:app:testDebugUnitTest :app:assembleDebug` : réussi.
- APK installé sur la Smart TV (`192.168.137.196:5555`) et application ouverte sans crash observé.
- Le smoke test a atteint le choix de lecteur pour un épisode réel, mais le provider a renvoyé « Impossible de charger les lecteurs »; aucun flux réel n’était disponible pour inspecter les contrôles Media3 ou le panneau sur la TV.
- Compatibilité phone et navigation D-pad dans le tiroir restent à valider sur appareil; pas de rendu vidéo réel revendiqué pour cette itération.

## Recherche et miniatures — implémenté et testé sur Smart TV

- Kitsu identifie d’abord les titres canoniques, alternatifs, japonais et abrégés; Kitsu ne prouve jamais la disponibilité Anime-Sama.
- Les candidats Kitsu sont affichés pendant la vérification Anime-Sama; seuls les candidats dont la fiche confirme des épisodes catalogue peuvent ouvrir une fiche de lecture.
- La saisie est temporisée de 350 ms, accepte deux caractères et annule la recherche précédente; les appels Kitsu sont annulables et les requêtes identiques sont dédupliquées.
- La comparaison de titres normalise accents, casse et ponctuation tout en conservant les écritures non latines; les URLs et slugs confirmés proviennent exclusivement des résultats Anime-Sama.
- Le cache Room conserve les recherches Kitsu avec expiration courte des absences, ainsi que les correspondances Anime-Sama vérifiées avec titre, identifiant Kitsu, slug, URL, état et date de vérification.
- La vérification Anime-Sama est limitée aux trois meilleurs résultats concordants; son délai minimal de trois secondes par requête est conservé.
- Kitsu ne peut plus fournir l’affiche d’un titre sur la base d’un seul mot commun. Les images d’affiche et d’épisode privilégient la résolution originale.
- Les affiches/miniatures absentes ou en erreur affichent une icône « introuvable » au lieu d’une illustration fictive ou d’un emplacement vide.
- La recherche d’épisodes Kitsu est conservée à la demande de la saison sélectionnée; les miniatures sont jointes par numéro d’épisode.

## Refonte Kitsu → Anime-Sama — implémentée, validation TV restante

- Tests unitaires ciblés de normalisation, alias/titres alternatifs, ambiguïté, cache et expiration, déduplication, annulation et erreurs réseau : réussis.
- `:app:testDebugUnitTest :app:assembleDebug` : réussi.
- L’APK a été construit, mais la recherche réelle sur Smart TV n’a pas encore été retestée après cette refonte.
- Sauvegarde complète avant implémentation : `C:\Users\Shadow\Documents\LiliWatch-backup-20261213-0707` (2 473 fichiers; `.git` inclus).

## Vérification de cette itération

- `:app:testDebugUnitTest :app:assembleDebug` : réussi.
- APK installé sur la Smart TV connectée via ADB (`192.168.137.196:5555`); application ouverte sans crash observé.
- Recherche `JJK` testée sur la TV : un résultat Jujutsu Kaisen avec affiche correcte.
- Captures avant/après enregistrées dans le dossier de session; la navigation fiche/épisodes et le chargement de vraies miniatures d’épisodes restent à vérifier séparément.

## Recherche et métadonnées — implémenté, validation sur TCL restante

- Ajout d’alias pour les abréviations courantes (dont `jjk` et `dbz`) avant la recherche catalogue.
- Kitsu enrichit l’affiche et les miniatures; les saisons et épisodes restent ceux réellement renvoyés par le catalogue.
- La bio complète est consultable dans une fenêtre défilante. La bio du catalogue est prioritaire; le synopsis Kitsu observé reste anglais, même avec la préférence française.
- Les saisons catalogue conservent leurs numéros d’origine; les emplacements d’épisodes vides et les scans sont ignorés sans renuméroter les épisodes valides.
- Corrigé un faux positif où un titre Kitsu secondaire sans numéro aurait pu être associé à la saison 1.

## Vérification de cette itération

- `:app:testDebugUnitTest :app:assembleDebug` : réussi.
- Les tests couvrent les alias, les saisons 2/3 et le film sans inventer la saison 1, les emplacements vides et les données image Kitsu.
- APK debug construit. Installation et validation de `jjk`, `dbz`, affiches, bio et saisons réelles sur TCL restent à effectuer.

## Completed this iteration

- Removed fictional anime from production home/search and deleted the fake repository and its tests.
- Search and detail loading now handle network, cache, and parsing failures with visible UI states.
- Added a total HTTP call timeout and preserved coroutine cancellation.
- Detail parsing now reads season declarations from the catalog's `panneauAnime(...)` data and excludes scans.
- VF/VOSTFR options use actual language links from a real season page; choosing one reloads only seasons confirmed in that version, without constructing replacement URLs.
- Unknown years, summaries, and durations are no longer fabricated for real catalog entries.
- Updated the project plan and risk register to match the current implementation.
- Media3 controls now expose supported video-track qualities rather than fixed resolution limits, plus Auto, Pause/Play, Vivid, and a timeline with current/total time.

## Verification

- `:app:testDebugUnitTest :app:assembleDebug` succeeded.
- TCL smoke test: searched `OnePiece`, opened the real One Piece record (27 catalog entries; VOSTFR first season has 61 episodes), selected VF, and opened its confirmed first VF season (Saga 2; 82 episodes).
- The app remained running throughout the search, details, language-switch, and episode-list path; no new crash was observed during this run.
- TCL HLS test with multiple available quality tracks: Pause and Vivid toggled using the remote; selecting 720p updated the displayed track status, and the position/total-duration bar was visible. The app process stayed alive with no new crash during this test.
- The Anime-Sama detail request failed before an episode could be opened, so a real episode-to-player route was not tested.
- ADB captures show a black video area during the HLS test; this may be a SurfaceView capture limitation or a rendering problem, so visible frame output is not claimed as verified.

## Remaining work

- Repeat the catalog check with several titles to cover differing page layouts and version availability.
- Re-test the full episode-to-player route when Anime-Sama details load.
- Confirm actual video frames on the TV; an ADB screenshot alone did not establish that the video surface rendered visibly.
- Verify timeline focus-based seeking and behavior with single-quality streams.
