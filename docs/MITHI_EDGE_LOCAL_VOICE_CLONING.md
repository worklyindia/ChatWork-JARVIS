# Mithi Edge + On-device Voice Cloning

Status: implementation work in progress. This document records the verified engine boundaries and acceptance gates; it does not claim either engine is complete.

## Required product behavior

1. **Mithi v1 Edge offline voices** for Hindi, Gujarati and English:
   - Male: Satvik, Anirban, Nakul, Vasant, Siddhant
   - Female: Charvi, Ahana, Vaidehi, Malini, Jahnavi
2. **Personal voice clone**: record on the phone or import an authorized sample, enroll locally, save the engine-specific speaker representation on-device, and reuse/delete it without repeating enrollment.

Mithi's ten named speakers are fixed presets, not a personal voice clone. These must be shown as separate engine choices.

## Mithi Edge integration

- Pin the upstream Mithi revision and all required assets with verified byte counts and SHA-256.
- Extend the existing speech-pack manager with resumable download, safe extraction, expanded-size validation, retry and delete.
- Port/adapt Mithi's own tokenizer and phonemizer plus its five-session ONNX pipeline against ChatWork's pinned ONNX Runtime. Do not substitute Piper phonemes.
- Route the same selected engine, voice and language into Text To Voice and JARVIS spoken replies.
- Validate all ten speakers across Hindi, Gujarati and English, with non-empty 24 kHz mono WAV output.
- Preserve model and implementation licenses/attribution.

## Personal clone engine decision

The existing PR #29 implementation is ElevenLabs cloud cloning and does not satisfy offline enrollment or local synthesis.

NekoSpeak's current project documentation identifies:
- Pocket-TTS: local recording-based cloning, but English-only; it must not be presented as Hindi/Gujarati cloning.
- Reverb-TTS: recording plus transcript, but its verified seven languages are English, German, French, Spanish, Italian, Polish and Portuguese (not Hindi/Gujarati); its weights are CC-BY-NC-4.0 non-commercial. It is not a general Hindi/Gujarati clone path and is unsuitable for commercial use without separate rights review.

Do not silently upload recordings or fall back to a cloud clone. No local clone engine is considered selected until its language coverage and Android resource requirements are verified. If a selected local engine does not support a requested language, show that limitation clearly rather than pretending the clone is multilingual.

## Shared runtime and privacy

- Use a shared synthesis contract for Text To Voice and JARVIS, with engine-specific voice metadata.
- Persist engine/language/voice selection and local clone representation in app-private storage across restarts.
- Do not retain raw sample audio unless the user explicitly chooses to keep it.
- Require confirmation that the sample is the user's own voice or used with explicit permission.
- Serialize heavy model ownership through the existing RAM/thermal arbiter and deterministically close ONNX/native sessions on completion, cancellation and failure.

## Acceptance gates

- Unit tests for catalog, checksums, language/voice mapping, persistence, routing and cleanup.
- Smoke tests for Mithi Hindi/Gujarati/English, male and female voices.
- Local clone enrollment, saved-voice reload, preview and JARVIS reply tests without network access.
- Negative tests for unsupported language, invalid/short samples, low storage/RAM, cancellation and missing model files.
- Successful arm64 Android build and real-device playback on the target handset.

## Protected work

- Do not modify or merge PR #26.
- Keep Mithi Edge and local cloning independently testable.
- Do not mark complete based only on a visible dropdown or saved preference; synthesis and device playback must pass.
