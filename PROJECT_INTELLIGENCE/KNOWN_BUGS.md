# Known Bugs, Limitations and Technical Debt — Skytaps

All items below are **pre-existing** in the verified `skytaps-main` source; none were introduced during discovery. The local baseline build could not be executed, so no runtime bugs are classified as newly introduced.

## 1. Verified design limitations and fragile assumptions

| # | Area | Evidence | Impact |
|---|---|---|---|
| KB-1 | Hidden live modes | `Mode.available` excludes `GPT_LIVE` and `DUPLEX`; `ModeTest` asserts this; `live/GptLive.kt` and `live/GeminiDuplex.kt` are fully implemented and restorable from `provider` prefs | Hidden modes are unsupported user-facing features; changes to them have no UI coverage |
| KB-2 | Fixed port OAuth callback | `ChatGptAccount.PORT=1455` (35) and `BrowserLogin.callbackPath` (37); `ChatGptAccount.complete()` (101) throws `SignInError` if port is occupied; `LISTEN_MS=180_000` | Sign-in fails when another local process uses port 1455 |
| KB-3 | Sign-out race | `ChatGptAccount.accessToken()` (216–236) throws `SignInError("Signed out")` when `signOuts != startedAt` | Concurrent token refresh during sign-out fails the Skydive connection |
| KB-4 | Remote revocation may fail | `ChatClient.signOut()` (115–137) surfaces `UserNotice("Signed out on this phone. Remote revocation was not confirmed...")` | Tokens may remain valid server-side when network revocation fails |
| KB-5 | Strict key/model validation | `ChatClient.configureKey()` (56–59) requires `GET /v1/models/{id}` to equal `voice.model` and printable ASCII; `GeminiClient.verifyGeminiModel()` (140–143) rejects unavailable model; `geminiRequest()` (119) restricts keys to ASCII `!..~` | Valid keys for other models or with unusual characters are rejected |
| KB-6 | Unchecked MediaStore calls | `PhotoStore.save()` (48) `checkNotNull(resolver.insert(...))`, `mediaIdentity()` (73) `checkNotNull(resolver.query(...))` | MediaStore failure propagates as an uncaught exception into `PhoneService` result handling |
| KB-7 | Uncertain live outcome timeouts | `PhoneService.tool()` ≤950 ms transcript wait (472); `GptLive.INTERRUPTED = "Interrupted by new speech. Outcome unconfirmed. Stop this task."` (245); `OpenAiRealtime` throws "Connection ended before ChatGPT finished. No action taken." (167) | Actions may have executed while the assistant reports uncertainty; requires manual stop |
| KB-8 | Skydive unofficial signaling | `Signaling.body()` declares `platform="macos"` on Android (32–49); `deniesAccess()` (103) / `mentionsPlatform()` (101) parse refusal text | Server-side platform policy change breaks Skydive without client changes |
| KB-9 | Silent approval timeout | `FloatingControls.review` resolves to denial after 45–75 s; `PhotoSession.reviewPhoto` 45 s | Pending actions silently cancelled without explicit user denial |
| KB-10 | In-memory task state | `Conversation`, `PhoneTurn`, `FloatingControls`, `SkydiveSession`, `SpokenReplies`, `Pictures` live only in memory | Process death loses active task/photo-delete window/reply dedupe state |
| KB-11 | Fixed query/frame caps | `Steps.validQuery()` (171) caps queries at 300 chars; `ScreenFrames.encode()` (79) scales to max 900 px; `SkydivePeer` inbound cap 65,536 B; annotations 80 marks; photos 48 MB / 1024 items | Long commands or large content can be truncated or rejected |
| KB-12 | Duplicate local parsing logic | Local command heuristics duplicated across `Steps.localCommand`/`localSequence`, `Navigation.navigationRequest`, `DeviceCommands.deviceCommand`, `AppNames.launchRequest`, `SpeechHints.choose` (42–112), `Conversation.resolve`, `PhoneTurn.initialNavigation` | Inconsistent behavior across entry points; changes must be applied in multiple places |
| KB-13 | Heuristic English-only risk policy | `ActionPolicy` uses normalized NFKC English keyword regexes | Localized/obfuscated/icon-only controls may bypass REVIEW/BLOCK; documented beta limitation |
| KB-14 | No Android-level tests | 31 pure JVM JUnit4 test files; no instrumentation/Robolectric tests for `PhoneService`, `ListeningService`, `SkydiveService`, `PhotoCaptureActivity`, or Compose UI | Framework/lifecycle regressions are not caught by CI |
| KB-15 | No local signing config | No `signingConfigs`/`buildTypes` in Gradle; `assembleRelease` produces unsigned APK; CI signs with `apksigner` | Local release APK cannot auto-update over a published signed release |

## 2. Explicitly documented product limitations (`README.md`, `SECURITY.md`, `NOTICE.md`)

- All modes except ChatGPT Skydive are beta; voice reliability varies; accessibility-node control cannot see games/custom views with poor node exposure.
- Live modes require provider access/billing; key validation does not guarantee live access; model availability varies.
- Screen images are off by default; Android 14+ captures active window, older supported APIs may capture notifications/other apps.
- Skydive streams screen video + mic audio to ChatGPT while running; typing is refused in password fields and on Skytaps/permission/lock screens.
- Task limits: 8 steps / 3 minutes; stopping cannot undo already-completed actions.
- Camera behavior varies by device; some cameras require manual shutter confirmation.
- In-place upgrades require a compatible signing key; Play Store distribution would require AccessibilityService policy review.

## 3. Baseline build / tooling environment limitations (not project bugs)

- No JDK, Android SDK, Gradle installation, `adb`, `aapt`, `apksigner`, `keytool`, `jadx`, or emulator on this machine: clean baseline build, unit tests, lint, APK assembly, and runtime verification could not be executed.
- REA DEX decompilation unavailable (`REA_JADX_MCP_JAR is not set`); `inspect_apk_signature` reports declared signing records without cryptographic verification.

## 4. Prioritized technical improvement roadmap (discovery output)

1. **P0 — Enable local verification**: install JDK 17 + Android SDK 37.2 / build-tools 37.0.0 and run the clean baseline build/test/lint; add JDK + `REA_JADX_MCP_JAR` for DEX instruction-level verification if needed.
2. **P1 — Add Android-level regression tests**: Robolectric or instrumentation coverage for `PhoneService`, `ActionPolicy` integration, `ListeningService` lifecycle, `PhotoStore` MediaStore errors, and Compose navigation.
3. **P1 — Harden photo MediaStore error handling**: replace unchecked `checkNotNull` in `PhotoStore.save()`/`mediaIdentity()` with typed failures surfaced via `UserNotice`.
4. **P2 — Consolidate duplicated local parsing** behind a single dispatcher, preserving exact current behavior via `StepsTest`/`VoiceCommandsTest`/`DeviceCommandsTest`.
5. **P2 — Make OAuth callback port resilient** (dynamic ephemeral port with redirect registration where supported) and tighten sign-out/refresh race handling.
6. **P3 — Localization-aware action policy** for non-English UI while keeping the same RUN/REVIEW/BLOCK invariants and `ActionPolicyTest` coverage.
7. **P3 — Document hidden modes** or remove dead configuration paths only with explicit user authorization.
