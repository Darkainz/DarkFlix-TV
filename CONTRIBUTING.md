# Contributing

Thanks for helping improve DarkFlix TV. Please keep changes focused and preserve the existing Android TV and D-pad experience.

## Canonical app and archived references

The only Android app build target is the `:app` Gradle module. The archived source notes in `docs/legacy-liliwatch/` and the player mockups in `docs/design/player/stitch_liliwatch_android_tv_player/` are documentation/design references, not a second application or build project. Keep them out of app builds; retain them when useful as historical context.

## Before opening a pull request

1. Describe the user-visible problem and the intended change.
2. Keep the existing data sources and playback flow intact unless the change specifically requires otherwise.
3. Add focused unit tests for new or corrected behavior.
4. Run the relevant tests and build for the canonical `:app` module:

   ```powershell
   .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
   ```

5. Summarize the behavior changed, tests run, and any device-only checks still needed.

## Data and credentials

- Do not add API tokens, signing keys, local configuration, or personal device data to commits.
- Use `local.properties` or environment/Gradle properties for local configuration; it is not a secure way to protect a value embedded in a client APK.
- Do not invent catalogue URLs, anime availability, seasons, episodes, or playback streams. Keep confirmed Anime-Sama data distinct from metadata-provider matches.
- Respect the terms, rate limits, and attribution requirements of upstream services.

## Pull requests

- Keep each pull request focused and explain any user-facing or compatibility impact.
- Include screenshots only when they are necessary to explain a UI change; remove device identifiers and personal information first.
- Call out anything that still needs validation on a physical Android TV device.
