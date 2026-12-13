# LiliWatch

LiliWatch is an Android TV anime catalogue and playback app built with Kotlin and Jetpack Compose. It uses Kitsu to recognize titles, Anime-Sama to confirm catalogue availability and provide episode data, and AndroidX Media3 for playback. TMDB is an optional source for episode artwork.

> This project is a prototype. Catalogue availability and playback depend on the upstream services and may change.

## Requirements

- JDK 17
- Android SDK with API 36
- Android Studio (recommended)

## Build and test

On Windows:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

On macOS or Linux:

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Optional TMDB artwork

TMDB artwork is optional; the app can use its other artwork sources without a TMDB token. For local development, provide a TMDB read access token using one of these methods:

- Set the `TMDB_READ_ACCESS_TOKEN` environment variable or Gradle property.
- Add `tmdb.readAccessToken=YOUR_TOKEN` to the ignored `local.properties` file.

Do not commit tokens or signing credentials. The app embeds this value in its build configuration, so it can be extracted from an APK; do not treat it as a secret suitable for a public client or production distribution. Follow TMDB's current API and attribution requirements.

## Project layout

- `app/src/main/kotlin/.../data/search/` — Kitsu-to-Anime-Sama search orchestration and Room-backed cache.
- `app/src/main/kotlin/.../data/catalog/` — Anime-Sama catalogue and playback data.
- `app/src/main/kotlin/.../data/metadata/` — Kitsu and optional TMDB metadata.
- `app/src/main/kotlin/.../ui/` — Compose screens and Android TV UI.
- `app/src/test/` — unit tests.
- `app/docs/design/` — player design references.
- `LiliWatch_Cahier_des_charges_v3.pdf` — project requirements.

See [CONTRIBUTING.md](CONTRIBUTING.md) for development and pull request guidance.

## License

The LiliWatch source code is licensed under the MIT License; see [LICENSE](LICENSE). Third-party services, trademarks, artwork, and media remain subject to their respective owners' terms and rights.
