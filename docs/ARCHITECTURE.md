# Architecture de DarkFlix TV

DarkFlix TV est une application Android TV de découverte et de lecture. L'utilisateur cherche un film, une série, un anime, un documentaire ou un dessin animé depuis une seule interface, et DarkFlix interroge en parallèle toutes les sources actives.

Ce document décrit l'architecture cible et le rôle de chaque composant. L'analyse de la base d'origine est dans [ANALYSE_LILIWATCH.md](ANALYSE_LILIWATCH.md). Le plan d'étapes est dans [ROADMAP.md](ROADMAP.md). Le portage du commit `df45fbb` (nouvelles fonctions écrites sur la base LiliWatch) est décrit dans [PORTAGE_DF45FBB.md](PORTAGE_DF45FBB.md).

L'application compilable est le module Gradle `:app`. Les archives de `docs/legacy-liliwatch/` et les maquettes de `docs/design/player/stitch_liliwatch_android_tv_player/` sont des références historiques uniquement, jamais une seconde application ni une cible de build.

## 1. Principes

1. **Une seule porte d'entrée vers les contenus.** L'UI ne connaît que le `ProviderManager` et la bibliothèque, jamais un provider concret.
2. **Un provider = une classe + une ligne.** Ajouter une source ne modifie ni l'UI, ni la recherche, ni le lecteur (voir §5).
3. **Aucune donnée inventée.** Une information inconnue reste `null` ou vide, et l'écran l'omet.
4. **Résilience.** Chaque source a son propre délai maximal. Une source lente ou en panne n'empêche jamais les autres de répondre, et les erreurs sont typées (`ProviderError`).
5. **Hors-ligne d'abord pour la bibliothèque.** Favoris, progression et historique vivent dans Room, avec un instantané de chaque titre.
6. **Sources activables.** Chaque source peut être activée ou désactivée dans les Réglages.

## 2. Vue d'ensemble

```mermaid
flowchart TB
    subgraph UI["UI — Compose for TV"]
        NAV[DarkFlixNavigation<br/>Navigation 3]
        HOME[Accueil] --- SEARCH[Recherche] --- DETAILS[Fiche] --- EPS[Épisodes]
        LIB[Bibliothèque] --- SET[Réglages] --- SRC[Choix de source] --- PLAYER[Lecteur]
        VM[ViewModels<br/>StateFlow&lt;UiState&gt;]
    end

    subgraph CORE["Cœur"]
        PM[ProviderManager]
        MERGE[MediaMerger]
        LIBR[LibraryRepository]
        SESS[PlaybackSessionStore]
        PREFS[PlayerPreferences]
    end

    subgraph PROV["Providers (MediaProvider)"]
        TMDB[TMDB<br/>catalogue · métadonnées]
        KITSU[Kitsu<br/>animes]
        IA[Internet Archive<br/>domaine public · flux]
        JF[Jellyfin<br/>serveur personnel · flux]
        AS[Anime-Sama<br/>animes VOSTFR/VF · flux]
        NEXT[Futur provider…]
    end

    subgraph DATA["Données"]
        ROOM[(Room<br/>darkflix-library + darkflix-cache)]
        CACHE[TwoLevelProviderCache<br/>mémoire + Room]
        HTTP[OkHttp partagé<br/>cache disque 50 Mo]
    end

    UI --> VM --> PM & LIBR & SESS
    PLAYER --> PREFS
    PM --> MERGE
    PM --> TMDB & KITSU & IA & JF & AS & NEXT
    PM --> CACHE --> ROOM
    LIBR --> ROOM
    TMDB & KITSU & IA & JF & AS --> HTTP
```

`AppContainer` (créé par `DarkFlixApplication`) construit une seule fois chaque objet de longue durée. Les écrans y accèdent par `appContainer()`.

## 3. Arborescence

```text
app/src/main/kotlin/com/darkflix/tv/
├── MainActivity.kt                 Thème + navigation
├── Navigation.kt                   NavDisplay, routes → écrans, aucune logique métier
├── NavigationKeys.kt               Routes @Serializable (ids uniquement)
├── core/
│   ├── AppContainer.kt             DI manuelle, DarkFlixApplication, appContainer()
│   ├── SecretCipher.kt             AES-GCM pur (testable sur JVM)
│   ├── SecretBox.kt / KeystoreSecretBox.kt   chiffrement des secrets, clé Android Keystore
│   ├── SetupState.kt               drapeau « configuration TMDB terminée »
│   ├── HostClassifier.kt           hôte privé / local ? (une seule règle pour toute l'app)
│   └── SafeDns.kt                  DNS OkHttp qui refuse les adresses privées (anti DNS-rebinding)
├── domain/model/
│   ├── MediaModels.kt              Media, Season, Episode, CatalogRow
│   └── MediaIdentity.kt            MediaType, ProviderRef, ExternalIds, CastMember
├── provider/                       Système de providers (indépendant des sources)
│   ├── MediaProvider.kt            Contrat, ProviderInfo, ProviderResult, StreamSource…
│   ├── ProviderManager.kt          Orchestration, fusion, cache, timeouts
│   ├── MediaMerger.kt              Fusion des résultats identiques
│   ├── ProviderRegistry.kt         Liste des sources + ProviderContext
│   ├── SynopsisSelector.kt         Choix du meilleur synopsis entre plusieurs sources
│   ├── ProviderSettings.kt         Activation et configuration par source (secrets chiffrés)
│   └── ProviderCache.kt            Cache à deux niveaux
├── providers/                      Une sous-package par source
│   ├── tmdb/  kitsu/  archive/  jellyfin/  animesama/
├── data/
│   ├── local/                      DarkFlixDatabase (Room), DAOs, RoomCacheStore
│   ├── library/                    LibraryRepository (favoris, progression, historique)
│   ├── catalog/ search/ metadata/  Code Anime-Sama/Kitsu hérité, utilisé par providers/animesama
├── playback/                       PlaybackSessionStore, PlayerPreferences, contrôleur Media3
└── ui/
    ├── theme/                      Palette, typographie, tokens de focus
    ├── components/                 Rail, cartes, artwork, indicateurs
    ├── home/ search/ browse/ details/ episodes/ library/ settings/ setup/
    └── player/                     SourcesScreen, PlayerScreen, PlaybackInteraction, lecteur Web
```

## 4. Modèle de domaine

```mermaid
classDiagram
    class Media {
        id: String
        title: String
        type: MediaType
        releaseYear: Int?
        posterUrl / backdropUrl
        rating: Double?
        cast: List~CastMember~
        seasons: List~Season~
        externalIds: ExternalIds
        sources: List~ProviderRef~
    }
    class Season { id; number; title; providerId; episodes }
    class Episode { id; number; title; durationMinutes?; posterUrl? }
    class ProviderRef { providerId; itemId; locator? }
    class ExternalIds { tmdbId?; imdbId?; kitsuId? }
    class MediaType { <<enum>> MOVIE SERIES ANIME DOCUMENTARY CARTOON }
    Media "1" --> "*" Season
    Season "1" --> "*" Episode
    Media "1" --> "*" ProviderRef
    Media --> ExternalIds
    Media --> MediaType
```

- `Media.id` est stable. On prend la clé d'un identifiant externe (`tmdb:movie:603`, `imdb:tt0133093`, `kitsu:42765`) ; à défaut, `providerId:itemId`. Le même titre garde donc le même id dans la recherche, l'accueil et la bibliothèque.
- `sources` liste tous les providers qui connaissent le titre : la fiche et le lecteur interrogent chacun d'eux.

## 5. Système de providers

### Contrat

```kotlin
interface MediaProvider {
    val info: ProviderInfo                       // id, nom, capacités, types, priorité, config
    suspend fun search(query, types): ProviderResult<List<Media>>
    suspend fun catalog(section, page): ProviderResult<List<Media>>
    suspend fun details(ref): ProviderResult<Media>
    suspend fun episodes(ref, season): ProviderResult<List<Episode>>
    suspend fun streams(request): ProviderResult<List<StreamSource>>
}
```

Chaque opération a une implémentation par défaut qui renvoie `Unsupported`. Un provider n'implémente que ce qu'il sait faire et le déclare dans `capabilities` (`SEARCH`, `CATALOG`, `METADATA`, `STREAMS`). Les flux dont l'URL expire implémentent en plus `ResolvableStreams.resolve`, appelé juste avant la lecture.

### Rôle du ProviderManager

| Opération | Comportement |
|---|---|
| `search(query, types)` | Interroge en parallèle les sources actives. Émet un `SearchProgress` à chaque réponse (affichage progressif), fusionne et classe par pertinence. Met en cache 30 min les recherches complètes. |
| `catalog(section)` | Une rangée d'accueil. Les sources sont entrelacées puis fusionnées, avec un cache de 6 h. |
| `details(media)` | Interroge chaque source du titre. Les sources de métadonnées qui ne le connaissent pas encore peuvent l'identifier par le titre (casting, backdrop, note). L'id d'origine est conservé. |
| `episodes(media, season)` | S'adresse au provider propriétaire de la saison. |
| `streams(media, season, episode)` | Interroge toutes les sources de flux en parallèle et émet les résultats progressivement. |
| `resolve(source)` | Résolution tardive des URL éphémères. |

Chaque appel est protégé par un délai maximal (15 s, ou 45 s pour les flux). Une exception levée par un provider est contenue et convertie en `ProviderError.Unknown`. L'annulation (`CancellationException`) est toujours propagée.

### Fusion des résultats identiques (`MediaMerger`)

Deux résultats décrivent le même titre :

1. s'ils partagent un id IMDb ou Kitsu, ou bien un id TMDB pour le même genre de contenu (les ids de films et de séries TMDB sont des espaces distincts) ;
2. sinon, si un titre normalisé (accents, casse et ponctuation ignorés, titres alternatifs inclus) est commun, que les types sont compatibles et que les années sont égales ou que l'une est inconnue ;
3. jamais si les deux côtés ont des ids différents dans le même catalogue.

Le synopsis du titre fusionné n'est plus « le premier non vide par priorité » : `SynopsisSelector` écarte les textes vides ou génériques, préfère le français à qualité comparable (`Media.synopsisLanguage`), et ne renvoie rien si aucun texte n'est utilisable. TMDB demande l'aperçu anglais en repli, une seule fois et uniquement dans `details()`, quand l'aperçu français est vide.

Le titre fusionné garde toutes les `ProviderRef`. Ses champs viennent de la source de plus haute `metadataPriority` qui les connaît (TMDB 100 > Kitsu 80 > Cinemeta 60 > Jellyfin 50 > Anime-Sama 20 > Internet Archive 10).

### Sources livrées

| Source | Capacités | Types | Configuration | Activée par défaut |
|---|---|---|---|---|
| TMDB | recherche, catalogue, métadonnées | tous | jeton de lecture TMDB (Réglages) | oui |
| Cinemeta | recherche, catalogue, métadonnées | films, séries, documentaires, dessins animés | aucune | oui (s'efface tant que TMDB a un jeton) |
| Kitsu | recherche, catalogue, métadonnées | animes | aucune | oui |
| Internet Archive | recherche, catalogue, métadonnées, flux | films, documentaires, dessins animés du domaine public | aucune | oui |
| Jellyfin | recherche, catalogue, métadonnées, flux | tous | adresse du serveur + clé d'API | oui (inactive tant que non configurée) |
| Anime-Sama | recherche, métadonnées, flux | animes | aucune | oui (comme dans LiliWatch) |

### Catalogue sans jeton TMDB

`ProviderInfo.standsInFor` désigne la source qu'une autre remplace. Tant que cette source est activée et que tous ses champs de configuration sont remplis, `ProviderManager` n'interroge pas la remplaçante pour les rangées, la recherche ni l'enrichissement par titre ; les détails et épisodes des titres qu'elle a déjà fournis restent servis. Cinemeta (`v3-cinemeta.strem.io`, add-on public de Stremio, sans clé) remplace ainsi TMDB : avec un jeton, l'expérience est inchangée.

- Cinemeta est en anglais. Le titre est remplacé par le libellé français de Wikidata (données CC0, requêtes SPARQL par lots de 50 identifiants IMDb, deux lots en parallèle, résultat mis en cache 30 jours, absence de libellé 7 jours). Les résumés et titres d'épisodes restent en anglais (`synopsisLanguage = "en"`), les genres sont traduits.
- Les rangées attendent au plus 2 s les titres français ; ceux qui arrivent plus tard servent à la visite suivante.
- Cinemeta ne fournit jamais de flux. Ses titres portent l'id IMDb et, hors recherche, l'id TMDB, ce qui suffit aux lecteurs adressés par id TMDB.

Pour les animes, Kitsu lit l'id MyAnimeList de l'anime (`include=mappings`) et la table anibridge-mappings (licence MIT, github.com/anibridge/anibridge-mappings) donne l'id TMDB correspondant. Pour une série, `Season.tmdbEpisodeRanges` dit où se trouve chaque plage d'épisodes dans les saisons TMDB : One Piece est une seule entrée dont les épisodes 62 à 77 sont la saison 2 de TMDB. Seules les sources adressées par id TMDB lisent ces plages ; pour les animes, c'est StreamBert, avec `tmdbSeasonOf` et `tmdbEpisodeOf`. La table (environ 10 Mo) est lue en flux, réduite aux entrées MyAnimeList pointant vers TMDB et gardée en cache une semaine. Les plages qui découpent ou regroupent des épisodes sont ignorées ; deux plages qui revendiquent le même épisode (deux numérotations d'une série) rendent la correspondance ambiguë, et elle est écartée.

Movix n'est pas interrogé pour un épisode d'anime : son site les lit avec les lecteurs d'Anime-Sama (ansembed.net, voe…), que la source Anime-Sama propose déjà, et ses catalogues de séries ne répondent rien. Il reste interrogé pour les films d'animation (Le Voyage de Chihiro, Your Name…), que son catalogue de films propose.

### Ajouter une source

1. Créer `providers/<nom>/<Nom>Provider.kt` :

    ```kotlin
    class MonProvider(private val context: ProviderContext) : MediaProvider {
        override val info = ProviderInfo(
            id = "mon-provider",                       // stable : stocké en base
            displayName = "Mon provider",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            supportedTypes = setOf(MediaType.MOVIE, MediaType.SERIES),
            configFields = listOf(ProviderConfigField("apiKey", "Clé d’API", secret = true)),
        )

        override suspend fun search(query: String, types: Set<MediaType>) = withContext(Dispatchers.IO) {
            val key = context.config(info.id, "apiKey") ?: return@withContext ProviderResult.Unsupported
            // appel avec context.httpClient, conversion en Media(sources = listOf(ProviderRef(info.id, …)))
        }
    }
    ```

2. Ajouter `MonProvider(context)` dans `ProviderRegistry.create`.

C'est tout. La recherche, les rangées, la fiche, le choix de source, le lecteur et les Réglages (activation et champs de configuration) prennent la nouvelle source en compte automatiquement.

### Erreurs typées

`ProviderError` distingue `Network`, `Http`, `Parsing`, `NotConfigured`, `NotFound`, `Timeout`, `Unauthorized` et `Unknown`. Un 401/403 de TMDB ou de Jellyfin devient `Unauthorized` : la recherche affiche une note séparée (« TMDB : jeton refusé ou invalide — vérifiez la configuration dans Réglages ») pendant que les résultats des autres sources restent visibles.

### Secrets et sécurité réseau

- **Secrets chiffrés.** Les champs `secret = true` d'une source (jeton TMDB, clé d'API Jellyfin) sont stockés chiffrés en AES-GCM avec une clé de l'Android Keystore (`enc:v1:…`). Une valeur illisible (clé perdue, restauration sur un autre appareil) est considérée comme absente : jamais de plantage. Une valeur en clair héritée est rechiffrée à la première lecture.
- **Jeton TMDB hors de l'APK.** Il est saisi dans l'application (écran de premier lancement ou Réglages) et n'est plus compilé. L'écran de premier lancement n'apparaît qu'une fois, et « Continuer sans TMDB » reste possible.
- **Hôtes privés.** `HostClassifier` est la règle unique : Jellyfin n'accepte le HTTP en clair que vers un hôte local (adresse privée, `.local`, nom sans point, Tailscale `100.64/10`), et le connecteur Anime-Sama refuse de se connecter à un hôte local.
- **Bloqueur de publicités.** Le lecteur web intégré répond par une réponse vide aux requêtes vers une liste explicite d'hôtes de publicité et de mesure d'audience (`AdBlocker`), refuse les nouvelles fenêtres et affiche un compteur discret. Il se désactive dans Réglages › Lecture.
- **Domaine d'Anime-Sama.** L'hôte actif est validé (HTTPS, forme officielle, hors liste de faux sites) et résolu seulement quand une requête échoue, depuis la page relais officielle ; il est mémorisé dans le cache (`anime-sama:domain:v1`, 30 jours). Une nouvelle tentative est faite sur échec passager, et les pannes de connexion deviennent des erreurs typées.
- **Client Anime-Sama.** Redirections suivies seulement vers l'allow-list (hôtes officiels pour le catalogue, hôte du lecteur pour les lecteurs), alias officiels ramenés à l'hôte actif, HTTPS exigé, et `SafeDns` contre le DNS-rebinding. L'espacement de 3 s entre requêtes est conservé.

## 6. Navigation et état

- **Navigation 3.** Les routes ne transportent que des identifiants (`DetailsRoute(mediaId)`, `PlayerRoute(sessionKey, …)`). Aucune URL de flux n'est enregistrée dans la pile sauvegardée.
- **Restauration après la mort du processus.** Avant d'ouvrir une fiche, l'écran appelle `library.remember(media)`. La destination retrouve le titre en mémoire, puis dans l'instantané Room.
- **Un ViewModel par entrée**, avec un `StateFlow` d'états `Loading`/`Content`/`Error`/`Empty`. Les décorateurs Navigation 3 donnent à chaque entrée son propre état.
- **Lecture.** Le choix de source prépare une `PlaybackRequest` (titre, épisode, source résolue, alternatives, position de départ) dans `PlaybackSessionStore`, puis navigue avec sa clé.

```mermaid
sequenceDiagram
    actor U as Utilisateur
    participant S as Recherche
    participant PM as ProviderManager
    participant P as Providers
    participant D as Fiche
    participant SRC as Choix de source
    participant PL as Lecteur
    participant L as Bibliothèque

    U->>S: saisit « dune »
    S->>PM: search("dune")
    PM->>P: search() en parallèle
    P-->>PM: résultats (au fil de l'eau)
    PM-->>S: SearchProgress fusionné
    U->>D: ouvre « Dune (2021) »
    D->>L: remember(media) + markViewed
    D->>PM: details(media)
    U->>SRC: Lecture
    SRC->>PM: streams(media)
    SRC->>L: progress() → « Reprendre à 42:10 »
    U->>PL: choisit une source
    PL->>PM: resolve(source)
    PL->>L: saveProgress() toutes les 10 s
```

## 7. Persistance (deux bases Room, schémas exportés dans `app/schemas`)

| Table | Contenu |
|---|---|
| `media_snapshots` | Dernier état connu de chaque titre ouvert (JSON, sans les saisons) |
| `favorites` | Ma liste |
| `recently_viewed` | Fiches consultées |
| `watch_progress` | Position par film ou par épisode (clé `mediaId\|S<n>\|E<n>`), terminé à 92 % |
| `search_history` | Recherches récentes |
| `cache_entries` (base `darkflix-cache`) | Cache persistant des réponses (avec expiration) |

`darkflix-library` (version 2) contient les données de l'utilisateur ; la migration 1→2 en a retiré le cache, déplacé dans `darkflix-cache` (version 1) pour qu'il ne soit pas sauvegardé. Le drapeau de configuration TMDB est dans `darkflix_setup`. Les préférences de lecture (`darkflix_player`) et la bibliothèque `darkflix-library` sont sauvegardées par Android Backup. Le cache provider `darkflix-cache` et les réglages des sources (`darkflix_providers`, qui contiennent les clés d'API) ne le sont jamais.

## 8. Lecture

- **Media3 ExoPlayer**, piloté hors de la composition. Il passe par `OkHttpDataSource` (en-têtes HTTP de la source) et choisit le type MIME selon `StreamKind` (HLS, DASH, progressif). Les sous-titres externes sont fournis par `SubtitleConfiguration`.
- **Reprise automatique** à la position enregistrée, sauvegarde périodique, et pause quand l'application passe en arrière-plan.
- **Pistes.** Qualité, audio et sous-titres (dont « désactivés »), avec langues préférées mémorisées. Vitesse de lecture.
- **Robustesse.** « Source suivante » en cas d'erreur, et reprise à la dernière position.
- **Épisodes.** Épisode suivant automatique, avec compte à rebours annulable. Au changement d'épisode sur place, la session est remise au nouveau `PlayerViewModel` sans double chargement.
- **Télécommande** (`PlaybackInteraction`). Sur la vidéo nue : gauche/droite avancent de 10 s, avec accélération quand la touche reste enfoncée (jusqu'à ×6), OK met en pause, haut/bas affichent les commandes. Sur la timeline, gauche/droite avancent. Retour ferme d'abord le panneau de réglages, puis quitte le lecteur. Les commandes ne se masquent que pendant la lecture.
- **Sources `WEB_EMBED`.** WebView isolée, détruite à la sortie.

**Refus du serveur en cours de lecture.** Certains hébergeurs (dont celui du premier lecteur d'Anime-Sama) répondent 404 sur quelques segments pendant environ une minute, puis les servent à nouveau sur le même lien. D'autres signent leurs liens pour une durée limitée et répondent 403 ensuite. `PlaybackRecovery` décide alors de la suite, sans dialogue : recharger la même source après une attente croissante (environ une minute en tout), en levant la qualité imposée dès le deuxième essai, ou demander un nouveau lien avec `ProviderManager.renew` (à partir de `StreamSource.unresolved`, la source avant résolution). Un flux capturé dans une page est capturé à nouveau. Le dialogue ou la source suivante n'arrivent qu'une fois ces essais épuisés. Une source refusée avant sa première image cède la place tout de suite s'il en reste une autre. Un fichier de sous-titres refusé est lu comme un fichier vide et n'arrête pas la vidéo.

## 9. Performances

- Client OkHttp unique : pool de connexions partagé et cache disque de 50 Mo.
- Cache à deux niveaux : LRU mémoire de 200 entrées devant Room, avec purge périodique des entrées expirées.
- Chargement progressif : résultats de recherche et sources au fil des réponses, rangées d'accueil indépendantes, épisodes chargés à la demande par saison.
- Images Coil aux tailles TV (affiches w342, backdrops w1280), sans charger les originaux.

## 10. Qualité

- Tests unitaires JVM : fusion, orchestration (timeouts, erreurs, cache), providers (MockWebServer), logique des ViewModels et du lecteur.
- Commande de vérification : `./gradlew :app:testDebugUnitTest :app:assembleDebug`.
