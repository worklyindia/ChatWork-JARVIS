# ChatWork JARVIS — Privacy, Security and Device-Control Audit

**Audit date:** 2 December 2026  
**Repository:** `worklyindia/worklyindia_01`  
**Working branch:** `feat/jarvis-completion-code-pass`  
**Pull request:** #285 (draft; base is `feat/jarvis-external-device-control`, not `main`)  
**Scope:** Android JARVIS screen inspection, Accessibility device control, local/cloud AI routing, permissions, data flows, privacy notice, diagnostics, voice relay and release gates.

> This is a source-code and configuration audit, not a legal opinion, Play Console approval, penetration test, or real-device certification. The release owner must compare the final APK and all SDK/provider behaviour with this document and the Play Console Data safety form.

## Executive summary

### Fixes committed in this branch

1. **Screen OCR status is truthful.** Capture failure, timeout and empty OCR are reported rather than described as successful screen reading.
2. **Manual screen inspection does not block the UI thread.**
3. **Explicit screen-inspection requests are recognised in English, Hindi, Hinglish and Gujarati.**
4. **Screen/image analysis is local-only by policy.** The model router selects local inference for `VISUAL_ANALYSIS` even when the network is available. Cloud fallback is disabled for that class. If a tested local model is not selected/available, JARVIS must explain that screen analysis is unavailable instead of sending the screen text to a cloud provider.
5. **Screen prompt is bounded and purpose-specific.** The chat path sends only the user's screen question and bounded current screen evidence to the local model, not the whole conversation context.
6. **Every screen-bearing AgentLoop path is local-only.** Initial task planning, next-action planning, continuation planning, final-goal verification, checkpoint verification and before/after action verification are all recognized as screen evidence and routed through the on-device model. Each path retains its expected checklist/JSON response contract. Regression tests cover these prompt variants.
7. **Accessibility disclosure and consent.** A separate in-app disclosure requires an affirmative “I understand and continue” action before the app opens Accessibility settings from its own Mobile Control and Permission Setup flows. The service disables itself if this consent is absent.
8. **Diagnostics default off.** Optional JARVIS conversation diagnostics require an explicit preference. Diagnostic uploads no longer include user prompt text, AI reply text or raw error messages.
9. **API key cloud vault default off.** The app no longer downloads or uploads API credentials on sign-in or app launch unless the user explicitly enables cloud vault sync. API manager save/delete/reorder stay local while sync is off. Settings lets the user keep or delete existing cloud copies when turning sync off.
10. **In-app privacy entry point and public ChatWork-specific policy.** The chat options include a privacy notice link; the website privacy page is distinct from the Workly job-platform privacy policy.
11. **Unit tests added/updated** for visual routing, diagnostics opt-in and API-vault opt-in.
12. **Website relay default off.** Sign-in no longer starts the relay or automatically opts the phone into community-worker processing. The service refuses to start unless the user enables it from Settings after a dedicated data-use disclosure and notification permission. FCM registration is created only after opt-in and removed on opt-out. Turning it off stops the service and clears server worker availability.

### Important remaining risks / release blockers

- **Google Play Accessibility policy:** The `direct` flavor retains the Accessibility-based AI phone agent, which uses screen state to let an AI planner choose and execute successive actions. Google Play's current policy says Accessibility API is not designed for apps that autonomously initiate, plan and execute actions or decisions. A disclosure/consent dialog does not make that use permitted. To reduce Play-distribution risk, the `playStore` manifest now removes the Accessibility service; `MobileActionEngine` and the Mobile Control UI fail closed in that flavor. The `playStore` manifest also removes `MANAGE_EXTERNAL_STORAGE` and `MANAGE_MEDIA`. This is a source-level mitigation, not proof of Play approval: inspect the merged release manifest/DEX and obtain policy review. Do not set `isAccessibilityTool=true` unless the app's core purpose genuinely qualifies as a disability accessibility tool.
- **Restricted permissions:** `MANAGE_EXTERNAL_STORAGE` and `MANAGE_MEDIA` are now declared only by the Direct flavor. Verify that each is essential to a permitted core feature and that narrower Android Storage Access Framework/Photo Picker APIs are insufficient. Otherwise remove them and their UI. The Play Store flavor must remain free of both permissions. Complete any required Play Console declaration before release.
- **Live Supabase relay deployment is not complete:** the deployed `unified-voice` entrypoint currently omits `register_fcm_token` and `unregister_fcm_token` from its relay action allow-list. The deployed relay module also predates the repository's allow-listed diagnostic sanitisation and token-unregister handler. The live `public.workly_ai_voice_devices` table has no `fcm_token` or `fcm_token_updated_at` columns, so FCM registration/revocation cannot work until an additive nullable-column migration and the updated parent Edge Function are deployed. Do not claim relay-token revocation is live before those steps are applied and verified.\n- **Data Safety not verified:** The Play Console Data safety form, SDK data collection, app listing disclosures, Accessibility declaration, and production privacy URL were not accessible from this source audit. They must match the release APK and this policy.
- **Legal review:** India DPDP Act/Rules, any other user jurisdictions, grievance/contact details, retention and processor contracts need review by qualified counsel/privacy owner.
- **Physical device tests:** Source code cannot prove OEM Accessibility behaviour, screenshot capture, OCR accuracy, battery/background behaviour, or actual task completion on the user's realme Android 16 phone.

## Screen inspection data flow

The local-only boundary also applies when the user asks JARVIS to perform a phone task: live screen data is supplied to the on-device AgentLoop planner, continuation planner and verification prompts. These prompt variants are detected before provider selection. If a tested local model is not selected/available, the request fails closed rather than using a cloud fallback.

1. User explicitly asks JARVIS to inspect the screen, or authorizes a phone task whose execution requires reading the current UI.
2. `ChatWorkMobileControlService.describeActiveScreen()` selects the foreground application window and collects bounded visible accessibility labels.
3. On Android 11+ and when no password/Android-sensitive node is detected, Android Accessibility screenshot capture is requested. Pixels are wrapped as a bitmap, passed to local OCR / coarse on-device visual analysis, then bitmap and hardware buffer are released.
4. The OCR output is bounded and passed to the selected local model only.
5. If capture fails, OCR is empty, Accessibility is disconnected, or no tested local model is available, JARVIS reports the blocker. It must not fall back to a cloud AI provider.

**Defensive limitations:** Password/sensitive-node detection is best-effort. It is not a guarantee that every third-party app labels private fields correctly. Secure surfaces, DRM/video pixels, custom views, unlabeled controls and OEM restrictions may remain unreadable. Screen inspection must not be used to collect OTPs, passwords, banking credentials or payment data.

## Data inventory and purpose

| Data | Source / trigger | Processing and destination | Retention / control |
|---|---|---|---|
| Typed/dictated prompts and AI replies | User chat | Local model on device, or configured cloud AI provider for normal non-screen requests | Recent context and saved memories can remain app-local; cloud-provider retention is governed by that provider |
| Screen labels / OCR | Explicit screen command or active agent task with Accessibility enabled | Local on-device extraction and local-only model route | Transient processing; no intended screen recording or cloud transmission |
| Microphone audio | User taps mic; optional visible wake-word foreground service | Speech recognition on device where configured; transcript may be sent to configured cloud AI provider for normal chat | Audio buffers are not intended as retained recordings; verify SDK/system recognizer behaviour per release |
| Camera frames | User opens AI Vision and taps Start Camera | On-device ML Kit analysis | Current code says frames are not automatically saved/uploaded; stops on pause/close |
| Notifications | User separately grants Notification Access | App label, package, title, text and timestamp stored locally | Bounded to recent 50 notifications; revoke Notification Access to stop future reads |
| Calendar event details | User grants read permission and enables briefing | Read-only briefing/alerts | Local feature processing; no calendar writes |
| Device metadata | App runtime and relay readiness | Local UI; optional operational relay diagnostics | Minimise fields; avoid unique identifiers unless required |
| API credentials | User configures AI provider | Android Keystore encrypted local storage; optional Supabase vault sync uses server-side encryption key in Supabase Vault | User can delete provider entries; revoke cloud account access |
| Relay audio/text | User explicitly enables the OFF-by-default Workly phone relay in ChatWork Settings and a website job requests it | Supabase job queue/storage; phone transcribes or synthesizes locally and returns text/audio | Job expiry currently 15 minutes; operational history currently limited to 30 days; verify cleanup jobs and backups |
| FCM token | Firebase Messaging token refresh | Registered with Workly voice relay for push delivery | Revoke/unpair device and remove token server-side |
| Diagnostic metadata | Explicit opt-in only | Supabase; no conversation text/replies/screenshots/audio in JARVIS diagnostics payload | Diagnostics sharing OFF by default; database expiry configured to 1 hour |
| MCP tool arguments | User adds and invokes trusted HTTPS MCP server | The chosen remote MCP server | Governed by that server; disconnect server to stop future calls |

## Android permission inventory

The Android manifest declares or exposes these sensitive capabilities. The release owner must verify each against actual feature use and the target distribution:

- `RECORD_AUDIO`: tap-to-speak and optional visible wake-word foreground service.
- `CAMERA`: user-started AI Vision only.
- `READ_PHONE_STATE`: optional Away Mode call-state awareness.
- `READ_CALENDAR`: read-only daily briefing.
- `PACKAGE_USAGE_STATS`: optional foreground-app/usage awareness.
- `SYSTEM_ALERT_WINDOW`: optional floating overlay.
- `WRITE_SETTINGS`: supported brightness/system controls.
- `SCHEDULE_EXACT_ALARM`, `USE_FULL_SCREEN_INTENT`: reminders and eligible alert/call use cases.
- `MANAGE_EXTERNAL_STORAGE`, `MANAGE_MEDIA`: broad/restricted storage/media access; justify or remove.
- Notification Listener: user-granted special access; notification content is sensitive.
- Accessibility Service: screen labels, screenshot capture, tap/type/scroll and current AI agent orchestration; highest policy risk.
- `INTERNET`, network state, wake lock, foreground services, boot receiver: network, ongoing user-visible work and scheduled features.

Never imply these are all required for basic chat. Permission prompts must be contextual, optional features must degrade gracefully, and denied permissions must be respected.

## Security controls observed

- Android app sets `allowBackup=false`.
- AI API keys use Android Keystore encryption locally.
- Supabase AI API vault migration encrypts API keys server-side with a key stored in Supabase Vault and uses authenticated user-scoped RPCs/RLS.
- MCP client requires HTTPS configured servers; remote tool annotations are not trusted for auto-approval; non-status operations require approval.
- Device actions use allow-listed handlers and Android confirmation for restricted/destructive operations.
- Screen text is treated as untrusted app data in planner prompts.
- Diagnostics sanitisation remains defence-in-depth only; JARVIS conversation diagnostics are opt-in and exclude message/reply/error-body content. Relay diagnostics now allow-list event types and metadata keys and discard free-form status/exception text on both client and server.

## Documentation and release checklist

- [ ] Publish `/chatwork-privacy.html` on the production domain and verify HTTP 200, HTTPS, public reachability and mobile readability.
- [ ] Put the exact same policy URL in Play Console and inside the release app.
- [ ] Ensure the separate Accessibility disclosure appears before the Accessibility permission request and affirmative consent is recorded.
- [ ] Verify the merged `playStoreRelease` manifest has no `ChatWorkMobileControlService`, `MANAGE_EXTERNAL_STORAGE` or `MANAGE_MEDIA`; verify the Play build UI and agent are blocked from Accessibility automation.
- [ ] Verify the `directRelease` manifest retains only the intended service/permissions and its in-app disclosure appears before access is enabled.
- [ ] Obtain Google Play policy review; source-level removal is not a guarantee of approval.
- [ ] For the Direct build, justify the retained `MANAGE_EXTERNAL_STORAGE` / `MANAGE_MEDIA` special access or remove them if the Storage Access Framework/Photo Picker is sufficient.
- [ ] Review every SDK (Firebase, ML Kit, Tesseract, Supabase, model runtimes) and any provider logging/retention.
- [ ] Complete Play Console Data safety using the actual release APK/SDK network behaviour; do not assume “on-device” for every feature.
- [ ] Verify Supabase RLS, storage bucket policies, expiry/cleanup cron, backup retention, relay token revocation and FCM token deletion in the deployed project.
- [ ] Verify the cloud AI provider list and user-configurable endpoints; disclose the provider and explain that normal cloud chat sends prompt/context.
- [ ] Run Android unit tests, lint/static analysis, debug/release APK builds, manifest merge checks, dependency/SBOM review and secret scan.
- [ ] On a real Android 16 device test: screen labels, screenshot OCR in Hindi/Gujarati/English, sensitive-screen skip, no cloud request for screen content, missing local model fail-closed, permission revoke, service reconnect, WhatsApp/Chrome navigation, tap/type/scroll, interruption/restart, notification opt-in/revoke and relay opt-in/revoke.
- [ ] Inspect network traffic during screen inspection and normal cloud chat separately. Confirm screen text/screenshots never leave the device on the screen path.
- [ ] Verify user data access/export/deletion workflow and response SLA with the privacy contact.

## Official policy references

- Google Play User Data policy: https://support.google.com/googleplay/android-developer/answer/10144311
- Google Play Accessibility API policy: https://support.google.com/googleplay/android-developer/answer/10964491
- Google Play prominent disclosure and consent: https://support.google.com/googleplay/android-developer/answer/11150561
- Google Play restricted permissions: https://support.google.com/googleplay/android-developer/answer/16558241
- India DPDP Rules, 2025 (MeitY Gazette): https://www.meity.gov.in/static/uploads/2025/11/53450e6e5dc0bfa85ebd78686cadad39.pdf

## Verification status

**Source changes committed; CI and physical-device verification are still required.** Do not mark the app privacy-compliant, Play-policy-approved, or fully device-verified until every release checklist item is evidenced.
