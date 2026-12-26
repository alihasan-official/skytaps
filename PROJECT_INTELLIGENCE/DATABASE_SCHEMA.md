# Database Schema and Local Storage — Skytaps

Skytaps has **no SQL database** (no Room, SQLite, ContentProvider-owned DB, or remote database), **no migrations, triggers, or functions**, and **no realtime database subscriptions**. All state is local: SharedPreferences, Keystore-encrypted binary files, downloaded models, and MediaStore entries.

## 1. SharedPreferences

| File | Keys | Type / values | Owner |
|---|---|---|---|
| `setup` | `complete`, `askedMic`, `askedNotices` | booleans controlling onboarding and permission prompts | `MainActivity.kt:186` |
| `provider` | `voice`, `gemini-voice`, `provider`, `skydive`, `gemini-speak`, `gemini-vision`, `images-<profileId>`, `voice-consent-v2-<profileId>-<images>`, `voice-consent-v2-<profileId>-<images>-resume-...` | strings/booleans; `provider` holds `LOCAL`/`OPENAI`/`GEMINI`, `gemini-vision` holds `CONTROLS`/`FLASH`/`LITE`, `images-*` gates screen-image sharing (default off), `voice-consent-v2-*` tracks per-profile consent | `Planner.kt`, `Mode.kt`, `ui/ModePicker.kt`, `ui/Home.kt:213` |
| `release-checks` | `automatic`, `available`, `checked` | boolean toggle, available semver tag, last-check timestamp | `ui/UpdatePreference.kt:24` |
| `skytaps_skydive` | `effort`, `keep_listening` | `effort` in `low\|medium\|high` (default `low`); `keep_listening` boolean (default `false`) | `skydive/SkydiveState.kt:64–80` |

## 2. Encrypted credential files (`chat/AccountFile.kt`)

`AccountFile` uses `AtomicFile` in `context.noBackupFilesDir` with AndroidKeyStore AES-256/GCM, non-exportable key, 12-byte IV prefix + 128-bit authentication tag. Files are explicitly excluded from Android backup (`allowBackup=false`, `fullBackupContent=false`, `dataExtractionRules` excludes all).

| Filename | Keystore alias | Contents | Owner |
|---|---|---|---|
| `chatgpt.bin` | `skytaps.account.v1` | ChatGPT planning OAuth tokens + identity (`id_token` claims) | `chat/ChatClient.kt:23` |
| `openai.bin` | `skytaps.openai.v1` | OpenAI API key | `chat/ChatClient.kt:24` |
| `gemini.bin` | `skytaps.gemini.v1` | Gemini API key | `gemini/GeminiClient.kt` |
| `skydive.bin` | `skytaps.skydive.v1` | ChatGPT Skydive OAuth tokens + account email | `skydive/ChatGptAccount.kt:39–40,281` |

Methods: `read()`, `write()`, `clear()`. One installation, one registration; no credential values are reproduced in this knowledge base.

## 3. Model files in `noBackupFilesDir`

| Path | Source | Size / integrity | Owner |
|---|---|---|---|
| `vosk-model-small-en-us-0.15/` (staging `speech-staging`, `speech.zip`) | `https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip` | 41,205,931 B; SHA-256 pinned & verified before install | `live/OfflineSpeech.kt:25–30,35` |
| `skydive/phonon_int8.litertlm` | Hugging Face `litert-community/phonon-31m-en` pinned revision | 87,205,888 B; SHA-256 pinned & verified before install | `skydive/PhononModel.kt:24–38,43` |

## 4. Cache and MediaStore

| Location | Purpose | Lifetime / limits | Owner |
|---|---|---|---|
| `cacheDir/capture/Skytaps_<UUID>.jpg` | Temporary camera capture URI exposed via `FileProvider` (`@xml/capture_paths` = `<cache-path name="photo" path="capture/" />`) | Cleared after save/timeout (5 s start, 50 s capture) | `control/PhotoSession.kt:67`, `PhotoCaptureActivity.kt` |
| MediaStore `Pictures/Skytaps/` | User-visible saved photos | `MAX_BYTES = 48 MB`, dimension validation, SHA-256 `fingerprint()`, `IS_PENDING` cleared on commit; `RecentPhoto` keeps a 30 s delete handle | `control/PhotoStore.kt:17–18,39–110`, `PhotoSession.kt:18` |

## 5. In-memory state (not persistent; lost on process death)

- `AccountModel` `StateFlow`s, `Planner.selected`, `PhoneService.current`, `ChatClient.identity`/`configured`, `GeminiClient` key state.
- `Conversation` recent steps and `PhoneTurn` snapshots/epochs (in-memory deques).
- `PhoneService.task` (`Job`), `chatApproval`/review `CompletableDeferred`, `toolLock` mutex.
- `FloatingControls` overlay state (`idle`/`busy`/`listening`/`paused`/`review`/`result`).
- `SkydiveState` phase, `SkydiveSession` command FSM state, `Pictures` retention (30 s / 1024 cap), `SpokenReplies` dedupe cache (10 s / 600 chars / backlog 2), `Annotations` (80 marks).

## 6. Data lifecycle and schema-change rules

- No schema versioning exists; adding a SharedPreferences key or `AccountFile` alias is the equivalent of a schema change.
- Never change Keystore aliases or filename of an existing `AccountFile` without a migration: users would lose stored credentials.
- Never alter `noBackupFilesDir` exclusion semantics or `res/xml/data_extraction_rules.xml` without a security review.
- MediaStore photo writes/deletes must preserve SHA-256 verification and `IS_PENDING` handling.
