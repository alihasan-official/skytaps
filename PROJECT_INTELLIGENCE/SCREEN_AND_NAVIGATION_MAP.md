# Screen and Navigation Map — Skytaps

Skytaps uses **no Jetpack Navigation component**: navigation is driven by explicit `Intent`s, Compose conditional rendering in `MainActivity.App` (`MainActivity.kt:214`), `ModalBottomSheet`/`AlertDialog` overlays, and accessibility/foreground overlays.

## 1. Compose screens and dialogs

| Screen / surface | Implementation | Entry / trigger | UI components & interactions | Exit / navigation |
|---|---|---|---|---|
| `App` root | `MainActivity.kt:214` | `MAIN`/`LAUNCHER` (`MainActivity`, `singleTop`) | Reads `setup` prefs; shows `Onboarding`, `SettingsScreen`, or `Home`; hosts global dialogs | Recomposition on `AccountModel` state |
| `Onboarding` | `ui/Onboarding.kt:50` | `setup.complete == false` | Multi-page setup: `Permissions`/`PermissionRow` (177/188), `FinishSetup` (120) with Vosk download state, mode selection, accessibility disclosure; `Access` (26), `Connection` (31), `Hint` (160), `Panel` (169) | `complete=true` → `Home` |
| `Home` | `ui/Home.kt:40` | Setup complete | `Greeting` (106) status, `StartActions` (133), `NimbusButton` (166), `HowItWorks` (198) modal; **tap** = start selected mode; **long-press** shortcuts (`Speak once`, `Type a command`, `Type locally`, `Show Nimbus`, `Stop Skydive` depending on mode) | Starts `ListeningService`, `SkydiveStartActivity`, or `CommandActivity`; opens `LiveConsent`/`ModePicker` |
| `ModePicker` | `ui/ModePicker.kt:116` | Home mode selector | `ModalBottomSheet`; `ModeSelector` (47), `ModeTitle` (32), `ModeIcon` (64), `Mode.description()` (76), `ModeChoices` (85) listing `SKYDIVE`, `GEMINI_LIVE`, `REALTIME`, `LOCAL` | Select mode → `AccountModel.select()`; dismiss sheet |
| `LiveConsent` | `ui/Home.kt:213` | Starting cloud live mode | `AlertDialog` explaining always-listening, audio + optional screen image sharing; consent stored per provider/image profile | Accept → `ListeningService.start()`; Cancel |
| Accessibility disclosure | `MainActivity.kt:345` | Enabling `PhoneService` | `AlertDialog` explaining accessibility capabilities → Settings > Accessibility | Opens Android Accessibility settings |
| `SettingsScreen` | `ui/Settings.kt:30` | Settings gear / onboarding branch | `ModeSettings` (57), `ApiSettings` (77), `ChatGptSignIn` (119), `ApiKey` (131), `SkydiveSettings` (`ui/SkydiveCard.kt:33`: effort `low/medium/high`, `keep_listening`), `UpdatePreference`, `OpenSourceLicenses`, `GitHubLinks`; text field validation and key/model checks | Back to `Home` |
| Update available dialog | `ui/UpdatePreference.kt:27` (available branch) | `checkRelease` returns `Available(tag)` | Shows installed version, new tag, link to GitHub release; automatic check toggle + manual check | Opens `Intent.ACTION_VIEW` to release page |
| `OpenSourceLicenses` | `ui/OpenSourceLicenses.kt:33` | Settings link | Renders `assets/licenses/Third-party.txt` sections via `documents` map (24) | Back to Settings |

Theme, colors, typography and animated visuals: `ui/SkyTheme.kt`, `ui/SkyTheme`, `ui/Artwork.kt`, `ui/NimbusBackdrop.kt`, `ui/NimbusView.kt`.

## 2. Android activities

| Activity | Exported | Launch trigger | Behavior |
|---|---|---|---|
| `MainActivity` (`.`) | yes | Launcher | Compose root; permission/onboarding/consent gates; `open(Intent)` (205) helper |
| `CommandActivity` | no | Home long-press shortcuts, Nimbus compose, Skydive text command | `Composer(voice)` (70): `TextField` + mic button → `listen()` (116) `SpeechRecognizer` (on-device API 31+, `SpeechHints` API 33+) → `PhoneService.runCommand(draft.trim())` (110); `stopVoice()` (178) on destroy |
| `control.PhotoCaptureActivity` | no | `PhotoSession.capture()` → `ACTION_IMAGE_CAPTURE` | Transparent activity; `FileProvider` URI; 5 s start / 50 s capture timeouts; `CameraShutter` fallback |
| `skydive.SkydiveStartActivity` | no | `SkydiveTile.onClick()` (169), `SkydiveAssist` alias, Home start | Requests `RECORD_AUDIO` (`MIC=1`) and `MediaProjection` (`SHARE=2`), then `SkydiveService.start()` |
| `skydive.SkydiveAssist` (activity-alias → `SkydiveStartActivity`) | yes | `ACTION_ASSIST` / `category.DEFAULT` (assistant gesture) | Same as `SkydiveStartActivity` |
| `skydive.SkydiveSayActivity` | no | `MainActivity.kt:310`, `SkydiveService.openSay()` (345) | Text input → `SkydiveService.say()` → `ACTION_SAY` → `SkydiveSession` `input.text.append` |
| `skydive.SkydiveReturnActivity` | yes | Browser OAuth redirect `skytaps://chatgpt-signed-in` (`noHistory=true`) | Signals `ChatGptAccount.complete()` waiter and finishes |

## 3. Services, tile, providers, receivers

| Component | Exported | Role |
|---|---|---|
| `control.PhoneService` | yes (`BIND_ACCESSIBILITY_SERVICE`) | Core control plane; `TYPE_ACCESSIBILITY_OVERLAY` Nimbus bubble + `ActionCursor`; `runCommand`, `tool`, `visualTask`, `executeLocal`, `execute`, `act`, `perform`, `navigate`, `openApp` |
| `live.ListeningService` | no | Foreground `microphone` service; chooses live engine and handles `RealtimeEvents` |
| `skydive.SkydiveService` | no | Foreground `mediaProjection\|microphone` service; 30-min watchdog, notification 7301 |
| `skydive.SkydiveTile` | yes (`BIND_QUICK_SETTINGS_TILE`) | QS tile; launches `SkydiveStartActivity`, reflects active session state |
| `androidx.core.content.FileProvider` (`${applicationId}.capture`) | no (`grantUriPermissions=true`) | Exposes `cacheDir/capture/` for camera handoff |
| `androidx.startup.InitializationProvider` | no | EmojiCompat, ProcessLifecycle, ProfileInstaller |
| `androidx.profileinstaller.ProfileInstallReceiver` | yes (`DUMP` permission) | Baseline profile install |
| `AlarmManagerSchedulerBroadcastReceiver`, `TransportBackendDiscovery`, `JobInfoSchedulerService` | no | androidx work/transport internals merged into APK |

## 4. Overlays and non-Compose "screens"

- **`FloatingControls`** (`control/FloatingControls.kt`): `TYPE_ACCESSIBILITY_OVERLAY` bubble with states `idle`, `busy`, `listening`, `paused`, `review`, `result`. Tap toggles compose/stop; `DragHandle` moves vertically and flips left/right. `review` displays Allow/Deny with 45–75 s timeout.
- **`ActionCursor`** (`control/ActionCursor.kt`): animated arrow + target highlight drawn over the accessibility node bounds before an action.
- **`SkydiveOverlay`** (`skydive/SkydiveOverlay.kt`): foreground overlay with status, mic toggle, speaker toggle and Stop; mirrors `SkydiveService` notification controls (`toggleMic` 315, `useSpeaker` 328).

## 5. Navigation flows (verified)

1. **First run**: `MainActivity.App` → `Onboarding` (permissions + Vosk download + accessibility disclosure) → `Home`.
2. **Start live voice**: `Home.NimbusButton` (tap) → `LiveConsent` → `AccountModel.select()` → `ListeningService.start()` → `FloatingControls.listening`.
3. **Single typed/spoken command**: `Home.NimbusButton` (long-press) or `FloatingControls` compose → `CommandActivity` → `PhoneService.runCommand()` → `FloatingControls.result`/`CommandActivity.finish()`.
4. **Select provider/mode**: `Home` mode selector → `ModePicker` bottom sheet → `Planner.selected` updated → `Home` status updated.
5. **Configure credentials**: `SettingsScreen` → `ApiSettings`/`ChatGptSignIn`/`ApiKey` → browser OAuth (`BrowserLogin`/`ChatGptAccount`) → `skytaps://chatgpt-signed-in` or loopback callback → `AccountFile` write → `AccountModel` configured state.
6. **Start Skydive**: QS tile / assistant gesture / Home → `SkydiveStartActivity` (mic + MediaProjection) → `SkydiveService` → `SkydiveOverlay` + `SkydiveSayActivity` for typed input → Stop/timeout/termination → `Home`.
7. **Take/delete photo**: voice or typed command → `PhotoSession.capture()` → `PhotoCaptureActivity` → `PhotoStore.save()`; delete → approval overlay → `PhotoStore.delete()`.
8. **Check updates**: `SettingsScreen` → `UpdatePreference` → `Releases.checkRelease()` → available-update dialog → external browser.
