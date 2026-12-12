# JARVIS Provider Resource Selection

Last reviewed: 2026-12-12

## Purpose

The AI API Manager stores provider credentials locally using Android Keystore encryption. Speech and Avatar provider resources are stored separately from credentials so a user can keep multiple voices, speech models, or avatars and choose one default in JARVIS Setup.

The UI supports two resource-entry paths:

- **Automatic Fetch / provider catalogue**: load the provider's available resources when the provider exposes a supported list endpoint or a documented fixed catalogue.
- **Manual Add**: enter a resource name and provider resource ID. This remains available even when Automatic Fetch is supported.

Only resources the user checks and saves appear in the saved-resource list. Refresh merges newly selected resources into the saved list and does not delete manually added resources. Saved items can be set as default, edited, or removed.

## Provider capability matrix

| Category | Provider | Resource discovery | Notes |
|---|---|---|---|
| TTS | ElevenLabs | Automatic Fetch: `GET /v2/voices?page_size=100` | Account voice library access can depend on plan. If the API rejects listing, use Manual Add. |
| TTS | Groq Orpheus | Built-in catalogue | Six English and six Arabic voice IDs from Groq's Orpheus documentation. Not an account-specific API list. |
| TTS | Deepgram Aura | Manual Add | Choose an Aura model/voice ID such as `aura-2-asteria-en`; no authenticated REST voice-list endpoint is wired into this Android app. |
| TTS | Sarvam Bulbul | Manual Add | Enter the speaker name/ID from Sarvam's current Voices documentation. Sarvam documents fixed speaker names rather than a voice-discovery API. |
| STT | Groq Whisper | Automatic Fetch: `GET /models` filtered to Whisper IDs | The model endpoint returns account-available models; only Whisper entries are shown for this category. |
| STT | Deepgram Nova | Manual Add | Enter a supported model ID from Deepgram's model documentation. |
| STT | ElevenLabs Scribe | Manual Add | Enter the supported Scribe model ID. |
| STT | Sarvam Saaras | Built-in catalogue | Saaras v4 is listed as the recommended current speech-to-text model. |
| Avatar | Tavus | Automatic Fetch: `GET /v2/replicas?limit=100&page=1` | Lists replicas created by the account API key. |
| Avatar | HeyGen LiveAvatar | Automatic Fetch: `GET /v1/avatars` | Uses the configured LiveAvatar API host. If the account/endpoint does not expose this list, Manual Add remains available. |
| Avatar | Simli | Automatic Fetch: `GET /faces` | Lists account faces; names fall back to the face ID when the API response does not include a display name. Manual Add is also available. |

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
- [ ] Multi-select persists only checked items.
- [ ] Refresh merges new automatic items without deleting manual items.
- [ ] Manual add/edit/remove persists across app restarts.
- [ ] Setup shows only saved items and persists the chosen default.
- [ ] Selected TTS voice/model ID is used by the actual audio request.
- [ ] Selected STT model ID is used by the actual transcription request.
- [ ] Avatar ID is passed to the eventual live-session creation flow.
- [ ] Android test variants and both APK builds pass.
- [ ] Physical Android device test completed.
