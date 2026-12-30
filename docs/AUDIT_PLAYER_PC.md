# Audit du lecteur DarkFlix PC (décembre 2026)

Branche : `fix/desktop-player-controls-quality`, partie de `origin/main` (93a85d6, version 0.3.8).

« Confirmé » : observé sur le vrai écran de lecture (banc temporaire sur des flux publics, hors dépôt).
« Code » : établi par lecture, sans observation. « Théorique » : risque non reproduit.

## Corrigés

| # | Gravité | Anomalie et conséquence | Cause (fichier) | Reproduction | Correction | Vérification |
|---|---|---|---|---|---|---|
| 1 | IMPORTANT | Commandes toujours affichées en fenêtre | Masquage réservé au plein écran (`ui/PlayerScreen.kt`) | Lire en fenêtre, ne plus bouger | Commandes superposées à la vidéo, masquées après 3 s | Confirmé à l'écran, fenêtre et plein écran |
| 2 | IMPORTANT | Aucun choix de qualité ; le lecteur reste à 160-184p après un déplacement ; réglage « qualité maximale » ignoré | La bibliothèque n'expose pas les variantes (`playback/LoopbackRelay.kt`) | Flux mux, avancer | Le relais sert une seule variante et rouvre à la même position ; menu et réglage | Confirmé (720p, 480p, 1080p, 288p) |
| 3 | CRITIQUE | Changer de piste audio fige la lecture définitivement | `selectTrack` de la bibliothèque, sur HLS à pistes séparées | Elephants Dream, choisir « Spanish » | Le relais ne sert que la piste voulue et rouvre le flux | Confirmé : deux bascules, lecture continue |
| 4 | IMPORTANT | Langue audio préférée jamais appliquée ni mémorisée | Aucun appel côté bureau | Flux multilingue | Préférence appliquée à l'ouverture, choix mémorisé | Tests ; choix manuel confirmé |
| 5 | IMPORTANT | Réseau coupé en cours de lecture : chargement sans fin | Aucun délai après le démarrage (`DesktopPlayerViewModel.kt`) | Couper le réseau pendant la lecture | Erreur après 30 s sans progression, « Réessayer » reprend au même endroit | Confirmé |
| 6 | IMPORTANT | L'écran peut s'éteindre pendant un film | Rien ne demande à Windows de le garder allumé | Code (bibliothèque inspectée) | `system/ScreenAwake.kt` | Test de l'appel Windows seulement ; extinction non observée |

Défauts introduits par les premières versions de ces correctifs, trouvés par trois passes de revue et corrigés
avant le commit : lecture annoncée « en cours » derrière une erreur, menus actifs sur l'écran d'erreur, piste
audio perdue au renouvellement d'un lien, sous-titre perdu à la réouverture, variantes sans image ou HEVC
servies sous une limite de qualité, langue perdue quand chaque langue a ses propres variantes, curseur de
lecture masqué en plein glissement.

## Non corrigés

| Gravité | Anomalie | Pourquoi |
|---|---|---|
| IMPORTANT | Sous-titres intégrés au flux HLS non proposés (confirmé : Elephants Dream, Apple bipbop) | Demande d'assembler des VTT segmentés : chantier à part |
| IMPORTANT | Blocages de chargement intermittents, vus 3 fois sur un flux public, non reproduits en plus de 20 essais | Cause inconnue (bibliothèque ou réseau). Le délai de 30 s est prévu pour les transformer en erreur visible |
| MINEUR | Choisir une qualité pendant une « lecture auto » lente ne relance pas son délai de 15 s : la source peut être abandonnée juste après | Demande de modifier `PlaybackController` (partagé, modifié sur une autre branche) |
| MINEUR | Volume non mémorisé d'une lecture à l'autre | Hors des deux problèmes signalés, sans blocage |
| MINEUR | Pointeur de souris jamais masqué en plein écran | La bibliothèque de fenêtre n'a pas de curseur vide |
| MINEUR | Aucune touche multimédia | Fonction à ajouter |
| Théorique | `WebReader` abandonne après 20 s une page dont le chargement ne se termine pas, même si la vidéo joue | Non reproduit |
| Théorique | Course très étroite : une liste de qualités d'une source quittée peut arriver après le changement | Non reproduit |
| Théorique | En qualité automatique, un flux mêlant H.264 et HEVC reste servi en entier | Comportement d'origine, conservé |
| Théorique | Fichiers MP4/MKV multipistes : le changement de piste passe toujours par la bibliothèque | Non testé |

## Non vérifié à l'écran

Ouverture des menus qualité et audio à la souris, réglage « Qualité maximale » dans les Paramètres
(l'application démarre et répond, sa fenêtre était réduite), raccourcis clavier en direct, pages web
(WebView2), changement d'épisode, longue lecture.

## Tests

`./gradlew :desktop:test :shared:test` : 102 tests bureau et 649 tests partagés, aucun échec.
