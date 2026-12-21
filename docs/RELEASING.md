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
