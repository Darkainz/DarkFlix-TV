# DarkFlix TV

A dark, cinematic home screen for Android TV, built with Kotlin and Jetpack Compose and designed for the remote: browse, pick a title and play it, all from the D-pad. The same app also runs on Android phones and tablets, with a touch interface.

> A personal prototype. What is available depends on the services behind it and may change.

## Requirements

- JDK 17
- Android SDK with API 36
- Android Studio (recommended)

## Build and test

The app is the `:app` Gradle module.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

On macOS or Linux, use `./gradlew` with the same tasks.

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The release build is unsigned and not tuned for debugging; sign it with your own key before installing it on a device. For anything about smoothness, test the release build: the debug one is noticeably slower on a TV.

## Configuration

Some features need a personal key, which you enter in the app (first launch, or Settings). It is stored encrypted on the device and is never part of the APK, the build configuration or the repository, so nothing is needed to build.

## Project layout

- `app/src/main/kotlin/.../ui/` — Compose screens and the Android TV interface.
- `app/src/main/kotlin/.../data/` — data, caching and providers.
- `app/src/test/` — unit tests.
- `docs/` — design notes and references; not build inputs.

See [CONTRIBUTING.md](CONTRIBUTING.md) for development and pull request guidance.

## License

The source code is licensed under the MIT License; see [LICENSE](LICENSE). Third-party services, trademarks, artwork and media remain subject to their respective owners' terms and rights.

The bundled [Inter](https://github.com/google/fonts/tree/99c71a05dd6b9e1224bd42d3ecef52ad91f72f65/ofl/inter) font by Rasmus Andersson and [Cormorant Garamond](https://github.com/google/fonts/tree/99c71a05dd6b9e1224bd42d3ecef52ad91f72f65/ofl/cormorantgaramond) by Christian Thalmann are licensed under the SIL Open Font License 1.1; see [the font licenses](app/src/main/assets/licenses/).
