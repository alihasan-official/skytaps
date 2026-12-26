# Control Integration Map — SkyTaps

This map shows how user/voice/model intent reaches device actuation, where policy is applied, and where the optional Shizuku shell bridge attaches. Baseline facts are from source inspection; no Shizuku code existed before this change.

## 1. End-to-end control flow (existing)

```
 Voice / typed command / Quick Settings tile / Assist
        │
        ├─ MainActivity / CommandActivity / FloatingControls
        │        │ runCommand(text)
        │        ├─ ListeningService (live engines: OpenAiRealtime, GptLive, GeminiLive, GeminiDuplex)
        │        │        │ PhoneTool call (17 actions, strict JSON schema)
        │        │        └─ events.phone(args) ─┐
        │        │                               │ service.tool(args)
        │        └───────────────────────────────┴─► PhoneService.tool(arguments)
        │                                                   │
        │                                     toolLock Mutex + spoken-turn gate
        │                                                   │
        │                             directTask / PhoneTurn / localSequence
        │                                                   │
        │                       readScreen() → Screen → Step (Kind)
        │                                                   │
        │                         act(before, step, checkTurn)
        │                                                   │
        │            Screen.validate → ActionPolicy.decide (RUN / REVIEW / BLOCK)
        │                                                   │
        │                 REVIEW → overlay.review + CompletableDeferred approval
        │                                                   │
        │                 RUN → perform(node, step) / navigate(kind) / openApp
        │                               │
        │                               └─ AccessibilityNodeInfo actions, global actions
        │
        ├─ Skydive session (WebRTC data channel)
        │        SkydiveService → SkydiveSession.execute(command)
        │        └─ move/click/drag/scroll/text/key/hold/sleep/label/ink
        │              └─ DeviceHands (dispatchGesture / Typist / pointer overlay)
        │
        └─ Gemini computer-use (image response)
                 computerStep(response, screen, viewport) → Step
                 └─ same PhoneService.act policy/approval path
```

## 2. Policy and approval gates

| Gate | Location | Effect |
|---|---|---|
| Action allowlist | `PhoneTool.actions` (17 names), `Steps.decodeStep` (15 names), `ComputerUse.computerStep` (8 names), `SkydiveSession.execute` (`computer.*` list) | Unknown actions rejected; no `shell` action exists (and `StepsTest` asserts it stays rejected) |
| Target validation | `Screen.validate` | `tap` needs clickable item, `long_press` needs longClickable, `type` needs editable + non-blank text, `search` needs search field + valid query (≤300 chars, no ISO control), `up/down` need scrollable |
| Decision | `ActionPolicy.decide` / `liveDecision` | `BLOCK` on credentials, permission prompts, protected packages; `REVIEW` on consequential/sensitive/ambiguous actions; `RUN` otherwise |
| User approval | `PhoneService.act` overlay review (`CompletableDeferred<Boolean>`) | `REVIEW` requires tap approval before performing; overlay has stop callback |
| Turn/auth | `PhoneTurn`, `toolLock` mutex, `epoch` checks, `nextUtterance` | Only one tool action at a time; stale/cancelled turns rejected; manual user takeover interrupts tools |
| Screen re-check | `checkScreen`, `Screen.sameTarget`, `ChangedTarget` refresh | Aborts if app/window/target moved while waiting for approval or before execution |
| Sensitive typing guards | `Typist.isSensitive`, `DeviceHands.canControl` | Password fields refuse text read/write and non-navigation keys; blocked packages refuse control |
| Timeouts | `PhoneService.runCommand` 180 s, `PhoneService.tool` 75 s, `reviewPhoto` 45 s | Cancellation avoids hangs; errors surface as `UserNotice`/notices |

## 3. Result and error model (existing vs new)

Before this integration:
- `control` has no `ControlResult`. Failures are thrown as `UserNotice`/`UnresolvedControl`/`ChangedTarget` or JSON `{"stopped":true,"error":"..."}` for live tools.
- `skydive` uses `Outcome` (`DONE`, `REFUSED`, `INVALID`) and maps it to wire status (`Status.SUCCEEDED/FAILED/SKIPPED`).
- `control/ActionPolicy` uses `Decision` (`RUN`, `REVIEW`, `BLOCK`).
- `ai` uses `AiResult<T>` (`Success`/`Failure(AiError)`) — separate concern.

After this integration:
- New `control/ControlResult.kt`: `ControlResult<T>` = `Success(value)` | `Failure(error)`, and `ControlError` mapping: `Unavailable`, `PermissionDenied(permanentlyDenied)`, `PermissionRevoked`, `BinderDead`, `NonZeroExit(exitCode, stdout, stderr)`, `Timeout(timeoutMs)`, `Cancelled`, `PolicyDenied(reason)`, `ExecutionFailed(message)`.
- Shizuku operations return `ControlResult<ShellOutput>` (or `ControlResult<Unit>` for permission requests / `ControlResult<ShizukuCapabilities>`); they never throw raw Android/binder exceptions into the action engine and never silently fall back to an unprivileged path.

## 4. Shizuku integration map (optional privileged shell bridge)

```
 PhoneService (control actuator)
   │  internal suspend fun privileged(operation, guard)
   │    1. privateInteraction check → PolicyDenied
   │    2. guard() / current-turn check → PolicyDenied
   │    3. ValidatedShellOperation enum only (no arbitrary argv from model)
   ▼
 ShizukuShellBridge (pure Kotlin, control/ or shizuku/)
   │  capabilities/state (StateFlow<ShizukuState>)
   │  binder received/dead listeners, dead-process cleanup, recovery
   │  permission request + result listener
   │  execute(operation, timeoutMs, guard) → ControlResult<ShellOutput>
   ▼
 ShizukuGateway (interface, injectable for JVM tests)
   │  pingBinder / isPreV11 / server version
   │  isPermissionGranted / shouldShowPermissionRationale / requestPermission
   │  listener add/remove
   │  newProcess(argv, env, dir): ShellProcess
   ▼
 AndroidShizukuGateway (Android-only)
   │  rikka.shizuku.Shizuku (api 13.1.5) for lifecycle/permission
   │  Shizuku.getBinder() → IShizukuService.Stub.asInterface(...)
   │  IShizukuService.newProcess(argv, env, dir) → IRemoteProcess
   ▼
 ShizukuProcessAdapter : ShellProcess
      ParcelFileDescriptor.AutoCloseInputStream for stdout and stderr
      waitFor / destroy / close; maps binder death
```

### Grounded constraints and guarantees
- **Optional**: Shizuku is never required to start SkyTaps or run existing accessibility/gesture automation. If the binder is absent, operations return `ControlResult.Failure(ControlError.Unavailable)`; existing paths are untouched.
- **No root assumptions**: Shizuku via ADB runs as shell (UID 2000) and is subject to shell permissions and SELinux; Sui/root may grant more, but code does not assume root or call `su`.
- **No silent fallback**: if a privileged operation fails (permission denied, revoked, binder dead, non-zero exit, timeout, cancelled), the operation returns its `ControlResult.Failure`; it is not retried as accessibility or shell `su`.
- **No arbitrary model commands**: `PhoneTool.actions` is unchanged (17 actions); `Steps.decodeStep` still rejects `shell`; `ValidatedShellOperation` is a closed enum of fixed read-only commands (`getprop` for device model, Android release, SDK level). Extension requires adding an enum entry plus validation/policy review. Shell execution never accepts an arbitrary argv from models or UI.
- **Platform API choice (grounded in 13.1.5)**: `Shizuku.newProcess` is `private` in 13.1.5 and deprecated/planned for removal in API 14 (README). The bridge calls the server AIDL `IShizukuService.newProcess` directly through the public `Shizuku.getBinder()` + `IShizukuService.Stub.asInterface`, returning `IRemoteProcess` (from `dev.rikka.shizuku:aidl:13.1.5`, transitive of `api`). This is the same primitive `ShizukuRemoteProcess` used internally, wrapped by `ShizukuProcessAdapter` so stdout/stderr/exit/timeout/destroy are controlled and testable. Migration path if server removes `newProcess`: Shizuku UserService AIDL (larger change; not implemented here).
- **Lifecycle**: `Shizuku.addBinderReceivedListenerSticky`, `Shizuku.addBinderDeadListener`, `Shizuku.addRequestPermissionResultListener` registered by `AndroidShizukuGateway` and removed on `dispose()`. Binder death marks state `BinderDead`, destroys active processes so blocked readers/waiters unblock, and maps their results to `BinderDead`; binder re-receive refreshes permission and returns state to `Ready`/`PermissionDenied`, allowing new commands.
- **Permission state**: `Shizuku.checkSelfPermission()` + `Shizuku.shouldShowRequestPermissionRationale()`; request via `Shizuku.requestPermission(code)`. Denials map to `PermissionDenied(permanentlyDenied)`. Revocation detected on every `execute` by re-checking permission; if previously granted then denied → `PermissionRevoked`.
- **Binder connectivity**: `Shizuku.pingBinder()` checks binder liveness; `isPreV11()` and server version gate support.
- **Process semantics**: stdout and stderr read concurrently on `Dispatchers.IO` with a per-stream cap (1 MiB stored, remainder drained to avoid pipe deadlock). Exit code obtained via `waitFor`. On timeout/cancellation `destroy()` is invoked under `NonCancellable` cleanup and streams are closed; cancellation returns `ControlResult.Failure(ControlError.Cancelled)`.
- **OEM/device limitations to document in-app/README**: see `DEPENDENCY_AUDIT.md` §6.

## 5. Files changed by this integration (planned list)

- `app/build.gradle.kts`: add Shizuku `api` + `provider` 13.1.5.
- `app/src/main/AndroidManifest.xml`: declare `rikka.shizuku.ShizukuProvider` with official attributes.
- New `app/src/main/java/io/github/himanshujain112/skytaps/control/ControlResult.kt`.
- New `app/src/main/java/io/github/himanshujain112/skytaps/shizuku/` files: `ShizukuShellBridge.kt`, `ShizukuCapabilities.kt` (state/capability models), `ShizukuGateway.kt` (gateway + shell process abstraction), `AndroidShizukuGateway.kt` (Android glue), `ValidatedShellOperation.kt`.
- `control/PhoneService.kt`: lazy bridge access, `shizukuCapabilities()`, guarded `privileged(...)` entry, `dispose()` on destroy; no changes to existing tool/action behavior.
- Tests: `app/src/test/java/.../shizuku/ShizukuShellBridgeTest.kt` (unavailable, permission denied/permanent, binder dead, permission revoked, success, nonzero exit, timeout, cancellation, restart/recovery, output separation, policy/validation) and manifest/build checks where feasible.
- Docs updated after verification: `PROJECT_INTELLIGENCE/*`.

## 6. Non-goals (explicitly not done)

- No addition of `shell` to `PhoneTool.actions`, `Steps.Kind`, `PhoneTool` schema, Gemini computer-use, or Skydive commands.
- No standalone IME, no clipboard manager, no root/su, no new backend, no telemetry.
- No changes to existing accessibility/gesture/text execution behavior.
