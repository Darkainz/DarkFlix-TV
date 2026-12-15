# Refonte de l'interface DarkFlix TV — directives

Rédigé le 15 décembre 2026. Branche de travail : `ui-redesign` (partie de `origin/main` à `36c46a7`).
Sources : la maquette « DARKFLIX — Smart TV Experience » (8 écrans, 1920×1080), la critique UX du propriétaire, les captures de Streambert.

Ce document est **contraignant**. Qui reprend le travail (humain ou agent) applique ces règles telles quelles ; un écart se justifie par écrit dans le commit.

---

## 1. Intention

DarkFlix doit avoir l'allure riche de Streambert et de la maquette, **en restant parfaitement pilotable à la télécommande**. Le focus, la navigation directionnelle et le bouton Retour passent avant tout effet visuel.

**Cette phase = refonte visuelle seulement.** Mêmes écrans, mêmes données, mêmes ViewModels. Nouvelle identité, nouveaux composants, nouvelle hiérarchie.

### Hors périmètre (interdit dans cette phase)
- Profils (« Who's watching? »).
- « Dark Index » de la maquette (aucune source ne le fournit : **supprimé**).
- Saut d'intro, lecture auto de l'épisode suivant, contrôle parental, thèmes/couleurs d'accent au choix, personnalisation de l'accueil, sauvegarde/restauration, téléchargements, recherche vocale, bande-annonce.
- Toute modification de `provider/`, `providers/`, `data/`, `playback/`, `domain/`, `core/`, de la base Room, ou du comportement public des ViewModels.

Si un écran de la maquette montre une donnée que l'app n'a pas, **on n'affiche pas l'emplacement**, on ne l'invente pas.

### Échecs à éviter (même si « ça marche »)
- Un écran où le focus peut disparaître ou n'est pas visible au premier affichage.
- Un Retour qui ne suit pas la hiérarchie de la section 5.
- Un focus qui saute à la première carte quand on revient sur une rangée.
- Des animations continues ou un flou plein écran (TV peu puissante).
- Une imitation de Netflix : l'identité tient à l'éclipse, à l'accent braise et au Cormorant.

---

## 2. Conversion maquette → Compose

La maquette est en pixels pour 1920×1080. La TV de test fait 960 dp de large (densité 2).
**Règle : dp = px ÷ 2, sp = px ÷ 2.** Toutes les valeurs ci-dessous sont déjà converties.

---

## 3. Système visuel (tokens)

### 3.1 Couleurs — `ui/theme/Color.kt` (remplacer le contenu)

| Token | Valeur | Usage |
|---|---|---|
| `Void` | `#08070B` | fond de toutes les pages |
| `Umbra` | `#121018` | surfaces pleines (panneaux, dialogues) |
| `Glass08` | `#FFFFFF` alpha 0.08 | fond des boutons/rangées au repos, barre d'onglets, champ de recherche |
| `Glass10` | `#FFFFFF` alpha 0.10 | boutons secondaires au repos |
| `Glass15` | `#FFFFFF` alpha 0.15 | rangée de réglage focalisée |
| `Bone` | `#F3EEE6` | texte principal, anneau de focus des boutons |
| `BoneSoft` | `#E4DED5` | texte de synopsis |
| `Mist` | `#A39CAD` | texte secondaire, métadonnées, onglets inactifs |
| `Ember` | `#FF6B3D` | accent : action primaire, focus, progression, sur-titres |
| `OnEmber` | `#1A0A05` | texte sur Ember |
| `Corona` | `#F2C879` | note (★), éléments clés en surbrillance douce |
| `Dusk` | `#6B4BFF` | lueur secondaire des fonds (jamais pour du texte) |
| `Error` | `#E0787F` | erreurs (conservé) |
| `Success` | `#73B99A` | succès (conservé) |

Supprimer le cramoisi `#D7263D` partout. Les anciens noms (`DarkFlixPrimary`, `DarkFlixBackground`…) peuvent rester comme alias vers les nouveaux tokens le temps de la migration, puis être supprimés à l'étape 9.

### 3.2 Polices — `res/font/` + `ui/theme/Type.kt`

- **Cormorant Garamond** (Bold 700, SemiBold 600, SemiBold Italic 600) pour les titres.
- **Inter** (Regular 400, Medium 500, SemiBold 600, Bold 700, ExtraBold 800) pour tout le reste.
- Fichiers TTF statiques à placer dans `app/src/main/res/font/` (noms en minuscules, ex. `cormorant_garamond_bold.ttf`, `inter_semibold.ttf`). Source officielle : dépôt Google Fonts (licence SIL OFL 1.1). Ajouter les licences dans `app/src/main/assets/licenses/` et une ligne dans le README.
- Pas de polices téléchargeables (Google Play Services) : la TV peut être hors ligne.

Échelle typographique (remplacer `DarkFlixTypography`) :

| Rôle | Police | Taille / interligne | Graisse | Particularités |
|---|---|---|---|---|
| Titre héros accueil | Cormorant | 62 / 62 sp | Bold | MAJUSCULES, espacement 0.02 em, 2 lignes max |
| Titre fiche | Cormorant | 48 / 50 sp | Bold | MAJUSCULES, 2 lignes max |
| Titre lecteur | Cormorant | 24 / 28 sp | Bold | MAJUSCULES |
| Titre d'écran (Réglages…) | Cormorant | 32 / 36 sp | SemiBold Italic | |
| Titre de rangée | Cormorant | 23 / 28 sp | SemiBold Italic | casse normale |
| Titre sur visuel de carte | Cormorant | 18 / 20 sp | Bold | MAJUSCULES, 2 lignes max |
| Logo « DARKFLIX » | Cormorant | 19 sp | Bold | MAJUSCULES, espacement 0.42 em |
| Sur-titre (« À LA UNE ») | Inter | 11 sp | Bold | MAJUSCULES, espacement 0.24 em, couleur Ember |
| Synopsis | Inter | 14 / 21 sp | Regular | BoneSoft, 3 lignes max (2 dans le héros) |
| Métadonnées | Inter | 13 sp | Regular | Mist ; la note en Corona |
| Libellé de bouton | Inter | 14 sp | SemiBold (ExtraBold sur Ember) | |
| Onglet | Inter | 13 sp | SemiBold | |
| Titre de rangée de réglage | Inter | 15 sp | SemiBold | |
| Sous-titre de réglage / légende de carte | Inter | 11 sp | Regular | Mist |
| Badge (HD, SÉRIE, FILM) | Inter | 9 sp | ExtraBold | espacement 0.1 em |

**Plancher : aucun texte sous 11 sp, sauf les badges (9 sp, en gras, sur fond plein).**

### 3.3 Formes — `ui/theme/Tokens.kt`

| Élément | Rayon |
|---|---|
| Bouton, onglet, puce, valeur de réglage | pilule (50 %) |
| Carte (affiche, paysage, épisode) | 8 dp |
| Rangée de réglage, panneau | 10 dp |
| Champ de recherche | 12 dp |
| Dialogue | 14 dp |
| Badge | 4 dp |

### 3.4 Langage du focus — **une seule implémentation**, dans `DarkFlixControls.kt`

| Élément | Repos | Focalisé |
|---|---|---|
| Bouton primaire | fond Ember, texte OnEmber | + anneau 2 dp `Void` puis 2 dp `Bone` (anneau double, comme la maquette) + lueur Ember alpha 0.55 (rayon 30 dp, décalage y 6 dp) |
| Bouton secondaire | fond Glass10, texte Bone | fond Ember, texte OnEmber, même anneau double + lueur |
| Onglet | texte Mist, pas de fond | fond Bone, texte Void |
| Onglet actif non focalisé | texte Bone + soulignement Ember 2 dp | — |
| Carte | contour 1 dp Bone alpha 0.10 | échelle **1.08**, contour 1.5 dp Ember, lueur Ember alpha 0.45 ; métadonnées sous la carte passent en Bone |
| Rangée de réglage | fond Glass08 | fond Glass15, contour 1.5 dp Ember, lueur Ember alpha 0.35 |
| Champ de recherche | fond Glass08 | contour 1.5 dp Ember alpha 0.5 + lueur Ember alpha 0.25 |

Règles :
- **Les voisins ne bougent jamais** (pas de reflow). L'échelle de carte reste 1.08 : la maquette dit 12 %, la critique demande de modérer, 1.08 est l'arbitrage.
- Transition du focus : 120 ms, `FastOutSlowInEasing`. Pas d'autre animation sur le focus.
- La lueur se dessine avec `Modifier.drawBehind` (cercle/rectangle arrondi en dégradé radial) ou `shadow(…, ambientColor/spotColor = Ember)`. **Pas de `Modifier.blur`.**
- Supprimer `DarkFlixFocusBorder` blanc : le focus est braise partout.

### 3.5 Marges et grille — `DarkFlixSpacing`

- Marges de sécurité : 48 dp à gauche/droite, 27 dp en haut/bas (inchangées).
- Espacement entre cartes : 12 dp. Entre rangées : 28 dp. Entre boutons : 10 dp.
- Barre du haut : hauteur 36 dp, à 20 dp du bord haut.

Tailles de cartes :

| Format | Taille |
|---|---|
| Affiche (recherche, catalogue) | 130 × 171 dp, titre et métadonnées **sous** la carte |
| Paysage (reprendre, saga, similaires) | 150 × 85 dp, titre Cormorant **sur** le visuel (dégradé Void en bas), métadonnées dessous |
| Épisode | 205 × 115 dp, numéro « 01 » en Cormorant 26 sp en haut à gauche, titre + durée en bas, barre de progression Ember |
| Rangée de réglage | pleine largeur du panneau, 53 dp de haut |

### 3.6 Motif « éclipse » — `ui/components/Eclipse.kt` (nouveau)

Un `Canvas` statique : disque `Void` bordé d'un anneau `Corona`→`Ember` de 1.5 dp, halo radial Ember alpha 0.35 → 0, rayons fins optionnels (alpha 0.15).
Usages :
1. **Logo** : petite éclipse 16 dp + « DARKFLIX ».
2. **Visuel de repli** : quand un média n'a pas d'image de fond, le héros affiche l'éclipse sur fond Void→Dusk au lieu d'un rectangle vide (remplace `ArtworkNotFound` pour les grands formats).
3. **Écran de démarrage / premier lancement**.

**Jamais** au-dessus d'une vraie image ; jamais animée en boucle.

---

## 4. Navigation — barre d'onglets en haut (remplace le rail gauche)

`ui/components/NavigationRail.kt` est remplacé par `ui/components/TopBar.kt` ; `TopLevelScaffold` garde sa signature `(selected, onSelect, content)` pour que `Navigation.kt` change le moins possible.

Disposition, de gauche à droite :
- Logo (éclipse + DARKFLIX), non focalisable.
- Groupe d'onglets en pilule (fond Glass08) : **Accueil · Animes · Films · Séries · Ma liste**.
- À droite : bouton rond **Recherche** (loupe) et bouton rond **Réglages** (engrenage), 32 dp. (La maquette montre un avatar de profil : remplacé par Réglages, les profils sont hors périmètre.)

Correspondance avec `TopLevelDestination` : HOME→Accueil, ANIME→Animes, MOVIES→Films, SERIES→Séries, LIBRARY→Ma liste, SEARCH→loupe, SETTINGS→engrenage. Les libellés sont en français.

Comportement :
- La barre fait partie du contenu (elle défile avec la page sur l'accueil, disparaît quand le focus descend dans les rangées, réapparaît en remontant tout en haut).
- **Haut** depuis le premier élément focalisable du contenu → onglet actif.
- **Bas** depuis la barre → dernier élément focalisé du contenu (`FocusMemory`), sinon l'élément par défaut.
- Gauche/Droite dans la barre : se déplace d'onglet en onglet ; **ne change pas d'écran tant qu'on n'appuie pas sur OK**.

---

## 5. Règles télécommande (toutes les écrans)

1. **Focus initial toujours visible** : chaque écran déclare un élément par défaut (`focusMemory(..., isDefault = true)`) et appelle `restore()` à l'affichage.
2. **Mémoire par rangée** : en descendant/remontant entre rangées, on revient sur la dernière carte focalisée de la rangée, pas sur la première. Utiliser `FocusMemory` (déjà présent) avec une clé par rangée + `focusRestorer` de Compose sur chaque `LazyRow`.
3. **Clés stables** : chaque `items(...)` utilise `key = { it.id }`. Interdit d'indexer par position.
4. **Retour**, dans cet ordre :
   1. ferme le dialogue / panneau / menu ouvert ;
   2. dans le lecteur : masque les commandes si elles sont visibles, sinon quitte la lecture ;
   3. dans un écran de contenu : remonte le focus à la barre d'onglets s'il est plus bas ;
   4. sinon revient à l'écran précédent ;
   5. sur l'Accueil, barre focalisée : dialogue « Quitter DarkFlix ? » (Quitter / Annuler, focus sur Annuler). L'app ne se ferme jamais d'un seul appui.
5. **OK long** sur une carte : comportement actuel conservé (s'il existe).
6. Rien ne doit dépendre de la souris ni du tactile.

---

## 6. Écrans

Pour chaque écran : garder la logique et les états (chargement, vide, erreur) existants ; ne changer que la présentation.

### 6.1 Accueil — `ui/home/HomeScreen.kt`
Ordre vertical : barre du haut → héros → **Reprendre** → rangées de catalogue.
- Héros (hauteur 60 % de l'écran) : image de fond plein cadre, dégradé Void de gauche (opaque jusqu'à 35 %) et du bas. Contenu aligné à gauche, largeur max 500 dp :
  sur-titre Ember « — À LA UNE » + `type · genres` en Mist ; titre 62 sp ; ligne méta (★ note en Corona, année, saisons/durée, classification) ; synopsis 2 lignes ; boutons **Lecture** (primaire, focus par défaut) · **+ Ma liste** · **Détails**.
  Indicateur de page en bas à droite : barres de 18 × 3 dp, l'active en Ember.
- Rangée « Reprendre » : cartes paysage avec barre de progression Ember et légende « S3 · É12 · 14 min restantes ».
- Rangées suivantes : titre Cormorant italique 23 sp ; cartes affiche. La carte « Voir tout » existante reste en fin de rangée.
- Hiérarchie (critique) : seules les 2 premières rangées après « Reprendre » sont en affiches pleine taille ; les rangées suivantes gardent la taille mais **pas de héros secondaire**.

### 6.2 Fiche — `ui/details/DetailsScreen.kt`
- En haut à gauche : bouton rond Retour (32 dp) + logo.
- Sur-titre « — SÉRIE · ANIME » ; titre 48 sp ; ligne méta ; puces de genres (pilules Glass08, non focalisables) ; synopsis 3 lignes.
- Actions : **une seule primaire** (« Lecture S1 · É1 », « Reprendre S2 · É4 » ou « Lecture » selon `resolvePlayAction`), puis au plus **trois secondaires** parmi celles qui existent déjà (Ma liste, Marquer vu, Épisodes/Sources). Pas de bouton Bande-annonce ni Distribution (données absentes).
- Dessous : rangée « Épisodes » (puce de saison + cartes épisode) pour une série, sinon « Dans la même saga » / « Similaires » si ces données existent déjà dans le ViewModel.

### 6.3 Épisodes — `ui/episodes/EpisodesScreen.kt`
- Puces de saison en pilule (active : fond Bone, texte Void ; focalisée : Ember).
- Grille de cartes épisode 4 par ligne (inspiration Streambert) : vignette 205 × 115 dp, « É1 » en Ember 11 sp, titre 15 sp SemiBold, synopsis 2 lignes Mist, barre de progression. L'épisode en cours porte le badge « EN COURS ».

### 6.4 Recherche — `ui/search/SearchScreen.kt`
- Champ pleine largeur, 54 dp de haut, loupe à gauche, texte 22 sp SemiBold, indication à droite « Tapez avec la télécommande » en Mist. Pas de micro (hors périmètre).
- Sous le champ : filtres de type existants en pilules.
- « Résultats · N titres » (titre de rangée + compteur Mist) ; grille d'affiches 130 × 171 dp avec badge de type en haut à gauche.
- Champ vide : « Recherches récentes » en pilules (données existantes `recentSearches`).
- Bas depuis le champ → premier résultat ; Haut depuis la première ligne de résultats → champ, **texte conservé**.

### 6.5 Sources — `ui/player/SourcesScreen.kt`
Liste de rangées de réglage (style 3.4) : nom de la source en titre, langue/qualité/hôte en sous-titre, badge « VF »/« VOSTFR » à droite. Focus par défaut sur la source recommandée.

### 6.6 Lecteur — `ui/player/PlayerOverlay.kt`, `PlayerComponents.kt`, `TrackSettingsPanel.kt`
- En haut à gauche : bouton Retour rond + titre Cormorant 24 sp + « Saison 3 · Épisode 12 » en Mist.
- En bas : barre de progression Ember (piste Bone alpha 0.2, curseur Bone 9 dp), temps écoulé à gauche, temps restant à droite.
- Ligne de commandes : à gauche « Audio · JP » et « Sous-titres · FR » (pilules, ouvrent le panneau existant) ; au centre Précédent · −10 s · **Lecture/Pause** (rond Ember 48 dp) · +10 s · Suivant ; à droite qualité / vitesse **seulement si le lecteur les expose déjà**.
- Dégradé Void en bas (40 % de la hauteur) et en haut (15 %) uniquement quand les commandes sont visibles.
- Le comportement de `PlaybackInteraction` (touches, avance accélérée, masquage) ne change pas.
- Le lecteur web intégré (`EmbeddedWebPlayer`) : seulement la couleur de l'indicateur de chargement et de la ligne « N publicités bloquées ».

### 6.7 Réglages — `ui/settings/SettingsScreen.kt`
- Titre « Réglages » Cormorant italique 32 sp + bouton Retour.
- Colonne gauche (210 dp) : catégories regroupant les sections **existantes** (par exemple Général · Lecture · Sources · Données · À propos). Catégorie active : fond Bone, texte Void.
- Panneau droit : titre de catégorie Cormorant 26 sp MAJUSCULES, puis rangées de réglage : titre + sous-titre à gauche, valeur en pilule ou interrupteur à droite. Interrupteur : piste Ember quand actif, pastille Bone.
- Droite depuis une catégorie → première rangée du panneau ; Gauche depuis une rangée → catégorie active.

### 6.8 Bibliothèque, Parcourir, Premier lancement
`LibraryScreen`, `BrowseScreen`, `TmdbSetupScreen` : uniquement les nouveaux composants et tokens. Premier lancement : éclipse + « Entrez dans le noir. » en Corona sous le logo.

---

## 7. Performance (obligatoire)
- Images Coil à la taille d'affichage (`size(...)`), jamais l'original pour les cartes.
- Une seule image de fond plein écran à la fois (le héros).
- Pas de `blur`, pas d'animation infinie, pas de `Modifier.graphicsLayer` animé hors focus.
- Les dégradés de fond sont des `Brush` statiques.

---

## 8. Ordre de travail — un commit par étape, build vert à chaque étape

| # | Étape | Fichiers | Terminé quand |
|---|---|---|---|
| 1 | Polices + licences | `res/font/*`, `assets/licenses/*`, README | build vert |
| 2 | Tokens | `Color.kt`, `Type.kt`, `Tokens.kt`, `Theme.kt` | build vert, anciens noms en alias |
| 3 | Composants de base + focus | `DarkFlixControls.kt`, `MediaCards.kt`, `TvComponents.kt`, `Dialogs.kt`, `LoadingIndicators.kt`, `ScreenStates.kt`, `TextInput.kt`, `Eclipse.kt` | toutes les cartes et boutons ont le focus 3.4 |
| 4 | Barre du haut | `TopBar.kt` (nouveau), suppression de `NavigationRail.kt`, `Navigation.kt` (câblage uniquement) | règles section 4 vérifiées sur TV |
| 5 | Accueil | `HomeScreen.kt` | 6.1 |
| 6 | Fiche + Épisodes | `DetailsScreen.kt`, `EpisodesScreen.kt` | 6.2, 6.3 |
| 7 | Recherche + Sources | `SearchScreen.kt`, `SourcesScreen.kt` | 6.4, 6.5 |
| 8 | Lecteur | `PlayerOverlay.kt`, `PlayerComponents.kt`, `TrackSettingsPanel.kt` | 6.6 |
| 9 | Réglages, Bibliothèque, Parcourir, Premier lancement, nettoyage des alias | les fichiers restants de `ui/` | plus aucune référence au cramoisi ni aux anciens noms |

Message de commit : `UI redesign step N: <résumé>`.

---

## 9. Vérification à chaque étape

Build et tests (depuis la racine du dépôt, Git Bash) :
```
JAVA_HOME="/c/Program Files/Android/Android Studio/jbr" ./gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain -q -Pkotlin.compiler.execution.strategy=in-process
```
Les tests existants doivent rester verts. Ne pas supprimer ni affaiblir un test pour faire passer le build.

Sur la TV (TCL « G07 », `adb connect 192.168.137.196:5555`, paquet `com.darkflix.tv`) :
- installer avec `adb install -r` (**jamais** `uninstall`, ça efface les données ; ne jamais toucher `com.liliwatch.tv`) ;
- parcourir l'écran modifié **uniquement à la télécommande** (`adb shell input keyevent` DPAD_*, ENTER, BACK) ;
- vérifier avec `adb shell uiautomator dump` qu'un élément a le focus après chaque déplacement ;
- capture `adb exec-out screencap -p > step-N.png` à joindre à la PR.

Grille de contrôle par écran :
- [ ] focus visible au premier affichage ;
- [ ] Retour suit l'ordre de la section 5 ;
- [ ] retour sur l'écran → focus restauré sur l'élément quitté ;
- [ ] descendre puis remonter entre deux rangées ne fait pas sauter le focus à la première carte ;
- [ ] aucun texte sous 11 sp (hors badges) ;
- [ ] états chargement / vide / erreur toujours présents.

---

## 10. Git

- Travailler sur `ui-redesign`. **Jamais** de push sur `main`, jamais de `--force`.
- PR en brouillon « Refonte de l'interface » ouverte sur `main`, mise à jour à chaque étape ; le propriétaire fusionne.
- Ne pas toucher aux branches `juniortohoede2-hub-scaling-telegram` et `unrealdark444-bot-kitsu-anime-sources`.

---

## Approches considérées

1. **Refonte visuelle des écrans existants, fonctions plus tard (retenue).** Un seul changement à la fois, rien de cassé côté données, vérifiable écran par écran.
2. Refonte visuelle + nouvelles fonctions de la maquette et de Streambert en une fois : écartée, trop large, mélange présentation et données.
3. Reproduire la maquette HTML à l'identique (WebView ou pixels exacts) : écartée, la maquette ne garantit ni le focus Compose ni les performances TV.

## Choix faits par l'auteur de ces directives (à relire)
- Échelle de focus des cartes 1.08 au lieu des 12 % de la maquette (critique : éviter les recouvrements).
- Avatar de profil remplacé par un bouton Réglages.
- « Dark Index », bande-annonce, distribution, micro, saut d'intro retirés (pas de données).
- Dialogue « Quitter DarkFlix ? » sur l'accueil (« Back returns, never exits » de la maquette).
- Polices embarquées plutôt que téléchargées.
