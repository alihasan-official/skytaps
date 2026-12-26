# Implementation Plan — Optional Shizuku Integration

Status: **audit complete; implementation started after this plan.** No Shizuku code existed at audit baseline. Build/runtime verification is blocked locally by missing Android SDK/Gradle runtime (see `DEPENDENCY_AUDIT.md` §1).

## 1. Blockers identified by audit (grounded)

1. **No unified `ControlResult`** exists in the project. The requirement names one; baseline has `Outcome`, `Decision`, `UpdateResult`, `AiResult` and JSON strings. → Introduce `control/ControlResult.kt` as the unified result/error model for privileged operations without altering existing models.
2. **No Shizuku API for public `newProcess` in 13.1.5**: `Shizuku.newProcess` is `private` and deprecated/planned for removal in API 14. → Use the server AIDL `IShizukuService.newProcess` through `Shizuku.getBinder()` + `Stub.asInterface` (grounded in `aidl-13.1.5` classes and Shizuku's own internal usage), isolated behind `ShizukuGateway`; document migration to UserService. `IRemoteProcess` is in `dev.rikka.shizuku:aidl:13.1.5` (transitive).
3. **Manifest/provider requirements**: `ShizukuProvider` must be declared with `${applicationId}.shizuku`, `exported=true`, `multiprocess=false`, `permission=android.permission.INTERACT_ACROSS_USERS_FULL`; provider aar contributes `moe.shizuku.manager.permission.API_V23` and V3 meta-data.
4. **JVM testability**: Android classes (`Shizuku`, `IBinder`, `ParcelFileDescriptor`) are not available in the JVM harness. → Split into pure-Kotlin core (`ShizukuShellBridge`, `ShizukuGateway`, `ShizukuProcess`, capability/state models, `ControlResult`) and Android-only glue (`AndroidShizukuGateway`, `ShizukuProcessAdapter`), following the existing `AiCredentialStore` + `AndroidAiCredentialStore` pattern.
5. **No Gradle runtime/Android SDK locally** → cannot run Gradle tests/lint/APK build; can compile/run pure-Kotlin tests with the existing isolated JVM harness (`run-ai-tests.ps1` pattern). Must report this limitation honestly.

## 2. Architecture

Package `io.github.himanshujain112.skytaps.shizuku` (new sibling package alongside `control`, `live`, `skydive`, etc.):

| File | Responsibility |
|---|---|
| `control/ControlResult.kt` | `ControlResult<out T>` = `Success(value)` / `Failure(ControlError)`; `ControlError` variants: `Unavailable`, `PermissionDenied(permanentlyDenied)`, `PermissionRevoked`, `BinderDead`, `NonZeroExit(exitCode, stdout, stderr)`, `Timeout(timeoutMs)`, `Cancelled`, `PolicyDenied(reason)`, `ExecutionFailed(message)` |
| `shizuku/ShizukuCapabilities.kt` | `ShizukuState` (`Unavailable`, `BinderDead`, `PermissionDenied(permanentlyDenied)`, `Ready`), `ShizukuCapabilities` (available/preV11/serverVersion/permissionGranted/permanentlyDenied), `ShellOutput(exitCode, stdout, stderr)` |
| `shizuku/ShizukuGateway.kt` | Pure-Kotlin gateway interface (`pingBinder`, `isPreV11`, `serverVersion`, `isPermissionGranted`, `shouldShowRequestPermissionRationale`, `requestPermission`, listener add/remove, `openProcess(argv, env, dir): ShellProcess`) and `ShellProcess` interface (`stdout: InputStream`, `stderr: InputStream`, `waitFor(): Int`, `destroy()`, `close()`) |
| `shizuku/ValidatedShellOperation.kt` | Closed enum of validated read-only shell operations: `DEVICE_MODEL` (`getprop ro.product.model`), `ANDROID_RELEASE` (`getprop ro.build.version.release`), `SDK_INT` (`getprop ro.build.version.sdk`); exposes an internal argv list only |
| `shizuku/ShizukuShellBridge.kt` | Core: state `StateFlow`, capability refresh, binder received/dead handlers, permission request/await with result listener and timeout, per-execution capability + permission checks, previous-grant tracking for revoked detection, active process/destroy tracking, validated operation execution with concurrent stdout/stderr capture (cap 1 MiB each + drain), exit wait with timeout, cancellation cleanup (`NonCancellable` destroy/close), error mapping to `ControlResult` |
| `shizuku/AndroidShizukuGateway.kt` | Android glue: `rikka.shizuku.Shizuku` listeners/permission/ping/version; `IShizukuService.Stub.asInterface(Shizuku.getBinder()).newProcess(...)`; wraps `IRemoteProcess` in `ShizukuProcessAdapter` (AutoCloseInputStream for stdout/stderr; waitFor/destroy/close; linkToDeath best-effort) |
| `control/PhoneService.kt` | Adds lazy `ShizukuShellBridge`, `shizukuCapabilities()`, `privileged(operation, guard)` gated by `privateInteraction` → `PolicyDenied`, `guard()` exceptions mapped to `PolicyDenied`, `dispose()` in `onDestroy`; no change to existing tool/action behavior |

### Execution flow (`ShizukuShellBridge.execute(operation, timeoutMs, guard)`)
1. `guard()` invoked; failure → `Failure(PolicyDenied)`.
2. Refresh/check gateway connectivity (`pingBinder`, `isPreV11`) → `Unavailable`/`BinderDead`.
3. Check permission; if now denied when previously granted → `PermissionRevoked`; if denied → `PermissionDenied(permanentlyDenied)`.
4. Map `ValidatedShellOperation` → fixed argv (never model/UI-supplied argv). `guard()` again before `openProcess`.
5. Create process via gateway → register active handle.
6. Concurrently read stdout and stderr (`async(ioDispatcher)`), wait for exit (`withContext(ioDispatcher) { process.waitFor() }`) under `withTimeoutOrNull(timeoutMs)`.
   - Exit code 0 → `Success(ShellOutput(0, stdout, stderr))`.
   - Nonzero → `Failure(NonZeroExit(code, stdout, stderr))` (after draining/joining readers).
   - Timeout → destroy (`process.destroy()`, close), cancel readers, return `Failure(Timeout(timeoutMs))`.
   - Cancellation → catch `CancellationException`, destroy/close in `NonCancellable`, return `Failure(Cancelled)` (no raw cancellation leak; caller still observes `ControlResult`).
   - Binder dead mid-execution (`RemoteException`/`DeadObjectException`, or `pingBinder()` false / dead listener) → `Failure(BinderDead)`.
   - Other I/O/binder errors → `Failure(ExecutionFailed(message))`.
7. Unregister active handle in `finally`; ensure readers closed.

### Lifecycle / restart semantics
- `init`: register gateway received/dead listeners (Android gateway keeps listener references for removal).
- `onBinderDead`: mark `binderDead`/had-binder, set state `BinderDead`, destroy all active processes (unblocks blocking `waitFor`/stream reads), clear previous-permission flag.
- `onBinderReceived`: mark binder alive, refresh capabilities/permission; state transitions to `Ready` or `PermissionDenied(...)`. Subsequent `execute` succeeds (recovery test).
- `dispose()`: remove listeners, destroy active processes; idempotent.

### Permission flow
- `capabilities()` computes `ShizukuCapabilities` from gateway (wrapped in `runCatching`; binder exceptions → `Unavailable`/`BinderDead`).
- `suspend fun requestPermission(requestCode, timeoutMs): ControlResult<Unit>`:
  - unavailable/binder dead → failure;
  - already granted → `Success(Unit)`;
  - permanently denied (`shouldShowRequestPermissionRationale()` true while not granted) → `Failure(PermissionDenied(true))`;
  - otherwise set pending deferred, call `gateway.requestPermission(requestCode)`; listener result completes it; timeout → `Failure(Timeout)` and clears pending. Listener grant updates state and `everGranted`.

## 3. Integration constraints (must not break existing behavior)

- `PhoneTool.actions` remains 17 actions; no `shell` action; `Steps.decodeStep` unchanged; `StepsTest` shell rejection preserved.
- No silent fallback: failure results are returned; existing accessibility paths are not invoked as a fallback for privileged failures.
- Shizuku never mandatory: app starts and all existing modes work without Shizuku installed/running; provider is benign when binder absent.
- No root assumptions, no `su`, no arbitrary shell.
- Existing files modified minimally: Gradle deps, manifest provider, `PhoneService` additions only.

## 4. Tests (JVM, fake gateway; plus static manifest/build verification)

New `app/src/test/java/io/github/himanshujain112/skytaps/shizuku/ShizukuShellBridgeTest.kt` using Kotlin coroutines `runBlocking` and a fake `ShizukuGateway`/`ShellProcess`:
1. **Unavailable**: `pingBinder=false` → `ControlResult.Failure(ControlError.Unavailable)`, no process opened.
2. **Permission denied**: binder ready, not granted, not permanent; `requestPermission`; listener denies → `Failure(PermissionDenied(false))`; state `PermissionDenied`; `execute` fails with same without opening process.
3. **Permission denied permanently**: `shouldShowRequestPermissionRationale=true`; request returns `Failure(PermissionDenied(true))` without calling gateway request.
4. **Binder dead (before call)**: `pingBinder=false` after prior binder → `Failure(BinderDead)` (or dead callback state), no process.
5. **Binder dies mid-command**: dead listener invoked while running process blocks; active process destroyed, execution returns `Failure(BinderDead)`.
6. **Permission revoked**: grant → execute succeeds; then grant flag false, rationale irrelevant → next execute `Failure(PermissionRevoked)` without opening a process.
7. **Successful command**: stdout "Pixel 9\n", stderr "warning\n", exit 0 → `Success(ShellOutput(0, "Pixel 9\n", "warning\n"))`, streams captured independently; verify argv matches `ValidatedShellOperation.DEVICE_MODEL.argv`.
8. **Nonzero exit**: stdout/stderr/exit 2 → `Failure(NonZeroExit(2, stdout, stderr))`.
9. **Timeout**: process never exits until destroyed; small timeout → `Failure(Timeout(...))`; `destroy()` called; process unblocks.
10. **Cancellation**: start `execute` in a child job, cancel once process started → result `Failure(Cancelled)`, `destroy()` called, readers closed.
11. **Device service restart**: ready → dead (state BinderDead, mid-flight or idle) → received listener (permission granted) → state Ready → next execute succeeds.
12. **Policy/validation**: guard throws → `Failure(PolicyDenied)`; no arbitrary argv API exists (compile-time enum only). `ValidatedShellOperation` argv fixed assertions.
13. **Large output drain** maybe optional; keep within time.

Existing tests to rerun: isolated JVM AI suite via existing harness (`run-ai-tests.ps1`), plus new Shizuku test harness variant compiling `control/ControlResult.kt` + `shizuku/*Test` pure files and running JUnitCore. Also Python `.github/scripts` tests unchanged. Existing 31 original suites cannot be rerun fully without Android/Gradle runtime (JVM harness only configured for AI package).

Manifest static check: XML well-formed and contains provider with exact attributes; `ManifestTest` still passes structurally (can run XML parse in a small PowerShell check; Gradle test pending).

## 5. Verification steps and limitations

1. Run isolated JVM Shizuku test harness → expect all new tests green.
2. Run existing AI JVM suite (34 tests) → regression check that AI layer unaffected.
3. Run Python tests `.github/scripts` → 6 tests.
4. XML/manifest parse + provider attribute check; check `StepsTest` shell assertion text unchanged.
5. Retry Android SDK command-line tools install if feasible; if Gradle becomes available run `.\gradlew.bat --no-daemon --stacktrace clean "-PversionName=0.1.0-dev.local" "-PversionCode=2" :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`. If still blocked, report exactly that Gradle/AGP build and lint were **not run**.
6. Update `PROJECT_INTELLIGENCE` documents/registries (`PROJECT_STATUS.json`, `FEATURE_REGISTRY.json`, `DEPENDENCY_MAP.md`, `TESTING_STRATEGY.md`, etc.) with actual implementation/test status and honest limitations.

## 6. Out of scope / future work

- Shizuku UserService migration (for API 14+ where `newProcess` may be removed).
- UI for Shizuku setup/permission (only bridge + PhoneService entrypoint in this change; could be surfaced in Settings later).
- Any additional privileged operations beyond read-only `getprop` queries; adding more requires validation + policy + tests.
- Gradle build/lint/APK assembly when Android SDK/Gradle runtime is available.
- Earlier pending AI Phase 6 Settings UI/Test Connection and Phase 7 final verification remain separate pending work (Phases 0–5 coded, JVM-tested).
