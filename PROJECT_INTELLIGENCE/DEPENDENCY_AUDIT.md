# Dependency Audit — SkyTaps

Verified from Gradle build files and Maven Central metadata on 2026-12-26. No local Gradle/Android SDK runtime was available, so this is a static/artifact-level audit; runtime compatibility is flagged where unverified.

## 1. Build configuration (actual)

| Item | Value | Source |
|---|---|---|
| Gradle wrapper | 9.9.4 (distribution SHA-256 `b2e94884…`) | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | 9.5.3 | root `build.gradle.kts` |
| Kotlin Compose plugin | 2.5.0 | root `build.gradle.kts` |
| Kotlin serialization plugin | 2.5.0 | root `build.gradle.kts` |
| Java source/target | 17 | `app/build.gradle.kts` |
| compileSdk | `release(37) { minorApiLevel = 2 }` (37.2) | `app/build.gradle.kts` |
| targetSdk / minSdk | 37 / 30 | `app/build.gradle.kts` |
| Build features | `compose = true` only | `app/build.gradle.kts` |
| Repositories | `google()`, `mavenCentral()`, `gradlePluginPortal()` | `settings.gradle.kts` |
| Local toolchain used for isolated JVM checks | Temurin JDK 17.0.21.1+2, Kotlin 2.5.0 compiler, JUnit 4.13.2, Hamcrest 1.3, org.json 20261213, coroutines 1.11.0, serialization 1.13.0, OkHttp/MockWebServer 4.12.0 | `C:\Users\Ali\AppData\Local\Temp\opencode\skytaps-toolchain` |

Blockers: Android SDK packages (`platforms;android-37.2`, `build-tools;37.0.0`), Gradle runtime distribution, `adb`, `apksigner`, and emulator are unavailable in this environment. `gradlew clean :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease` has **not** been run successfully; do not treat compilation as verified.

## 2. Declared dependencies (`app/build.gradle.kts`)

| Configuration | Coordinate | Version | Purpose / notes |
|---|---|---|---|
| implementation (BOM) | `androidx.compose:compose-bom` | 2026.12.00 | Compose BOM |
| implementation | `androidx.compose.material3:material3` | BOM-managed | Material 3 UI |
| implementation | `androidx.compose.ui:ui` | BOM-managed | Compose UI |
| implementation | `androidx.compose.foundation:foundation` | BOM-managed | Compose foundation |
| implementation | `androidx.activity:activity-compose` | 1.13.0 | Compose activity integration |
| implementation | `androidx.lifecycle:lifecycle-runtime-compose` | 2.11.1 | lifecycle-aware Compose |
| implementation | `androidx.lifecycle:lifecycle-viewmodel-ktx` | 2.11.1 | ViewModel + coroutines |
| implementation | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.11.0 | coroutines on Android |
| implementation | `com.squareup.okhttp3:okhttp` | 4.12.0 | HTTP/WebSocket client |
| implementation | `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.13.0 | JSON serialization (AI layer) |
| implementation | `androidx.security:security-crypto` | 1.1.0 | `EncryptedSharedPreferences` for AI credentials (deprecated API but available) |
| implementation | `com.alphacephei:vosk-android` | 0.3.75 | local speech recognition |
| implementation | `io.github.webrtc-sdk:android` | 137.7151.05 | WebRTC for Skydive session |
| implementation | `com.google.mediapipe:tasks-audio` | 1.4.0 | Phonon audio model (arm64 audio lib kept; other ABIs excluded) |
| testImplementation | `junit:junit` | 4.13.2 | JVM JUnit4 |
| testImplementation | `org.json:json` | 20261213 | JVM org.json for tests |
| testImplementation | `com.squareup.okhttp3:mockwebserver` | 4.12.0 | HTTP/SSE tests for AI providers |
| implementation (new) | `dev.rikka.shizuku:api` | 13.1.5 | optional Shizuku client API (lifecycle/permission/binder) |
| implementation (new) | `dev.rikka.shizuku:provider` | 13.1.5 | Shizuku binder ContentProvider (manifest merged + explicit app provider declaration) |

Transitive metadata of `dev.rikka.shizuku:api:13.1.5` (from Maven Central `.module`): depends on `dev.rikka.shizuku:aidl:13.1.5` and `dev.rikka.shizuku:shared:13.1.5`. The `aidl` artifact contains pre-generated `moe.shizuku.server.IRemoteProcess`, `IShizukuService`, `IShizukuApplication`, `IShizukuServiceConnection` classes; no project `buildFeatures.aidl` is needed.

## 3. Shizuku dependency verification (Maven Central)

- Group/artifact: `dev.rikka.shizuku:api`, `dev.rikka.shizuku:provider`, `dev.rikka.shizuku:aidl`, `dev.rikka.shizuku:shared`.
- Latest on Maven Central for `api`: **13.1.5** (also latest `release` in `maven-metadata.xml`; lastUpdated 2023-09-21). Versions listed: 11.0.2, 11.0.3, 12.0.0, 12.1.0, 12.2.0, 13.0.0, 13.1.0–13.1.5.
- License: MIT (per POM). Packaging: `aar` for `api`/`provider`/`aidl`/`shared`.
- `api-13.1.5.aar`: 24,652 bytes; classes.jar inside contains `rikka.shizuku.*`, `rikka.sui.Sui`; no Android resources needed.
- `provider-13.1.5.aar`: 7,056 bytes; its `AndroidManifest.xml` declares `minSdkVersion 23`, `<uses-permission android:name="moe.shizuku.manager.permission.API_V23" />`, and meta-data `moe.shizuku.client.V3_SUPPORT=true`. Provider minSdk 23 ≤ app minSdk 30.
- Maven Central reachable; repository `mavenCentral()` already configured in `settings.gradle.kts` (no new repository required). Gradle validations not run locally due missing Android SDK; `api` published with Gradle 8.0 metadata and Java classes (no Kotlin stdlib dependency), compatible with Java 17 and AGP 9.5.3/Kotlin 2.5.0 at the artifact level; **full AGP resolution/build unverified**.

## 4. Shizuku API surface actually in 13.1.5

Verified by `javap` on `api-13.1.5.aar!/classes.jar` and `aidl-13.1.5.aar!/classes.jar`, plus Maven sources and official README.

### `rikka.shizuku.Shizuku` (public static methods relevant to SkyTaps)
- `pingBinder(): Boolean` — binder liveness.
- `getBinder(): IBinder?` — Shizuku service binder.
- `isPreV11(): Boolean` — pre-v11 server unsupported.
- `getVersion(): Int`, `getLatestServiceVersion(): Int`, `getUid(): Int`, `getSELinuxContext(): String`.
- `checkSelfPermission(): Int` — returns `PackageManager.PERMISSION_GRANTED` or `DENIED`.
- `shouldShowRequestPermissionRationale(): Boolean` — in README flow, `true` after "Deny and don't ask again" means do not request again.
- `requestPermission(requestCode: Int)`.
- Listeners: `addBinderReceivedListener`, `addBinderReceivedListenerSticky`, `removeBinderReceivedListener`, `addBinderDeadListener`, `removeBinderDeadListener`, `addRequestPermissionResultListener`, `removeRequestPermissionResultListener` (callbacks `OnBinderReceivedListener`, `OnBinderDeadListener`, `OnRequestPermissionResultListener(requestCode, grantResult)`; optional `Handler`, default main handler).
- `newProcess(String[] cmd, String[] env, String dir)` is **`private static`** in 13.1.5 and marked `@Deprecated` ("planned to be removed from Shizuku API 14"; "This method should only be used when you are transitioning from su"). It is not callable as a public API. README 13.1.2 notes "Prepare to remove `Shizuku#newProcess`, developers have to use `UserService` instead"; `newProcess` lacks tty/interactive support.
- `bindUserService(UserServiceArgs, ServiceConnection)`, `unbindUserService(...)`, `peekUserService(...)` exist for UserService (alternative design; not used because the requested architecture is a shell bridge).

### Server AIDL (`dev.rikka.shizuku:aidl:13.1.5`, also in `-master` repo)
`moe.shizuku.server.IShizukuService` relevant transactions:
- `int getVersion() = 2`, `int getUid() = 3`, `int checkPermission(String) = 4`
- `IRemoteProcess newProcess(in String[] cmd, in String[] env, in String dir) = 7`
- `String getSELinuxContext() = 8`, `String getSystemProperty(in String name, in String defaultValue) = 9`
- `void requestPermission(int) = 14`, `boolean checkSelfPermission() = 15`, `boolean shouldShowRequestPermissionRationale() = 16`
- `void attachApplication(IShizukuApplication, Bundle) = 17`
Because `Shizuku.newProcess` is private, the bridge obtains the server interface through `IShizukuService.Stub.asInterface(Shizuku.getBinder())` and calls `newProcess`. This is the same call `ShizukuRemoteProcess` makes internally (`new ShizukuRemoteProcess(requireService().newProcess(...))`), but with our own `ShizukuProcessAdapter` so streams, exit codes, destroy and timeout/cancellation are controlled in pure Kotlin + Android glue. **Risk**: `newProcess` is slated for removal in API 14; pinned to 13.1.5 and isolated behind `ShizukuGateway` so a future UserService implementation can replace it without touching `PhoneService`.

`moe.shizuku.server.IRemoteProcess`:
```
ParcelFileDescriptor getOutputStream()
ParcelFileDescriptor getInputStream()
ParcelFileDescriptor getErrorStream()
int waitFor()
int exitValue()
void destroy()
boolean alive()
boolean waitForTimeout(long timeout, String unit)
```
`rikka.shizuku.ShizukuRemoteProcess` (public class, package-private constructor) wraps these and calls `linkToDeath`; its `destroy()` calls `remote.destroy()`. We do not construct it because its constructor is package-private; our adapter mirrors the stream/waitFor/destroy semantics plus closes FDs.

### Manifest requirements (official README + `ShizukuProvider` javadoc)
```xml
<provider
    android:name="rikka.shizuku.ShizukuProvider"
    android:authorities="${applicationId}.shizuku"
    android:multiprocess="false"
    android:enabled="true"
    android:exported="true"
    android:permission="android.permission.INTERACT_ACROSS_USERS_FULL" />
```
- `android:exported` must be `true`, `multiprocess` must be `false` (provider throws `IllegalStateException` otherwise in `attachInfo`); permission must be one granted to shell but not normal apps (`INTERACT_ACROSS_USERS_FULL`), protecting the provider.
- Provider automatically receives the binder when app process starts for Shizuku/Sui; no multi-process support needed (SkyTaps is single-process).
- Starting 12.1.0 Sui is initialized automatically in `ShizukuProvider`; optional `ShizukuProvider#disableAutomaticSuiInitialization()` exists (not needed).

## 5. Compatibility assessment

| Constraint | Assessment | Status |
|---|---|---|
| minSdk 30 vs Shizuku provider minSdk 23 | Compatible (23 ≤ 30) | verified from manifest |
| compileSdk 37.2 / targetSdk 37 | Shizuku 13.1.5 compiled against older SDKs; uses no removed public APIs in our surface (`Shizuku`, `PackageManager.PERMISSION_*`, `ParcelFileDescriptor`, `IBinder`, `ServiceConnection`). Android 14+ requires explicit provider attributes (provided). Android 15/16/17 behavior not runtime-tested | static assessment; **unverified on device** |
| Kotlin 2.5.0 / AGP 9.5.3 | Java-only AAR + pre-generated AIDL; no Kotlin metadata compatibility issue; `compileSdk` and AGP resolution of 13.1.5 metadata expected to work but not built locally | **unverified** |
| Java 17 | AAR classes target older Java; fine for Java 17 | static |
| ProGuard/R8 | no minify enabled in project; if enabled later keep `rikka.shizuku.**` and `moe.shizuku.server.**` (AIDL `Stub`/`Proxy`) | documented risk |
| Compose | no interaction | n/a |
| Existing tests | `ManifestTest` parses manifest; adding provider must keep XML well-formed; `StepsTest` expects `shell` rejected | verified by source |

## 6. OEM / device limitations (explicit, no wishful assumptions)

- **Shizuku not bundled**: user must install Shizuku (or Sui) separately; app is fully functional without it and returns `Unavailable` when absent/stopped.
- **Non-root startup**: Shizuku started via ADB must be restarted after every reboot on non-rooted devices; Android 11+ can start via wireless debugging on-device, older setups need a PC with ADB. If Shizuku is not running, `pingBinder()` is false and binder is null.
- **Sui/root**: Sui requires Magisk + unlocked bootloader; SkyTaps makes no root assumptions and never invokes `su`.
- **Privilege scope**: Shizuku via ADB runs as shell (UID 2000). It cannot access other apps' private data, cannot perform actions shell lacks permissions/SELinux policy for, and shell permissions vary by Android version/OEM. Root mode may permit more, but the app does not rely on it.
- **OEM restrictions**: Chinese/OEM skins may aggressively kill background processes, restrict wireless debugging, block ADB authorization dialogs, or alter `getprop`/SELinux policy; permission dialog may not appear while the app is backgrounded. Shizuku can die/restart on low memory or when the user stops it; binder-death recovery is implemented, but in-flight processes are terminated and return `BinderDead`.
- **Permission UI**: Shizuku permission is granted via Shizuku manager dialog; "Deny and don't ask again" is detected via `shouldShowRequestPermissionRationale()` and maps to permanent denial. Revocation can occur in Shizuku app settings at any time; we re-check before every command.
- **API 14 removal risk**: `IShizukuService.newProcess` is server-side and `Shizuku#newProcess` is deprecated/planned for removal in API 14 (per README). Newer Shizuku versions may remove or restrict it; the bridge isolates this behind `ShizukuGateway` for migration to UserService.
- **Output limitations**: `IRemoteProcess` offers no tty/interactive shell, no PTY; long-running/interactive commands are unsuitable. Output is capped (1 MiB per stream stored; excess drained) and default timeout 30 s; callers set explicit timeouts. stderr/stdout are separate streams; Android `getprop` writes normal output to stdout.
- **No clipboard/keyboard via shell**: bridge does not expose `input`, `am`, or arbitrary shell; existing accessibility/input paths remain the only text/keyboard/clipboard mechanisms.
- **Testing limits**: JVM tests use a fake gateway; real binder/permission/device behavior, AGP build/lint, and OEM devices cannot be exercised in this environment.
