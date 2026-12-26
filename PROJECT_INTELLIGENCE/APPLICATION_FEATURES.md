# Application Features — Skytaps

All features below are verified from `skytaps-main` sources; implementation traces are in `BUSINESS_LOGIC.md` and `USER_WORKFLOWS.md`.

## 1. Modes and providers

| Mode | User-visible | Provider / engine | Key requirement |
|---|---|---|---|
| `SKYDIVE` | Yes | Unofficial ChatGPT Skydive WebRTC P2P (`chatgpt.com/realtime/sd`) | ChatGPT account OAuth (Codex CLI client) |
| `GEMINI_LIVE` | Yes | Gemini Live WebSocket (`models/gemini-live-1`) | Gemini API key |
| `REALTIME` | Yes | OpenAI Realtime WebSocket (`gpt-realtime-2.1`) | OpenAI API key |
| `LOCAL` | Yes | On-device Vosk English speech + local control parser | None (download ~41 MB model once) |
| `GPT_LIVE` | Hidden (restorable via prefs) | `wss://api.openai.com/v1/live/sessions`, `gpt-live-1.2` + `gpt-6-luna` | OpenAI API key |
| `DUPLEX` | Hidden (restorable via prefs) | Gemini `interactions/live` adapter | Gemini API key |

`Mode.available = [SKYDIVE, GEMINI_LIVE, REALTIME, LOCAL]`; `ModeTest` asserts hidden modes are excluded from the picker.

## 2. Nimbus companion and floating controls (`control/FloatingControls.kt`, `ui/NimbusView.kt`)

An accessibility-overlay bubble (`TYPE_ACCESSIBILITY_OVERLAY`, no `SYSTEM_ALERT_WINDOW`) sits at the screen edge with states `idle`, `busy`, `listening`, `paused`, `review`, `result`. It shows short replies, provides Stop/Pause, a compose shortcut, vertical drag repositioning and left/right screen flip (`DragHandle`), and animates an `ActionCursor` arrow/highlight on the target control before acting.

## 3. Local on-device voice commands (`live/OfflineSpeech.kt`, `control/Steps.kt`)

Vosk `vosk-model-small-en-us-0.15` (pinned URL, size 41,205,931 B, SHA-256 checksum verified before installation) runs dual decoders (free text + grammar-biased via `SpeechHints.grammar`) at 16 kHz. Recognized text is routed through `PhoneService.runCommand()` → local regex/parsers (`Steps.localCommand`, `localSequence`, `DeviceCommands.deviceCommand`, `AppNames.launchRequest`, `Navigation.navigationRequest`) → `ActionPolicy` → accessibility execution. Works without an account or network after model download.

## 4. Live voice sessions (`live/ListeningService.kt` + 4 engines)

Foreground `microphone` service streams audio over WebSocket and exposes an 18-action `PhoneTool` schema (`observe`, `tap`, `type`, `search`, `up`, `down`, `launch`, `back`, `home`, `scroll_until`, `new_tab`, `long_press`, `wait`, `recents`, `notifications`, `quick_settings`, `close_shade` — defined in `live/Realtime.kt`). Features: barge-in interruption (`VoicePlayback`), voice turn detection (`VoiceTurns`: stop/cancel/end-session phrases), reconnect/resume (`GeminiLive` resume handle), optional throttled screen-image sharing (off by default, max ~900 px JPEG, changed-frame gating via `ScreenFrames.frames()`), and per-profile consent.

## 5. Typed / spoken single-command composer (`CommandActivity.kt`)

`TextField` + microphone button using Android `SpeechRecognizer` (on-device API 31+, `SpeechHints` bias API 33+); submits `PhoneService.runCommand(draft.trim())`. Used by Home long-press shortcuts and Nimbus compose.

## 6. Multi-step AI phone control (`control/PhoneService.kt`, `chat/ChatClient.kt`, `gemini/GeminiClient.kt`)

Plans steps from accessibility observation (`Screen.observation()`) plus conversation history against ChatGPT OAuth (`/v1/responses`, SSE), OpenAI API key (`gpt-6-luna`), or Gemini (`gemini-3.8-flash`). Loop limit 8 steps / 3 minutes. Each step goes through `ActionPolicy` (`RUN|REVIEW|BLOCK`); `REVIEW` requires explicit user Allow via overlay with 45–75 s timeout; then `perform`/`navigate`/`openApp` and post-action screen verification. Visual fallback (`PhoneService.visualTask`) uses `GeminiClient.visualStep` or `gemini/ComputerUse.computerStep` with a JPEG frame.

## 7. Action safety policy (`control/ActionPolicy.kt`)

Normalized NFKC keyword matching over item label, resource-ID suffix and surrounding screen context. Blocks password/OTP/2FA/credential fields, permission prompts, and system installer/permission-controller packages; requires explicit Allow for send/pay/delete/submit/share and sensitive fields; auto-runs routine navigation/taps. Full detail in `SECURITY_AUDIT.md`.

## 8. Account sign-in and API keys (`chat/BrowserLogin.kt`, `chat/ChatClient.kt`, `skydive/ChatGptAccount.kt`, `gemini/GeminiClient.kt`)

- ChatGPT OAuth for planning: dynamic agent registration + PKCE + loopback `http://127.0.0.1:1455/auth/callback`, JWT identity verified against `auth.openai.com/.well-known/jwks.json`, scope `chatgpt.tokens.use.direct`; revoke on sign-out.
- Skydive ChatGPT OAuth: fixed client ID `app_EMoamEEZ73f0CkXaXp7hrann`, loopback port 1455, `skytaps://chatgpt-signed-in` deep-link return, refresh token handling.
- API keys validated against `GET /v1/models/{voice.model}` (OpenAI) or model verification (Gemini) before storage; all credentials in Keystore-encrypted `AccountFile`s excluded from backups.

## 9. ChatGPT Skydive (`skydive/*`)

Unofficial WebRTC voice + screen session: QS tile or assistant gesture → mic/MediaProjection consent → `POST https://chatgpt.com/realtime/sd` signaling (declares `platform="macos"` for compatibility) → `SkydivePeer` (VP8/H.264 screen capturer with H.264 SEI `CaptureStamp`, JavaAudioDeviceModule AEC/NS, 1.5 Mbps / 30 fps / 540 short edge, data channel 0) → `SkydiveSession` 858-line command FSM handling `computer.move|click|double_click|drag|release|scroll|text|press|hotkey|hold|sleep|wait|label|ink|annotations.clear`, `input.text.append`, `tool.call`, safety events, telemetry, and `computer.stop|computer.hangup`. Text injection via `SkydiveSayActivity`, spoken replies via MediaPipe Phonon TTS (`freya`, pinned model with checksum) with system TTS fallback. 30-minute session watchdog. Guards: blocked system packages, keyguard, sensitive-field refusal in `Typist`.

## 10. Camera photo capture / deletion (`control/PhotoSession.kt`, `PhotoStore.kt`, `PhotoCaptureActivity.kt`, `CameraShutter.kt`)

"Take a photo" → `FileProvider` URI (`cacheDir/capture/`) to system camera via transparent `PhotoCaptureActivity`, optional accessibility shutter press (10 s deadline), 5 s start / 50 s capture timeouts → `MediaStore` save to `Pictures/Skytaps/` (≤48 MB, SHA-256 fingerprint, `IS_PENDING` cleared) → `RecentPhoto` 30 s retention. "Delete the photo" requires explicit user approval, metadata + digest check, then `contentResolver.delete`.

## 11. Screen capture / visual frames (`control/ScreenFrames.kt`)

`AccessibilityService.takeScreenshot()` wrapped in `VisualFrame` (max 900 px JPEG base64) with before/after `readScreen()` window-change validation; feeds live image sharing and Gemini Computer Use.

## 12. System / device controls (`control/DeviceCommands.kt`, `Navigation.kt`, `AppNames.kt`, `PhoneService.kt`)

Launcher app resolution (`QUERY_ALL_PACKAGES`-free via `<queries>` launcher intent), notification shade / quick settings, Home/Back/Recents, scroll-until, browser new tab, screenshot, camera capture/delete-photo, `ActionCursor` target highlighting, `FloatingControls` status updates.

## 13. Settings, updates, licenses

`SettingsScreen` exposes mode/provider selection, API key fields and validation sign-in, ChatGPT sign-in/out, Skydive effort (`low|medium|high`) and `keep_listening`, automatic update check toggle + manual check (at most daily via `release-checks` prefs), GitHub links, and `OpenSourceLicenses` rendering `assets/licenses/Third-party.txt`. Update checker queries GitHub latest stable release and links to the release page (no auto-install).
