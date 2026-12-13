# Mithi Edge + Multilingual Personal Voice Clone

Status: first implementation pass is committed in draft PR #30. Server deployment, Android CI/device validation and production acceptance gates remain incomplete; this is not release-ready.

## Required product behavior

1. **Mithi v1 Edge offline preset voices** for Hindi, Gujarati and English:
   - Male: Satvik, Anirban, Nakul, Vasant, Siddhant
   - Female: Charvi, Ahana, Vaidehi, Malini, Jahnavi
2. **Personal voice clone**: one authorized voice recording can be registered once and reused for Hindi, Gujarati and English without repeating enrollment.
3. Personal clone is cloud/server synthesized because the target phone has 6 GB RAM. Do not claim it works offline.
4. The clone is separate from Mithi's fixed preset voices.

## Personal clone engine

Evaluate **Maya 2 Native** as the multilingual synthesis engine:
- Documented language codes include Hindi (hi), Gujarati (gu) and English (en).
- Its documented voice registration accepts a clean 3–10 second reference sample with exact transcript and source language; a reference in one language can be synthesized in another supported language.
- The model and inference code are Apache-2.0, with upstream component licences still requiring review.
- The reference inference engine is a Python/Linux service targeting NVIDIA CUDA; it is not an Android on-device library. Upstream documents at least 8 GB GPU VRAM; its reported H100 single-seat loading peak is about 9.2 GB plus CUDA context, so 12 GB+ VRAM is the safer server target. Do not attempt to load it on the 6 GB handset.

This is a self-hosted model/inference engine, not a free managed Maya hosted API. A separate authenticated gateway and Docker Compose deployment foundation now exist under android-ai-voice/maya-clone-server. No GPU host has been provisioned or deployed; hosting, storage and bandwidth costs remain the operator's responsibility.

## Phone-to-server flow

1. User records a voice sample in ChatWork or imports an audio file.
2. Show explicit consent confirmation: the sample must be the user's own voice or a voice they are authorized to clone.
3. Show the exact transcript and source language for confirmation; do not silently invent or modify it.
4. Upload the sample over TLS to the configured clone service only after the user confirms. Explain that the sample leaves the phone.
5. Server registers a speaker profile and returns an opaque provider voice ID.
6. Store the provider voice ID and provider/model metadata in app-private local storage. Do not store API secrets in ordinary preferences; use the existing secure secret storage.
7. For Hindi, Gujarati or English TTS, send text, target language and stored voice ID to the service. The gateway converts the engine's completed FLAC response into a conventional 24 kHz mono PCM WAV for Android playback.
8. Reuse the saved ID across app restarts. Explicit delete calls the remote profile endpoint and clears the local selected resource only after remote deletion succeeds.
9. The current gateway retains the reference WAV/FLAC and exact transcript on its persistent server volume so the clone can be restored after an inference-server restart. This retention must be disclosed and consented to; secure the volume with host-level encryption and access controls. Delete the profile to remove its retained sample and registry entry.

## Mithi Edge offline preset integration

- Pin the upstream Mithi revision and all required assets with verified byte counts and SHA-256.
- Extend the existing speech-pack manager with resumable download, safe extraction, expanded-size validation, retry and delete.
- Port/adapt Mithi's tokenizer and phonemizer plus its ONNX pipeline against ChatWork's pinned ONNX Runtime. Do not substitute Piper phonemes.
- Route the selected engine, voice and language into Text To Voice and JARVIS spoken replies.
- Validate all ten speakers across Hindi, Gujarati and English, with non-empty 24 kHz mono WAV output.
- Preserve model and implementation licenses/attribution.

## Shared runtime, privacy and failure behavior

- Use the existing cloud TTS adapter and selected media API resource path for Text To Voice and JARVIS call synthesis.
- Keep Mithi preset synthesis offline; personal clone synthesis requires network and a healthy configured server.
- If the clone server is unavailable, show a clear error or let the user explicitly switch to an Mithi preset. Never silently substitute a different voice.
- Do not silently upload samples or fall back to another cloud provider. The current profile restore design retains the sample on the server only after explicit consent, until profile deletion.
- Serialize heavy on-device model ownership through the existing RAM/thermal arbiter and deterministically close ONNX/native sessions on completion, cancellation and failure.
- Require explicit consent for cloning and provide profile deletion.

## Acceptance gates

- Verify the server deployment, TLS, authentication, rate limits, cost controls, retention/deletion, and provider terms.
- Android Gradle/JVM tests for catalog, language mapping, API routing and activity integration.
- Gateway contract tests for auth, upload consent, audio validation, persistence and delete cleanup.
- Enrollment test using a consented sample; verify the same identity in Hindi, Gujarati and English with human listening review.
- Smoke tests for Mithi Hindi/Gujarati/English, male and female preset voices.
- Saved-voice reload, preview and JARVIS reply tests; confirm no sample re-upload after enrollment.
- Negative tests for unsupported language, invalid/short samples, missing transcript, no network, server errors, cancellation and missing model files.
- Successful arm64 Android build and real-device playback on the target handset.

## Protected work

- Do not modify or merge PR #26.
- Keep Mithi Edge and personal clone independently testable.
- Do not mark complete based only on a visible dropdown or saved preference; synthesis and device playback must pass.
