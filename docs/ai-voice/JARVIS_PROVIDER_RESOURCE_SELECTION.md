# JARVIS Provider Resource Selection

Last reviewed: 2026-12-13

## Purpose

The AI API Manager stores provider credentials locally using Android Keystore encryption. Speech and Avatar provider resources are stored separately from credentials so a user can keep multiple voices, speech models, or avatars and choose one default in JARVIS Setup.

The UI supports two resource-entry paths:

- **Automatic Fetch / provider catalogue**: load the provider's available resources when the provider exposes a supported list endpoint or a documented fixed catalogue.
- **Manual Add**: enter a resource name and provider resource ID. This remains available even when Automatic Fetch is supported.

Only resources the user checks and saves appear in the saved-resource list. Refresh merges newly selected resources into the saved list and does not delete manually added resources. Saved items can be set as default, edited, or removed.

## Provider capability matrix

| Category | Provider | Resource discovery | What the user enters |
|---|---|---|---|
| TTS | ElevenLabs | Automatic Fetch + Manual Add | Voice ID copied from Voice Library / My Voices; `voice_id` not display name. |
| TTS | Groq Orpheus | Built-in voice catalogue + Manual Add | One Orpheus voice ID (e.g. `autumn`); app selects English/Arabic model from voice. |
| TTS | Deepgram Aura | Model catalogue + Manual Add | Full Aura model/voice ID (e.g. `aura-2-thalia-en`). |
| TTS | Sarvam Bulbul | Built-in Bulbul v4 speakers + Manual Add | Bulbul v4 speaker ID (e.g. `shubh_enhi_ads`); current adapter uses `bulbul:v4-flash`, so v3 speaker IDs must not be offered. |
| STT | Groq Whisper | Automatic Fetch + Manual Add | Whisper model ID (e.g. `whisper-large-v3-turbo`). |
| STT | Deepgram Nova | Model catalogue + Manual Add | Nova model ID (e.g. `nova-3`). |
| STT | ElevenLabs Scribe | Built-in model catalogue + Manual Add | Scribe model ID (`scribe_v2` or `scribe_v2_realtime`), not a Voice ID. |
| STT | Sarvam Saaras | Built-in model catalogue + Manual Add | Saaras model ID `saaras:v4`. |
| Avatar | Tavus | Automatic Fetch + Manual Add | Account replica ID (`replica_id`), not replica display name. |
| Avatar | HeyGen LiveAvatar | Automatic Fetch + Manual Add | LiveAvatar `avatar_id`, not display name. |
| Avatar | Simli | Automatic Fetch + Manual Add | Face ID (`id`), not face display name. |

## User setup instructions shown in the app

For every provider, the Add API dialog now explains where to create/find its API key, which exact resource identifier is required, where to copy it, example values, and whether resources come from an API endpoint or a built-in catalogue. The Manual Add dialog repeats the provider-specific identifier label, copy instructions and examples beside the ID input.

- Groq Whisper: create an API key in Groq Console → API Keys; enter a Whisper model ID. No User ID or Project ID.
- Deepgram Nova: create a Deepgram API key; enter a Nova model ID such as `nova-3`. Project ID is not required by the app's model selector.
- ElevenLabs Scribe: create an ElevenLabs API key; enter `scribe_v2` or `scribe_v2_realtime`. This is a model ID, not a Voice ID.
- Sarvam Saaras: create a Sarvam API key; select `saaras:v4`.
- Groq Orpheus: create a Groq API key; select a built-in Orpheus voice ID. English/Arabic only.
- ElevenLabs TTS: create an ElevenLabs API key; copy Voice ID from Voice Library / My Voices. If Automatic Fetch returns HTTP 401 due to missing `voices_read`, enable that permission or use Manual Add.
- Deepgram Aura: create a Deepgram API key; enter a full Aura model/voice ID such as `aura-2-thalia-en`.
- Sarvam Bulbul: create a Sarvam API key; choose a Bulbul v4 speaker ID. The current app adapter calls `bulbul:v4-flash`; only v4 speaker IDs are supported and v3 IDs are excluded from the built-in list.
- Tavus: create a Tavus API key; Automatic Fetch lists account replicas, otherwise paste the `replica_id`.
- HeyGen LiveAvatar: create a LiveAvatar API key; Automatic Fetch lists avatars, otherwise paste the `avatar_id`.
- Simli: create a Simli API key; Automatic Fetch lists faces, otherwise paste the exact Face ID.

**Identifier rule:** API key and resource ID are different values. Paste the secret only in the API Key field and paste the voice/model/speaker/replica/avatar/face identifier only in the resource ID field. There is no shared User ID field. A resource ID does not imply that an Avatar live session is implemented or active.


## Runtime selection

- JARVIS Setup reads the selected API and its saved default resource.
- TTS adapters use the saved provider-specific voice/speaker/model ID rather than silently choosing a hard-coded voice.
- STT adapters use the selected saved model ID when supplied.
- Avatar IDs are saved and exposed to Setup. This resource-selection work does **not** by itself implement or validate a live-avatar video session. The Tavus, LiveAvatar, and Simli session transports still require their own end-to-end integration and device testing.

## Important provider constraints

- Groq's current TTS implementation uses Orpheus model IDs and voice IDs. Groq documents English and Arabic voice catalogues and a 200-character input limit for the Orpheus endpoint. This does not provide Hindi/Gujarati TTS.
- ElevenLabs voice discovery can be unavailable on some free-tier accounts; use Manual Add if the provider denies the list request.
- Sarvam Bulbul supports named speakers. The app does not claim to enumerate Sarvam's full 200+ voice catalogue automatically; use Manual Add for any speaker not already in the app's small built-in examples.
- A successful credential test only proves the configured test endpoint accepted the key. It does not prove that every model/voice is enabled for the account or that an Avatar session can be started.

## Official references reviewed

- Groq speech-to-text and model list: https://console.groq.com/docs/speech-to-text and https://console.groq.com/docs/models
- Groq Orpheus TTS and available voice IDs: https://console.groq.com/docs/text-to-speech/orpheus
- ElevenLabs voice listing and TTS: https://elevenlabs.io/docs/api-reference/voices/get and https://elevenlabs.io/docs/api-reference/text-to-speech/convert
- Deepgram model options and Aura voice listing guidance: https://developers.deepgram.com/docs/model and https://developers.deepgram.com/developer-tools/cli/text-to-speech
- Sarvam models and voice discovery behavior: https://docs.sarvam.ai/api/getting-started/models and https://docs.sarvam.ai/api/migrations/from-elevenlabs/text-to-speech
- Tavus replicas API: https://tavusapi.com/v2/replicas (GET)\n- Simli faces API: https://docs.simli.com/api-reference/faces
- HeyGen LiveAvatar platform overview: https://docs.liveavatar.com/

## Verification checklist

- [ ] Automatic list request succeeds with a real provider account.
- [ ] Sarvam REST STT rejects clips longer than the documented 30-second limit before upload.
- [ ] Multi-select persists only checked items.
- [ ] Refresh merges new automatic items without deleting manual items.
- [ ] Manual add/edit/remove persists across app restarts.
- [ ] Setup shows only saved items and persists the chosen default.
- [ ] Selected TTS voice/model ID is used by the actual audio request.
- [ ] Selected STT model ID is used by the actual transcription request.
- [ ] Avatar ID is passed to the eventual live-session creation flow.
- [ ] Android test variants and both APK builds pass.
- [ ] Physical Android device test completed.


---

## Full provider API integration audit (2026-12-12)

This section records the source-level audit of every provider currently registered in
`JarvisApiStore.catalog` and `JarvisMediaApiStore.providers`. "Code path present"
does not mean a real account call or a physical-device session has passed.

### AI providers

All AI providers below are routed through the native HTTPS client. Gemini and Anthropic
use native protocols; the other providers use the OpenAI Chat Completions wire format.
Except for Gemini, requests use `Authorization: Bearer <key>`; Anthropic uses
`x-api-key` plus `anthropic-version: 2023-06-01`. Gemini passes its key as the
`key` query parameter. All requests are POST JSON to the configured endpoint.

| Provider | Current chat endpoint | Request protocol | Model discovery in code |
|---|---|---|---|
| OpenAI | `https://api.openai.com/v1/chat/completions` | OpenAI-compatible | `GET /v1/models` |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent` | Gemini generateContent | Native `GET /v1beta/models`, filtered to generateContent |
| Anthropic | `https://api.anthropic.com/v1/messages` | Anthropic Messages | `GET /v1/models`, cursor pagination |
| Groq | `https://api.groq.com/openai/v1/chat/completions` | OpenAI-compatible; Groq-specific message/token handling | `GET /openai/v1/models` |
| Cloudflare Workers AI | `https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1/chat/completions` | OpenAI-compatible | Workers AI model search endpoint |
| OpenRouter | `https://openrouter.ai/api/v1/chat/completions` | OpenAI-compatible | `GET /api/v1/models` |
| Vercel AI Gateway | `https://ai-gateway.vercel.sh/v1/chat/completions` | OpenAI-compatible | `GET /v1/models` |
| DeepSeek | `https://api.deepseek.com/chat/completions` | OpenAI-compatible | `GET /models` |
| Mistral | `https://api.mistral.ai/v1/chat/completions` | OpenAI-compatible | `GET /v1/models` |
| xAI | `https://api.x.ai/v1/chat/completions` | OpenAI-compatible | `GET /v1/language-models` |
| Together AI | `https://api.together.ai/v1/chat/completions` | OpenAI-compatible | `GET /v1/models` |
| Fireworks AI | `https://api.fireworks.ai/inference/v1/chat/completions` | OpenAI-compatible | `GET /inference/v1/models` |
| Cerebras | `https://api.cerebras.ai/v1/chat/completions` | OpenAI-compatible | `GET /v1/models` |
| SambaNova | `https://api.sambanova.ai/v1/chat/completions` | OpenAI-compatible | `GET /v1/models` |
| Perplexity | `https://api.perplexity.ai/chat/completions` | OpenAI-compatible | `GET /models` |
| Cohere | `https://api.cohere.com/compatibility/v1/chat/completions` | OpenAI-compatible compatibility API | Native `GET /v1/models?endpoint=chat` |
| Hugging Face Inference | `https://router.huggingface.co/v1/chat/completions` | OpenAI-compatible router | Router model-list behavior requires account/endpoint verification; curated IDs and manual model ID remain available |
| Alibaba Model Studio (Qwen) | Workspace/region-specific `/compatible-mode/v1/chat/completions` | OpenAI-compatible | Current app attempts a workspace `/api/v1/models` request; treat this discovery path as unverified and use a model ID confirmed in the Model Studio console if it fails |
| Custom OpenAI-compatible | User-supplied HTTPS `/chat/completions` endpoint | OpenAI-compatible | Optional `/models`; depends on the custom server |

**Important request compatibility correction made in this audit:** Cloudflare Workers AI's
documented OpenAI-compatible Chat Completions example uses `max_tokens`. The shared
client previously sent `max_completion_tokens` to Cloudflare. The mapping now sends
`max_tokens` for Cloudflare, while retaining `max_completion_tokens` for OpenAI and
Groq. A unit test was updated to prevent regression.

The model list is not the same as a guaranteed usable model list: providers can hide
models by plan, region, project permission, or deprecation. The app must keep the
manual model-ID entry available and should surface the provider's exact HTTP error when
refresh fails.

### TTS providers

| Provider | Request | Authentication | Selected resource passed by ChatWork | Output |
|---|---|---|---|---|
| Groq Orpheus | POST `/openai/v1/audio/speech` | Bearer | Voice ID; model family selected from English/Arabic voice | WAV |
| ElevenLabs | POST `/v1/text-to-speech/{voice_id}` | `xi-api-key` | Saved voice ID; multilingual model | MP3 |
| Deepgram Aura | POST `/v1/speak?model={model_id}` | `Authorization: Token` | Saved Aura model/voice ID | WAV |
| Sarvam Bulbul | POST `/text-to-speech` | `api-subscription-key` | Saved speaker ID and language code | Base64 audio decoded to WAV |

Groq Orpheus is intentionally restricted to English and Arabic and 200 characters per
request in the current adapter. It must not be presented as Hindi/Gujarati capable.
Sarvam is the current Indian-language TTS path in this cloud adapter.

### STT providers

| Provider | Request | Authentication | Selected resource passed by ChatWork | Runtime mode |
|---|---|---|---|---|
| Groq Whisper | Multipart POST `/audio/transcriptions` | Bearer | Whisper model ID | Uploaded audio and captured utterance |
| Deepgram Nova | POST raw audio `/v1/listen?model=...` | `Authorization: Token` | Nova model ID | Uploaded audio and captured utterance |
| ElevenLabs Scribe | Multipart POST `/v1/speech-to-text` | `xi-api-key` | Scribe model ID | Uploaded audio and captured utterance |
| Sarvam Saaras | Multipart POST `/speech-to-text` | `api-subscription-key` | Saaras model ID | Uploaded audio; separate WebSocket realtime adapter |

Realtime streaming currently has a provider-specific implementation for Sarvam Saaras.
The other three providers use bounded utterance upload in this client; they are not
continuous streaming WebSocket adapters here.

**Sarvam REST duration limit correction (2026-12-12):** the Saaras REST API documents
a maximum of 30 seconds per request. The client previously allowed up to 90 seconds
for live utterances, which could send unsupported requests. The client now caps
Sarvam live REST utterances at 30 seconds and checks the selected file's media
duration before upload when Android can read that metadata. Longer clips must use
Sarvam's documented batch workflow or be trimmed. Other STT providers retain the
90-second live utterance cap in this client.

### Avatar providers

| Provider | Credential/resource endpoint | Resource discovery | Live-session state in this repository |
|---|---|---|---|
| Tavus | `https://tavusapi.com`; API key in `x-api-key` | GET `/v2/replicas` | Replica list can be fetched/stored; create conversation, WebRTC join, event loop, and end-session flow are not implemented/verified by this resource-selection feature |
| HeyGen LiveAvatar | `https://api.liveavatar.com`; `X-API-KEY` | GET `/v1/avatars` | Avatar list can be fetched/stored; session token, start, WebRTC/LiveKit audio/video, keep-alive, and stop lifecycle are not implemented/verified here |
| Simli | `https://api.simli.ai`; `x-simli-api-key` | GET `/faces` | Face list can be fetched/stored; create token, ICE negotiation, WebRTC media, and end-session flow are not implemented/verified here |

**Avatar is not end-to-end complete.** A saved API key and selected avatar/replica/face ID
are not a live video-call integration. Do not show "Connected" or "Live" until the
provider-specific session lifecycle has successfully started and media is flowing.
Avatar credentials should ultimately be exchanged by a trusted backend for short-lived
session credentials where the provider supports that pattern; long-lived provider
secrets must not be embedded in a distributable app or sent to a browser/WebView.

### Verification status and remaining acceptance tests

| Area | Source review | Automated test | Real API/device test |
|---|---|---|---|
| AI request protocol and response parsing | Reviewed; Cloudflare token-field issue corrected | Existing JVM tests plus new regression assertion | Requires each provider's key, enabled model, and quota |
| AI model discovery | Provider-specific branches reviewed; Qwen/HF discovery still needs live verification | No complete endpoint contract test suite yet | Requires keys and provider permissions |
| TTS | Four provider request adapters present | No full binary-audio contract test suite yet | Requires keys, enabled voice IDs, and language playback |
| STT | Four provider request adapters present; Sarvam realtime separate | No full provider multipart/WebSocket contract suite yet | Requires keys and microphone/audio fixtures on device |
| Avatar | Resource catalogue only | No live-session lifecycle test | Not complete; each vendor session and WebRTC flow must be implemented and tested |
| Android build | Pending CI result | CI must pass both product flavors | Install and test on a physical Android device |

### Official documentation references used for the protocol review

- OpenAI: https://platform.openai.com/docs/api-reference/chat
- Gemini: https://ai.google.dev/api/generate-content
- Anthropic Messages and Models: https://platform.claude.com/docs/en/api/messages and https://platform.claude.com/docs/en/api/models/list
- Groq: https://console.groq.com/docs/api-reference and https://console.groq.com/docs/text-to-speech
- Cloudflare Workers AI Chat Completions: https://developers.cloudflare.com/workers-ai/configuration/open-ai-compatibility/
- OpenRouter: https://openrouter.ai/docs/api-reference/overview
- Vercel AI Gateway: https://vercel.com/docs/ai-gateway
- DeepSeek: https://api-docs.deepseek.com/
- Mistral: https://docs.mistral.ai/api/
- xAI: https://docs.x.ai/
- Together AI: https://docs.together.ai/
- Fireworks: https://docs.fireworks.ai/
- Cerebras: https://inference-docs.cerebras.ai/
- SambaNova: https://docs.sambanova.ai/
- Perplexity: https://docs.perplexity.ai/
- Cohere Models API: https://docs.cohere.com/v2/reference/list-models
- Hugging Face Inference Providers: https://huggingface.co/docs/inference-providers/
- Alibaba Model Studio endpoint by region: https://www.alibabacloud.com/help/en/model-studio/base-url
- ElevenLabs authentication, TTS, and STT: https://elevenlabs.io/docs/api-reference/authentication, https://elevenlabs.io/docs/api-reference/text-to-speech/convert, https://elevenlabs.io/docs/api-reference/speech-to-text/convert
- Deepgram TTS: https://developers.deepgram.com/reference/text-to-speech/speak-request
- Sarvam quickstart: https://docs.sarvam.ai/api/getting-started/quickstart
- Tavus conversations: https://docs.tavus.io/api-reference/conversations/create-conversation
- HeyGen LiveAvatar: https://docs.liveavatar.com/
- Simli: https://docs.simli.com/api-reference/faces


### Latest source review notes

- The current Android Checks workflow for commit `1827c9356b96744a65f936cc71e40029d00b8cdc`
  completed successfully, including its Android test/build job. The subsequent
  Sarvam duration-limit correction is a new commit and must be rebuilt before it
  can be considered verified.
- Provider credential tests for Groq, Deepgram, and ElevenLabs primarily validate
  account/model-list access. They do not synthesize a real TTS sample or transcribe
  a real STT sample. Sarvam TTS/STT connection tests submit sample payloads, but
  account-specific voice/model access and physical microphone playback still need
  validation.
- Live Avatar is still incomplete. The official LiveAvatar flow requires creating a
  session token, starting a session, joining the returned LiveKit room, and ending
  the session; the current app's avatar implementation only discovers/saves IDs.
  Tavus likewise requires conversation creation, joining its returned URL, and
  ending the conversation. Simli requires its own session/ICE/WebRTC lifecycle.
- Keep long-lived provider secrets out of a distributable Android client wherever
  possible. A production Avatar integration should exchange credentials through a
  trusted backend for short-lived client/session credentials rather than exposing
  provider master keys to the app.


### Media API test honesty correction (2026-12-12)

The Media API Manager previously returned a generic "API connected" success string
for provider account/list endpoints, which could be mistaken for a successful TTS,
STT, or live Avatar integration. The result now states the exact scope:
- Generic TTS/STT providers: credential/account endpoint verified; audio generation
  or transcription is not tested by this button.
- Sarvam TTS/STT: a sample request is submitted to the actual media endpoint.
- Avatar providers: credential/resource endpoint verified; no live session is created.
The category descriptions in the UI now disclose these limits before a user saves a key.

### Completion status

This branch is **not yet fully end-to-end complete**:
- AI: provider request adapters and model discovery are implemented, but each
  provider/model requires a real account-key test and response compatibility check.
- TTS: runtime adapters exist for Groq Orpheus, ElevenLabs, Deepgram Aura and Sarvam
  Bulbul. The API Manager's generic credential check is not a substitute for testing
  generated audio for each voice/model.
- STT: runtime adapters exist for Groq Whisper, Deepgram Nova, ElevenLabs Scribe and
  Sarvam Saaras. Sarvam REST is capped at 30 seconds; the other cloud adapters currently
  upload bounded utterances rather than providing continuous WebSocket streaming.
- Avatar: provider IDs can be discovered and saved, but the live provider sessions are
  not connected to `JarvisCallActivity`. That activity currently renders the bundled
  local Duix avatar and does not invoke Tavus, HeyGen LiveAvatar or Simli session APIs.
  Do not describe these cloud Avatar providers as live-call-ready.

A production live-avatar implementation still needs a trusted token-minting backend,
provider-specific session lifecycle, Android WebRTC/LiveKit media transport, remote
audio/video rendering, microphone audio uplink, disconnect/retry handling and tests
with provider credentials. Provider master keys must remain server-side.
