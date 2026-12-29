# In-player source switching Implementation Plan

> **For agentic workers:** execute task by task, in order. Each task ends with green tests and one local commit.

**Goal:** change provider, player or server from inside every DarkFlix player without leaving playback, and pick one automatically within a provider.

**Architecture:** the selection rules and the panel model are pure code in `:shared`; `PlaybackController` owns a live per-episode source list and every switch. Android and Windows only draw the panel and call the controller.

**Tech Stack:** Kotlin, Compose (Android TV/phone/tablet), Compose Desktop, Media3, WebView, WebView2.

**Spec:** `docs/superpowers/specs/2026-12-29-smart-source-selection-design.md`, amended by the user's clarification (summed up in the constraints below).

## Global Constraints

- The sources button is in the controls of all four players: Media3, `EmbeddedWebPlayer`, the Windows native player and WebView2; on TV, phone, tablet and PC. Its icon stands for servers/several sources, and it is separate from the audio/video/subtitle settings.
- The button opens a panel over the current player. Never navigate to another screen to switch.
- Panel: providers, then for each "Automatique" and its real players. Never invent a player or server.
- Automatic pick order: playable and supported by the platform; no recent failure; requested language (then unknown, then a French viewer's "VO"); best known quality not above the maximum set (then unknown, then above); worked before; native before web page; name, then id (independent of arrival order). Unknown stays unknown. No score.
- Example that must pass: VF 720p, VF 1080p, VOSTFR 4K, preference fr / 1080 → VF 1080p.
- At most 3 automatic tries within a provider. Never switch provider without saying so; after a manual choice never switch provider by itself.
- Switching never writes global preferences. Position, season, episode kept; never apply a position to another episode.
- A failed new player never closes playback; offer another player and going back to the previous one.
- Human checks stay the user's own action: nothing clicks, scripts or bypasses them.
- BingeBang: reuse its existing server/quality commands; no second mechanism.
- Every new text in `app/src/main/res/values{,-en}/strings.xml`, French and English. Files keep their line endings.
- Branch `feature/smart-source-selection`, local commits only, no push. Commit trailer: `Co-Authored-By: Claude Sonnet 5.6 <noreply@anthropic.com>`.
- Keep dark background, orange accent (`Ember`), visible focus. Do not copy BingeBang's design.

## Review Focus

- A provider answers after the panel is open, or never: the list updates, focus does not jump.
- Episode changes while a switch or a search is running: the old result is ignored.
- The new video is much shorter or longer than the old one: the viewer is told; no seek past the end.
- A TV viewer opens the panel over a web page: D-pad stays in the panel, Back closes it and gives the page its keys again.
- Offline: nothing is remembered against a source, and nothing loops.

---

### Task 1: Shared selection, panel model and controller

**Files:** Create `shared/src/main/kotlin/com/darkflix/tv/playback/{SourcePick,SourcePanel,ResumeCheck}.kt` and their tests in `shared/src/test/kotlin/com/darkflix/tv/playback/`. Modify `playback/SourceRanking.kt`, `ui/player/PlaybackController.kt`, both `strings.xml`.

**Interfaces — Produces:**
- `data class PickPreference(val language: String?, val maxHeight: Int?, val supports: (StreamSource) -> Boolean = { true })`
- `enum class PickReason { ONLY, LANGUAGE, QUALITY, RELIABILITY, PLAYER, DEFAULT }`
- `SourcePick.order(sources, preference, memory: (StreamSource) -> Int, playedHeight: (StreamSource) -> Int): List<StreamSource>` (playable and supported only)
- `SourcePick.reason(ordered, preference, memory, playedHeight): PickReason` — the first criterion separating the first from the second.
- `data class PanelEntry(val source: StreamSource, val name: String, val current: Boolean, val unavailable: String?)` — `name` is the label without its "Provider · " prefix.
- `enum class PanelStatus { SEARCHING, READY, EMPTY, FAILED }`
- `data class PanelGroup(val providerId: String, val providerName: String, val status: PanelStatus, val entries: List<PanelEntry>, val auto: StreamSource?, val reason: PickReason?, val current: Boolean)`
- `ResumeCheck.check(oldDurationMs: Long, newDurationMs: Long, positionMs: Long): ResumeVerdict` with `enum class ResumeVerdict { SAME, DIFFERENT_LENGTH, BEYOND_END }`: unknown duration → SAME; position > new − 10 000 → BEYOND_END; |old − new| > max(90 000, 5 % of old) → DIFFERENT_LENGTH.
- `PlayerUiState.sourceGroups: List<PanelGroup>`, `PlayerUiState.searchingSources: Boolean`, `PlayerUiState.previousSource: StreamSource?`
- `PlaybackController.loadSources()` — searches `providerManager.streams` for the current episode once per episode (again only if it failed); merges into the panel and into the session's alternatives; cancelled on episode change.
- `PlaybackController.switchSource(source)` (existing; now sets `previousSource`), `switchProviderAuto(providerId: String)`, `switchBack()`.
- `PlaybackController` gains an overridable `supportsSource(source): Boolean` (default true).

**Behaviour:**
- `SourceRanking.rank`: language match moves before native/web (spec defect 1); update the affected tests and say which.
- Automatic fallback after a source the viewer chose (`auto == false`) only takes sources of the same provider, at most 3 per episode; when none is left the error stays and offers the panel and `switchBack`. In "Lecture auto" it may change provider, at most 6 per episode, and the notice names the new provider.
- A resolve failure in `switchProviderAuto` is remembered only when online and validated; after 3, a notice says so and playback goes on unchanged.
- After a switch, when the new duration is first known, apply `ResumeCheck`: BEYOND_END seeks to 0, both non-SAME verdicts show a notice.

**Tests (names):** `vf 1080 beats vf 720 and vostfr 4k`, `unknown quality comes after known within the maximum`, `order does not depend on arrival`, `recent failure comes last`, `unsupported kind is left out`, `panel groups by provider and marks the current entry`, `panel shows searching, empty and failed providers`, `switching provider automatically tries at most three`, `a manual choice never falls back to another provider`, `switch back returns to the previous source at the same position`, `a late search result is ignored after an episode change`, `resume check verdicts`.

- [ ] Write the failing tests, run `./gradlew.bat :shared:test`, implement, run again until green, commit "Let the player pick and switch sources by provider".

### Task 2: Android (TV, phone, tablet)

**Files:** Create `app/src/main/kotlin/com/darkflix/tv/ui/player/SourcePanel.kt`. Modify `PlayerScreen.kt`, `PlayerOverlay.kt`, `PlayerIcons.kt`, `TrackSettingsPanel.kt`, `EmbeddedWebPlayer.kt`, `PlayerViewModel.kt`, `SourcesScreen.kt`, `Navigation.kt` only if needed.

**Consumes:** Task 1.

- [ ] Sources button (server icon) in the native transport controls, next to and distinct from settings.
- [ ] Web player: TV remote bar gets the same entry (replacing "change source" navigation); phone/tablet get a small floating button over the page that does not cover its bottom controls.
- [ ] `SourcePanel(state, onAuto, onPick, onBack, onServer, onClose)`: right-side overlay; provider cards with status; expanding one shows "Automatique" (with the reason) and its entries; current one marked; unavailable ones disabled with reason; "revenir au précédent" when `previousSource != null`. D-pad, touch and keyboard; Back closes; focus is kept while the list grows.
- [ ] Under the current source, when the web page reports `servers`, list them and send the existing server command. When it reports none, say the server is chosen in the page.
- [ ] Opening the panel calls `loadSources()`. The settings "Source" tab and the error overlay open this panel.
- [ ] Source picker: one card per provider showing "Automatique" plus "Voir tous les lecteurs" expanding the current list; Anime-Sama stays on by default.
- [ ] `./gradlew.bat :shared:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` green; commit.

### Task 3: Windows (native and WebView2)

**Files:** Modify `desktop/src/main/kotlin/com/darkflix/tv/desktop/ui/{PlayerScreen,PlayerShortcuts,SourcesScreen}.kt`, `playback/DesktopPlayerViewModel.kt`.

**Consumes:** Task 1.

- [ ] `supportsSource` rejects DASH.
- [ ] The existing sources button and panel become the hierarchical panel above, identical for native and WebView2, over the video without leaving; keyboard: `S` opens/closes, arrows, Enter, Escape closes the panel before leaving fullscreen.
- [ ] For a web page, say that its server is chosen in the page (WebView2 reports no server list).
- [ ] Source picker: same one-card-per-provider layout.
- [ ] `./gradlew.bat :shared:test :desktop:test :desktop:createDistributable` green; commit.
