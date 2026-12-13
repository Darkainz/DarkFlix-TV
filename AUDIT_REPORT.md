# LiliWatch project audit

Audit date: December 12, 2026
Scope: source and build configuration review; no application code changed.

## Executive summary

LiliWatch is a native Compose for TV prototype with Navigation 3, a Room-backed library/cache, an Anime-Sama HTML connector, Kitsu metadata lookup, and Media3/WebView playback paths. The screens and playback components are substantial, but the app's composition root still selects `FakeAnimeRepository` for core screens while separately grafting real search results into in-memory state. The current source contains demonstrable fabricated catalog and playback values. The first engineering priority is to stop presenting those values as real data and make the real-versus-demo boundary explicit before expanding the redesign.

The supplied Stitch archive contains seven HTML screens (home, explorer, details, search, library, settings, and player). Its CSS variables use the requested dark palette, including `#101114`, `#F47545`, `#F2F0F4`, and `#ABABAF`. It is suitable as a visual reference; the project uses native Compose and does not need to render those pages in a WebView.

## Architecture and data flow

- `Navigation.kt:45-61` is the composition root. It constructs the fake repository, providers, Room database, navigation back stack, and mutable real-catalog maps.
- `Navigation.kt:91-145` receives search input, reads/writes the Room payload cache, fetches through the HTML connector, then converts search rows into domain `Anime` objects and holds them in Compose state.
- `Navigation.kt:148-212` fetches a real detail page, season page, and first-season episodes inside a route effect. The same code supplies fallback season data and hard-coded episode facts (see Data integrity).
- `Navigation.kt` also handles favorite/history writes and player routing later in the file. This coupling makes loading/error state and request lifecycle hard to reason about, and directly creates detached `CoroutineScope`s for some writes.
- Navigation 3 routes are centralized and top-level switching clears the stack (`Navigation.kt:63-79`). `NavDisplay` owns back-stack behavior; UI components separately implement their own back callbacks and focus behavior.
- `AnimeRepository.kt` is a synchronous repository contract while network-backed work is called from UI/navigation callbacks. This mismatch is a sign to introduce a focused suspend-based catalog boundary when the real repository is wired, rather than adding broad layers everywhere.

## Confirmed strengths

- Native TV Compose and TV Material components are used across the screens; HTML exports are not embedded in the app.
- `AnimeSamaHttpClient.kt:14-28,47-51` keeps OkHttp work on `Dispatchers.IO`, serializes calls with a mutex, and preserves 10-second connect/read timeouts and a minimum three-second inter-request delay.
- The connector separates search, details, and episode parsing (`AuthorizedCatalogProvider.kt`); Room stores expiring payloads and local favorite/history state (`LocalStoragePlaceholders.kt`).
- Media3 and WebView are separate player screens, and the playback provider resolves a reader on demand rather than modeling a resolved stream as ordinary catalog data.
- TV cards and controls use focus-aware styles; Lazy lists use stable item keys in several catalog/episode paths.
- Existing unit coverage is limited to `FakeAnimeRepositoryTest.kt`; its current focus is demo repository behavior, not the real connector, persistence migrations, or UI focus.

## Findings requiring action

### Critical: demo data is the default visible home catalog

`Navigation.kt:48` instantiates `FakeAnimeRepository`; `Navigation.kt:82-89` uses it for home rows and later details can resolve through `repository.getAnimeById` (`Navigation.kt:149-151`). `FakeAnimeRepository.kt` constructs fictional entries, years, season counts, episode durations, summaries, and player options. Although the class name signals its nature, the app's normal route does not make the demo mode explicit. Keep it isolated behind an explicit development/demo choice or replace it with a real repository before treating the app as a real catalog client.

### Critical: missing source details are replaced with invented availability

When a detail lookup fails or returns no seasons, `Navigation.kt:161-173` creates a Saison 1 / VOSTFR season at a guessed URL. This can make unavailable information look confirmed and can produce broken playback routes. Preserve the empty/unknown state and show an error or retry affordance instead.

### Critical: episode facts are fabricated

`Navigation.kt:186-194` and `Navigation.kt:293-299` assign every parsed episode a 24-minute duration and generic summary even though the connector's `AnimeSamaEpisode` model only contains number and optional reference (`AuthorizedCatalogProvider.kt:47-51`). `EpisodesScreen.kt:201-213` displays the duration. Domain `Episode.durationMinutes` is non-null (`AnimeModels.kt:35-46`), so the model cannot represent unknown duration cleanly. Make unknown metadata nullable/absent and omit it in UI.

### High: the playback route contains a sample video fallback

The player route in `Navigation.kt` (around lines 313-340) calls the fake repository for options and includes a public sample MP4 fallback. A real catalog miss must never turn into a sample stream under the selected anime title. Remove this fallback as part of wiring real playback and surface “no authorized reader available” instead.

### High: real catalog list entries have placeholder metadata

`Navigation.kt:122-139` creates search-result Anime with generated accent colors, empty genres/seasons, a synopsis containing the detail URL, and `releaseYear = 0`. Details UI displays year and season/episode counts (`DetailsScreen.kt:92-96`) without hiding unknown values. Search results also have poster URLs in the source entry model, but only detail parsing populates poster URLs into the current domain object. Treat missing facts as missing and show source attribution separately from a synopsis.

### High: cache parsing and requests lack a unified failure state

Search cache deserialization at `Navigation.kt:101-104` is not guarded. Cache read/write and network work are embedded in the composable route callback. A malformed/stale payload or thrown request can escape the intended empty-results UI. Provider methods commonly collapse failures to empty/null, which makes “no results” indistinguishable from “network/parser failure.” Introduce a small typed result for catalog operations and handle corrupt cache entries as misses.

### High: detail requests load only the first season's episodes initially

`Navigation.kt:174-180` fetches episode data only for index zero; later seasons are loaded on demand through a separate callback (around lines 281-306). This is a reasonable request-volume strategy, but the model/UI currently use an empty list for both “not loaded” and “loaded with zero episodes.” Represent the loading/loaded-empty/failed states distinctly and keep the one-request policy intact.

### Medium: image loading path needs verification

`TvComponents.kt` defines stylized placeholder artwork and poster cards, while current domain/search mapping carries poster URLs. No image-loader dependency appears in `app/build.gradle.kts`; verify whether a network image path exists before adding one. If absent, choose and justify a TV-suitable loader, cache policy, and bounded image sizing. Do not render full poster assets eagerly.

### Medium: metadata enrichment can be mismatched and is not represented as a distinct source

`DetailsScreen.kt:75-79` searches Kitsu by title and stores the result in local Compose state. The inspected call path does not expose an explicit match-confidence/source check, loading/error state, or persistent cache. Keep source catalog facts separate from Kitsu fields, avoid overwriting source facts, and expose only a verified match.

### Medium: request lifecycle and local writes are scattered

Some persistence and loading callbacks create unowned `CoroutineScope(Dispatchers.IO/Main)` instances inside UI/navigation code (`Navigation.kt` and `PlayerSelectionScreen.kt`). These jobs are not tied to a screen lifecycle and may outlive the route. Move the operations to lifecycle-owned scopes or a small state holder where justified; preserve the shared HTTP client's mutex and delay.

### Medium: focus and restoration have partial support, not end-to-end proof

Focus-visible TV Material styles are present in `TvComponents.kt`, `HomeScreen.kt`, `SearchScreen.kt`, `DetailsScreen.kt`, and `EpisodesScreen.kt`. The inspected routes do not persist focus identity or scroll position across route changes, and there are no focus/navigation tests in `app/src/test`. Current screenshots/status notes are not a substitute for repeatable remote-control validation. Test entry focus, return focus, D-pad transitions, dialog focus, and scrolling on emulator and TCL hardware.

### Security and reliability notes

- `AuthorizedCatalogProvider.kt:104` accepts both HTTP and HTTPS for parsed search links, while most detail/reader parsing requires HTTPS. Validate scheme and host consistently before requests.
- The HTML connector logs search query and result count (`AuthorizedCatalogProvider.kt:115`); avoid logging user-entered search terms.
- HTTP calls serialize correctly in the shared client, but provider composition should ensure every request uses that shared client. Do not add parallel fan-out that bypasses its policy.
- The audit did not validate the legal authorization or scope for any remote source. Catalog metadata access and playback rights must remain separately established.
- No DRM/CAPTCHA/anti-bot bypass or video download implementation was observed in the reviewed source. This is a source inspection finding, not a legal determination.

## UI and Stitch reference review

All seven Stitch exports are HTML reference files. Their recurring palette matches the mission. The Compose app already has a coherent dark palette and TV-focused cards, but the current UI/data integration does not yet realize the full reference set: there is no clearly identified Explorer route in the inspected navigation keys, and home content is fake. Artwork, loading/error/empty states, data provenance, and focus restoration are the main gaps to address before fine visual polishing. Keep the redesign incremental and native.

## Build and tests reviewed

- Gradle config uses Kotlin, Compose compiler, Android TV Material, Navigation 3, Room/KSP, OkHttp, Jsoup, Kotlin serialization, Media3, and JUnit/coroutines-test (`app/build.gradle.kts`). No extra image-loading dependency is declared.
- One unit test source exists: `app/src/test/kotlin/com/liliwatch/tv/data/catalog/FakeAnimeRepositoryTest.kt`.
- Existing report text claims prior successful builds/tests and TCL runs, but those historical claims were not re-run or independently verified during this read-only audit session.
- The supplied folder is not a Git repository (`git status` reports “not a git repository”), so no tracked/untracked diff or commit history could be inspected. Establish the intended repository root before implementation if version history is expected.

## Prioritized roadmap

1. **Data integrity boundary:** make demo mode explicit; remove fabricated season/episode facts and sample-stream fallback; model unknown values and catalog/network errors distinctly.
2. **Catalog reliability:** validate source URLs, guard cache decoding, add typed connector outcomes, and add parser tests using local HTML fixtures. Keep request serialization, three-second spacing, and timeouts unchanged.
3. **Small integration boundary:** move catalog/cache/library orchestration out of `Navigation.kt` into a repository/state holder only where it removes concrete UI-owned networking and lifecycle problems. Avoid broad framework additions.
4. **Complete data-backed routes:** add/confirm Explorer, wire home/library/search to real data, map source artwork, and keep Kitsu enrichment explicitly separate.
5. **TV usability:** make focus targets/restoration deterministic; verify back, D-pad, scrolling, loading, empty, error, and dialog states through the full route sequence.
6. **Reference-led UI pass:** compare each Compose screen against its Stitch export at 1920×1080; refine hierarchy, spacing, typography, and image treatment while retaining native controls.
7. **Playback validation:** preserve Media3/WebView, validate supported authorized sources, errors, audio/subtitle/resolution controls, and remote behavior without logging resolved URLs.
8. **Performance and release checks:** measure representative TV performance, review image/memory/network behavior, run Gradle build and unit/integration checks, and repeat the TCL flow.

## Risk register

| Risk | Evidence | Control |
|---|---|---|
| Fictional values shown as catalog facts | `FakeAnimeRepository.kt`; `Navigation.kt:161-194` | Explicit demo boundary; unknown fields remain absent |
| Wrong or unavailable playback target | `Navigation.kt` player route; guessed season fallback | No sample/guessed fallback; typed unavailable state |
| Cache/parser failure appears as empty search or crashes | `Navigation.kt:101-104`; provider null/empty returns | Safe cache miss and explicit error outcomes |
| Remote requests violate source policy | shared client currently serializes and spaces requests | Reuse one client; no concurrent bypass |
| Focus regression during redesign | no UI/focus tests; route-level state reset | Add focused tests and validate with D-pad on TCL |
| Build/review history unavailable | workspace has no `.git` metadata | Confirm intended repository root and use incremental tracked changes |
