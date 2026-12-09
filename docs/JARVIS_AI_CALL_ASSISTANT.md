# JARVIS AI Call Assistant — implementation contract

## User-approved behavior

- The assistant must remain inactive for ordinary incoming and outgoing calls.
- The user explicitly starts the feature by saying **“JARVIS, call answer”** while a call is ringing or connected.
- JARVIS asks the user for a short briefing (what to tell the caller / goal / facts it may share). It must not invent details.
- After the briefing is confirmed, JARVIS may converse with the caller autonomously, using the configured JARVIS AI provider, STT language and TTS language.
- “JARVIS, stop” ends the AI hand-off and returns the conversation to the human. It must not disconnect the phone call.
- The user can interrupt and take over at any time. Sensitive requests (OTP, passwords, banking credentials, payments, legal/medical commitments, or unknown authorization) must be handed back to the user.
- Do not claim the call was answered, audio was heard, or a reply was delivered unless Telecom/audio state and the relevant media path confirm it.

## Existing app integration points

- `JarvisInCallService` / Telecom owns carrier-call state and answer/reject/disconnect controls.
- `WakeWordAssistantService` owns the existing wake-word, speech recognition, selected AI provider and TTS conversation loop.
- `CallService` / `InCallManager` also manages the dialer UI and call lifecycle. Avoid creating a second competing Telecom controller.
- `JarvisCallActivity` is a separate foreground voice companion; it is not currently connected to carrier-call media.

## Critical platform constraint — SIM calls

The current app can control Telecom calls and audio routes, but the inspected code does not expose the remote caller's PCM audio to JARVIS or provide a supported way to inject generated TTS into the cellular-call uplink. Android restricts call-audio capture APIs such as VOICE_CALL/UPLINK/DOWNLINK to privileged/system components. Changing the audio route is not a two-way AI audio bridge.

Therefore:
1. Do not ship a fake “AI answered” state or claim full-duplex call conversation from the current InCallService.
2. Evaluate an optional Shizuku-based call-audio capture experiment on the user's actual Android 16 device. Treat it as device/firmware dependent and opt-in; capture alone does not solve TTS uplink injection.
3. Evaluate speakerphone + microphone acoustic relay only as an explicitly labelled experimental fallback. It can fail with earpieces/headsets, echo cancellation, noise, and OEM audio routing; never silently enable speakerphone.
4. Do not add a recorder-only library and describe it as a complete voice bridge. Verify both caller-to-AI and AI-to-caller paths separately.
5. If reliable SIM-call full duplex cannot be demonstrated on-device, keep the limitation visible and offer the app-owned VoIP path as the reliable architecture (ChatWork owns both media legs).

## Delivery phases

### Phase 1 — safe command and briefing state machine
- Detect the explicit phrase only while a real call is ringing/active.
- Require a fresh user briefing and confirmation before enabling any AI response.
- Keep ordinary calls untouched; do not auto-answer on wake-word alone.
- Add clear UI/notification state: Waiting for briefing → AI call mode active → Human takeover / stopped.
- Add a persistent stop/takeover action and reset the state on call disconnect, process death, or call switch.
- Unit-test state transitions and call-waiting/multi-call behavior.

### Phase 2 — media feasibility spike (SIM)
- Test caller downlink capture and local microphone/uplink independently on the target realme Android 16 device.
- Record no audio by default; use short, in-memory test buffers with explicit user consent.
- Measure latency, echo, route changes, Bluetooth/headset behavior, and call waiting.
- Do not enable autonomous replies unless both media directions pass repeatable acceptance tests.

### Phase 3 — full-duplex conversation
- Connect verified inbound call audio to the existing STT → selected AI provider → selected TTS pipeline.
- Route generated speech to the caller only through a verified uplink path.
- Support interruption, human takeover, timeout, network loss, and safe fallback.
- Add clear caller-facing disclosure that an AI assistant is participating, where appropriate.

### Phase 4 — ChatWork VoIP (user approved)
- Build an app-owned VoIP calling path; ChatWork must own both local and remote audio tracks.
- Use WebRTC for encrypted real-time media (DTLS-SRTP) and a separately authenticated signaling service for offer/answer/ICE exchange. TURN relay support is required for carrier NAT and restrictive networks.
- Keep call signaling separate from AI inference. The selected JARVIS provider receives only consented, short-lived speech segments; do not upload or persist raw call audio by default.
- Feed remote audio into the configured STT → selected AI provider → selected TTS pipeline. Route TTS into the local WebRTC audio source, with interruption/barge-in and immediate human takeover.
- Add caller disclosure before the AI starts speaking, and show a persistent in-call AI-active/takeover control.
- Do not embed service-role keys, TURN long-term secrets, or provider API credentials in the APK. Use short-lived, authenticated credentials issued by a backend.
- Review the chosen WebRTC library's license and upstream maintenance before pinning a dependency. Do not use Linphone GPL/AGPL components in the proprietary app without a deliberate license decision.

### Phase 5 — SIM-call feasibility (experimental)
- Continue separate Shizuku/device experiments. SIM full-duplex remains disabled unless both directions are proven on the target OEM/Android build.

## Acceptance criteria

- No activation unless the exact user trigger is recognized during a call.
- No autonomous reply before the user's briefing is captured and confirmed.
- JARVIS hears the remote caller and the remote caller hears JARVIS on supported routes; prove both independently.
- “JARVIS, stop” stops AI speech/listening without ending the underlying call.
- User can take over immediately; AI never blocks manual keypad, mute, route, hold, or hang-up controls.
- No call audio is uploaded or retained without explicit, informed consent.
- Tests cover incoming/outgoing, Bluetooth, speaker, wired headset, call waiting, disconnection, permission denial, network loss, and service/process recreation.

## Current implementation status

Implemented in the current draft PR:
- A tested policy state machine for explicit activation, briefing, confirmation, media-readiness gating, sensitive-topic hand-back and human takeover.
- A pinned BSD-3-Clause Android WebRTC SDK dependency.
- An audio-only `JarvisWebRtcAudioEngine` that creates a microphone audio track, negotiates offer/answer SDP, exchanges ICE candidates through an injected signaling callback, receives remote audio tracks, supports mic mute and closes media resources.
- TURN is required at engine construction; STUN-only connectivity is intentionally rejected for production calls.

Still required before this is a complete usable calling feature:
- An authenticated signaling implementation and short-lived room credentials. The media engine intentionally does not broadcast SDP/ICE over a public channel.
- A TURN credential issuer/provider and verified relay configuration. No TURN credentials are embedded in the APK.
- A caller-facing VoIP call UI/invitation flow and integration with the existing JARVIS STT → configured AI provider → TTS loop, including audio playback into the WebRTC uplink.
- Foreground call service/notification, lifecycle recovery, privacy disclosure, interruption/takeover wiring, and tests on two real devices across mobile networks.
- If calls must arrive from ordinary mobile/landline numbers, a PSTN/SIP telephony provider and a phone number/call-forwarding route are additionally required. ChatWork app-to-app WebRTC alone cannot receive a normal carrier call.

The SIM-call path remains experimental. Do not mark autonomous calling complete until both remote-to-AI and AI-to-remote audio paths are verified on supported devices and networks.


## SIM-first implementation decision (2026-12-08)

The user's selected target is ordinary carrier/SIM calling for both incoming and outgoing calls. The app-owned WebRTC work is not a substitute for this requirement and must not be presented as the SIM-call implementation.

Target device for the first feasibility run: realme RMX3999, Android 16, 6 GB RAM.

### Candidate paths to evaluate

1. **Shizuku privileged receive-audio experiment:** evaluate the MIT-licensed `mojtaba-arvin/android-sim-call-recorder` as a research reference only. Its README describes a Shizuku `VOICE_CALL` capture backend, but explicitly says device/OEM behavior must be validated and two-way audio is not guaranteed. Do not copy code or claim this enables AI speech injection. Verify repository license and API independently before any reuse.
2. **Speakerphone + microphone acoustic relay:** evaluate as a separate, visibly experimental mode. It may allow the phone microphone to hear the caller from the loudspeaker and the caller to hear JARVIS from the phone speaker/microphone path. This is susceptible to echo cancellation, feedback, room noise, volume, and OEM routing. It must never silently switch to speakerphone or activate without user consent.
3. **AI TTS uplink:** a receive-only Shizuku recorder does not solve this. Do not report success until JARVIS's generated TTS is demonstrably audible to the remote caller. If the device cannot provide a verified uplink path, disable autonomous SIM-call replies rather than pretending the caller heard them.

### On-device test sequence

- User explicitly enables SIM AI test mode and acknowledges that the caller will be told an AI assistant is participating.
- Start with a consenting second phone and short test calls; no default recording, no cloud upload, and no persistent audio storage.
- Test inbound caller speech → JARVIS STT, then JARVIS TTS → remote caller independently.
- Repeat on earpiece, speakerphone, wired headset and Bluetooth; record only pass/fail, route, latency and device diagnostics unless all participants explicitly consent to a test recording.
- Only enable autonomous AI conversation for a route that passes both directions repeatedly. Otherwise show the exact unsupported route and keep manual call controls available.

### Product behavior while SIM audio is unverified

- Incoming SIM call: JARVIS may answer only after the user's explicit “JARVIS, call answer” command and existing briefing/confirmation policy.
- Outgoing SIM call: JARVIS may initiate a normal carrier call only through the existing Telecom/dialer flow and applicable Android confirmation rules. AI conversation remains disabled until two-way audio is verified.
- Never auto-answer arbitrary calls, never send a generated reply without verified uplink, and never claim the other party heard JARVIS unless the media path confirms it.
- Shizuku is an optional, separately authorized advanced setup. It is not a normal Android permission and may need to be restarted after reboot. Wireless Debugging setup is performed on the phone; no laptop-free guarantee is made for every OEM build.
