# Analyse de la base LiliWatch

Analyse réalisée le 13 décembre 2026 sur le dépôt `unreal-ainz7/LiliWatch` (commit `bf362f2`), avant la migration vers DarkFlix TV.
Méthode : lecture intégrale du code par quatre agents (données, UI, lecture/build, critique de complétude), puis vérification par build.

État de départ vérifié : `:app:testDebugUnitTest :app:assembleDebug` réussit. Les 38 tests unitaires passent.

## 1. Ce qu'était LiliWatch

Application Android TV d'animes en Kotlin et Jetpack Compose for TV, structurée en un seul module `:app`.

| Élément | Choix technique |
|---|---|
| UI | Compose for TV, tv-material3 1.1, Navigation 3 |
| Données | Room 2.8 (favoris, historique, cache clé/valeur), OkHttp, Jsoup, kotlinx.serialization |
| Métadonnées | Kitsu (identification des titres) et TMDB en option (vignettes d'épisodes) |
| Catalogue et lecture | Connecteur HTML Anime-Sama (recherche, saisons, épisodes, lecteurs) |
| Lecteur | Media3 (HLS/MP4) ou WebView pour les lecteurs intégrés |

La recherche suit ce parcours : Kitsu identifie le titre, puis Anime-Sama confirme qu'il est disponible et fournit les épisodes. Ensuite, le choix d'un lecteur mène à Media3 ou à la WebView.

## 2. Architecture constatée

```mermaid
flowchart TD
    MA[MainActivity] --> NAV["Navigation.kt (630 lignes)<br/>racine de composition de fait"]
    NAV -->|remember| K[KitsuMetadataProvider]
    NAV -->|remember| T[TmdbMetadataProvider]
    NAV -->|remember| AS[AnimeSamaHtmlConnector]
    NAV -->|remember| AP[AnimeSamaPlaybackProvider]
    NAV -->|remember| DB[(Room v2)]
    NAV -->|"état global en mémoire<br/>realCatalog / realEntries"| SCR[Écrans]
    SCR --> PS[PlayerSelectionScreen] -->|appel direct| AP
    SCR --> DS[DetailsScreen] -->|appel direct| K
```

Points structurants :

- Pas de couche d'orchestration. `Navigation.kt` construit les services et la base. Il contient toute la logique de fiche, de saisons et de vignettes, et tient le catalogue dans deux `mutableStateOf` en mémoire.
- Un seul fournisseur, codé en dur. Le modèle `Anime` est couplé à Compose (`Color`) et à Anime-Sama (versions VF/VOSTFR, URL de saisons).
- L'accueil est toujours vide (`rows = emptyList()`). Seul le parcours Recherche → Fiche → Épisodes → Lecteur fonctionne.
- La bibliothèque est vide après chaque redémarrage, car les ids Room sont résolus via le catalogue en mémoire.

## 3. Bilan par fichier

Verdicts : **Conserver** (repris tel quel), **Modifier** (repris et adapté), **Scinder** (logique déplacée dans plusieurs composants), **Supprimer**.

| Fichier LiliWatch | Verdict | Devenir dans DarkFlix |
|---|---|---|
| `domain/model/AnimeModels.kt` | Scinder | `Media` générique (5 types, ids externes, références provider) dans `MediaModels.kt` + `MediaIdentity.kt`. Couleurs déplacées dans l'UI (`MediaPresentation.kt`). |
| `domain/repository/AnimeRepository.kt` | Supprimer | Interface synchrone sans implémentation ni appelant. Remplacée par `ProviderManager`. |
| `data/catalog/AnimeSamaHttpClient.kt` | Modifier | Limitation de débit conservée, rendue globale (une seule instance). |
| `data/catalog/AuthorizedCatalogProvider.kt` | Modifier | Parseurs conservés, utilisés par `AnimeSamaProvider`. Journalisation des requêtes supprimée. |
| `data/catalog/AnimeSamaPlaybackProvider.kt` | Modifier | Devient la résolution de `AnimeSamaProvider` (`ResolvableStreams`). Lecture JSON de `u` corrigée. |
| `data/catalog/AnimeSearchAliases.kt` | Conserver | Alias (jjk, dbz…) du provider Anime-Sama. |
| `data/search/AnimeSearchRepository.kt` | Conserver | Pipeline Kitsu → Anime-Sama, désormais interne au provider Anime-Sama. |
| `data/search/RoomAnimeSearchCache.kt` | Modifier | Branché sur la nouvelle table `cache_entries`. |
| `data/metadata/MetadataProvider.kt` (Kitsu) | Conserver | Utilisé par le provider Anime-Sama. Le provider Kitsu générique a son propre client. |
| `data/metadata/TmdbMetadataProvider.kt` | Conserver | Vignettes d'épisodes pour Anime-Sama. Le provider TMDB générique a son propre client. |
| `data/local/LocalStoragePlaceholders.kt` | Scinder | `DarkFlixDatabase` v1 : instantanés, favoris, vus récemment, progression, recherches, cache. |
| `Navigation.kt` | Scinder | Navigation mince. Logique Anime-Sama déplacée dans le provider, logique d'écran dans des ViewModels. |
| `NavigationKeys.kt` | Modifier | Routes par identifiant global, sans URL de flux sérialisée. |
| `MainActivity.kt` | Modifier | Thème DarkFlix. Dépendances via `DarkFlixApplication`/`AppContainer`. |
| `ui/components/TvComponents.kt`, `LoadingIndicators.kt` | Conserver / Modifier | Cartes, rail, en-tête, chaîne de repli d'images, indicateurs réutilisés. |
| `ui/home`, `ui/search`, `ui/details`, `ui/episodes`, `ui/library`, `ui/settings` | Modifier | Mêmes écrans, alimentés par des ViewModels et par le `ProviderManager`. |
| `ui/player/Media3PlayerScreen.kt` | Scinder | Overlay, timeline et panneau réutilisés. ExoPlayer sorti de la composition. Ajout de la reprise, des sous-titres et des en-têtes HTTP. |
| `ui/player/PlayerSelectionScreen.kt` | Supprimer | Remplacé par `SourcesScreen` (sources de tous les providers). |
| `ui/player/AnimeSamaWebViewScreen.kt` | Modifier | Lecteur Web générique (libération de la WebView, crash du renderer géré). |
| `playback/PlaybackArchitecture.kt` | Supprimer | Contrats « simulés » sans usage réel. |
| `ui/theme/*` | Modifier | Palette et identité DarkFlix. |
| Tests (4 fichiers, 38 tests) | Conserver | Toujours exécutés. Complétés par les tests du socle et des providers. |

## 4. Défauts relevés (et traitement)

| Gravité | Défaut | Traitement dans DarkFlix |
|---|---|---|
| Critique | Catalogue tenu uniquement en mémoire : fiche et bibliothèque vides après redémarrage | Instantanés Room (`media_snapshots`) et routes par id |
| Critique | Accueil toujours vide | Rangées alimentées par les providers et par la bibliothèque |
| Critique | Aucune reprise de lecture ni progression | Table `watch_progress`, sauvegarde périodique, « Continuer à regarder » |
| Haute | Réseau et parsing pouvant tourner sur le thread principal | `Dispatchers.IO` imposé par le contrat provider |
| Haute | `CoroutineScope(Dispatchers.IO)` détachés, exceptions non gérées | `viewModelScope` / `applicationScope` |
| Haute | URL de flux éphémères sérialisées dans la pile de navigation | `PlaybackSessionStore` en mémoire, routes par clé |
| Haute | Pas de sous-titres, pas d'en-têtes HTTP pour Media3 | `SubtitleTrack`, `StreamSource.headers`, OkHttp DataSource |
| Haute | WebView jamais détruite | Libération explicite et gestion du renderer |
| Moyenne | Quatre `OkHttpClient` distincts, pas de cache disque | Un client partagé avec un cache disque de 50 Mo |
| Moyenne | Pas de focus initial ni de restauration au D-pad | `FocusRequester` et `focusRestorer` par écran |
| Moyenne | Sauvegarde cloud de tout (cache compris) | Règles de sauvegarde : bibliothèque oui, secrets et cache non |
| Basse | Textes de réglages obsolètes, boutons factices | Réglages réels (sources, lecture, données) |

## 5. Risque juridique

Anime-Sama référence des contenus dont la licence n'est pas publiée. Le scraping de ce site expose l'éditeur et les utilisateurs à des risques de contrefaçon. Il rend aussi l'application inéligible à Google Play / Google TV et peut entraîner la révocation de la clé TMDB.

Décision :

- le connecteur est conservé comme provider isolé, **activé par défaut** comme dans LiliWatch, et désactivable dans les Réglages ;
- aucune capacité de scraping n'est ajoutée ;
- les nouveaux providers reposent sur des API officielles (TMDB, Kitsu), sur du contenu du domaine public (Internet Archive) ou sur le serveur personnel de l'utilisateur (Jellyfin).
