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
| `:app:testDebugUnitTest` (31 original + new) | No Android SDK/Gradle runtime |
| `:app:lintDebug` | No Android SDK/Gradle runtime |
| `:app:assembleDebug` / `:app:assembleRelease` | No Android SDK/Gradle runtime |
| Instrumentation tests (IME, accessibility, Shizuku binder, clipboard) | No emulator/device |
| Manifest static checks beyond XML well-formedness | No Gradle |

## Honest status
No Android build, lint, or instrumentation verification was performed. Only the pure-Kotlin JVM suites listed above were actually executed and passed. No APK was produced.