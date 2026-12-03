# ChatWork JARVIS

Standalone repository for the ChatWork Android application and its JARVIS assistant development.

## Project layout

- `android-ai-voice/` — Android Studio / Gradle application source, native Kotlin code, tests, app resources and native build files.
- `pc-agent/` — optional companion agent used for supported PC-control integrations.
- `docs/ai-voice/` and `docs/` — JARVIS architecture, privacy/security, lifecycle, memory, UI and repository-audit notes.
- `.github/workflows/` — ChatWork Android build workflow and PC-agent tests.

## Setup

1. Clone this repository.
2. Initialize native source submodules: `git submodule update --init --recursive`.
3. Open `android-ai-voice/` in Android Studio, or run Gradle tasks from that directory.
4. Configure any required Firebase, signing, and Cloudflare R2 secrets in this repository's own GitHub Actions settings. Secrets and repository settings are not transferred by a source-code migration.

The project snapshot was copied from `worklyindia/worklyindia_01` branch `feat/openjarvis-native-agent-adaptation` at commit `58ca1da72250453c550c27254ae947792169ac7b`.

## Important

- This repository is a separate development copy. The original Workly India repository is unchanged.
- The Android app is not claimed to be fully tested on physical hardware just because the source is present.
- Keep this repository private if you do not intend the source and Firebase project configuration to be public.
