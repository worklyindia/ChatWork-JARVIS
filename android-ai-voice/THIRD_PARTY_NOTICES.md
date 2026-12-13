# Workly Voice Android — third-party model notices

## Indic Tiny TTS

Workly Voice integrates the ONNX exports of the Indic Tiny TTS models published by Sulabh Katiyar:

- Hindi: https://huggingface.co/sulabhkatiyar/indic-tiny-tts-hindi
- Gujarati: https://huggingface.co/sulabhkatiyar/indic-tiny-tts-gujarati
- Indian English: https://huggingface.co/sulabhkatiyar/indic-tiny-tts-english

The acoustic model weights and ONNX graphs are licensed under Creative Commons Attribution 4.0 International (CC BY 4.0). The models were trained using the Rasa speech dataset by AI4Bharat; attribution to the model author and dataset is required. The ONNX Vocos vocoder weights are from charactr/vocos-mel-24khz and are licensed under MIT by their authors.

The Indic Tiny TTS model code is MIT licensed. This app uses the published ONNX graphs and a native Android ONNX Runtime inference implementation. It does not bundle model weights in the APK; users download language packs from the model repositories.

## ONNX Runtime

ONNX Runtime Android is distributed by Microsoft under its applicable open-source license. See https://github.com/microsoft/onnxruntime.

## Sherpa-ONNX

The Sherpa-ONNX Android runtime is used for offline speech recognition. See https://github.com/k2-fsa/sherpa-onnx and its license notices.


## Saient Wan2.1 Android video runtime

ChatWork packages the ARM64 Android Vulkan runtime `libquartz-wan.so` from the Saient project:

- Source project: https://github.com/SaientAI/saient
- Pinned source revision: `73073fd7fe17dc565b33a148e42282bcc1eb926c`
- Runtime artifact: `engine/arm64-v8a/libquartz-wan.so`
- Runtime SHA-256: `7f18eb1337e70bc69cbbd21adfe7a7bfe56401e50c33c7a41747104f6bfa49ca`
- Upstream backend: https://github.com/leejet/stable-diffusion.cpp
- Pinned backend revision: `e31a86ce9110b11a98bd5990c329093244c2d1e3`
- Backend license: MIT
- GGML revision: `eced84c86f8b012c752c016f7fe789adea168e1e`
- Saient Android progress patch: https://github.com/SaientAI/saient/blob/73073fd7fe17dc565b33a148e42282bcc1eb926c/engine/wan/saient-progress.patch

The backend is modified to emit newline-delimited generation progress and includes the documented mobile memory/quantization fixes. The runtime is downloaded during the Android build and verified against the pinned size and SHA-256 before packaging.

### MIT License

Copyright (c) 2023 leejet

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Wan2.1 model weights

The separate model pack is based on Wan2.1 T2V 1.3B and is downloaded from the Saient model host. Model weights are not bundled in the APK. Review the upstream model card and license before redistribution:

https://huggingface.co/Wan-AI/Wan2.1-T2V-1.3B


## Kokoro-82M

ChatWork downloads the `kokoro_int8_fp16.litertlm` multilingual speech bundle from [litert-community/Kokoro-82M](https://huggingface.co/litert-community/Kokoro-82M). The model bundle is licensed under Apache-2.0. Android inference uses the MediaPipe Tasks Audio TextToSpeech API; MediaPipe Tasks are Apache-2.0. Retain upstream notices when redistributing.


## Editz Agents — specialist orchestration concepts

ChatWork's JARVIS specialist-role catalogue is an original Android-focused adaptation inspired by the role separation and team-coordination approach in:

- Project: https://github.com/aiwalakapil/editz-agents
- Copyright: Copyright (c) 2026 AI Wala Kapil
- Upstream license: MIT

The upstream project defines Research, Script, Voice, Visual, Editor and DM agent roles plus meeting/setup commands for a creator workflow. ChatWork does not copy its Claude Code installer or creator-specific execution scripts. The adapted JARVIS roles are implemented for mobile screen understanding, app/UI knowledge, voice and language, local-memory curation, research, content production, developer QA, and safety/verification. They run as bounded role guidance inside ChatWork's existing Operations Manager; they do not create independent agent processes or extra API calls.

### MIT License

Copyright (c) 2026 AI Wala Kapil

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.


## OpenUI-Phone (One UI-inspired dialer)

- Upstream project: https://github.com/Open-UI-Project/OpenUI-Phone
- Upstream licence: GNU General Public License v3.0 (GPL-3.0)
- Ported source location: `app/src/main/java/com/worklyindia/aivoice/openuiphone/`
- Ported components include the Compose dialer, call history, contacts/contact details, floating island navigation, incoming/active call UI, Telecom service, repositories and theme components.
- ChatWork adaptations include a package namespace change, `opui_`-prefixed string resources, ChatWork app branding, and manifest integration.
- The upstream project describes itself as inspired by Samsung One UI 8.5. It is not Samsung software and does not contain Samsung proprietary UI assets.
- Full upstream licence text: `third_party/OpenUI-Phone/LICENSE`.

This derivative integration must be distributed in compliance with GPL-3.0, including applicable source-code and licence-notice obligations.

## Supertonic V3

The Supertonic 3 ONNX inference implementation is adapted from the official reference implementation:

- Project: https://github.com/supertone-oss-archive/supertonic
- Copyright: Copyright (c) 2025 Supertone Inc.
- Code license: MIT
- Model weights and voice-style data: BigScience OpenRAIL-M. These are downloaded by the user on demand from https://huggingface.co/supertone-oss-archive/supertonic-3 and are not bundled in the APK. Review the model license before use.

### MIT License

Copyright (c) 2025 Supertone Inc.

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Shruti speech recognition

- Project: https://github.com/udgamlabs/shruti
- Model packs: https://huggingface.co/udgamlabs/Shruti-ONNX
- License: Apache-2.0. The app downloads Hindi and Gujarati sherpa-onnx model files on demand; they are not bundled in the APK.
- The Android Moonshine adapter follows the project's published Android integration sample. Preserve upstream notices when redistributing model assets.

