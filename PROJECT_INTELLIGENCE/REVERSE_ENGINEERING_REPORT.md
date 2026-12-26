# Reverse Engineering Report — Skytaps

## Scope and artifacts

| Artifact | Original path | Size (bytes) | SHA-256 / notes |
|---|---|---:|---|
| Release source archive | `C:\Users\Ali\Documents\SideSync\skytaps-0.1.0.zip` | 2,000,515 | 215 ZIP entries; root folder `skytaps-0.1.0/` |
| Main source archive | `C:\Users\Ali\Documents\SideSync\skytaps-main.zip` | 2,005,828 | 219 ZIP entries; root folder `skytaps-main/` |
| Release APK | `C:\Users\Ali\Documents\SideSync\Skytaps-v0.1.0.apk` | 136,968,424 | SHA-256 `e785ffc4324f62e780025317c950a3b73a84170204230d0a882b0bd53e9032d4` |

Original input artifacts were copied into `C:\Users\Ali\AppData\Local\Temp\opencode\skytaps-discovery\` and never modified. The working source tree used for documentation and future feature work is `C:\Users\Ali\Documents\Default Project\skytaps\` (verbatim copy of `skytaps-main`).

## Verification status of tooling

- REA `inspect_apk_signature` and `inspect_artifact` succeeded on the APK.
- REA `inspect_android_package` / DEX decompilation was **unavailable**: `REA_JADX_MCP_JAR is not set` (requires a Java JDK and the open-source jadx-headless-mcp JAR; not installed, and the user has not authorized installation).
- Binary `AndroidManifest.xml` (AXML) and all three `classes*.dex` headers, string tables, type tables and class definitions were parsed directly with a purpose-built Python script (`apk_inspect.py` in the temp discovery directory); results are in `apk_facts.json`.
- `adb`, `java`, `gradle`, `aapt`, `apktool`, `keytool`, `apksigner`, `jadx` are not present on PATH. No emulator/device runtime test was possible.

## APK verified facts

### Identity and version

- Package / application ID: `io.github.himanshujain112.skytaps`
- `versionName`: `0.1.0`; `versionCode`: `14` (supplied at CI build time; source default is `1`)
- `minSdkVersion`: 30; `targetSdkVersion`: 37; `platformBuildVersionCode`: 37 (`compileSdk 37 minorApiLevel 2` in source)
- Application class: `io.github.himanshujain112.skytaps.Skytaps`
- VCI git revision: `1da351653e6fa9ee2889edf23cad3d99cf812d09`

### Signing (declared records; cryptographic verification NOT performed)

- Schemes present: v1, v2, v3 (v3.1 absent); 1 signer per scheme; all three schemes agree on certificate SHA-256 `125e4c3bea9d1abbbb7362b58c1fe7cc32fdea55644108c13ff7446c98be2574`.
- No source-stamp, no rotation lineage; 4 bytes outside known signing fields not interpreted.
- REA limitation: declared digests match current bytes, but signatures are **not** cryptographically verified; authenticity is unknown.

### Container inventory

- 190 ZIP entries; 137,025,712 bytes uncompressed; 136,805,782 bytes compressed (DEX and native libraries stored uncompressed, `extractNativeLibs="false"`).
- DEX: `classes.dex` (14,804,828 B; 9,498 classes), `classes2.dex` (8,955,696 B; 7,453 classes), `classes3.dex` (8,202,016 B; 5,318 classes); all `dex\n039`.
- Native libraries:
  - `arm64-v8a`: `libandroidx.graphics.path.so`, `libjingle_peerconnection_so.so`, `libjnidispatch.so`, `libmediapipe_tasks_audio_jni.so` (16.9 MB), `libvosk.so`
  - `armeabi-v7a` / `x86` / `x86_64`: `libandroidx.graphics.path.so`, `libjingle_peerconnection_so.so`, `libjnidispatch.so`, `libvosk.so` (no MediaPipe audio library — matches `packaging.jniLibs.excludes` in `app/build.gradle.kts`)
  - `armeabi`, `mips`, `mips64`: `libjnidispatch.so` only (transitive JNA artifact)
- Assets: `assets/dexopt/baseline.prof`, `baseline.profm`, and five license texts under `assets/licenses/`.
- 796 classes under `io/github/himanshujain112/skytaps/` (including Kotlin compiler-generated inner classes and lambdas), consistent with the 72 main Kotlin source files in `skytaps-main`.

### Permissions declared in binary manifest

`INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, plus the AndroidX-generated `io.github.himanshujain112.skytaps.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (signature protection level).

Application flags: `allowBackup="false"`, `fullBackupContent="false"`, `usesCleartextTraffic="false"`, `dataExtractionRules="@xml/data_extraction_rules"`, `appComponentFactory="androidx.core.app.CoreComponentFactory"`.

### Components declared in binary manifest (matches `app/src/main/AndroidManifest.xml`)

- Activities: `MainActivity` (exported, MAIN/LAUNCHER, singleTop, adjustResize), `CommandActivity` (not exported, `.command` affinity, excludeFromRecents), `control.PhotoCaptureActivity`, `skydive.SkydiveStartActivity`, `skydive.SkydiveSayActivity`, `skydive.SkydiveReturnActivity` (exported, `noHistory`, deep link `skytaps://chatgpt-signed-in`), `activity-alias skydive.SkydiveAssist` (exported, `ACTION_ASSIST`, targets `SkydiveStartActivity`).
- Services: `live.ListeningService` (foregroundServiceType `microphone`, stopWithTask), `control.PhoneService` (AccessibilityService, `BIND_ACCESSIBILITY_SERVICE`, exported), `skydive.SkydiveService` (foregroundServiceType `mediaProjection|microphone`), `skydive.SkydiveTile` (QS tile, `BIND_QUICK_SETTINGS_TILE`, exported), `TransportBackendDiscovery`, `JobInfoSchedulerService`.
- Providers: `androidx.core.content.FileProvider` (authority `${applicationId}.capture`, grantUriPermissions), `androidx.startup.InitializationProvider` (EmojiCompat, ProcessLifecycle, ProfileInstaller).
- Receivers: `androidx.profileinstaller.ProfileInstallReceiver` (`DUMP` permission, exported), `AlarmManagerSchedulerBroadcastReceiver`.
- `<queries>`: `IMAGE_CAPTURE`, `RecognitionService`, launcher `MAIN`/`LAUNCHER`, `TTS_SERVICE`.
- `<uses-library>`: `androidx.window.extensions` and `androidx.window.sidecar` (both optional).

### Endpoint strings recovered from DEX string tables (verified literals)

- OpenAI API: `https://api.openai.com/v1`, `https://api.openai.com/v1/`, `https://api.openai.com/v1/responses`, `https://api.openai.com/v1/models/`, `https://api.openai.com/auth`
- OpenAI Realtime WebSocket: `wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1`; GPT Live WebSocket: `wss://api.openai.com/v1/live/sessions`
- OpenAI OAuth / browser login: `https://auth.openai.com`, `https://auth.openai.com/.well-known/jwks.json`, `https://auth.openai.com/api/accounts/authorize`, `https://auth.openai.com/oauth/authorize`, `https://auth.openai.com/oauth/token`, `https://auth.openai.com/api/accounts/oauth/token`, `https://auth.openai.com/api/accounts/oauth/revoke`, `http://127.0.0.1:1455/auth/callback`
- ChatGPT Skydive: `https://chatgpt.com/realtime/sd`
- Google Gemini API: `https://generativelanguage.googleapis.com/v1/interactions`, `https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash`, `https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent`, `wss://generativelanguage.googleapis.com/v1beta/interactions/live`, `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`
- Model/asset downloads: `https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip`, `https://huggingface.co/litert-community/phonon-31m-en/resolve/ee374c33f0f6f8ed1d9f761e21cdb97df6accfe8/phonon_int8.litertlm`
- Update check: `https://api.github.com/repos/himanshujain112/skytaps/releases/latest`, `https://github.com/himanshujain112/skytaps/releases/tag/`
- External links: `https://github.com/himanshujain112/skytaps`, `https://aistudio.google.com/apikey`, `https://platform.openai.com/api-keys`
- Deep-link redirect HTML embedded for browser sign-in: `<p><a href="skytaps://chatgpt-signed-in">Open Skytaps</a></p><script>location.href='skytaps://chatgpt-signed-in'</script>`

No hardcoded API keys, tokens, or passwords were found in the recovered URL/user-facing string set. Credential handling is documented in `SECURITY_AUDIT.md` and `API_DOCUMENTATION.md`.

### Library versions declared in APK `META-INF/*.version`

AndroidX Activity 1.13.0, Annotation 1.4.1, Compose 1.13.1 (Material3 1.5.0), Core 1.19.0, Lifecycle 2.11.1, SavedState 1.5.0, NavigationEvent 1.1.0, ProfileInstaller 1.4.0, Window 1.5.0, Kotlin coroutines 1.11.0, plus Firebase datatransport / Google Play services metadata merged from the WebRTC/MediaPipe dependency graph.

---

## Source-to-APK correspondence (educated hypothesis, bounded by static evidence)

The APK's binary manifest matches `skytaps-main/app/src/main/AndroidManifest.xml` component-for-component and attribute-for-attribute; the `packaging.jniLibs.excludes` rule in `app/build.gradle.kts` explains the exact set of native libraries present in the APK; and the 796 `io.github.himanshujain112.skytaps` DEX classes correspond to the 72 Kotlin files in the source tree (top-level classes, nested classes, and Kotlin-generated companions/lambdas). The VCI revision `1da351653e6fa9ee2889edf23cad3d99cf812d09` is not present as a `.git` directory in either archive, so exact byte-for-byte source reproducibility cannot be established without that commit. Conclusion: **the APK is consistent with a v0.1.0 (versionCode 14) build of the same codebase as `skytaps-main`, with high confidence, but not cryptographically proven identical**.

DEX bytecode instructions were not decompiled (jadx/JDK unavailable), so method-level behavior in the APK is inferred from the source archives rather than verified instruction-by-instruction.
