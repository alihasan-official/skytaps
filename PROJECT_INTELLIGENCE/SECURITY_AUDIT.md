# Security Audit — Skytaps

> Static analysis of `skytaps-main` and the supplied `Skytaps-v0.1.0.apk`. No runtime penetration testing, network interception, or signature verification was performed. No secrets, tokens, or credentials are reproduced here.

## 1. Trust boundaries and threat model

Skytaps is a powerful on-device automation app: an `AccessibilityService` reads UI hierarchy/text and performs taps, gestures, and text entry, while optional live sessions stream microphone audio and (when explicitly enabled) screen images to external AI providers. The security model therefore centers on:

1. **User consent and disclosure** before enabling Accessibility, before streaming audio, and before sharing screen images.
2. **Provider isolation**: "The user's explicit choice is the only provider a task is allowed to contact" (`Planner.kt:32`); `Planner.plan()` rejects provider mismatches (`Planner.kt:129-136`).
3. **Action gating** so credential entry, system permission prompts, payments, and destructive/high-consequence actions are blocked or require explicit Allow.
4. **Credential protection** at rest via Android Keystore and `noBackupFilesDir`.
5. **Transport security** (`usesCleartextTraffic="false"`, HTTPS/WSS endpoints).

## 2. Permissions and manifest posture

Declared permissions (source `AndroidManifest.xml:2-9`, verified in APK binary manifest):

| Permission | Purpose | Risk note |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Provider API/WebSocket calls, Vosk/Phonon model download, GitHub update check | Required |
| `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS` | Live voice, local Vosk commands, Skydive microphone | Runtime-granted; triggers ongoing foreground notification |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` | `ListeningService` (microphone), `SkydiveService` (mediaProjection \| microphone) | Foreground service types match manifest |
| `POST_NOTIFICATIONS` | Ongoing service notification / user-visible stop control | Runtime-granted on Android 13+ |

Application-level hardening: `allowBackup="false"`, `fullBackupContent="false"`, `dataExtractionRules="@xml/data_extraction_rules"`, `usesCleartextTraffic="false"`.

Exported components:
- `MainActivity` (MAIN/LAUNCHER) — expected.
- `PhoneService` (AccessibilityService) — guarded by `BIND_ACCESSIBILITY_SERVICE`, system-bound only.
- `SkydiveTile` (QS tile) — guarded by `BIND_QUICK_SETTINGS_TILE`.
- `SkydiveAssist` activity-alias (`ACTION_ASSIST`) — entry point for assistant invocation; must gate on running state/consent.
- `SkydiveReturnActivity` (deep link `skytaps://chatgpt-signed-in`) — used solely as the OAuth/browser redirect target; exported by design because the browser launches it.
- `androidx.profileinstaller.ProfileInstallReceiver` — guarded by `DUMP` permission.
- `androidx.core.content.FileProvider` and `androidx.startup.InitializationProvider` — `exported="false"`; FileProvider has `grantUriPermissions="true"` for camera capture handoff only.

`<queries>` are narrowly scoped to image capture, speech recognition, launcher activities, and TTS services.

## 3. Credential and secret handling

- `chat/AccountFile.kt`: `AtomicFile` in `context.noBackupFilesDir` (`chatgpt.bin`), encrypted with AES-256/GCM using a non-exportable key in `AndroidKeyStore` (alias `skytaps.account.v1`), 12-byte IV prefix + 128-bit tag. Explicitly excluded from Android backups. Comment: "One installation, one registration."
- API keys: OpenAI/Gemini keys are stored via SharedPreferences in `ChatClient`/`GeminiClient` (check source for exact keys); no hardcoded API keys were found in the APK DEX string table.
- OAuth/browser login (`chat/BrowserLogin.kt`, `skydive/ChatGptAccount.kt`): uses local callback `http://127.0.0.1:1455/auth/callback` and deep-link `skytaps://chatgpt-signed-in`; PKCE/JWT verification uses `https://auth.openai.com/.well-known/jwks.json`.
- Vosk speech model download is checksum-verified before installation (documented in `README.md`).
- **Finding (informational)**: API keys in SharedPreferences are not Keystore-encrypted like `chatgpt.bin`. On a non-rooted device app-private storage is sandbox-protected, but a backup/device-compromise scenario would treat them differently from the ChatGPT account file. Do not change storage format without a migration plan.

## 4. Action authorization (`control/ActionPolicy.kt`)

`Decision` enum: `RUN`, `REVIEW`, `BLOCK`. `decide(step, screen, modelSensitive)` evaluates the accessibility item's label, resource ID suffix (package prefix stripped), state, and surrounding screen context using normalized NFKC word matching:

- **BLOCK** (`control/ActionPolicy.kt:21-28,80,97`): password/passcode/PIN/OTP/2FA/credentials/API keys/seed phrases/login/biometric/unlock terms; Android permission controller and package installer packages; permission/allow/deny/grant prompts; blocked terms in surrounding non-clickable/editable context.
- **REVIEW** (explicit user Allow): consequential actions (send/post/publish/share/pay/purchase/delete/submit/approve/sign-out/etc.), sensitive fields (amount, recipient, email, phone, address, card details, username), risky contexts (payments, banking, deletion, privacy, account settings), long press, blank/unlabeled targets, ambiguous generic buttons in risky context, and any step the model flags as sensitive.
- **RUN**: routine navigation and known safe controls; `liveDecision()` relaxes a model-sensitivity flag only for known navigation (Home/Back/Recents/Up/Down) or search-field/routine taps when not in risky context.
- Invalid target index returns `BLOCK` (`ActionPolicy.kt:77`).

`README.md` additionally documents: stopping/pause/lock/service loss cancels work; switching screens invalidates pending steps; no persistent task history; typing refused in password fields and on Skydive/permission/lock screens; task limits of 8 steps / 3 minutes.

**Residual risks (inherent to heuristic matching):**
- Regex-based English-only keyword policy can produce false negatives on localized or creatively labeled UI, obfuscated custom views, or icon-only controls. This is documented as a beta limitation rather than a bug.
- Accessibility-based screen observation cannot see games or custom-drawn views with poor node exposure.
- Visual/Computer Use planning must respect the same policy; verify policy application in `PhoneService` / `ComputerUse` before modifying action execution.

## 5. Data exposure

- Routine Accessibility tasks may send the user's request, current app name, visible control labels/states and recent steps to the selected provider (`README.md`).
- Optional screen-image sharing is **off by default** (`Planner.kt:77-96`, per-profile key `images-<profileId>`). It is only allowed for `Provider.GEMINI` or `Provider.OPENAI` with `OpenAiVoice.REALTIME`; changing the setting or vision model stops `ListeningService` to force re-consent (`Planner.kt:69-73,92-96`). Consent is tracked per provider/image-sharing profile via `voice-consent-v2-<profileId>-<images>` (plus `-resume-...` for Gemini) (`Planner.kt:98-105`).
- Skydive streams screen video and microphone audio to ChatGPT only while the session runs; README warns that screen content may include sensitive messages and that Android 14+ captures the active window whereas older versions may capture notifications/other apps.
- Release/assist/deep-link surface: `SkydiveReturnActivity` handles only the `skytaps://chatgpt-signed-in` host.

## 6. Network endpoints (verified literals from APK DEX)

All external endpoints are HTTPS/WSS; cleartext HTTP is used only for the loopback OAuth callback `http://127.0.0.1:1455/auth/callback` (blocked by `usesCleartextTraffic="false"`? Note: loopback cleartext is commonly exempted/permitted by network security config defaults for localhost in modern Android — verify on device before assuming).

See `API_DOCUMENTATION.md` for the complete endpoint table. Key third-party destinations: `api.openai.com`, `auth.openai.com`, `chatgpt.com/realtime/sd`, `generativelanguage.googleapis.com`, `api.github.com`, `alphacephei.com`, `huggingface.co`.

**Privacy consideration**: the Skydive integration is explicitly documented as an **unofficial** integration using a private ChatGPT service and a Codex CLI OAuth client (`README.md`, `NOTICE.md`); access can change or be revoked by the provider without notice.

## 7. Release signing and supply chain

- APK declares v1/v2/v3 signature blocks, all agreeing on certificate SHA-256 `125e4c3bea9d1abbbb7362b58c1fe7cc32fdea55644108c13ff7446c98be2574`, which matches the official fingerprint published in `SECURITY.md:23`.
- **Limitation**: REA `inspect_apk_signature` inspects declared signing records only; it did **not** cryptographically verify signatures or v1 entry coverage. Users should follow `SECURITY.md` (`sha256sum -c` + `apksigner verify --verbose --print-certs`) to verify a downloaded APK.
- CI (`skytaps-main`) hardens release publishing: requires single signer + `RELEASE_CERT_SHA256`, validates `aapt2 dump badging` package/version, verifies uploaded asset digests before publishing.
- AGPL-3.0-or-later license with MIT option for original Skytaps code; third-party license texts bundled in `assets/licenses/` and `NOTICE.md`.

## 8. Vulnerability reporting

Private GitHub private vulnerability reporting is required (`SECURITY.md`); sanitized reproduction with dummy data only, no real credentials or sensitive screen content.

## 9. Audit checklist for future changes

Before changing any shared security component (`ActionPolicy`, `Planner`, `AccountFile`, `BrowserLogin`, `ChatGptAccount`, `AndroidManifest.xml`, `SkydiveService`, `ListeningService`):

1. Verify consent and provider-isolation invariants remain intact.
2. Verify `Decision.BLOCK` regexes and context checks still cover new UI flows.
3. Verify `noBackupFilesDir` + Keystore usage for any new credential.
4. Verify no cleartext endpoints (other than loopback OAuth callback) and `usesCleartextTraffic="false"`.
5. Run `:app:testDebugUnitTest` — especially `ActionPolicyTest`, `ChatApprovalTest`, `LoginTest`, `ManifestTest`.
