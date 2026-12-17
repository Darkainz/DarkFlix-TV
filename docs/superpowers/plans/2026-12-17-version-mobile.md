# Version mobile (téléphone et tablette) — plan détaillé

Rédigé le 17 décembre 2026. Un seul APK, pour téléphone, tablette et TV.

## Décisions déjà prises

- **Un seul APK.** La TV garde exactement son comportement actuel.
- **Périmètre complet** : accueil, catalogue (Animes, Films, Séries), fiche, épisodes, bibliothèque (Ma liste), recherche, réglages, première configuration, lecture.
- **Lecture sur mobile** : les sources qui ont un lecteur web l'utilisent directement (plus de lecteur DarkFlix pour elles, plus de capture de flux). Les sources à flux direct (sans lecteur web) gardent un lecteur natif **minimal**, avec les contrôles tactiles de base.
- **Une seule interface adaptée**, pas d'écrans séparés pour le mobile. La TV est détectée par le mode d'interface d'Android, le reste par la largeur d'écran.
- **Trois PR**, testées sur votre téléphone entre chaque : A le socle, B les écrans adaptés, C la lecture.

## Règles qui restent valables

- Licence : DarkFlix est MIT. Ne copier aucun code d'un projet GPL.
- Sur le téléphone comme sur la TV : installer avec `adb install -r` seulement. Ne jamais désinstaller `com.darkflix.tv` (cela efface les données). Ne toucher à aucune autre appli.
- Aucune source n'est désactivée ou retirée. Anime-Sama reste activée par défaut.
- Chaque étape : une branche depuis `main` à jour, une PR, vous fusionnez. Pas de poussée directe sur `main`.
- On juge la fluidité sur la version release, signée avec la clé de debug, pas sur la version debug.

---

## Étape 0 — Connecter le téléphone (vous, 5 minutes)

Pour que je puisse installer et tester.

1. Téléphone sur le point d'accès Wi-Fi du PC. Il est déjà vu sur le réseau à l'adresse `192.168.137.189`, mais le port ADB de cette adresse est fermé : le débogage sans fil n'est pas encore activé.
2. Sur le téléphone : Paramètres › À propos › taper 7 fois sur « Numéro de build » pour activer les options pour les développeurs.
3. Options pour les développeurs › activer **Débogage sans fil**, puis ouvrir « Associer l'appareil avec un code d'association ».
4. Me donner : l'adresse avec le port d'association (ex. `192.168.137.189:41234`) et le code à 6 chiffres. Puis l'adresse et le port affichés sur l'écran principal du débogage sans fil (un autre port).
5. Je fais `adb pair` puis `adb connect`. Le téléphone apparaît dans `adb devices` à côté de la TV, et je précise toujours quel appareil je vise (`-s`).

Vérification : `adb devices -l` montre deux appareils, et `adb -s <téléphone> shell getprop ro.product.model` répond.

---

## Étape A — Socle (PR « Mobile foundation »)

Objectif : l'app s'installe et se lance sur un téléphone, détecte son type d'appareil, et se touche. Rien ne change sur la TV.

A1. **Manifeste** (`app/src/main/AndroidManifest.xml`)
- Vérifier que `android.software.leanback` et `android.hardware.touchscreen` sont déclarés avec `required="false"` : sans cela le Play Store et certains installateurs refusent l'APK sur téléphone.
- Garder `LEANBACK_LAUNCHER` (TV) et `LAUNCHER` (téléphone), déjà présents.
- Orientation : pas de verrou global. Le lecteur gérera la sienne (étape C).
- Fait quand : l'APK release s'installe sur le téléphone et l'icône apparaît dans le lanceur.

A2. **Type d'appareil** (nouveau fichier `ui/theme/DeviceProfile.kt`)
- Une énumération `FormFactor { TV, TABLET, PHONE }`.
- Une fonction pure `formFactorOf(uiModeType, widthDp)` : TV si le mode d'interface est « télévision » ; sinon TABLET si la largeur est d'au moins 600 dp ; sinon PHONE.
- Un `CompositionLocal` (`LocalFormFactor`) fourni dans `MainActivity` ; un accesseur `isTv`.
- Test unitaire de la fonction pure : TV, téléphone 360 dp, tablette 800 dp, pliable ouvert 700 dp.
- Fait quand : le test passe et un journal temporaire affiche PHONE sur le téléphone et TV sur la TV.

A3. **Toucher sur les cartes** (`ui/components/DarkFlixControls.kt`, fonction `cardPress`)
- Ajouter la détection tactile (appui court = clic, appui long = clic long) en plus de la gestion actuelle de la touche OK. La PR #18 avait retiré le clic tactile des cartes.
- Au toucher, ne pas déplacer le focus clavier et ne pas afficher la lueur de focus (réservée à la télécommande).
- Vérifier que les boutons (`DarkFlixButton`) et pastilles (`DarkFlixChip`) répondent au toucher, sinon corriger.
- Fait quand : sur le téléphone, toucher une carte ouvre la fiche ; appui long sur un favori ouvre « Retirer de ma liste ? ».

A4. **Zones tactiles et marges de sécurité**
- Passer l'activité en plein écran bord à bord proprement (barres système, encoche) : le contenu ne passe plus sous la barre d'état ni sous la barre de navigation par gestes.
- Fait quand : aucune zone cliquable n'est masquée par la barre d'état ou l'encoche du téléphone.

A5. **Contrôle sur la TV (non-régression)**
- Rejouer sur la TV : accueil, Ma liste, une fiche, Retour. Même mesure de fluidité qu'avant (accueil : médiane ≈ 10–11 ms, images saccadées ≈ 14–17 %).
- Fait quand : aucune différence visible ni mesurable sur la TV.

Livrable A : PR, tests unitaires verts, captures du téléphone (lancement, accueil encore en mise en page TV mais tactile).

---

## Étape B — Écrans adaptés (PR « Adaptive screens »)

Objectif : chaque écran a une vraie mise en page téléphone et tablette. Un écran à la fois, avec une capture avant/après.

B1. **Mesures qui dépendent de l'appareil** (`ui/theme/Tokens.kt`)
- Aujourd'hui, les tailles (largeur d'affiche, largeur paysage, marges d'écran, hauteur de barre) sont des constantes pensées pour du 1920×1080. Les remplacer par des mesures lues selon `LocalFormFactor` : affiches ≈ 110 dp sur téléphone, 140 dp sur tablette, valeurs actuelles sur TV ; marges 16 dp sur téléphone.
- Fait quand : la TV garde des valeurs identiques au pixel près ; le téléphone a ses propres mesures.

B2. **Navigation** (`ui/components/TopBar.kt`, `TopLevelScaffold`)
- Téléphone : barre du bas (Accueil, Animes, Films, Séries, Ma liste ; la recherche et les réglages en icônes du bas ou en haut à droite, à décider avec vous sur une capture). Tablette et TV : barre du haut actuelle.
- Retour système : sur une page principale autre que l'accueil, Retour ramène à l'accueil ; sur l'accueil, il propose de quitter (comme sur la TV).
- Fait quand : les cinq destinations s'ouvrent au toucher et le Retour suit la même hiérarchie que la TV.

B3. **Accueil** (`ui/home/HomeScreen.kt`)
- Hero plus bas (ratio 16:9 à 4:5 selon la largeur), boutons empilés ou sur une ligne ; rangées d'affiches qui défilent au doigt ; titres de rangée lisibles.
- Fait quand : pas de texte coupé, le défilement vertical et horizontal est fluide au doigt.

B4. **Catalogue et bibliothèque** (`ui/browse/BrowseScreen.kt`, `ui/library/LibraryScreen.kt`)
- Grilles adaptatives (3 colonnes sur téléphone, 5 à 6 sur tablette). Onglets de la bibliothèque défilants horizontalement si trop larges.
- Le texte « Appui long sur un titre… » reste valable au toucher.

B5. **Fiche et épisodes** (`ui/details/DetailsScreen.kt`, `ui/episodes/EpisodesScreen.kt`)
- Mise en page verticale : image de fond en haut, titre, métadonnées, boutons pleine largeur, synopsis, saisons, épisodes en liste. Bouton retour tactile.
- Fait quand : lecture, « Dans ma liste » et épisodes accessibles au pouce, sans défilement horizontal parasite.

B6. **Recherche, réglages, première configuration** (`ui/search`, `ui/settings`, `ui/setup`, `ui/components/TextInput.kt`)
- Utiliser le clavier système du téléphone pour la saisie (recherche, clé personnelle) à la place du clavier prévu pour la télécommande. Réglages sur une colonne.
- Fait quand : on peut taper une recherche et coller la clé personnelle sans difficulté.

B7. **Contrôles TV-only**
- Masquer sur mobile les indications faites pour la télécommande (par exemple les aides de touches) et désactiver la mémoire du focus quand l'appareil n'a pas de D-pad.
- Garder la navigation clavier si un clavier ou une manette est branché.

B8. **Vérification**
- Téléphone en portrait et paysage, tailles de police système « grande », émulateur tablette si le téléphone ne suffit pas.
- TV : même non-régression qu'en A5, plus une capture de chaque écran.

Livrable B : PR avec captures avant/après de chaque écran (téléphone et TV).

---

## Étape C — Lecture mobile (PR « Mobile playback »)

Objectif : lancer un titre sur le téléphone, avec le lecteur de la source, sans le lecteur DarkFlix.

C1. **Aiguillage selon l'appareil** (`ui/player/PlayerScreen.kt`, `PlayerViewModel.kt`)
- Source avec lecteur web (`StreamKind.WEB_EMBED`) : sur mobile, afficher le lecteur de la source dans la vue web existante (`EmbeddedWebPlayer`) en mode mobile.
- Source à flux direct : afficher le lecteur natif minimal (C3).
- Sur mobile, ne pas basculer vers le flux capturé (`StreamCapture`) : le lecteur de la source reste celui qu'on voit.
- La TV garde son aiguillage actuel.

C2. **Lecteur web en mode mobile** (`ui/player/EmbeddedWebPlayer.kt`)
- Désactiver la barre de télécommande (`WebRemoteBar`), le menu télécommande et la capture des touches fléchées. Laisser le toucher aller à la page.
- Garder les protections existantes : bloqueur de pubs, durcissement des pop-ups (`AdBlocker`, `EmbedHardening`), blocage des ouvertures de fenêtres.
- Plein écran de la vidéo : accepter la demande de plein écran de la page (`WebChromeClient` : vue personnalisée) et passer en paysage.
- Bouton retour système et geste retour : quittent le lecteur et ramènent à la fiche.
- Vérifier le User-Agent : un User-Agent adapté au mobile peut changer ce que les sources servent ; tester un titre de chaque source disponible et noter ce qui diffère de la TV.
- Fait quand : un titre de chaque source à lecteur web démarre au toucher, passe en plein écran, et Retour revient à la fiche.

C3. **Lecteur natif minimal pour les flux directs** (`ui/player/PlayerOverlay.kt`, `PlaybackInteraction.kt`)
- Toucher l'écran affiche ou masque les contrôles ; lecture/pause, barre de progression glissable, ±10 s, bouton retour, plein écran paysage. Les pistes audio et sous-titres s'ouvrent depuis un bouton, avec le panneau existant (`TrackSettingsPanel`) adapté au toucher.
- Rien d'autre (pas de réglages avancés, pas de capture de flux).
- La position de lecture est enregistrée comme aujourd'hui (`ProgressSavePolicy`).

C4. **Comportement de lecture sur téléphone**
- Écran qui reste allumé pendant la lecture ; orientation verrouillée en paysage pendant la lecture, restaurée à la sortie.
- Reprise de lecture et épisode suivant : même logique que la TV (`EpisodeContinuation`, `EpisodeNavigation`).
- Choix de source (`ui/player/SourcesScreen.kt`) utilisable au toucher.

C5. **Vérification**
- Une série d'essais sur le téléphone : une source à lecteur web, une source à flux direct, plein écran, rotation, Retour, reprise.
- TV : non-régression de la lecture (les trois lecteurs web et le natif fonctionnent comme avant).

Livrable C : PR avec un tableau « source → résultat sur téléphone » et le détail de ce qui ne marche pas, le cas échéant.

---

## Étape D — Finition

- README : une phrase pour dire que l'app tourne sur Android TV, téléphone et tablette (sans nommer de sources).
- Mettre à jour `docs/ROADMAP.md`.
- Vérifier l'icône adaptative sur le lanceur du téléphone.

## Risques à surveiller

- **Lecteurs web sur mobile** : pop-ups, pubs plein écran, redirections. Le durcissement existant devrait suffire, mais c'est ce que je teste en premier à l'étape C.
- **Sources à flux direct** : si le lecteur natif minimal est trop limité, je le dirai avant de le fusionner.
- **Fluidité sur le téléphone** : à mesurer en release, comme sur la TV.
- **Pliables et très petits écrans** : hors périmètre testé (un seul téléphone), mais les mesures adaptatives doivent tenir.

## Ce que vous avez à faire, résumé

1. Connecter le téléphone au débogage sans fil (étape 0).
2. Me dire sur des captures : barre du bas, position de la recherche et des réglages (étape B2).
3. Tester un titre par source à la fin de l'étape C et me dire ce qui vous gêne.
4. Fusionner les PR A, B, C quand vous êtes d'accord.
