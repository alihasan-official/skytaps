# Testing Strategy — Skytaps

## 1. Existing test suite (verified inventory)

31 pure JVM JUnit4 test files under `app/src/test/java/io/github/himanshujain112/skytaps` (no Robolectric, no `androidTest` instrumentation). Dependencies: `junit:junit:4.13.2`, `org.json:json:20261213`.

| Package | Files | Focus |
|---|---|---|
| root | `ModeTest` (6 cases), `VoiceModeTest` | Mode visibility (`available` excludes `GPT_LIVE`/`DUPLEX`), provider/model mapping, voice config |
| `chat` | `LoginTest`, `ResponseEventsTest` | OAuth PKCE/loopback parsing, JWT verification via JWKS, `/responses` SSE framing, account-model allowlist |
| `control` | `ActionPolicyTest`, `BrowserActionsTest`, `ChatApprovalTest`, `ChatControlsTest`, `ConversationTest`, `DeviceCommandsTest`, `PhoneTurnTest`, `PhotoSessionTest`, `StepsTest`, `VoiceCommandsTest` (11) | Risk decisions, browser actions, approval prompts, conversation memory, device command regexes, turn epochs/snapshots, photo retention, `localCommand`/`localSequence`/`decodeStep`/`Screen.validate`, voice disambiguation |
| `gemini` | `ComputerUseTest`, `GeminiClientTest` | `computerStep` coordinate→target mapping, `geminiRequest`, `verifyGeminiModel`, `geminiText` |
| `live` | `GeminiLiveTest` (13), `GptLiveTest` (6), `OpenAiRealtimeTest` (9), `VoiceTurnsTest` (3) | WebSocket setup/events/reconnect/resume, audio framing & PCM validation, tool call/result pairing, playback truncation, voice-turn phrases |
| `skydive` | `SkydiveSessionTest` (30), `CaptureStampTest`, `GeometryTest`, `KeyChordTest`, `ManifestTest`, `PicturesTest`, `ReplyLanguageTest`, `SignalingTest`, `SpokenRepliesTest`, `TextEditsTest` (10) | P2P command FSM, SEI stamps, geometry, hotkeys, manifest invariants, picture retention/invalidation, language detection, signaling body/refusals, reply dedupe, `BreakIterator` edits |
| `updates` | `ReleasesTest` (4) | `dueForCheck`, `releaseStatus`, `compareRelease`, `checkRelease` |
| CI scripts | `.github/scripts/test_next_version.py` | Semver tag planning (`python3 -B -m unittest discover -s .github/scripts -p 'test_*.py'`) |

## 2. Authoritative test commands

Local clean baseline (Windows PowerShell, once JDK 17 + Android SDK 37.2 are installed):

```powershell
.\gradlew.bat --no-daemon --stacktrace clean `
  "-PversionName=0.1.0-dev.local" "-PversionCode=2" `
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

CI verify command (`.github/workflows/android.yml`):

```bash
python3 -B -m unittest discover -s .github/scripts -p 'test_*.py'
./gradlew --no-daemon --stacktrace "-PversionName=$version" "-PversionCode=$((GITHUB_RUN_NUMBER + 1))" \
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

APK identity/signing verification (on a machine with Android SDK Build Tools):

```powershell
keytool -printcert -jarfile <apk>
apksigner verify --verbose --print-certs <apk>
```
Expected certificate SHA-256: `125e4c3bea9d1abbbb7362b58c1fe7cc32fdea55644108c13ff7446c98be2574` (from `SECURITY.md`; declared in APK v1/v2/v3 blocks, not cryptographically verified during discovery).

## 3. Baseline execution status

**Not executed on this machine.** Missing JDK 17, Android SDK, Gradle runtime, `adb`, `apksigner`, and emulator. No build failures or warnings can be reported from a clean baseline; `PROJECT_STATUS.json` records `status: blocked_environment`. Future implementation phases must run the clean baseline before modifying code.

## 4. Regression test protocol for every feature request

1. **Impact analysis** using `FEATURE_IMPACT_MAP.md` and `MODULE_DEPENDENCIES.json`: list shared components touched and their consumers.
2. **Targeted unit tests**: run `:app:testDebugUnitTest --tests "*.<AffectedSuite>*"` for pure logic changes (`ActionPolicyTest`, `StepsTest`, `VoiceCommandsTest`, `ResponseEventsTest`, `GeminiLiveTest`, `SkydiveSessionTest`, `ReleasesTest`, etc.).
3. **Full JVM suite + lint + both APK variants**: commands in §2.
4. **Static resource/manifest checks**: `ManifestTest` invariants (component exports, permissions, `usesCleartextTraffic=false`), `aapt2 dump badging` for package/version identity, verify `packaging.jniLibs.excludes` native ABI layout.
5. **Device/emulator workflow checks** when hardware is available: onboarding → local command → live consent/start/stop → Settings API key validation → QS tile Skydive start/stop → Nimbus overlay reposition/stop → update check. Requires `RECORD_AUDIO`, Accessibility consent, MediaProjection consent, and provider credentials (use synthetic/dummy data; never real tokens or sensitive screen content).
6. **Security regressions**: verify `ActionPolicy` BLOCK/REVIEW cases, consent gating on image-share toggle, provider isolation (`Planner.plan`), Keystore-backed `AccountFile`, and backup exclusion.
7. **Documentation update**: update `PROJECT_INTELLIGENCE/*` and registries whenever architecture, screens, APIs, or features change.

## 5. Coverage gaps to address (roadmap)

- No Robolectric/instrumentation tests for `PhoneService`, `ListeningService`, `SkydiveService`, `PhotoCaptureActivity`, `FloatingControls`, Compose UI, MediaStore I/O, or `AccountFile` Keystore integration.
- `ScreenFrames` (Accessibility `takeScreenshot`), `VoicePlayback` (AudioTrack), `SkydivePeer` (WebRTC), and `OfflineSpeech` (Vosk JNI) are entirely untested automatically.
- End-to-end provider contract tests require mock WebSocket/SSE/WebRTC servers with synthetic payloads; never use live credentials in tests.
