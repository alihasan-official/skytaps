# Dependency Map — Skytaps

## 1. Gradle / library dependencies (`app/build.gradle.kts`, verified)

| Artifact | Version | Used by |
|---|---|---|
| `androidx.compose:compose-bom` | 2026.12.00 | `(root)`, `control`, `ui`, `skydive` |
| `androidx.compose.material3:material3`, `ui`, `foundation` | BOM-managed | `(root)`, `control`, `ui`, `skydive` |
| `androidx.activity:activity-compose` | 1.13.0 | `(root)`, `ui`, `skydive` |
| `androidx.lifecycle:lifecycle-runtime-compose`, `lifecycle-viewmodel-ktx` | 2.11.1 | `(root)`, `ui` |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.11.0 | all packages |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | `chat`, `gemini`, `live`, `skydive`, `updates` |
| `com.alphacephei:vosk-android` | 0.3.75 | `live/OfflineSpeech.kt` (`libvosk.so`) |
| `io.github.webrtc-sdk:android` | 137.7151.05 | `skydive/SkydivePeer.kt` (`libjingle_peerconnection_so.so`) |
| `com.google.mediapipe:tasks-audio` | 1.4.0 | `skydive/SkydiveVoice.kt`, `PhononModel.kt` (arm64-only `libmediapipe_tasks_audio_jni.so`) |
| `junit:junit` (test) | 4.13.2 | `app/src/test` |
| `org.json:json` (test) | 20261213 | `app/src/test` |

APK `META-INF/*.version` also reports AndroidX Activity 1.13.0, Annotation 1.4.1, Compose 1.13.1 / Material3 1.5.0, Core 1.19.0, Lifecycle 2.11.1, SavedState 1.5.0, NavigationEvent 1.1.0, ProfileInstaller 1.4.0, Window 1.5.0, coroutines 1.11.0, plus Firebase datatransport / Google Play services metadata merged transitively.

Build plugins: AGP 9.5.3, Kotlin Compose plugin 2.5.0, Gradle wrapper 9.9.4, JDK 17, compileSdk 37.2, targetSdk 37, minSdk 30.

## 2. Internal package dependency graph (verified from source imports)

```
(root)   -> chat, control, gemini, live, skydive, ui
control  -> (root), chat, gemini, live, skydive, ui
skydive  -> (root), chat, control, ui
gemini   -> (root), chat, control
live     -> (root), chat, control
ui       -> (root), skydive, updates
chat     -> (root)
updates  -> (none)
```

`control` and `skydive` are the architectural hubs; `updates` is a pure leaf. `ui` never imports `control`, `live`, `chat`, or `gemini` directly — it communicates through `AccountModel`/`MainActivity` callbacks and `ui.Connection`/`ui.Access` state types. Full per-package file lists are in `MODULE_DEPENDENCIES.json`.

## 3. High-fanout shared components (change only after consumer analysis)

| Shared component | Consumers / significance | Regression risk |
|---|---|---|
| `Skytaps` (Application DI holder, `MainActivity.kt:47`) | All feature packages retrieve lazy singletons via `(context.applicationContext as Skytaps)` | Breaking singleton initialization or order affects every mode |
| `Planner` + `Provider`, `Mode`, `OpenAiVoice`, `GeminiVoice`, `GeminiVision` (`Planner.kt`, `Mode.kt`) | Root, all feature packages, `ModeTest`, `VoiceModeTest` | Provider isolation, consent gating, hidden mode restoration, preference keys |
| `PhoneService` (`control/PhoneService.kt`, 1008 lines) | Root, `control`, `gemini`, `live`, `skydive`; sole actuator for every mode | Accessibility actions, review flow, tool serialization, visual tasks, photo flow |
| `ActionPolicy` (`control/ActionPolicy.kt`) | `PhoneService`, `ActionPolicyTest` | Removes BLOCK/REVIEW protections; security-critical |
| `Steps` / `Item` / `Screen` (`control/Steps.kt`) | `control`, `gemini`, `live`, `skydive`; `StepsTest` | Step decoding, local parser, screen validation |
| `ListeningService` (`live/ListeningService.kt`) | Root, `control`; foreground microphone + live engine lifecycle | Audio leaks, foreground service type mismatch, consent bypass |
| `AccountFile` (`chat/AccountFile.kt`) | `ChatClient`, `GeminiClient`, `ChatGptAccount` | Keystore alias / file name changes lose user credentials |
| `ScreenFrames` (`control/ScreenFrames.kt`) | `live/*`, `PhoneService.visualTask`, `skydive` | Screenshot capture, image-sharing consent, frame rate |
| `SkydiveState` / `SkydiveSession` / `SkydiveService` | `MainActivity`, `ui`, `control`, `skydive` | 30-minute watchdog, P2P command state machine, data-channel contract |
| `ui.Connection`, `ui.Access` (`ui/Onboarding.kt`) | `MainActivity`, `ui/*`, `control`, `skydive` | Compile-time contract across Compose and service layers |

## 4. Feature → implementation → consumers matrix

| Feature | Primary files | Internal dependents | External APIs | Key tests |
|---|---|---|---|---|
| Mode/provider selection | `Mode.kt`, `Planner.kt`, `ui/ModePicker.kt`, `ui/Home.kt` | All | none | `ModeTest`, `VoiceModeTest` |
| Local Vosk commands | `live/OfflineSpeech.kt`, `control/Steps.kt`, `control/SpeechHints.kt` | `ListeningService`, `PhoneService` | Vosk model CDN | `StepsTest`, `VoiceCommandsTest` |
| Live voice engines | `live/*` (9 files), `control/PhoneTool` via `Realtime.kt` | `ListeningService`, `PhoneService` | OpenAI/Gemini WS | `GeminiLiveTest`, `GptLiveTest`, `OpenAiRealtimeTest`, `VoiceTurnsTest` |
| AI planning | `PhoneService.kt`, `chat/ChatClient.kt`, `gemini/GeminiClient.kt`, `control/Conversation.kt` | All control paths | OpenAI `/responses`, Gemini `generateContent` | `ResponseEventsTest`, `ConversationTest`, `ChatControlsTest` |
| Action policy | `control/ActionPolicy.kt` | `PhoneService` | none | `ActionPolicyTest` |
| ChatGPT OAuth / keys | `chat/BrowserLogin.kt`, `chat/AccountFile.kt`, `chat/ChatClient.kt`, `gemini/GeminiClient.kt` | `MainActivity`, `ui/Settings.kt`, `skydive/*` | `auth.openai.com`, JWKS | `LoginTest`, `GeminiClientTest` |
| Skydive P2P | `skydive/*` (20 files) | `MainActivity`, `ui/SkydiveCard.kt`, `PhoneService`, `ListeningService` | `chatgpt.com/realtime/sd`, WebRTC, Phonon model CDN | 10 `skydive/` tests incl. `SkydiveSessionTest` (30 cases) |
| Photo capture/delete | `control/PhotoSession.kt`, `PhotoStore.kt`, `PhotoCaptureActivity.kt`, `CameraShutter.kt` | `PhoneService` | MediaStore, `ACTION_IMAGE_CAPTURE` | `PhotoSessionTest`, `AndroidManifest` checks |
| Screen frames | `control/ScreenFrames.kt` | `live/*`, `PhoneService`, `skydive/*` | `AccessibilityService.takeScreenshot()` | none (framework-dependent) |
| Floating controls | `control/FloatingControls.kt`, `ActionCursor.kt`, `ui/NimbusView.kt` | `PhoneService` | `TYPE_ACCESSIBILITY_OVERLAY` | none (framework-dependent) |
| Update checker | `updates/Releases.kt`, `ui/UpdatePreference.kt` | `ui/Settings.kt` | GitHub Releases API | `ReleasesTest` |
| Licenses / docs | `ui/OpenSourceLicenses.kt`, `assets/licenses/*` | `ui/Settings.kt` | none | none |

## 5. Native library dependency chain

- `libjingle_peerconnection_so.so` (arm64-v8a, armeabi-v7a, x86, x86_64) ← `io.github.webrtc-sdk:android`
- `libmediapipe_tasks_audio_jni.so` (**arm64-v8a only**, ~16.9 MB) ← `com.google.mediapipe:tasks-audio`; other ABIs deliberately excluded via `packaging.jniLibs.excludes` and use system TTS instead
- `libvosk.so` (4 main ABIs) ← `com.alphacephei:vosk-android`
- `libjnidispatch.so` (all 7 ABIs, incl. armeabi/mips/mips64) ← transitive JNA
- `libandroidx.graphics.path.so` (4 main ABIs) ← Compose

## 6. Dependency change rules

Never randomly upgrade versions. Any dependency bump requires verifying ABI compatibility with `compileSdk 37.2` / `minSdk 30`, re-checking `packaging.jniLibs.excludes`, and running `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease` in an environment with JDK 17 + Android SDK 37.2.
