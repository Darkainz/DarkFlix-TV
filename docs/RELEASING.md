# Releasing

A release is published by the `Release` workflow ([release.yml](../.github/workflows/release.yml)) when a tag like `v0.3.1` is pushed. It runs the unit tests, builds the release APK, signs it with the project key and attaches it to a GitHub release, with its SHA-256.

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

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, merge that to `main` through a pull request.
2. Tag the merge commit with the same version and push the tag:

```powershell
git switch main
git pull --ff-only
git tag v0.3.1
git push origin v0.3.1
```

3. The workflow fails early if the tag does not match `versionName`, or if a secret is missing. When it succeeds, the release appears on the [Releases](https://github.com/Darkainz/DarkFlix-TV/releases) page with the APK attached and automatically generated notes.
