# Releasing

A release is published by the `Release` workflow ([release.yml](../.github/workflows/release.yml)) when a tag like `v0.3.1` is pushed. It runs the unit tests, builds the release APK, signs it with the project key and attaches it to a GitHub release, with its SHA-256.

The workflow also attaches `latest.json`, which the app checks on launch and once per day while it remains open. When a newer version is available, the app downloads the APK, verifies its SHA-256, then opens Android's package installer. The user must allow installs from DarkFlix TV when prompted and confirm each installation; Android does not permit this app to install updates silently. This is an in-app check, not a push notification, so an update is discovered when the app is opened or while it is running.

Version 0.3.4 is the first release with the update checker. Users already on an earlier version must install 0.3.4 once from GitHub Releases; subsequent releases can be found by the app. Google Play distribution is not configured.

## One-time setup

The signing key lives outside the repository. Add two repository secrets under **Settings › Secrets and variables › Actions**:

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | the keystore file `darkflix-release.jks`, encoded in base64 |
| `RELEASE_KEYSTORE_PASSWORD` | the password of the keystore and of the key (alias `darkflix`) |

With the GitHub CLI, from the folder that holds the key (the file content never appears on screen):

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("darkflix-release.jks")) | gh secret set RELEASE_KEYSTORE_BASE64 --repo Darkainz/DarkFlix-TV
```

```powershell
Get-Content -Raw password.txt | gh secret set RELEASE_KEYSTORE_PASSWORD --repo Darkainz/DarkFlix-TV
```

Keep a backup of the key and its password in a safe place. If the key is lost, updates cannot be installed over existing installs.

## Making a release

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` (both must increase for a user update), then merge that change to `main` through a pull request.
2. Tag the merge commit with the same version and push the tag:

```powershell
git switch main
git pull --ff-only
git tag v0.3.4
git push origin v0.3.4
```

3. The workflow fails early if the tag does not match `versionName`, or if a secret is missing. When it succeeds, the release appears on the [Releases](https://github.com/Darkainz/DarkFlix-TV/releases) page with the signed APK, SHA-256 file, update metadata and automatically generated notes. Keep the metadata schema and `latest.json` filename in sync with the app's update checker.

## The Windows app

The same workflow builds the Windows installer (`darkflix-<version>-win-x64-nsis.exe`) with its bundled Java runtime, and attaches it with `latest.yml`, which the installed app reads to update itself. A stable release is published only when both the APK and the installer were built.

The installer is not signed, so Windows may warn before running it.

### A Windows beta

A tag such as `v0.3.8-beta.1` publishes the Windows installer alone, as a pre-release. The Android app does not see pre-releases. The version in the tag must be above `versionName`, which does not change for a beta.

```powershell
git tag v0.3.8-beta.1
git push origin v0.3.8-beta.1
```

If the workflow fails and you do not re-run it to success, delete the tag (`git push origin :refs/tags/v0.3.8`): an installed beta takes the highest tag for a release, and its update check fails while that tag has none. This holds for stable tags too.

An installed beta updates itself to later betas and to stable releases. The updater looks for betas among the ten most recent releases only.

### Building the installer locally

On Windows only:

```powershell
.\gradlew.bat :desktop:packageNsis
```

The installer is written under `desktop/build/compose/binaries/main/nsis/`. The installed app keeps a log in `%LOCALAPPDATA%\DarkFlix\logs\`. Uninstalling keeps the data in `%LOCALAPPDATA%\DarkFlix`, unless the user ticks the box which deletes it.
