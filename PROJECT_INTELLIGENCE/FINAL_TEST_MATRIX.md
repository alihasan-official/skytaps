# Final Test Matrix — SkyTaps

## Executed (JVM, isolated harness)
| Suite | Tests | Result |
|---|---|---|
| AI providers (run-ai-tests.ps1) | 34 | PASS (prior session; unchanged this session) |
| Shizuku bridge (run-shizuku-tests.ps1) | 15 | PASS |
| Unified control router (run-router-tests.ps1) | 3 | PASS |
| Python release scripts (.github/scripts) | 6 | PASS (prior session) |

### Shizuku bridge cases covered
Unavailable, permission denied, permission denied permanently, permanent-denial request guard, binder dead before call, binder dies mid-run, permission revoked, successful command with independent stdout/stderr capture, nonzero exit, timeout with process destruction, cancellation with process destruction, device-service restart recovery, policy guard denied, permission request success, capabilities reflection.

### Router cases covered
Routing priority with IME→accessibility fallback, Shizuku no-fallback, circuit-breaker cooldown after 3 failures.

## Not executed (blocked by environment)
| Suite | Blocker |
|---|---|
| Instrumentation tests (IME, accessibility, Shizuku binder, clipboard) | No emulator/device |
| Manifest static checks beyond XML well-formedness | Performed via Gradle lint on CI (passed) |

## Honest status
**CI Build (#6) — SUCCESS** (commit `2c2c348`, run 51941340233): Gradle compilation, unit tests, lint, and APK assembly all passed on GitHub Actions.
- Debug APK produced: `skytaps-debug` — 58.2 MB — SHA-256: `f5d3bca9fe92d57ee0c074696cb92c0c58fa160fc0718b23bb8a6e53bf5b93d5`
- Unsigned release APK produced: `skytaps-unsigned` — 55.1 MB — SHA-256: `cb0890aec2a7cb247bcfd70d12b7d635d35302747d2cc6b32d5c62a0adb34f86`
- Only pure-Kotlin JVM suites were executed locally; Android instrumentation tests require an emulator/device which is not available.
- No APK was installed or launched on a device (no emulator available).