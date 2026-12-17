# Feuille de route de DarkFlix TV

État au 17 décembre 2026. L'architecture est décrite dans [ARCHITECTURE.md](ARCHITECTURE.md), la reprise du commit `df45fbb` dans [PORTAGE_DF45FBB.md](PORTAGE_DF45FBB.md). La refonte de l'interface suit les directives de [superpowers/specs/2026-12-15-refonte-interface-design.md](superpowers/specs/2026-12-15-refonte-interface-design.md).

## Étapes réalisées

| Étape | Contenu | État |
|---|---|---|
| 0. Analyse | Lecture complète de LiliWatch, verdict par fichier, défauts relevés ([ANALYSE_LILIWATCH.md](ANALYSE_LILIWATCH.md)) | Fait |
| 1. Rebrand | Package `com.darkflix.tv`, thème et palette DarkFlix, base `darkflix-library` | Fait |
| 2. Socle | Modèle `Media`, contrat `MediaProvider`, `ProviderManager`, fusion des doublons, cache à deux niveaux, Room, `AppContainer` | Fait |
| 3. Sources | TMDB, Kitsu, Internet Archive, Jellyfin, Anime-Sama (repris de LiliWatch) | Fait |
| 4. Interface | Accueil à rangées indépendantes, recherche globale progressive, fiche, épisodes, bibliothèque, réglages, navigation au D-pad | Fait |
| 5. Lecteur | Media3 hors composition, reprise, sous-titres, pistes, épisode suivant, session sans URL dans la pile, lecteur web isolé | Fait |
| 6. Durcissement | Cache dans sa propre base, secrets chiffrés, jeton hors APK, hôtes privés, client Anime-Sama, cycle de vie du lecteur web | Fait |
| 7. Reprise de `df45fbb` | Synopsis, repli TMDB, erreur d'authentification, premier lancement, touches du lecteur | Fait |
| 8. Version mobile | Un seul APK pour TV, téléphone et tablette : détection de l'appareil, barre de navigation du bas, écrans adaptés au tactile et clavier à l'écran, lecture avec le lecteur de la source en paysage, commandes tactiles du lecteur natif | Fait (essayé sur un téléphone et sur une tablette virtuelle) |

## Tâches classées par priorité

### P0 — avant de distribuer l'application

1. **Test de migration Room 1 → 2** sur appareil : les schémas sont exportés dans `app/schemas`, mais aucun test instrumenté ne les exerce.
2. **Intégration continue (en place)** : `.github/workflows/android-ci.yml` lance `:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` sur les pull requests vers `main` et les push sur `main`.
3. **Build de release** : signature, minification R8 et `proguard-rules.pro` (le fichier est référencé mais absent, `isMinifyEnabled` est à `false`).
4. **Essai de Jellyfin sur un vrai serveur** : l'adaptateur n'a été testé qu'avec des réponses simulées. Il faut aussi tester un épisode suivant sur une série à flux direct.
5. **Textes dans `strings.xml`** : tous les libellés sont aujourd'hui dans le code.

### P1 — qualité d'usage

6. **« Voir tout » paginé** : `MediaProvider.catalog` accepte déjà un numéro de page, les écrans n'en tirent pas parti.
7. **Profils** : bibliothèque, progression et préférences par utilisateur.
8. **Cache d'images** : taille du cache Coil et préchargement des rangées d'accueil visibles.
9. **Accessibilité** : descriptions de contenu vérifiées avec TalkBack sur TV, tailles de police.
10. **Recherche vocale** de la télécommande (intent `SEARCH`) et recherche globale d'Android TV.

### P2 — extensions

11. **Nouvelles sources officielles** : chaînes YouTube officielles, et toute API qui fournit des flux autorisés. Elles s'ajoutent en une classe et une ligne dans `ProviderRegistry`.
12. **Suivi hors appareil** : synchronisation de la progression avec un compte (Trakt ou équivalent).
13. **Bandes-annonces** : lecture depuis les sources qui en proposent.
14. **Mode hors ligne** de la bibliothèque : affichage des favoris et de l'historique sans réseau, avec images mises en cache.

### Dette connue

- Mobile : les mises en page tablette et le lecteur natif tactile (source à flux direct) ont été essayés sur une tablette virtuelle, pas sur une vraie tablette. Le bouton de plein écran de la page web n'a pas pu être confirmé : aucune source web essayée ne proposait un lecteur avec agrandissement.
- La liste d'hôtes de lecteurs d'Anime-Sama est calculée et non figée : plus souple, moins stricte.
- `SafeDns` ne couvre pas les adresses IP littérales publiques, seulement les noms d'hôte.
- Le Keystore est consulté sur le thread principal à la première lecture du jeton.
- Plusieurs écrans n'ont pas de test Compose : seuls leurs ViewModels sont testés.
