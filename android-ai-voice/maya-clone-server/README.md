# ChatWork multilingual personal voice-clone service

This folder contains a self-hosted gateway for **Maya 2 Native**. It is separate from the existing `mithi-server`, which serves Mithi preset voices. The gateway exposes authenticated enrollment, saved-profile listing/deletion and speech synthesis for the personal voice in Hindi (`hi`), English (`en`) and Gujarati (`gu`). It converts the inference engine's completed FLAC response into a conventional WAV file so Android playback receives a normal RIFF header.

## Hardware and operating cost

- Maya 2 Native is a 2.5B-parameter model with approximately 5 GB BF16 weights.
- Upstream documents Linux, Python 3.10–3.12, CUDA 12.8 and an NVIDIA GPU with at least 8 GB VRAM. Its published H100 single-seat load peak is 9.2 GB plus CUDA context; **12 GB+ VRAM is a safer deployment target**.
- This is not suitable for the 6 GB Android handset. The model runs on the server; the phone only records/uploads the sample and plays returned audio.
- The model is open-weight Apache-2.0, but GPU hosting, storage, bandwidth and upstream component requirements can cost money. This repository does not provide a free hosted Maya endpoint.

## Deploy

1. Provision a Linux host with NVIDIA drivers, CUDA 12.8-compatible runtime and preferably 12 GB+ GPU VRAM.
2. Install Docker Engine and the NVIDIA Container Toolkit.
3. Copy `.env.example` to `.env` and replace the placeholder with a long random secret. Do not commit `.env`.
4. Put the service behind an HTTPS reverse proxy (Caddy, Nginx or equivalent). Expose only gateway port 7861; never expose Maya engine port 8080 publicly.
5. Run:

```sh
docker compose --env-file .env up --build -d
docker compose logs -f maya-engine voice-gateway
```

The first model start downloads the checkpoint and supporting assets into the persistent model-cache volume. Wait for `GET /health` to report ready. The Compose file uses one inference seat to constrain initial GPU memory and concurrency.

## API

All gateway endpoints require `Authorization: Bearer <CHATWORK_CLONE_API_KEY>`.

### Register a personal voice

`POST /v1/voices` as multipart form data:

- `voice_id`: stable app-generated ID, 1–64 safe characters
- `ref_text`: exact transcript of the uploaded clip
- `lang`: `hi`, `en` or `gu` (language spoken in the sample)
- `consent`: `true` only after the speaker confirms ownership/permission and understands the audio is uploaded
- `ref_audio`: WAV or FLAC, mono, 3–10 seconds, 16 kHz or higher, max 12 MB

The gateway registers the profile with Maya in `icl_spk` mode and persists the sample plus registry metadata on the `clone-voice-data` volume. This retained reference audio is required to restore profiles when the inference process restarts. Protect the host and volume with encrypted storage, strict access controls and backups appropriate to your privacy policy. Deleting a profile removes its server-side reference file and registry entry.

### List and delete

- `GET /v1/voices`
- `DELETE /v1/voices/{voice_id}`

### Synthesize

`POST /v1/audio/speech` JSON:

```json
{
  "model": "maya3",
  "input": "નમસ્તે, કેમ છો?",
  "language": "gu",
  "voice": "chatwork_personal_01",
  "response_format": "wav"
}
```

The same saved voice ID can be requested with `language` set to `hi`, `en` or `gu`. Returned audio is a conventional 24 kHz mono PCM WAV file. Voice identity similarity and pronunciation can vary across target languages; test with the actual speaker and representative sentences.

## Privacy and safety

- The Android app must show the exact transcript and sample language before upload, plus explicit confirmation that the voice belongs to the user or the user has permission to clone it.
- Explain that the sample leaves the phone and remains on the server volume so the profile survives server restarts.
- Never upload in the background without the user's explicit enrollment action.
- Keep the API key in Android Keystore-backed secret storage and on the server in its secret manager. Do not put a production key in source code, APK resources or Git.
- Enforce HTTPS, firewall rules, rate limits, request logging without audio/transcript content, disk encryption and access controls at the host/reverse-proxy layer.
- Deletion must call the gateway delete endpoint and clear the app's local voice ID. A failed remote deletion must be shown as failed, not reported as success.
- Use only voices with informed consent. Do not use cloning for impersonation, fraud or bypassing voice authentication.

## Current integration status

This is a server-side foundation committed to the feature branch. It has **not** been deployed, GPU-smoke-tested or connected to the Android UI/JARVIS pipeline. The Android enrollment recorder/import flow, secure API configuration, playback integration, end-to-end tests and device validation remain required before release. Existing Mithi preset server and current local TTS routes are not replaced by this folder.
