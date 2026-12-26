# Feature Impact Map — Skytaps

Use this map **before** editing any component. It identifies implementation files, dependent features, APIs, storage, screens, shared utilities, regression risks, and required tests.

## 1. Shared components and blast radius

| Shared component | Implementation files | Consumers / dependent features | APIs / storage | Regression risk | Required tests |
|---|---|---|---|---|---|
| `Planner`, `Provider`, `Mode`, `OpenAiVoice`, `GeminiVoice`, `GeminiVision` | `Planner.kt`, `Mode.kt` | All modes, `MainActivity`, `ui/ModePicker`, `ui/Settings`, `PhoneService`, `ListeningService`, `SkydiveService` | `provider` prefs; consent keys | Provider isolation and consent bypass; hidden modes lost | `ModeTest`, `VoiceModeTest` |
| `PhoneService` | `control/PhoneService.kt` (1008) | Local commands, live tools, AI planning, visual tasks, photo flow, Skydive `DeviceHands`/`Typist` | Accessibility API, `TYPE_ACCESSIBILITY_OVERLAY`, MediaStore | Every action path; approval/block gates; tool serialization | Full JVM suite; device Accessibility workflow |
| `ActionPolicy` | `control/ActionPolicy.kt` | All `PhoneService` action execution and live/visual/skydive paths | none | Security-critical BLOCK/REVIEW bypass | `ActionPolicyTest`, `ChatApprovalTest` |
| `AccountFile` | `chat/AccountFile.kt` | `ChatClient` (`chatgpt.bin`, `openai.bin`), `GeminiClient` (`gemini.bin`), `ChatGptAccount` (`skydive.bin`) | AndroidKeyStore, `noBackupFilesDir` | Credential loss if aliases/filenames change; backup exposure | `LoginTest`, device Keystore check |
| `ListeningService` | `live/ListeningService.kt` | All live voice modes, `LiveConsent`, `VoicePlayback`, `ScreenFrames` | Foreground `microphone`, WebSocket engines | Audio leak, foreground service crash, consent bypass | `GeminiLiveTest`, `GptLiveTest`, `OpenAiRealtimeTest`, `VoiceTurnsTest` |
| `Steps`, `Screen`, `Item` | `control/Steps.kt` | `PhoneService`, `gemini/*`, `live/*`, `skydive/*` | Accessibility node metadata | Step decoding/validation across all control paths | `StepsTest`, `VoiceCommandsTest`, `DeviceCommandsTest`, `ConversationTest` |
| `ScreenFrames` | `control/ScreenFrames.kt` | `ListeningService` image sharing, `PhoneService.visualTask`, `skydive/*` | `takeScreenshot()`, base64 JPEG ≤900 px | Privacy leak if consent gating weakens; stale frame actions | Visual workflow check |
| `SkydiveService`, `SkydiveSession`, `SkydiveState` | `skydive/*` | QS tile, assistant alias, `MainActivity`, `ui/SkydiveCard`, `PhoneService` | `chatgpt.com/realtime/sd`, WebRTC DC0, `skytaps_skydive` prefs | P2P command breakage, 30-min watchdog, keyguard/sensitive guards | 10 `skydive/` suites incl. `SkydiveSessionTest`, `ManifestTest` |
| `ui.Connection`, `ui.Access` | `ui/Onboarding.kt` | `MainActivity`, `ui/*`, `control`, `skydive` | Compose callback contracts | Compile-time breakage across UI/service boundary | Full build + UI smoke test |

## 2. Feature-by-feature impact table

| Feature | Files responsible | Depends on | Depended on by | APIs | Storage | Screens | Main risks | Tests |
|---|---|---|---|---|---|---|---|---|
| Mode/provider selection | `Mode.kt`, `Planner.kt`, `ui/ModePicker.kt` | `AccountModel` | All features | none | `provider` prefs | Home, ModePicker, Settings | Consent/provider isolation | `ModeTest`, `VoiceModeTest` |
| Local Vosk commands | `live/OfflineSpeech.kt`, `control/SpeechHints.kt`, `Steps.kt` | `PhoneService`, `Planner` | Local control | Vosk model CDN | `noBackupFilesDir/vosk-*` | Home, Onboarding, CommandActivity | Model checksum, accuracy | `StepsTest`, `VoiceCommandsTest` |
| Live voice (Realtime/Gemini) | `live/ListeningService.kt`, `OpenAiRealtime.kt`, `GeminiLive.kt`, `GptLive.kt`, `GeminiDuplex.kt`, `Realtime.kt`, `VoicePlayback.kt`, `VoiceTurns.kt` | `Planner`, `PhoneService`, `ScreenFrames`, `AccountFile` | Home live start | OpenAI/Gemini WS | `provider` prefs consent | Home, LiveConsent, FloatingControls | Audio framing, barge-in, reconnect, consent | 4 `live/` suites |
| AI planning & step decode | `PhoneService.kt`, `Steps.kt`, `Conversation.kt`, `PhoneTurn.kt`, `chat/ChatClient.kt`, `gemini/GeminiClient.kt` | `Planner`, `ActionPolicy`, `ScreenReader` | Local/live/visual paths | `/v1/responses`, Gemini `generateContent` | `chatgpt.bin`, `openai.bin`, `gemini.bin` | CommandActivity, FloatingControls | 8-step loop, SSE parsing, stale snapshots | `ResponseEventsTest`, `ConversationTest`, `PhoneTurnTest`, `StepsTest` |
| Visual / Computer Use | `PhoneService.visualTask`, `ScreenFrames.kt`, `gemini/ComputerUse.kt`, `GeminiClient.visualStep` | `ScreenReader`, `ActionPolicy` | Gemini vision tasks | `/v1/interactions`, `generateContent` | `images-*` prefs | FloatingControls | Coordinate scaling, stale target, image consent | `ComputerUseTest`, `GeminiClientTest` |
| Action safety | `ActionPolicy.kt`, `ChatApproval.kt` | `Steps`, `ScreenReader` | All actions | none | none | FloatingControls review | Security bypass | `ActionPolicyTest`, `ChatApprovalTest` |
| Account sign-in & keys | `chat/BrowserLogin.kt`, `ChatClient.kt`, `AccountFile.kt`, `skydive/ChatGptAccount.kt`, `gemini/GeminiClient.kt` | `Skytaps`, `AccountModel` | All providers | `auth.openai.com`, JWKS, `/v1/models` | 4 encrypted files | Settings, Onboarding, SkydiveReturnActivity | Port 1455 conflict, revocation failure | `LoginTest`, `GeminiClientTest` |
| Skydive P2P | 20 `skydive/*` files | `PhoneService`, `ChatGptAccount`, `ScreenFrames`, `ui` | QS tile, assistant gesture | `chatgpt.com/realtime/sd`, WebRTC, Phonon CDN | `skydive.bin`, `skytaps_skydive`, `noBackupFilesDir/skydive` | SkydiveStart/Say/Return, SkydiveOverlay, SkydiveTile | Signaling contract, command FSM, sensitive typing | 10 `skydive/` suites |
| Camera/photo | `PhotoSession.kt`, `PhotoStore.kt`, `PhotoCaptureActivity.kt`, `CameraShutter.kt` | `PhoneService`, `FileProvider` | Local/voice/device commands | MediaStore, `ACTION_IMAGE_CAPTURE` | `cacheDir/capture/`, `Pictures/Skytaps/` | PhotoCaptureActivity, review overlay | MediaStore `checkNotNull`, 30 s delete window | `PhotoSessionTest`, `ManifestTest` |
| Floating controls | `FloatingControls.kt`, `ActionCursor.kt`, `ui/NimbusView.kt` | `PhoneService` | All active tasks | `TYPE_ACCESSIBILITY_OVERLAY` | none | All overlays | Overlay lifecycle, approval timeout | Device overlay check |
| Update check | `updates/Releases.kt`, `ui/UpdatePreference.kt` | `AccountModel` | Settings | GitHub Releases API | `release-checks` prefs | Settings, update dialog | Semver parsing, rate limit | `ReleasesTest` |
| Licenses / docs | `ui/OpenSourceLicenses.kt`, `assets/licenses/*` | `SettingsScreen` | none | none | none | OpenSourceLicenses | Attribution compliance | Manual verification |

## 3. Pre-change checklist

1. Identify the row(s) above matching the requested change and list all "Depended on by" features.
2. Check the "Main risks" column and "Shared components" blast radius.
3. Run the corresponding "Required tests" before and after the change.
4. If storage keys, Keystore aliases, exported components, permissions, or API endpoints change, update `DATABASE_SCHEMA.md`, `API_DOCUMENTATION.md`, `SECURITY_AUDIT.md`, and the JSON registries in the same change set.
