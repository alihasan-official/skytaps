# API Documentation — Skytaps

Skytaps has **no first-party backend**. All HTTP/WebSocket/WebRTC traffic goes directly from the Android client to third-party APIs. Endpoints below were verified both in source (`app/src/main`) and as string literals in the APK DEX string tables. No keys, tokens, or credentials are included.

## 1. OpenAI REST and OAuth (`chat/ChatClient.kt`, `chat/BrowserLogin.kt`)

| Endpoint | Method / protocol | Auth | Request / response |
|---|---|---|---|
| `https://auth.openai.com/api/accounts/authorize` | Browser GET (PKCE) | `client_id`, `code_challenge`, `state`, `redirect_uri=http://127.0.0.1:1455/auth/callback` | Authorization code + state |
| `https://auth.openai.com/oauth/authorize`, `https://auth.openai.com/api/accounts/authorize` | Browser GET | PKCE + dynamic agent `client_id` | Code returned to loopback server |
| `https://auth.openai.com/oauth/token`, `https://auth.openai.com/api/accounts/oauth/token` | POST form | `client_id`, authorization code or `refresh_token`, PKCE verifier | `access_token`, `refresh_token`, `id_token`, `scope` |
| `https://auth.openai.com/api/accounts/oauth/revoke` | POST form | `client_id`, token | Revocation acknowledgement (failure yields local-only sign-out notice) |
| `https://auth.openai.com/.well-known/jwks.json` | GET | none | RSA JWK set used by `verifyIdentity()` (131) |
| `https://api.openai.com/auth` | GET | Bearer token | Account/auth claims in JWT |
| `https://api.openai.com/v1/responses` | POST + SSE | `Bearer <ChatGPT OAuth token>` or `Bearer <OpenAI API key>` | `model`, `instructions`, `input`, `tools`; SSE `response.output_text.delta`, `response.completed`, `error` (`ResponseEvents.kt`) |
| `https://api.openai.com/v1/models/` , `https://api.openai.com/v1/models/{id}` | GET | `Bearer <OpenAI API key>` | Validates `id == voice.model` (`gpt-realtime-2.1`) before key storage |

Planning with an API key uses `ChatClient.planWithKey()` (152) and model `gpt-6-luna`.

## 2. OpenAI live voice WebSockets (`live/OpenAiRealtime.kt`, `live/GptLive.kt`)

| Endpoint | Auth | Protocol / notes |
|---|---|---|
| `wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1` | `Bearer <OpenAI API key>` | `session.update`, `input_audio_buffer.append` (base64 PCM16), `response.audio.delta`, `response.function_call_arguments.delta`, `conversation.item.input_audio_transcription.completed`, `phone` tool; `MAX_MESSAGE=512KB`, `MAX_FRAME=768KB` |
| `wss://api.openai.com/v1/live/sessions` | `Bearer <OpenAI API key>` | Hidden `Mode.GPT_LIVE`; `session.started`, `gpt-live-1.2` with delegated `gpt-6-luna` backend |

## 3. Google Gemini APIs (`gemini/GeminiClient.kt`, `gemini/ComputerUse.kt`, `live/GeminiLive.kt`, `live/GeminiDuplex.kt`)

| Endpoint | Method / protocol | Auth | Request / response |
|---|---|---|---|
| `https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash` , `...:generateContent` | POST | `X-goog-api-key` | `contents`/`parts` (text + inline base64 JPEG), `generationConfig`; `verifyGeminiModel()` rejects unavailable model |
| `https://generativelanguage.googleapis.com/v1/interactions` | POST | `X-goog-api-key` | `computerRequest()` (13): screen + goal → `computerStep()` (38) normalized coordinates → `Step`/`Kind` |
| `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent` | WebSocket, `X-goog-api-key` | `setup` (`models/gemini-live-1`), `realtimeInput`, `toolResponse`, resume `handle`; max 8 pending calls, `MAX_MESSAGE=256KB`, `MAX_FRAME=768KB` |
| `wss://generativelanguage.googleapis.com/v1beta/interactions/live` | WebSocket, `X-goog-api-key` | Hidden `Mode.DUPLEX`; `GeminiDuplex` adapts `interactions/live` events into `serverContent` |

## 4. ChatGPT Skydive (unofficial) (`skydive/Signaling.kt`, `skydive/ChatGptAccount.kt`, `skydive/SkydivePeer.kt`)

| Endpoint | Auth | Request / response |
|---|---|---|
| `https://auth.openai.com/api/accounts/authorize`, `/oauth/authorize`, `/api/accounts/oauth/token`, `/api/accounts/oauth/revoke`, `/.well-known/jwks.json` | PKCE, `client_id="app_EMoamEEZ73f0CkXaXp7hrann"`, `redirect=http://127.0.0.1:1455/auth/callback`, scope `openid profile email offline_access`, return `skytaps://chatgpt-signed-in` | OAuth tokens; `accessToken()` (216) refreshes; `signOut()` (238) revokes |
| `POST https://chatgpt.com/realtime/sd` | `Authorization: Bearer <ChatGPT access token>`, `User-Agent: Skytaps/<version> (Android <release>)` | `body()` (32): `platform="macos"`, `reasoning_effort`, `command_extensions=["hangup"]`, WebRTC SDP offer with `dcid=0`; returns `{session_id, sdp}`; `refusal()` (85) / `deniesAccess()` (103) inspect account eligibility |
| WebRTC data channel id 0 (SCTP JSON over DTLS/SRTP) | DTLS/SRTP from signaling answer | Inbound `session.created`, `input.accepted`, `input.text.append`, `computer.commands`, `computer.command.results`, `computer.label.updated`, `computer.safety.*`, `tool.call`, `telemetry.frame`, `error`, `closed`; outbound `computer.command.results`, `session.close`; audio + screen video 1.5 Mbps / 30 fps / 540 short edge |

`Signaling.deniesAccess()` and `mentionsPlatform()` explicitly inspect refusal text mentioning `macos`/`android`; server-side platform policy changes can break Skydive.

## 5. Model downloads and update check

| Endpoint | Auth | Request / response |
|---|---|---|
| `https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip` | none | Pinned `SIZE=41_205_931L` and SHA-256 (`live/OfflineSpeech.kt:25–27`) verified before installation into `noBackupFilesDir` |
| `https://huggingface.co/litert-community/phonon-31m-en/resolve/ee374c33f0f6f8ed1d9f761e21cdb97df6accfe8/phonon_int8.litertlm` | none | Pinned `SIZE=87_205_888L` and SHA-256 (`skydive/PhononModel.kt:24–27`), voice `freya`, installed into `noBackupFilesDir/skydive` |
| `https://api.github.com/repos/himanshujain112/skytaps/releases/latest` | none | `GET` with 10 s call timeout, redirects disabled; `tag_name`, `html_url`, `assets`; `vX.Y.Z` semver compare |
| `https://github.com/himanshujain112/skytaps`, `/releases`, `/releases/tag/`, `/issues/new?template=accessibility.yml` | none | External browser links (`updates/Releases.kt:12`, `ui/UpdatePreference.kt:65`, `README.md`) |
| `https://aistudio.google.com/apikey`, `https://platform.openai.com/api-keys` | none | External links in Settings |

## 6. Local IPC / Android component contracts

- `PhoneService.runCommand(text)` / `tool(arguments)` / `cancelAction()` — in-process calls from `CommandActivity`, `ListeningService`, `MainActivity`.
- `SkydiveService.start/stop/say/accessibilityLost` — static helpers dispatching explicit intents/actions including `ACTION_SAY`.
- `skytaps://chatgpt-signed-in` — exported `SkydiveReturnActivity` deep link completing OAuth.
- `http://127.0.0.1:1455/auth/callback` — loopback OAuth callback server (local only).
- `FileProvider` `${applicationId}.capture` — temporary photo URI for `ACTION_IMAGE_CAPTURE`.

## 7. Error handling conventions

- `UserNotice(message)` (`chat/ChatClient.kt:20`) for user-facing errors surfaced by `AccountModel.runRequest()` (165); `ChatGptAccount.SignInError` for OAuth failures.
- Timeouts are explicit and conservative: sign-in 180 s, approval 45–75 s, tool transcript 950 ms, release check 10 s, PhotoCapture 5 s / 50 s, camera shutter 10 s.
- Several live-mode failures intentionally report uncertain outcomes (e.g. `OpenAiRealtime`: "Connection ended before ChatGPT finished. No action taken."; `GptLive`: "Interrupted by new speech. Outcome unconfirmed. Stop this task.") and require manual stop.
