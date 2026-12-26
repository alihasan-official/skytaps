# Master Architecture — Skytaps

## 1. System identity and shape

Skytaps is a **single-module Android application** (Kotlin + Jetpack Compose / Material 3, minSdk 30, targetSdk 37, application ID `io.github.himanshujain112.skytaps`). There is **no application backend, no Room/SQLite database, and no telemetry service**: the phone is the entire execution environment, and external AI providers are reached directly over HTTPS/WebSocket/WebRTC from the app.

The product purpose is hands-free / touchless phone control: an on-device `AccessibilityService` observes the current UI tree and performs taps, swipes, text entry, navigation and (optionally) screenshots, driven by one of four user-visible voice/command modes plus one unofficial ChatGPT Skydive peer session.

```
  User (voice / typed command / Nimbus / QS tile / assistant gesture)
                                │
       ┌────────────────────────┴────────────────────────┐
       │ Compose UI (MainActivity, ui/*, CommandActivity) │  ← AccountModel (AndroidViewModel)
       └────────────────────────┬────────────────────────┘
                                │ intents / StateFlow / callbacks
  ┌─────────────────────┬───────┴────────┬──────────────────────────┐
  │ control.PhoneService│ live.Listening │ skydive.SkydiveService    │
  │ (AccessibilitySvc)  │ Service (mic)  │ (MediaProjection + mic)   │
  └─────────┬───────────┴───────┬────────┴────────────┬─────────────┘
            │                   │                     │
     ┌──────┴───────┐    ┌──────┴────────┐    ┌────────┴─────────┐
     │ ScreenReader │    │ Realtime WS   │    │ WebRTC Peer      │
     │ ActionPolicy │    │ engines + Vosk│    │ + Signaling      │
     │ Steps / Turn │    │ VoicePlayback │    │ + Session FSM    │
     └──────┬───────┘    └──────┬────────┘    └────────┬─────────┘
            │                   │                     │
     ┌──────┴───────────────────┴─────────────────────┴───────┐
     │ Planner / Mode / Provider  (consent + provider isolation)│
     │ chat.* / gemini.* (API clients, encrypted AccountFile)   │
     └──────────────────────────┬──────────────────────────────┘
                                │ OkHttp / WebSocket / WebRTC
        OpenAI · Gemini · ChatGPT Skydive · GitHub Releases · model CDNs
```

## 2. Application lifecycle and dependency injection

`Skytaps : Application` (`MainActivity.kt:47`) is the manual DI container, exposing lazy singletons (`chat: ChatClient`, `gemini: GeminiClient`, `planner: Planner`, `offline: OfflineSpeech`, etc.) retrieved via `context.applicationContext as Skytaps`. There is no Hilt/Koin/Dagger. `AccountModel : AndroidViewModel` (`MainActivity.kt:54`) holds Compose-visible `StateFlow`s for selected mode/provider, configured keys, sign-in state, Vosk download status and user notices; `runRequest()` (165) centralizes error-to-user-notice mapping.

`MainActivity` (`singleTop`, launcher) hosts the Compose root `App` (214) and gates the UI on setup preferences (`setup`: `complete`, `askedMic`, `askedNotices`), choosing `Onboarding`, `SettingsScreen`, or `Home`. Compose observes state via `collectAsStateWithLifecycle()`.

Three long-lived Android components do the real work:

| Component | Type | Foreground type | Lifecycle / scope |
|---|---|---|---|
| `control.PhoneService` | `AccessibilityService` (exported, `BIND_ACCESSIBILITY_SERVICE`) | n/a | System-bound singleton; `current: StateFlow<PhoneService?>`; `scope = SupervisorJob() + Dispatchers.Main.immediate` (`PhoneService.kt:44`); `toolLock` serializes tool execution |
| `live.ListeningService` | `Service` (not exported) | `microphone` | `stopWithTask=true`; `start`/`stop`/`pause`/`resume` (42–48); `finishSession()` (304); drives live WebSocket engines |
| `skydive.SkydiveService` | `Service` (not exported) | `mediaProjection\|microphone` | `HandlerThread("Skydive")` with 150 ms watchdog (279); `MAX_SESSION_MS = 30 min`; notification ID 7301; `onDestroy()` (379) releases peer and overlay |

Supporting components: `CommandActivity` (typed/spoken single command), `PhotoCaptureActivity` (transparent camera handoff via `FileProvider`), `SkydiveStartActivity` (mic + MediaProjection consent), `SkydiveSayActivity` (text injection), `SkydiveReturnActivity` (OAuth deep link `skytaps://chatgpt-signed-in`), `SkydiveTile` (QS tile), `SkydiveAssist` (`ACTION_ASSIST` activity-alias). `androidx.core.content.FileProvider` exposes only `cacheDir/capture/`.

## 3. Package/module decomposition (72 main Kotlin files)

| Package | Files | Role |
|---|---:|---|
| `(root)` | 5 | `Skytaps` app, `AccountModel`, `MainActivity`, `CommandActivity`, `Mode`, `Planner`, `VoiceTrace` |
| `ui` | 11 | Compose screens, Nimbus artwork/animation, theme, settings, mode picker, licenses, update UI |
| `control` | 20 | Accessibility control plane: `PhoneService`, `Steps`, `ActionPolicy`, `Navigation`, `Conversation`, `PhoneTurn`, `ScreenReader`, `ScreenFrames`, `FloatingControls`, `ActionCursor`, photo capture/store |
| `live` | 9 | `ListeningService` and WebSocket live voice engines (`OpenAiRealtime`, `GptLive`, `GeminiLive`, `GeminiDuplex`), `Realtime` (`PhoneTool` 18 actions), `OfflineSpeech` (Vosk), `VoicePlayback`, `VoiceTurns` |
| `chat` | 4 | `ChatClient` (OpenAI `/responses` + OAuth), `BrowserLogin` (PKCE + loopback + JWKS), `ResponseEvents` (SSE), `AccountFile` (Keystore encryption) |
| `gemini` | 2 | `GeminiClient` (`generateContent`), `ComputerUse` (`/v1/interactions`) |
| `skydive` | 20 | Unofficial ChatGPT Skydive: `SkydiveService`, `SkydiveSession` (858-line command FSM), `SkydivePeer` (WebRTC), `Signaling`, `ChatGptAccount`, `SkydiveVoice`/`PhononModel`, `DeviceHands`, `Typist`, overlays and activities |
| `updates` | 1 | GitHub releases update check (`Releases.kt`), pure leaf |

Internal import direction (verified by static import graph): `(root)` → all feature packages; `control` and `skydive` are hubs; `ui` never imports `control`/`live`/`chat`/`gemini` directly (communicates through `AccountModel`/`MainActivity` callbacks); `updates` has no internal dependencies. See `MODULE_DEPENDENCIES.json` and `DEPENDENCY_MAP.md`.

## 4. State management and concurrency

- **UI state**: `AccountModel` `StateFlow`s + `Planner.selected: StateFlow<Provider>` + `ChatClient.configured` + `PhoneService.current`.
- **Task state (in-memory only)**: `PhoneTurn` (snapshots, epochs, terminal result), `Conversation` (recent step memory), `PhoneService.task` (`Job`), `FloatingControls` states (`idle`, `busy`, `listening`, `paused`, `review`, `result`), `SkydiveState` phase, `SkydiveSession` command state machine. None survives process death.
- **Persistent state**: four SharedPreferences files (`setup`, `provider`, `release-checks`, `skytaps_skydive`), four Keystore-encrypted `AccountFile`s in `noBackupFilesDir`, downloaded Vosk/Phonon models in `noBackupFilesDir`, temporary camera captures in `cacheDir/capture/`, saved photos in MediaStore `Pictures/Skytaps/`. See `DATABASE_SCHEMA.md`.
- **Concurrency primitives**: coroutines `Mutex` (`ChatClient.keyLock`, `GeminiClient.withStorage`, `PhoneService.toolLock`, WebRTC session locks), `CompletableDeferred` + `withTimeoutOrNull` for user approval (45–75 s) and OAuth sign-in (180 s), `Channel` for WebSocket event delivery, `HandlerThread` for Skydive watchdog.

## 5. Provider isolation and consent architecture

`Planner` (`Planner.kt`) is the single source of truth for the selected `Provider` (`LOCAL`, `OPENAI`, `GEMINI`) and stores voice/vision settings. Comment at `Planner.kt:32`: "The user's explicit choice is the only provider a task is allowed to contact"; `Planner.plan()` (129–136) rejects provider mismatches. `Mode.kt` defines `Mode` (`SKYDIVE`, `GEMINI_LIVE`, `REALTIME`, `LOCAL`, plus hidden `GPT_LIVE` and `DUPLEX`), `OpenAiVoice`, `GeminiVoice`, `GeminiVision`. `Mode.available` exposes only the four user-facing modes; hidden modes remain restorable from preferences and are asserted by `ModeTest`.

Consent (`ui/Home.kt:213` `LiveConsent`, `Planner.kt:69–105`) is tracked per provider/image-profile (`voice-consent-v2-<profileId>-<images>`). Image sharing is off by default; changing image sharing or the vision model stops `ListeningService` so consent is re-established.

## 6. Execution architecture — from intent to action

Two distinct control paths coexist:

1. **Accessibility/Planner path** (`PhoneService`): observation (`ScreenReader.readScreen()`) → planning (local regex parser, `ChatClient.plan` / `planWithKey`, `GeminiClient.plan`, or `ComputerUse` visual step) → policy (`ActionPolicy.decide`: `RUN`, `REVIEW`, `BLOCK`) → optional explicit user Allow overlay → execution (`perform`, `navigate`, `openApp`, `executeLocal`) → verification (`readScreen`) → result to `FloatingControls`/`VoicePlayback`. Task limits: 8 steps / 3 minutes.
2. **Skydive P2P path** (`SkydiveSession`): inbound `computer.*` commands over WebRTC data channel id 0 → `DeviceHands` / `Typist` / `Annotations` / `Pictures` / `SpokenReplies` → `computer.command.results` back to ChatGPT. Guards: `BLOCKED` system packages, keyguard check, `AccessibilityInputConnection` refuses `isSensitive` fields.

Both paths share `PhoneService` as the sole actuator; neither runs in a separate process.

## 7. Architectural constraints for future work

- Single process, single module, no DI framework — extend `Skytaps` application singletons and `AccountModel` state rather than introducing a parallel container.
- Shared high-fanout components (`Planner`, `Mode`, `PhoneService`, `ActionPolicy`, `ListeningService`, `SkydiveState`, `ui.Connection`) require consumer analysis before modification (`FEATURE_IMPACT_MAP.md`).
- Any new credential must use `AccountFile` (`noBackupFilesDir` + AndroidKeyStore) and avoid backups.
- Preserve provider isolation and consent gating; `usesCleartextTraffic="false"`, no `SYSTEM_ALERT_WINDOW` (overlays use `TYPE_ACCESSIBILITY_OVERLAY`).
- All existing tests are pure JVM tests; Android framework changes have no automated coverage today (`TESTING_STRATEGY.md`).
