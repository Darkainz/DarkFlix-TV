<div align="center">

<img src="docs/screenshots/banner.png" alt="DarkFlix TV" width="420">

# DarkFlix TV

**A dark, cinematic home screen for Android TV, phones, tablets and Windows.**<br>
Browse, pick a title and play it, all from the D-pad or your fingertips.

[![Release](https://img.shields.io/github/v/release/Darkainz/DarkFlix-TV?style=for-the-badge&color=ff6b3d)](https://github.com/Darkainz/DarkFlix-TV/releases)
[![CI](https://img.shields.io/github/actions/workflow/status/Darkainz/DarkFlix-TV/android-ci.yml?branch=main&style=for-the-badge&label=CI)](https://github.com/Darkainz/DarkFlix-TV/actions/workflows/android-ci.yml)
[![License](https://img.shields.io/github/license/Darkainz/DarkFlix-TV?style=for-the-badge)](LICENSE)
![Android](https://img.shields.io/badge/Android-TV%20%C2%B7%20Phone%20%C2%B7%20Tablet-3ddc84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?style=for-the-badge&logo=kotlin&logoColor=white)

[Download](#download-darkflix) · [Install](#install) · [Build](#build-from-source) · [Roadmap](docs/ROADMAP.md)

</div>

> A personal prototype. What is available depends on the services behind it and may change.

## Download DarkFlix

Both files are on the **[latest release](https://github.com/Darkainz/DarkFlix-TV/releases/latest)**:

| Device | File to download |
|---|---|
| Android TV, Android phone or tablet | `DarkFlix-TV-<version>.apk` |
| Windows 10 or 11, 64-bit (from 0.3.8) | `darkflix-<version>-win-x64-nsis.exe` |

![Home screen on Android TV](docs/screenshots/tv-home.jpg)

## Why DarkFlix?

- 🎬 **Made for the remote:** every screen is built around D-pad focus, with a clear glowing focus ring.
- 📱 **One APK, three form factors:** the same app adapts to TV, phone and tablet, with a bottom navigation bar and touch controls on mobile.
- 🔎 **Global search:** results from every enabled source arrive progressively, merged so one title appears once.
- 🌸 **Anime that works:** French and original-language versions (VF / VOSTFR), season and episode matching, wide coverage.
- ▶️ **Resume where you left off:** progress, next episode, subtitles and audio tracks.
- 🧩 **Pluggable sources:** a source is one class and one line in the registry.
- 🔐 **Private by design:** your key is stored encrypted on the device, never in the APK or the repository.

| Details and episodes | Settings |
|---|---|
| ![Title details](docs/screenshots/tv-details.jpg) | ![Settings](docs/screenshots/tv-settings.jpg) |

![Search on a tablet](docs/screenshots/tablet-search.jpg)

## Sources

| Source | Provides |
|---|---|
| [TMDB](https://www.themoviedb.org/) | Catalogue and metadata: posters, cast, seasons |
| [Kitsu](https://kitsu.app/) | Anime metadata |
| Anime-Sama | Anime episodes, VF and VOSTFR |
| Internet Archive | Public-domain films and series |
| Jellyfin | Your own media server, direct playback |

Each source can be turned on or off in **Settings › Sources**.

## Install

### Android TV, phone or tablet

1. Download the APK from the [latest release](https://github.com/Darkainz/DarkFlix-TV/releases/latest).
2. Install it on your device. On Android TV, use `adb install` or a file manager app; on a phone or tablet, open the APK and allow installs from this source.
3. On first launch, enter your free TMDB read access token (saved encrypted on the device), or continue without one for a basic catalogue with English summaries.

Requires Android 6.0 or later (API 23+).

### Windows

1. Download the `.exe` from the [latest release](https://github.com/Darkainz/DarkFlix-TV/releases/latest) and run it.
2. The installer is not signed yet. If Windows shows "Windows protected your PC", choose **More info**, then **Run anyway**.
3. Follow the steps. DarkFlix is installed for your user account only; no administrator rights are needed.

Some players need the Microsoft Edge WebView2 Runtime, which Windows 11 already has. Uninstalling keeps your list, progress and settings unless you tick the box that deletes them.

### Updates

Both apps check GitHub Releases when they open and once a day while they run. They download and verify a new version, then ask before installing it; Android also asks you to confirm in its own installer. This is not a push notification. Android versions older than 0.3.4 have to be updated by hand once.

## Build from source

You need JDK 17, the Android SDK with API 36, and ideally Android Studio.

```powershell
.\gradlew.bat :shared:test :desktop:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

To run the Windows app from source, on Windows:

```powershell
.\gradlew.bat :desktop:run
```

On macOS or Linux, use `./gradlew` with the same tasks.

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The release build is unsigned and not tuned for debugging; sign it with your own key before installing it. For anything about smoothness, test the release build: the debug one is noticeably slower on a TV.

## Configuration

Some features need a personal key, which you enter in the app (first launch, or Settings). It is stored encrypted on the device and is never part of the APK, the build configuration or the repository, so nothing is needed to build.

In **Settings › Lecture** and the in-player track settings, video enhancement is off by default and offers OFF, STANDARD and AUTO. STANDARD applies a mild OpenGL unsharp mask to positively identified SDR video; AUTO enables it only on a compatible device and suspends it after repeated dropped frames. It is not AI upscaling and does not create new detail. HDR and unknown formats are left untouched, and processing failures retry normal playback. AUTO stays suppressed after an enhancement failure until the user changes modes. The compatibility gate checks reported OpenGL ES 2+; actual shader support is exercised only when playback starts.

## Project layout

- `app/src/main/kotlin/.../ui/`: Compose screens and the Android TV interface.
- `app/src/main/kotlin/.../data/`: data, caching and providers.
- `app/src/test/`: unit tests.
- `docs/`: [architecture](docs/ARCHITECTURE.md), [roadmap](docs/ROADMAP.md), [releasing](docs/RELEASING.md) and design notes; not build inputs.

See [CONTRIBUTING.md](CONTRIBUTING.md) for development and pull request guidance.

## Disclaimer

DarkFlix TV is a client: it does not host, store or distribute any media. It uses the TMDB API but is not endorsed or certified by TMDB. You are responsible for what you watch and for respecting the laws and terms that apply to you.

## License

The source code is licensed under the MIT License; see [LICENSE](LICENSE). Third-party services, trademarks, artwork and media remain subject to their respective owners' terms and rights. The screenshots show titles and artwork from third-party catalogues for illustration only.

The bundled [Inter](https://github.com/google/fonts/tree/99c71a05dd6b9e1224bd42d3ecef52ad91f72f65/ofl/inter) font by Rasmus Andersson and [Cormorant Garamond](https://github.com/google/fonts/tree/99c71a05dd6b9e1224bd42d3ecef52ad91f72f65/ofl/cormorantgaramond) by Christian Thalmann are licensed under the SIL Open Font License 1.1; see [the font licenses](app/src/main/assets/licenses/).
