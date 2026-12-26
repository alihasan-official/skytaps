# Actual Architecture — SkyTaps (source-level audit)

Repository: `C:\Users\Ali\Documents\Default Project\skytaps` (extracted from `skytaps-main.zip`).
Application ID: `io.github.himanshujain112.skytaps`.
This document records what exists in the source tree before the optional Shizuku integration. Verified by reading the source, manifest and Gradle files; no build was available locally (see `PROJECT_STATUS.json`).

## 1. Build and module shape

- **Single Gradle module**: `:app` (`settings.gradle.kts` has `include(":app")` only).
- **Gradle wrapper**: `9.9.4` (`gradle/wrapper/gradle-wrapper.properties`).
- **Android Gradle Plugin**: `9.5.3`; Kotlin Compose plugin and Kotlin serialization plugin: `2.5.0` (`build.gradle.kts`).
- **SDK**: `compileSdk` release `37` with `minorApiLevel = 2`; `targetSdk = 37`; `minSdk = 30`; Java 17 source/target (`app/build.gradle.kts`).
- **Build features**: `compose = true` only. No `aidl` or `buildConfig` feature enabled. No `buildTypes`/minify/ProGuard block, so release is not shrunk by this project config.
- **Repositories**: `google()`, `mavenCentral()`, `gradlePluginPortal()` (`settings.gradle.kts`).
- **Source size**: 80 Kotlin files under `app/src/main/java`, 37 JVM JUnit4 test files under `app/src/test/java` (31 original suites plus 6 added AI-provider suites). No instrumented (`androidTest`) tests.
- **No Git repository** in the working directory.

## 2. Manifest components and permissions

`app/src/main/AndroidManifest.xml`:

| Component | Type | Exported | Notes |
|---|---|---|---|
| `.Skytaps` | Application | — | `allowBackup=false`, `usesCleartextTraffic=false` |
| `.MainActivity` | Activity | true | LAUNCHER, `singleTop`, `adjustResize` |
| `.CommandActivity` | Activity | false | separate task affinity `.command` |
| `.control.PhotoCaptureActivity` | Activity | false | transparent theme |
| `.live.ListeningService` | Service | false | `foregroundServiceType="microphone"`, `stopWithTask=true` |
| `.control.PhoneService` | AccessibilityService | true | `permission=BIND_ACCESSIBILITY_SERVICE`; config `res/xml/phone_service.xml` (`canTakeScreenshot`, `canPerformGestures`, `flagReportViewIds`, `flagRetrieveInteractiveWindows`, `flagInputMethodEditor`) |
| `.skydive.SkydiveService` | Service | false | `foregroundServiceType="mediaProjection\|microphone"` |
| `.skydive.SkydiveTile` | Quick Settings tile service | true | `permission=BIND_QUICK_SETTINGS_TILE` |
| `.skydive.SkydiveStartActivity` | Activity | false | transparent, empty task affinity |
| `.skydive.SkydiveAssist` | activity-alias → `SkydiveStartActivity` | true | handles `android.intent.action.ASSIST` |
| `.skydive.SkydiveSayActivity` | Activity | false | command-themed, `stateVisible\|adjustResize` |
| `.skydive.SkydiveReturnActivity` | Activity | true | `noHistory`, handles `skytaps://chatgpt-signed-in` VIEW/BROWSABLE |
| `.updates` FileProvider (`androidx.core.content.FileProvider`) | Provider | false | authority `${applicationId}.capture`, `capture_paths` |
| Shizuku provider | — | — | **does not exist before this integration** |

Declared permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`.
`<queries>`: `IMAGE_CAPTURE`, `RecognitionService`, MAIN/LAUNCHER, `TTS_SERVICE`.

`PhoneService` dynamically registers a `BroadcastReceiver` for `Intent.ACTION_SCREEN_OFF`; it is not a manifest component. No standalone IME service or `InputMethodService` subclass exists.

## 3. Dependency injection and service locator

There is no Hilt, Koin, Dagger or `ServiceLoader` DI. Wiring is manual:

- `Skytaps : Application` (`MainActivity.kt`) exposes lazy singletons: `chat: ChatClient`, `gemini: GeminiClient`, `planner: Planner`, `speech: OfflineSpeech`.
- Services and UI resolve dependencies through `(application as Skytaps)` or the application context (for example `PhoneService.planner get() = (application as Skytaps).planner`).
- `PhoneService.current` is a public `StateFlow<PhoneService?>` set in `onServiceConnected` and cleared in `onDestroy`.
- `ListeningService.active` is a companion `StateFlow` used by `PhoneService` to know whether live voice is running.
- `Typist.connection` is a static `@Volatile var connection: Any?` set from `PhoneService.onCreateInputMethod()`.
- `SkydiveState`/`SkydiveService` use static companion state and a `HandlerThread("Skydive")` worker, not coroutine DI.
- `ai/` package (added earlier) contains a manual provider layer (`AiProvider`, `OpenAiCompatibleClient`, `OpenRouterProvider`, `OpenCoderProvider`, `AiProviderRouter`, `AiCredentialStore`, `AndroidAiCredentialStore`). `AndroidAiCredentialStore` is Android-specific storage; the rest is pure-Kotlin/JVM testable.

## 4. Coroutine dispatchers and threading

| Location | Scope / dispatcher | Work |
|---|---|---|
| `PhoneService` | `CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)` | command tasks, overlay updates, tool mutex and action sequencing |
| `PhoneService` | `scope.async(Dispatchers.IO)`, `withContext(Dispatchers.IO)` | launcher app inventory |
| `ListeningService` | `CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())` | service/session orchestration |
| `ListeningService.microphone` | `flowOn(Dispatchers.IO).buffer(0)` | audio capture |
| `ChatClient` | `CoroutineScope(Dispatchers.IO)`, `withContext(Dispatchers.IO)` | key storage and HTTP |
| `GeminiClient` | `CoroutineScope(Dispatchers.IO)`, `withContext(Dispatchers.IO)` | key storage and HTTP |
| `OpenAiRealtime`, `GptLive`, `GeminiLive` | WebSocket/HTTP reads `launch(Dispatchers.IO)`; token finalization uses `withContext(NonCancellable)` + `withTimeoutOrNull(1_000)` | streaming sessions |
| `ScreenFrames` | capture `withContext(Dispatchers.Main.immediate)`; JPEG encode `withContext(Dispatchers.Default)` | screenshot frame path |
| `PhotoSession` | capture/delete UI `Dispatchers.Main.immediate`; file I/O `Dispatchers.IO` | photo capture/delete |
| `VoicePlayback` | `scope.launch(Dispatchers.IO)` | audio playback |
| `OfflineSpeech` | model download/audio work `Dispatchers.IO`/`Dispatchers.Default`; callbacks on `Dispatchers.Main` | Vosk local speech |
| `SkydiveService`/`SkydiveSession` | `HandlerThread("Skydive")` + `Handler` callbacks; `SkydivePeer` does blocking WebRTC setup on a worker thread | WebRTC peer session and command state machine |
| `SkydiveSession` durations | `link.after(...)` / `Handler.postDelayed` | double-tap gap, hold limit, result delays |

## 5. Control and execution surfaces (existing)

1. **`control/PhoneService.kt`** (AccessibilityService):
   - Node actions in `perform(node, step)`: `ACTION_CLICK`, `ACTION_LONG_CLICK`, `ACTION_SCROLL_FORWARD`, `ACTION_SCROLL_BACKWARD`, `ACTION_SET_TEXT` only; unknown kinds return false → `UserNotice`.
   - Global actions in `navigate(kind)`: `GLOBAL_ACTION_HOME`, `GLOBAL_ACTION_BACK`, `GLOBAL_ACTION_RECENTS`. Screenshot uses `GLOBAL_ACTION_TAKE_SCREENSHOT` (`screenshot(guard)`), guarded by keyguard/window check and `privateInteraction`.
   - `tool(arguments)` gates live model calls: validates action against `PhoneTool.actions`, waits for spoken turn, uses `toolLock` mutex, executes one `Step` via `act`, validates current screen, policy (`ActionPolicy`), overlay review when decision is `REVIEW`, then verifies outcome via `readScreen()`. Timeout `withTimeoutOrNull(75_000)` per tool action; `runCommand` wraps `withTimeout(180_000)`.
   - Result format to model: JSON strings; errors as `{"stopped":true,"error":reason}` or `{"error":...,"stopped":true}`. UI failures use `UserNotice` / overlay messages.
2. **`control/Steps.kt`**: `Kind` enum, `Step`, `Item`, `Screen`, `localCommand`/`localSequence`, `decodeStep` (accepts only fixed action names: tap, long_press, scroll_until, new_tab, wait, recents, type, search, down, up, back, home, launch, done, stop; anything else throws). `screen.validate(step)` enforces target capabilities and non-blank text. `planRequest` builds OpenAI-compatible planning JSON.
3. **`control/ActionPolicy.kt`**: `Decision.RUN/REVIEW/BLOCK`. `decide(step, screen, modelSensitive)` blocks credentials/permission/protected apps, reviews consequential or sensitive-field actions, runs routine/navigation actions. `liveDecision` relaxes only Gemini-Live navigation/search/ordinary controls.
4. **`control/BrowserActions.kt`**: `submitSearch` submits using accessibility input method editor action (API 33+) or node `ACTION_IME_ENTER`, falls back to a uniquely named search button, then awaits verified result view. `newTab`, `openMatchingResult`, etc.
5. **`control/ScreenReader.kt` / `ScreenFrames.kt` / `PhotoSession.kt`**: screen tree → `Screen`; frame capture via `takeScreenshotOfWindow` (API 34+) or `takeScreenshot`, JPEG encode on `Dispatchers.Default`; photo capture/delete state.
6. **`skydive/SkydiveSession.kt`**: WebRTC `computer.*` command state machine. `execute` handles only `computer.move`, `click`, `double_click`, `drag`, `release`, `scroll`, `text`, `press`, `hotkey`, `hold`, `sleep`, `wait`, `label`, `ink`, `annotations.clear`; anything else returns `Status.FAILED`. Results: `Status.SUCCEEDED/FAILED/SKIPPED` over its data channel. `Device` abstraction implemented by `DeviceHands`.
7. **`skydive/DeviceHands.kt`**: gesture dispatch via `AccessibilityService.dispatchGesture`, mouse pointer overlay, `Typist` for text/keys, blocked package list (`BLOCKED`) including SkyTaps itself, permission controllers and package installers; `canControl()` checks foreground package.
8. **`gemini/ComputerUse.kt`**: maps Gemini `function_call` (`click`, `long_press`, `go_back`, `wait`, `take_screenshot`, `type`, `drag_and_drop`) to a `Step`, rejects unsupported actions, requires exact focused editable/clickable targets, applies `decide(...) == BLOCK` rejection.
9. **`live/Realtime.kt` (`PhoneTool`)**: model tool definition with **17** actions: `observe`, `tap`, `type`, `search`, `up`, `down`, `launch`, `back`, `home`, `scroll_until`, `new_tab`, `long_press`, `wait`, `recents`, `notifications`, `quick_settings`, `close_shade`. Strict schema (`additionalProperties=false`), required `action`.
10. **`updates/Releases.kt`** and **`ai/*`**: network/storage only, not device control.

## 6. AI providers and dispatch

- **OpenAI**: `chat/ChatClient.kt`, `Planner.plan` (`planWithKey`), live engines `live/OpenAiRealtime.kt` (Realtime) and `live/GptLive.kt` (Live). Both register `PhoneTool.NAME` (`"phone"`) as their function tool and call `events.phone(args)` for matching calls; other call names get `"Invalid phone call. No action taken."`
- **Gemini**: `gemini/GeminiClient.kt`, `gemini/ComputerUse.kt`, live engines `live/GeminiLive.kt` (function tool `phone`, BLOCKING behavior) and `live/GeminiDuplex.kt` (function tool `phone` in setup); `GeminiLive` calls `events.phone(args)` for matching names.
- **Skydive**: `skydive/SkydiveService.kt` + `SkydivePeer.kt` + `SkydiveSession.kt`, protocol messages `computer.commands`, `computer.label.updated`, `computer.safety.*`; commands executed by `SkydiveSession.execute`.
- **Local Vosk**: `live/OfflineSpeech.kt` + `ListeningService` audio/transcript pipeline; commands go through `PhoneService.runCommand`/local matchers.
- **Hidden/restorable modes**: `Mode.kt` defines `SKYDIVE`, `GEMINI_LIVE`, `REALTIME`, `LOCAL`, `GPT_LIVE`, `DUPLEX`; `Mode.available` exposes only `SKYDIVE`, `GEMINI_LIVE`, `REALTIME`, `LOCAL`. `Mode.restore(...)` can restore `GPT_LIVE` and `DUPLEX` from saved provider/voice preferences while not offering them as new choices. `Planner` restores/selects these modes; `Provider` enum is `LOCAL`, `OPENAI`, `GEMINI`.
- **Provider action dispatch summary**: every model action ultimately becomes either `PhoneTool` JSON → `ListeningService` `events.phone` → `PhoneService.tool` → `Step`/`PhoneService.act`, or a Skydive `computer.*` command → `SkydiveSession` → `DeviceHands`, or Gemini computer-use → `computerStep` → `Step`. No provider can emit a raw shell command; unknown action names are rejected by `decodeStep`/`computerStep`/Skydive `else -> FAILED`.

## 7. Text input / clipboard / Shizuku status

- No standalone IME app/service; only `PhoneService.onCreateInputMethod(): InputMethod = Typist.Connection(this)` (Android 13+ accessibility input connection). Detailed paths are in `INPUT_PIPELINE.md`.
- No direct `ClipboardManager` or primary-clip usage; clipboard is touched only indirectly through editor context-menu actions and accessibility node copy/cut/paste actions (see `INPUT_PIPELINE.md`). `PhotoCaptureActivity` uses `ClipData.newRawUri` only for a FileProvider capture URI.
- **No Shizuku, Rikka, Sui or shell execution code exists** before this integration: no `ProcessBuilder`, no `Runtime.getRuntime()`, no `Shizuku` dependency, no provider, no AIDL. `shell` appears only in `StepsTest.kt` asserting that `{"action":"shell"}` is rejected.
- **No `ControlResult` type exists** in the source before this integration. Existing result types: `Outcome` (`DONE/REFUSED/INVALID`) in `skydive`, `Decision` in `control`, `UpdateResult` in `updates`, and `AiResult`/`AiError` in `ai`.

## 8. Duplication and missing tests (audit findings)

**Duplicated or parallel execution logic**
- Text entry exists in three places: `PhoneService.perform(Kind.TYPE)` (`ACTION_SET_TEXT` replace-all), `Typist.type` (input connection `commitText` or `ACTION_SET_TEXT` preserving selection), and `Skydive`/`ComputerUse`/`PhoneTool` all funnel into those two but with different guards and validation lengths (500 vs 8192).
- Keyboard/action submission exists twice: `BrowserActions.submitSearch` uses `PhoneService.inputMethod` editor action/`ACTION_IME_ENTER`; `Typist.enter` has its own editor-action/Enter logic.
- Result models are fragmented (`Outcome`, `Decision`, `UpdateResult`, `AiResult`, JSON strings) and there is no shared control result type.
- Screen observation/verification loops exist in `PhoneService.act` and `BrowserActions.awaitView`; `SkydiveSession` has its own freshness/stamp state machine.
- Blocked-package/sensitive-target checks exist in `DeviceHands.BLOCKED` and `ActionPolicy` (`protectedApp`, `blocked`, `sensitiveField`) with different lists.

**Missing tests relevant to this work**
- No tests for Shizuku availability/permission/lifecycle/shell execution (none existed).
- No instrumentation tests for accessibility node actions, gestures, `Typist.Connection` input connection, or `PhoneService` policy/approval flows.
- No direct tests for `BrowserActions.submitSearch` (only `BrowserActionsTest` helpers) or `ScreenFrames` encoding.
- `StepsTest` covers shell-action rejection explicitly; preserve it.
- Existing JVM tests cover policy, step decoding/planning, browser helpers, device commands, computer-use mapping, skydive key chords/session/signaling, live protocols, release checks and AI provider layer. No Gradle-driven test run has been verified locally (Android SDK/Gradle runtime unavailable); only isolated JVM harness runs were executed for AI tests.
