# Build and Deployment — Skytaps

## Build system

Single-module Gradle Android project (`rootProject.name = "Skytaps"`, `include(":app")`), Kotlin + Jetpack Compose.

| Element | Value | Source |
|---|---|---|
| Gradle wrapper | 9.9.4 (`distributionSha256Sum` pinned, `validateDistributionUrl=true`) | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | `com.android.application` 9.5.3 | `build.gradle.kts:2` |
| Kotlin Compose plugin | `org.jetbrains.kotlin.plugin.compose` 2.5.0 | `build.gradle.kts:3` |
| JDK | 17 (`sourceCompatibility`/`targetCompatibility = VERSION_17`; CI Temurin 17) | `app/build.gradle.kts:21-24`, `.github/workflows/android.yml` |
| compileSdk | `release(37) { minorApiLevel = 2 }` (Android 37.2) | `app/build.gradle.kts:8-10` |
| minSdk / targetSdk | 30 / 37 | `app/build.gradle.kts:14-15` |
| applicationId / namespace | `io.github.himanshujain112.skytaps` | `app/build.gradle.kts:7,13` |
| versionName / versionCode | from `-PversionName` / `-PversionCode`; defaults `0.1.0` / `1` | `app/build.gradle.kts:16-17` |
| Gradle JVM args | `-Xmx3g -Dfile.encoding=UTF-8`, build cache enabled | `gradle.properties` |
| Repositories | `google()`, `mavenCentral()`, `gradlePluginPortal()` (plugin management); `FAIL_ON_PROJECT_REPOS` | `settings.gradle.kts` |

APK packaging rule (`app/build.gradle.kts:25-35`): excludes `**/libmediapipe_tasks_jni.so` and the non-arm64 `libmediapipe_tasks_audio_jni.so` libraries because Phonon needs only MediaPipe's arm64 audio library; other ABIs use system voice. `extractNativeLibs="false"` in the manifest, so native libraries remain uncompressed and page-aligned in the APK.

## Build commands

### Local clean baseline (Windows PowerShell / CMD)

```powershell
.\gradlew.bat --no-daemon --stacktrace clean `
  "-PversionName=0.1.0-dev.local" "-PversionCode=2" `
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

Unit tests only:

```powershell
.\gradlew.bat --no-daemon --stacktrace clean :app:testDebugUnitTest
```

CI's authoritative verify command (`.github/workflows/android.yml:57-68`, Ubuntu):

```bash
./gradlew --no-daemon --stacktrace \
  "-PversionName=$version" "-PversionCode=$((GITHUB_RUN_NUMBER + 1))" \
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

Release-script tests (`.github/workflows/android.yml:32-33`):

```bash
python3 -B -m unittest discover -s .github/scripts -p 'test_*.py'
```

Expected outputs: `app/build/reports/` (test + lint), `app/build/outputs/apk/debug/app-debug.apk`, `app/build/outputs/apk/release/app-release-unsigned.apk`.

### Required local environment

- JDK 17, `JAVA_HOME` pointing to it; `java`/`javac` on `PATH`.
- Android SDK with `platform-tools`, `platforms;android-37.2`, `build-tools;37.0.0`; set `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) or configure `sdk.dir` in `local.properties` (not committed).
- Network access to download the Gradle distribution and Maven artifacts on first build.
- No signing secrets are required for debug or unsigned release assembly.

## CI and release pipeline (`skytaps-main`)

- `verify` job (`.github/workflows/android.yml`): runs on PRs, pushes to `main`, tag pushes, and guarded `workflow_dispatch`; sets up JDK 17 + Android SDK packages, runs Python release-script tests, then Gradle unit tests, lint, debug and release assembly.
- `sign` / `release` job: runs on `v*` tag pushes or `workflow_dispatch` where `inputs.release_sha == github.sha`; signs the release APK with CI signing secrets, verifies with `apksigner verify --verbose --print-certs`, enforces a single signer matching `RELEASE_CERT_SHA256`, verifies package/versionCode/versionName with `aapt2 dump badging`, generates release notes from merged PR labels (`.github/release.yml`), creates a draft GitHub release with APK + SHA-256 + `CHANGELOG.md`, verifies uploaded asset digests, and publishes (draft=false, latest) only when dispatched by the Release workflow.
- `.github/workflows/release.yml`: manual operator workflow on `main` that plans the next stable semver tag using `.github/scripts/next_version.py` (patch/minor/major, preview-only option), creates or reuses the tag on the selected `main` commit, dispatches `android.yml` on that tag, watches the run, and confirms a published non-draft/non-prerelease release. `.github/scripts/test_next_version.py` unit-tests the version planner.
- Versioning: `versionName` derived from the tag (without `v`), `versionCode` from `GITHUB_RUN_NUMBER + 1`. The supplied `Skytaps-v0.1.0.apk` has `versionName=0.1.0`, `versionCode=14`, consistent with this scheme.
- Release integrity verification for end users: `SECURITY.md` documents checking the APK SHA-256 and verifying the signing certificate SHA-256 with `apksigner`. The APK declares v1/v2/v3 signatures with certificate SHA-256 `125e4c3bea9d1abbbb7362b58c1fe7cc32fdea55644108c13ff7446c98be2574` (declared record; not cryptographically verified in discovery).

## Release vs main archive differences (build/deployment only)

`skytaps-0.1.0.zip` and `skytaps-main.zip` have **identical `app/src/` trees** (all Kotlin sources, resources, manifest, and unit tests match byte-for-byte). The 9 changed and 3 added files are exclusively build/release metadata:

- Added in main: `.github/workflows/release.yml`, `.github/scripts/next_version.py`, `.github/scripts/test_next_version.py`.
- Changed in main: `build.gradle.kts` (AGP 9.4.1 → 9.5.3), `gradle/wrapper/gradle-wrapper.properties` + `.jar` (Gradle 9.8.1 → 9.9.4), `app/build.gradle.kts` (test-only `org.json:json` 20250517 → 20261213), `.github/workflows/android.yml` (hardened signing/verification + publish steps), `README.md`, `CHANGELOG.md`, `CONTRIBUTING.md`, `.github/pull_request_template.md`.

## Baseline validation status on this machine

**Not executed.** This Windows machine has no JDK, no Android SDK, no `sdkmanager`, no `adb`, and no Gradle installation; only the wrapper scripts/JAR are present, which cannot run without a JDK. Consequently, no clean build, unit test, lint, emulator install, or runtime workflow verification was performed. This is an environment limitation, not a classified project failure. All build expectations above are derived from the checked-in CI configuration.

## Deployment / distribution notes

- Distribution is direct signed APK download from GitHub Releases (manual install); auto-update check queries `https://api.github.com/repos/himanshujain112/skytaps/releases/latest` at most once per day and links to the release page — no in-place automatic install.
- In-place upgrades require a compatible signing key; debug builds are not signed with the release certificate.
- Play Store distribution would require AccessibilityService policy review (`README.md`).
