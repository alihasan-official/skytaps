# Final Test Matrix — SkyTaps

## Executed (JVM, isolated harness)
| Suite | Tests | Result |
|---|---|---|
| AI providers (run-ai-tests.ps1) | 34 | PASS (prior session; unchanged this session) |
| Shizuku bridge (run-shizuku-tests.ps1) | 15 | PASS |
| Unified control router (run-router-tests.ps1) | 3 | PASS |
| IME lifecycle tracker (local kotlinc/JUnit harness) | 7 | PASS |
| Gradle unit tests (`:app:testDebugUnitTest`, local JDK 17 + Android SDK) | 253 | PASS (compile + all suites, 0 failures) |
| Python release scripts (.github/scripts) | 6 | PASS (prior session) |

### Shizuku bridge cases covered
Unavailable, permission denied, permission denied permanently, permanent-denial request guard, binder dead before call, binder dies mid-run, permission revoked, successful command with independent stdout/stderr capture, nonzero exit, timeout with process destruction, cancellation with process destruction, device-service restart recovery, policy guard denied, permission request success, capabilities reflection.

### Router cases covered
Routing priority with IME→accessibility fallback, Shizuku no-fallback, circuit-breaker cooldown after 3 failures.

### IME tracker cases covered
Initial `Unavailable` → `Idle` on service creation; `Ready` with editor id/generation/hint on input start; finish returns to `Idle` only for the current generation; stale generation events do not end a live session; `Stale` with reason for the current generation only; `Destroyed` clears editor/generation and keeps the reason; `Failed` records message/hint and never overrides `Destroyed`; snapshot values reflect each transition synchronously.

### Not JVM-testable (Android framework)
`ResilientClipboardManager` (ClipboardManager/ClipData), `SkyTapsIME` (InputMethodService/InputConnection), `ControlDiagnosticsViewModel` (AndroidViewModel/Compose) and the Compose screen require the Android framework; they are covered by CI compilation, lint and the unit-test task, not by the local pure-Kotlin harness.

## Not executed (blocked by environment)
| Suite | Blocker |
|---|---|
| Instrumentation tests (IME, accessibility, Shizuku binder, clipboard) | No emulator/device |
| Clipboard manager / diagnostics VM / Compose screen unit tests | Android framework only; no Robolectric or emulator (CI compile/lint/unit-test still runs) |
| Manifest static checks beyond XML well-formedness | Performed via Gradle lint on CI (passed) |

## Honest status
**CI Build (#6) — SUCCESS** (commit `2c2c348`, run 51941340233): Gradle compilation, unit tests, lint, and APK assembly all passed on GitHub Actions.
- Debug APK produced: `skytaps-debug` — 58.2 MB — SHA-256: `f5d3bca9fe92d57ee0c074696cb92c0c58fa160fc0718b23bb8a6e53bf5b93d5`
- Unsigned release APK produced: `skytaps-unsigned` — 55.1 MB — SHA-256: `cb0890aec2a7cb247bcfd70d12b7d635d35302747d2cc6b32d5c62a0adb34f86`
- Only pure-Kotlin JVM suites were executed locally; Android instrumentation tests require an emulator/device which is not available.
- No APK was installed or launched on a device (no emulator available).
- **CI Build (#8) — FAILED** (commit `a7cfdce`, run 51945699374): Kotlin compilation errors in the new IME/clipboard/diagnostics code (wrong `InputMethodService` package, `MutableStateFlow` type inference, public/internal exposure, `EditorInfo.editorId`, `CoroutineStart` misuse, listener interface name). Fixed locally and committed; build #9 verifies the fixes.
- **Local verification (JDK 17 + Android SDK):** `:app:compileDebugKotlin` SUCCESS (warnings only) and `:app:testDebugUnitTest` SUCCESS — 253 tests across 40 suites, 0 failures/errors.