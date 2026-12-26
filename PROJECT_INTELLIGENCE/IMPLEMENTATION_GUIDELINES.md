# Implementation Guidelines — Skytaps

These rules govern every future feature, enhancement, redesign, or bug fix in this repository.

## 1. Standing constraints

- **The existing application is the source of truth.** Working source tree: `C:\Users\Ali\Documents\Default Project\skytaps\` (verbatim copy of `skytaps-main.zip`). Original archives and APK under `C:\Users\Ali\Documents\SideSync\` must never be modified.
- **No unnecessary rewrites.** Prefer minimal, modular, reversible changes inside the existing single-module Kotlin/Compose architecture.
- **Never replace working behavior with mocks**, never remove features without explicit authorization, never introduce duplicate services/screens/business logic, never silently alter credential storage/preference keys/signing/application ID/build variants, never hardcode secrets, never upgrade dependencies casually.
- **Never claim success without running verification.** If a build/test/runtime check cannot run (missing JDK/SDK/hardware/credentials), say so explicitly and record the limitation.

## 2. Nine-step autonomous implementation loop

1. **Understand** the requested outcome and locate the existing implementation via `FEATURE_REGISTRY.json`, `FEATURE_IMPACT_MAP.md`, and `PROJECT_STRUCTURE.md`.
2. **Investigate** the relevant `.kt` files, resources, manifest, dependencies and existing workflows (`BUSINESS_LOGIC.md`, `USER_WORKFLOWS.md`).
3. **Impact analysis** — list shared components touched and every consumer using `MODULE_DEPENDENCIES.json` and `DEPENDENCY_MAP.md`. Never modify `PhoneService`, `ActionPolicy`, `Planner`/`Mode`, `AccountFile`, `ListeningService`, `SkydiveService`/`SkydiveSession`, `ScreenFrames`, or `ui.Connection` without checking all consumers.
4. **Plan** — small written plan naming exact files and expected behavior; identify new/updated tests and docs.
5. **Implement** — smallest coherent diff consistent with surrounding style (Kotlin, Compose Material 3, `StateFlow`, coroutines, OkHttp, `AccountFile`).
6. **Verify** — run `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease` (and `.github/scripts` Python tests if CI files changed) in an environment with JDK 17 + Android SDK 37.2.
7. **Regression test** — run affected existing suites plus full suite; check manifest/permissions/provider isolation/consent invariants; device/emulator workflow check where possible.
8. **Document** — update affected `PROJECT_INTELLIGENCE/*.md` and the five JSON registries plus `PROJECT_STATUS.json` last_updated.
9. **Report** — state what changed, files modified, tests run, build result, and any unverified limitation.

## 3. Change management

- Inspect `git status` (or file inventory if no Git repo) before implementation; preserve uncommitted work; create a checkpoint commit or backup before risky edits.
- Note: the working copy extracted from `skytaps-main.zip` has **no `.git` directory**, so Git operations are currently unavailable; create a timestamped backup directory for significant changes instead of overwriting user work.
- Keep unrelated changes out of feature diffs.

## 4. Architecture-specific rules

| Area | Rule |
|---|---|
| DI / state | Extend `Skytaps` (`MainActivity.kt:47`) singletons and `AccountModel` `StateFlow`s; no new DI framework |
| Navigation | Use explicit `Intent`s / Compose conditional rendering as currently done; no Jetpack Navigation unless explicitly requested |
| Provider isolation | All provider dispatch must go through `Planner.selected`; `Planner.plan()` rejects mismatches; never bypass `LiveConsent` or `images-<profileId>` gates |
| Action safety | Every new action kind must pass through `ActionPolicy.decide()` (`RUN`/`REVIEW`/`BLOCK`) and `ActionPolicyTest`; never introduce a path that executes accessibility actions without policy evaluation |
| Credentials | Use `AccountFile` (`noBackupFilesDir` + AndroidKeyStore AES/GCM); never change existing filenames/aliases without migration; never log or document key/token values |
| Network | HTTPS/WSS only (`usesCleartextTraffic="false"`), except loopback OAuth callback; OkHttp with explicit timeouts; verify downloaded models with pinned SHA-256 + size |
| Accessibility / overlays | Use `TYPE_ACCESSIBILITY_OVERLAY` from `PhoneService`/`SkydiveService`; there is no `SYSTEM_ALERT_WINDOW`; preserve `res/xml/phone_service.xml` capabilities and `ManifestTest` invariants |
| Live voice | Wire `RealtimeEvents`/`PhoneTool` through `ListeningService.converse()` → `PhoneService.tool()` → `PhoneTurn.finish()`; handle barge-in, reconnect, and explicit uncertain-outcome errors |
| Skydive | Preserve `Signaling` contract (`platform="macos"`, `dcid=0`), `SkydiveSession` command/result IDs, `DeviceHands` BLOCKED packages, keyguard guard, `Typist` sensitive-field refusal, and 30-minute watchdog |
| Photo/media | Preserve `FileProvider` URI handoff, `PhotoStore` SHA-256/MediaStore `IS_PENDING` handling, 30 s `RecentPhoto` delete window, explicit approval |
| Native libs | Do not change `packaging.jniLibs.excludes` without verifying arm64-only MediaPipe requirement and APK ABI layout |
| Localization | ActionPolicy regexes are English-only; if adding languages, keep existing English RUN/REVIEW/BLOCK tests passing |

## 5. Test-writing conventions

- Pure JVM JUnit4 + `org.json` under `app/src/test/java/io/github/himanshujain112/skytaps/<package>/`.
- Use synthetic/dummy inputs only; no real tokens, API keys, sign-in redirects, personal commands, or sensitive screen dumps.
- Mirror existing naming (`<Feature>Test.kt`) and assert both happy paths and error/policy/timeout paths.
- For behavior touching the manifest, update/verify `skydive/ManifestTest`.

## 6. Documentation maintenance

Whenever implementation changes architecture, screens, APIs, storage, dependencies, or features, update the corresponding files in `PROJECT_INTELLIGENCE/` (16 markdown docs + 5 JSON registries) in the same change set. Keep `PROJECT_STATUS.json` accurate about baseline build and runtime verification status.
