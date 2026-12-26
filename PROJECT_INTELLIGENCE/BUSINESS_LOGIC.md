# Business Logic — Skytaps

Every trace is grounded in `skytaps-main` source symbols and line references. There is no server-side business logic; all logic is client-side.

## 1. Provider isolation and consent (`Planner.kt`, `Mode.kt`, `ui/Home.kt:213`)

`Planner.selected: StateFlow<Provider>` holds the user's explicit choice (`LOCAL`, `OPENAI`, `GEMINI`). `Planner.plan()` (129–136) refuses steps whose provider disagrees with `selected` ("The user's explicit choice is the only provider a task is allowed to contact"). `Planner.persist()` writes voice/vision prefs; changing image sharing or `gemini-vision` stops `ListeningService` so `LiveConsent` must be granted again (69–73, 92–96). Consent keys: `voice-consent-v2-<profileId>-<images>` (+ `-resume-...` for Gemini). Image sharing is opt-in, off by default (`images-<profileId>`).

## 2. Accessibility command pipeline (`control/PhoneService.kt`)

```
USER ACTION → Home / CommandActivity / FloatingControls / ListeningService
  → PhoneService.runCommand(text) or tool(arguments) or visualTask(...)
  → Conversation.resolve(text) [learned steps] / PhoneTurn.begin()
  → executeLocal() [regex parsers] OR execute() [Planner.plan + AI step decode]
  → ScreenReader.readScreen() → Screen.validate/describe
  → ActionPolicy.decide(step, screen, modelSensitive) → RUN | REVIEW | BLOCK
  → if REVIEW: FloatingControls.review(...) (45–75 s; timeout = deny)
  → act(step) → perform() | navigate() | openApp() | executeLocal()
  → ActionCursor.point() + AccessibilityNodeInfo.performAction / performGlobalAction
  → ScreenReader.readScreen() verification → PhoneTurn.finish() → result to UI/VoicePlayback
```

Key limits: `PhoneService.tool()` (465) waits ≤950 ms for transcript, `toolLock` (475) serializes calls, planning loop max 8 iterations (`PhoneService.kt:789`) / 3 minutes. `PhoneService.cancelAction()` (189) clears approval, interrupts tools and cancels the task job. `PhoneTurn` tracks epochs/snapshots so stale observations are rejected.

## 3. Local command resolution (no network)

Parsers are layered and checked in order (`Steps.localCommand` 48, `Steps.localSequence` 89, `DeviceCommands.deviceCommand` 22, `AppNames.launchRequest` 30, `Navigation.navigationRequest` 29, `SpeechHints.choose` 42/60):

- Device commands: notification shade, screenshot, camera capture, delete photo (`DeviceCommands.kt:11–20` regexes), `showShade()` (65).
- Navigation: `directKinds` (7), `verticalTarget` (49), `rebindScroll` (59), `scrollUntil` (78), `resultTarget` (146) for ordinal selection of scroll/search results.
- App launch: `AppNames.resolveApp()` (55) maps spoken names to launcher activities via `<queries>`; `PhoneService.openApp()` (976) verifies launch within 2 s.
- `Steps.localTarget()` (134), `isSearchField()` (164), `validQuery()` (171, 300-char cap), `sameTarget()` (175), `isBrowserTask()` (182), `isDirectSequence()` (187).

## 4. AI planning and step decoding

`PhoneService.execute()` (768) builds `Conversation.history()` + `Screen.observation()` (`Steps.kt:230`) + `planRequest()` (246), then calls:
- `ChatClient.plan()` (139): `POST /v1/responses` with ChatGPT OAuth bearer token, SSE parsed by `ResponseEvents`;
- `ChatClient.planWithKey()` (152): same endpoint with OpenAI API key and model `gpt-6-luna`;
- `GeminiClient.plan()` (77): `models/gemini-3.8-flash` via `X-goog-api-key`.

`decodeStep()` (257) maps JSON to `Step`/`Kind`; `Conversation.remember()` (42) stores steps for later resolution. Visual fallback `PhoneService.visualTask()` (331) sends base64 JPEG (`ScreenFrames.visualFrame()`) to `GeminiClient.visualStep()` (80) or `gemini/ComputerUse.computerStep()` (38, from `POST /v1/interactions`), converting normalized coordinates into `Step`/`Kind`. Ambiguous/blocked/stale visual targets cause the task to stop.

## 5. Action policy (`control/ActionPolicy.kt`)

`decide(step, screen, modelSensitive)`:
- `BLOCK`: credential/password/PIN/OTP/2FA/secret terms in label, resource-ID suffix (`Item.evidence()` strips package prefix) or surrounding screen context; `permissioncontroller`/`packageinstaller` packages; permission allow/deny/grant prompts; invalid target index (77).
- `REVIEW`: send/post/publish/share/pay/purchase/delete/submit/approve/sign-out, sensitive fields (amount, recipient, email, phone, address, card, username), risky contexts (payments, banking, deletion, privacy, account settings), long press, blank/unlabeled targets, ambiguous generic buttons in risky context, model-flagged sensitivity.
- `RUN`: routine navigation and known safe controls. `liveDecision()` relaxes `modelSensitive` only for known navigation (Home/Back/Recents/Up/Down) or routine taps/search fields outside risky context.

## 6. Live voice engine selection (`live/ListeningService.kt`, `live/Realtime.kt`)

`ListeningService.start()` (42) starts foreground `microphone` service; `listen()` (124) instantiates the engine matching `Planner.selected`: `OpenAiRealtime` (`wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1`, `MAX_MESSAGE=512KB`, `MAX_FRAME=768KB`), `GeminiLive` (`BidiGenerateContent`, `models/gemini-live-1`, resume handle, max 8 pending calls, `MAX_MESSAGE=256KB`), `GptLive` (hidden), or `GeminiDuplex` (hidden).

`converse()` (154) wires `RealtimeEvents` (`ready`, `reconnecting`, `resumed`, `turnComplete`, `speechStarted`, `reply`, `playback`, `interrupt`, `heard`, `phone`) to `VoicePlayback` (24 kHz PCM16 mono `AudioTrack` with barge-in), `VoiceTurns` (stop/cancel/end-session phrase detection), and `PhoneService.tool()` via the 18-action `PhoneTool` schema (`Realtime.kt:25–70`). `hear()` (221) routes recognized speech; `schedule()` (255) manages optional screen frames; `finishSession()` (304) tears down.

## 7. ChatGPT Skydive session state machine (`skydive/SkydiveSession.kt`)

`SkydiveService.connect()` (157) obtains `ChatGptAccount.accessToken()` (216), calls `Signaling.open()` (50: `POST https://chatgpt.com/realtime/sd`, `platform="macos"`, `reasoning_effort`, `command_extensions=["hangup"]`, `dcid=0`), applies the SDP answer in `SkydivePeer` (49), and opens data channel 0 (1.5 Mbps, 30 fps, 540 short edge, 65,536-byte inbound cap; `CaptureStamp` inserts H.264 SEI watermarks).

Inbound events handled by `SkydiveSession`: `session.created`, `input.accepted`, `input.text.append`, `computer.commands` (`begin`/`delta`/`cancelled`/`ready`), `computer.command.results`, `computer.label.updated`, `computer.safety.started/finished`, `tool.call`, `error`, `closed`/`session.closed`, `telemetry.frame`; commands `computer.move|click|double_click|drag|release|scroll|text|press|hotkey|hold|sleep|wait|label|ink|annotations.clear`, terminal `computer.stop|computer.hangup`. Timing constants: `HANDSHAKE_MS=15_000`, `HOLD_LIMIT_MS=10_000`, `TAP_MS=45`, `LONG_PRESS_MS=600`, `FRAME_AFTER_INPUT_MS=70`, `RESULT_AFTER_INPUT_MS=130`, `ANSWER_GAP_MS=2_000`.

Execution guards (`DeviceHands`, `Typist`, `Pictures`, `Annotations`, `SpokenReplies`, `ReplyLanguage`, `TextEdits`): `BLOCKED` system packages + keyguard check; `AccessibilityInputConnection` refuses `isSensitive` fields; 80-mark annotation cap; 30 s / 1024-item picture retention with `inputDone`/`newGeneration` invalidation; 10 s spoken-reply dedupe / 600-char cap / backlog 2; language confidence 0.8/0.5; `BreakIterator` text diffing. Spoken replies use `SkydiveVoice` (Phonon CPU `freya` with pinned checksum-verified model, system TTS fallback). `SkydiveService.watch` (279) enforces `MAX_SESSION_MS=30 min` and link health.

## 8. Authentication and key validation

- **ChatGPT OAuth (planning)**: `BrowserLogin` (54) dynamic agent registration + PKCE, loopback `http://127.0.0.1:1455/auth/callback`, scope `chatgpt.tokens.use.direct`, `verifyIdentity()` (131) validates `id_token` against JWKS; `ChatClient.signOut()` (115) calls `/api/accounts/oauth/revoke`.
- **Skydive OAuth**: `ChatGptAccount` (31) fixed client `app_EMoamEEZ73f0CkXaXp7hrann`, port 1455, scope `openid profile email offline_access`, return URI `skytaps://chatgpt-signed-in`, `LISTEN_MS=180_000`; `accessToken()` (216) refreshes and throws `SignInError("Signed out")` if a sign-out started; `signOut()` (238) revokes remotely.
- **API keys**: `ChatClient.configureKey()` (48) requires printable ASCII and validates `GET /v1/models/{voice.model}` returns matching `id`; `GeminiClient.saveKey()` (57) validates via `verifyGeminiModel()` (140), key restricted to ASCII `!..~`.

All four credential sets are saved through `AccountFile`: `AtomicFile` in `noBackupFilesDir` encrypted with AES-256/GCM using a non-exportable AndroidKeyStore key (12-byte IV prefix + 128-bit tag).

## 9. Camera / photo business rules

`PhotoSession.capture()` (56) creates `cacheDir/capture/Skytaps_<UUID>.jpg`, launches `PhotoCaptureActivity`, tries `CameraShutter.tryOnce()` (71, 10 s deadline) if the camera did not auto-capture; 5 s start / 50 s capture timeouts. `PhotoStore.save()` (39) writes `Pictures/Skytaps/` via MediaStore (≤48 MB, dimension validation, SHA-256 `fingerprint()`, clears `IS_PENDING`). `RecentPhoto` expires after 30 s. `PhoneService.reviewPhoto()` (602) requires explicit approval (45 s) and `PhotoStore.delete()` (82) verifies metadata + digest before deleting; `Conversation.remember(Step(Kind.DELETE_CAPTURE))` records the deletion.

## 10. Update check rules (`updates/Releases.kt`, `ui/UpdatePreference.kt`)

`dueForCheck()` (29) rate-limits to at most once per day (`release-checks` prefs). `checkRelease()` (57) fetches `https://api.github.com/repos/himanshujain112/skytaps/releases/latest` on `Dispatchers.IO` (10 s call timeout, redirects disabled); `releaseStatus()` (32) / `compareRelease()` (45) parse strict `vX.Y.Z` semver and return `Available`, `Current`, `NoRelease`, or `Failed`. No automatic APK installation occurs.
