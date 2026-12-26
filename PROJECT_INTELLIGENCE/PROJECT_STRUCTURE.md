# Project Structure — Skytaps

## Working tree and artifacts

| Location | Description |
|---|---|
| `C:\Users\Ali\Documents\Default Project\skytaps\` | Active working source tree (verbatim copy of `skytaps-main.zip`), plus generated `PROJECT_INTELLIGENCE/` |
| `C:\Users\Ali\Documents\SideSync\skytaps-main.zip` | Main branch source archive (2,005,828 B; 219 ZIP entries) — source of truth |
| `C:\Users\Ali\Documents\SideSync\skytaps-0.1.0.zip` | 0.1.0 release source archive (2,000,515 B; 215 ZIP entries) |
| `C:\Users\Ali\Documents\SideSync\Skytaps-v0.1.0.apk` | Release APK (136,968,424 B; `versionName=0.1.0`, `versionCode=14`) |

Original inputs are read-only and were never modified.

## Top-level files

```
skytaps/
├── .gitattributes, .gitignore
├── .github/
│   ├── ISSUE_TEMPLATE/            # bug report, accessibility barrier, etc.
│   ├── pull_request_template.md
│   ├── release.yml                # manual semver release planner/dispatcher (main only)
│   ├── release.yml (root .github/release.yml)  # release-note categories
│   ├── dependabot.yml
│   ├── scripts/next_version.py, test_next_version.py
│   └── workflows/android.yml      # verify + sign + release
├── app/
│   ├── build.gradle.kts           # single :app module config + dependencies
│   ├── proguard-rules.pro         # empty
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/io/github/himanshujain112/skytaps/   # 72 Kotlin files
│       │   └── res/               # values/, xml/, drawable/, mipmap-*/, etc.
│       └── test/java/io/github/himanshujain112/skytaps/  # 31 JUnit4 test files
├── docs/                          # voice-reliability.md, realtime-control.md
├── gradle/wrapper/                # gradlew, gradlew.bat, jar, properties (9.9.4)
├── gradle.properties
├── settings.gradle.kts            # rootProject.name = "Skytaps"; include(":app")
├── build.gradle.kts               # AGP 9.5.3, Kotlin Compose plugin 2.5.0
├── README.md, CHANGELOG.md, CONTRIBUTING.md, SECURITY.md, NOTICE.md, LICENSE
└── PROJECT_INTELLIGENCE/          # generated knowledge base
```

Note: `.github/release.yml` (release-note categories) and `.github/workflows/release.yml` (release automation) are distinct files.

## Source tree (`app/src/main/java/io/github/himanshujain112/skytaps/`)

### Root package (5 files)
`MainActivity.kt` (357 lines: `Skytaps`, `AccountModel`, `MainActivity`), `Mode.kt`, `Planner.kt`, `CommandActivity.kt` (191), `VoiceTrace.kt`.

### `ui/` (11 files)
`Artwork.kt`, `Home.kt` (256), `ModePicker.kt` (132), `NimbusBackdrop.kt`, `NimbusView.kt`, `Onboarding.kt` (210), `OpenSourceLicenses.kt` (71), `Settings.kt` (148), `SkyTheme.kt`, `SkydiveCard.kt` (102), `UpdatePreference.kt` (97).

### `control/` (20 files)
`ActionCursor.kt`, `ActionPolicy.kt`, `AppNames.kt`, `BrowserActions.kt`, `CameraShutter.kt`, `ChatApproval.kt`, `ChatControls.kt`, `Conversation.kt`, `DeviceCommands.kt`, `FloatingControls.kt`, `Navigation.kt`, `PhoneService.kt` (1008), `PhoneTurn.kt`, `PhotoCaptureActivity.kt`, `PhotoSession.kt`, `PhotoStore.kt`, `ScreenFrames.kt`, `ScreenReader.kt`, `SpeechHints.kt`, `Steps.kt` (291).

### `live/` (9 files)
`GeminiDuplex.kt`, `GeminiLive.kt` (427), `GptLive.kt` (271), `ListeningService.kt` (321), `OfflineSpeech.kt` (141), `OpenAiRealtime.kt` (298), `Realtime.kt`, `VoicePlayback.kt`, `VoiceTurns.kt`.

### `chat/` (4 files)
`AccountFile.kt`, `BrowserLogin.kt` (161), `ChatClient.kt` (197), `ResponseEvents.kt`.

### `gemini/` (2 files)
`ComputerUse.kt` (102), `GeminiClient.kt` (171).

### `skydive/` (20 files)
`Annotations.kt`, `CaptureStamp.kt`, `ChatGptAccount.kt` (316), `DeviceHands.kt`, `Geometry.kt`, `KeyChord.kt`, `PhononModel.kt`, `Pictures.kt`, `ReplyLanguage.kt`, `Signaling.kt`, `SkydiveActivities.kt` (185), `SkydiveOverlay.kt`, `SkydivePeer.kt` (327), `SkydiveService.kt` (405), `SkydiveSession.kt` (858), `SkydiveState.kt`, `SkydiveVoice.kt`, `SpokenReplies.kt`, `TextEdits.kt`, `Typist.kt`.

### `updates/` (1 file)
`Releases.kt` (73).

## Resources and assets

- `res/xml/phone_service.xml`: `accessibilityEventTypes` window state changed / clicked / long clicked / scrolled / text changed; `canTakeScreenshot=true`, `canPerformGestures=true`, `canRetrieveWindowContent=true`, `flagReportViewIds|flagRetrieveInteractiveWindows|flagInputMethodEditor`, notification timeout 100 ms.
- `res/xml/capture_paths.xml`: `<cache-path name="photo" path="capture/" />` for `FileProvider`.
- `res/xml/data_extraction_rules.xml`: excludes all data from cloud backup and device transfer.
- `res/values/strings.xml`: app name, accessibility service description, Skydive strings (adapted from MobileRun Portal, AGPL-3.0-or-later, 2026-12-19).
- `assets/licenses/`: five license texts including `Third-party.txt` rendered by `ui/OpenSourceLicenses.kt`.
- Baseline profile (`assets/dexopt/baseline.prof`, `baseline.profm`) present in the APK.

## Test tree (`app/src/test/java/io/github/himanshujain112/skytaps/`)

31 pure JVM JUnit4 test files mirroring the main packages: root (`ModeTest`, `VoiceModeTest`), `chat/` (2), `control/` (11), `gemini/` (2), `live/` (4), `skydive/` (10), `updates/` (1). No Android instrumentation/Robolectric tests.

## Release archive vs main archive

`skytaps-0.1.0.zip` (172 files) vs `skytaps-main.zip` (175 files): **zero changes under `app/src/`**; 3 added CI/release files and 9 changed build/CI/doc files (Gradle 9.8.1 → 9.9.4, AGP 9.4.1 → 9.5.3, `org.json:json` 20250517 → 20261213, hardened release workflow, automated version planning). See `BUILD_AND_DEPLOYMENT.md`.
