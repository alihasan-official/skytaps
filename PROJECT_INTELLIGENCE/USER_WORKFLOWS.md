# User Workflows — Skytaps

End-to-end traces in the form USER ACTION → UI → EVENT HANDLER → BUSINESS LOGIC → API/DATA → RESPONSE → UI UPDATE.

## W1. First-time setup

1. Launch `MainActivity` → `App` reads SharedPreferences `setup` (`complete=false`) → renders `Onboarding` (`ui/Onboarding.kt:50`).
2. User reviews `Permissions`/`PermissionRow` → grants `RECORD_AUDIO`/`POST_NOTIFICATIONS` as applicable, enables `PhoneService` in Android Accessibility settings via the disclosure `AlertDialog` (`MainActivity.kt:345`).
3. `FinishSetup` (120) triggers `OfflineSpeech.download()` only when `LOCAL` mode requires the Vosk model; shows download/checksum progress or error.
4. `setup.complete=true` → `Home` renders `Greeting` + `StartActions` + `NimbusButton`.

## W2. Local voice command (no account)

1. User long-presses `NimbusButton` (or taps mic in `CommandActivity`) → `CommandActivity.listen()` (116) or `ListeningService.microphone()` (265).
2. `OfflineSpeech.run()` (101) decodes 16 kHz PCM with dual Vosk decoders (free + grammar-biased) → `SpeechHints.choose()` (42/60).
3. `PhoneService.runCommand(text)` → `Conversation.resolve()` → `Steps.localCommand` / `DeviceCommands.deviceCommand` / `AppNames.launchRequest` / `Navigation.navigationRequest` → `ActionPolicy.decide()`.
4. If `RUN`: `PhoneService.act()` → `perform()`/`navigate()`/`openApp()` with `ActionCursor` highlight; if `REVIEW`: `FloatingControls.review()` waits for user Allow (45–75 s); if `BLOCK`: no action and a user notice.
5. `ScreenReader.readScreen()` verifies result → `FloatingControls.result()` / `VoicePlayback` speaks short reply.

## W3. Live voice control (OpenAI Realtime / Gemini Live)

1. `Home.NimbusButton` tap → `LiveConsent` (`ui/Home.kt:213`) explains audio and optional screen-image sharing; user consents → `AccountModel.select()` (90).
2. `ListeningService.start()` (42) starts foreground `microphone` service; `listen()` (124) creates `OpenAiRealtime` or `GeminiLive` (or hidden `GptLive`/`GeminiDuplex`).
3. WebSocket `ready` → `FloatingControls.listening`; mic audio streamed as base64 PCM16; optional `ScreenFrames.frames()` sends changed JPEGs (≤900 px, off by default).
4. Model emits `phone` tool call (18 actions in `Realtime.kt:25–70`) → `ListeningService.converse()` → `PhoneService.tool(arguments)` (465) → `ActionPolicy` + optional review → accessibility action → `PhoneTurn.finish()` (43) serializes result back over WebSocket.
5. `response.audio.delta`/`serverContent` → `VoicePlayback` (24 kHz PCM16 with barge-in interruption); `VoiceTurns` detects stop/cancel/end-session phrases; errors surface via `FloatingControls.result` and service notification.

## W4. Typed command with AI planning

1. `Home` long-press → `Type a command` → `CommandActivity` `Composer` (70) → user types (optionally uses on-device `SpeechRecognizer`).
2. Submit → `PhoneService.runCommand(draft.trim())` (110) → `execute()` (768).
3. `Conversation.history()` + `Screen.observation()` + `planRequest()` → `ChatClient.plan()` (ChatGPT OAuth) or `planWithKey()` (`gpt-6-luna`) or `GeminiClient.plan()` (`gemini-3.8-flash`) → SSE/JSON → `decodeStep()` (257).
4. Up to 8 iterations: `ActionPolicy.decide()` (RUN/REVIEW/BLOCK) → optional user Allow → `act()` → `perform()`/`navigate()`/`openApp()` → `ScreenReader.readScreen()` verification → next planning turn.
5. Final status → `FloatingControls.result()` / `PhoneService.result()` (201).

## W5. Visual / Computer Use step

1. `PhoneService.visualTask()` (331) captures a frame via `ScreenFrames.visualFrame()` (46, max 900 px JPEG, before/after `readScreen()` window check).
2. Calls `GeminiClient.visualStep()` (80) or `gemini/ComputerUse.computerStep()` (38) with screen + goal.
3. Response converted to normalized coordinates → `Step`/`Kind`; ambiguous/blocked/stale targets stop the task; otherwise `ActionPolicy` + `act()` executes.

## W6. Sign in with ChatGPT / enter an API key

1. `SettingsScreen` → `ApiSettings` (77) → `ChatGptSignIn` (119) / `ApiKey` (131) → `AccountModel.signIn()` (111) or `configureKey`.
2. **ChatGPT planning**: `BrowserLogin` (54) dynamic agent + PKCE → browser opens `https://auth.openai.com/api/accounts/authorize` → loopback `http://127.0.0.1:1455/auth/callback` → `verifyIdentity()` (131) JWKS check → token stored via `AccountFile("chatgpt.bin")`.
3. **API key**: `ChatClient.configureKey()` (48) validates `GET /v1/models/{voice.model}`; `GeminiClient.saveKey()` (57) calls `verifyGeminiModel()` (140); stored via `AccountFile("openai.bin")` / `AccountFile("gemini.bin")`.
4. `AccountModel` `StateFlow`s update → Settings shows email/configured state; `signOut()` revokes tokens (local-only notice if remote revocation fails).

## W7. Start / use / stop ChatGPT Skydive

1. User adds QS tile `SkydiveTile` or invokes assistant gesture (`SkydiveAssist`), or taps Start on Home → `SkydiveStartActivity` (44).
2. Runtime consent: `RECORD_AUDIO` (`MIC=1`) + `MediaProjection` (`SHARE=2`) → `SkydiveService.start()` (51) foreground `mediaProjection|microphone` with notification 7301.
3. `SkydiveService.connect()` (157): `ChatGptAccount.accessToken()` (216) → `Signaling.open()` (50, `POST https://chatgpt.com/realtime/sd`, `platform="macos"`) → `SkydivePeer` sets up WebRTC screen/audio + data channel 0.
4. `SkydiveSession` handles `computer.*` commands via `DeviceHands`/`Typist`/`Annotations`/`Pictures`; sends `computer.command.results` back; `SkydiveVoice` speaks replies via Phonon (`freya`) or system TTS; `SkydiveSayActivity` injects typed text (`input.text.append`); `SkydiveOverlay` shows status/mic/speaker/stop.
5. Stop via Nimbus/overlay/notification, `computer.stop`/`computer.hangup`, 30-minute watchdog (`MAX_SESSION_MS`), or loss of Accessibility → `session.close` + `SkydiveService.finish()` (355).

## W8. Camera capture and photo deletion

1. "Take a photo" → `DeviceCommands.deviceCommand()` or `PhoneTool` → `PhotoSession.capture()` (56) → `PhotoCaptureActivity` with `FileProvider` URI.
2. `CameraShutter.tryOnce()` (71, 10 s deadline) presses shutter if system camera did not auto-capture; 5 s start / 50 s capture timeouts.
3. `PhotoStore.save()` (39) writes `Pictures/Skytaps/` via MediaStore (≤48 MB, SHA-256 fingerprint, `IS_PENDING` cleared); `RecentPhoto` retains a 30 s delete handle.
4. "Delete the photo" within 30 s → `PhoneService.reviewPhoto()` (602) requires overlay approval (45 s) → `PhotoStore.delete()` (82) checks metadata + digest → `contentResolver.delete`; `Conversation.remember(Step(Kind.DELETE_CAPTURE))`.

## W9. Configure Skydive options / check for updates / read licenses

1. `SettingsScreen` → `SkydiveSettings` (`ui/SkydiveCard.kt:33`) writes `skytaps_skydive` (`effort` low/medium/high, `keep_listening`).
2. `UpdatePreference` (27) reads `release-checks` → `dueForCheck()` (at most daily) → `Releases.checkRelease()` → available-update dialog with link to GitHub release (manual install only).
3. `OpenSourceLicenses` (33) loads `assets/licenses/Third-party.txt`; `GitHubLinks` (65) opens repo/issues/releases in browser.
