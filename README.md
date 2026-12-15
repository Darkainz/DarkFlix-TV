# DarkFlix TV

DarkFlix TV is an Android TV discovery and playback app built with Kotlin and Jetpack Compose. It aggregates providers for search, catalogues, metadata and playback through a single provider system. The current sources are TMDB, Kitsu, Internet Archive, Jellyfin and the legacy Anime-Sama adapter.

> This project is a prototype. Catalogue availability and playback depend on the upstream services and may change.

## Requirements

- JDK 17
- Android SDK with API 36
- Android Studio (recommended)

## Build and test

The canonical Android application is the `:app` Gradle module. Run its unit tests and assemble both Android variants with:

On Windows:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

On macOS or Linux:

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The historical material in `docs/legacy-liliwatch/` and the player mockups in `docs/design/player/stitch_liliwatch_android_tv_player/` are reference archives only. They are not app source, Gradle modules, or separate build targets; do not build them as another application.

## TMDB provider

TMDB supplies search, catalogue and metadata for configured title types. The other providers work without it, but TMDB operations stay unavailable until a TMDB read access token (the v4 "API Read Access Token" of your themoviedb.org account) is configured.

The token is entered in the app: on the first launch a set-up screen offers to paste it (or to continue without), and it can be replaced or removed at any time in Settings › Sources › TMDB. It is stored encrypted on the device (AES-256/GCM with a key held by the Android Keystore) and is never displayed afterwards. It is not part of the APK, the build configuration, `local.properties` or any environment variable, so no token is needed to build the app and none can be extracted from an APK.

The same encryption protects the other secret provider settings, such as the Jellyfin API key. The settings file is excluded from backups: the key is bound to the device, so a restored token could not be decrypted anyway and would have to be entered again.

Follow TMDB's current API and attribution requirements.

## Project layout

- `app/src/main/kotlin/.../data/search/` — Kitsu-to-Anime-Sama search orchestration and Room-backed cache.
- `app/src/main/kotlin/.../data/catalog/` — Anime-Sama catalogue and playback data.
- `app/src/main/kotlin/.../data/metadata/` — Kitsu and optional TMDB metadata.
- `app/src/main/kotlin/.../ui/` — Compose screens and Android TV UI.
- `app/src/test/` — unit tests.
- `docs/design/` — design references and archived player mockups; not build inputs.
See [CONTRIBUTING.md](CONTRIBUTING.md) for development and pull request guidance.

## License

The LiliWatch source code is licensed under the MIT License; see [LICENSE](LICENSE). Third-party services, trademarks, artwork, and media remain subject to their respective owners' terms and rights.

The bundled [Inter](https://github.com/google/fonts/tree/99c71a05dd6b9e1224bd42d3ecef52ad91f72f65/ofl/inter) font by Rasmus Andersson and [Cormorant Garamond](https://github.com/google/fonts/tree/99c71a05dd6b9e1224bd42d3ecef52ad91f72f65/ofl/cormorantgaramond) by Christian Thalmann are licensed under the SIL Open Font License 1.1; see [the font licenses](app/src/main/assets/licenses/).
