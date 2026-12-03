# OpenJarvis → ChatWork JARVIS Native Adaptation

**Upstream:** https://github.com/open-jarvis/OpenJarvis  
**Reviewed ref:** `main` (reviewed 2026-12-03)  
**Upstream license:** Apache-2.0  
**Target:** `android-ai-voice` native Kotlin runtime  
**Status:** native architecture adaptation; CI and physical-device verification pending.

## Decision

Do not embed OpenJarvis's Python runtime, Ollama service, Rust extension, desktop UI, or host-side dependencies in the Android APK. The upstream project documents a host-oriented install flow. ChatWork targets Android 16 / API 36 and a 6 GB-class phone. Port useful contracts into the existing native Kotlin runtime instead.

No upstream source files are copied in this change. This is an independent Android implementation inspired by the documented architecture. Keep the upstream Apache-2.0 license and attribution if upstream code is copied in a future change; retain applicable NOTICE and license notices.

## Architecture mapping

| OpenJarvis primitive | ChatWork implementation |
|---|---|
| Intelligence | `AssistantModelPolicy`, `QwenModelManager`, configured API providers and local model smoke tests |
| Engine | `JarvisInferenceEngine` contract, native HTTPS provider adapter, and existing `OfflineAiEngine` local runtime |
| Agents | `JarvisAgentLoop`, task manager, agent teams |
| Tools | `JarvisSkillRegistry`, `JarvisSkillHandlerRegistry`, MCP bridge and Android accessibility/device handlers |
| Memory | Device-local conversation, personal and semantic SQLite stores |
| Traces / learning | Opt-in metadata-only trace sink and local SQLite analytics |

## Implemented in this branch

### Native inference and provider routing

- Added a shared `JarvisInferenceEngine` interface and wired `JarvisApiStore` through its native HTTPS implementation.
- Gemini uses its native `generateContent` request/response format.
- Anthropic uses its Messages format.
- Groq, Cloudflare Workers AI and other configured OpenAI-compatible endpoints use the shared chat-completions format.
- Provider requests require HTTPS, disable redirects to prevent credential forwarding, use bounded timeouts and cap response bodies at 1 MB.
- Provider cooldowns and `Retry-After` handling remain active. The user's saved provider order remains authoritative; measured latency does not silently reorder configured providers.
- The existing task classifier/model route policy controls local-only versus cloud-eligible inference. A selected local model remains the final fallback for non-screen requests.
- Visual-analysis requests and prompts containing screen-derived evidence are local-only. If no tested local model is selected, the request stops with an explicit explanation; screen/OCR content is never sent to cloud providers.

### Agent reliability and trace analytics

- Added optional metadata-only trace events to the bounded plan/execute/verify loop.
- Added an app-private SQLite trace store with explicit opt-in, a strict 1,000-event retention bound, clear operation and versioned duration-column migration.
- Analytics include task count, planned/accepted/rejected/verified actions, pending verification count, verification rate, average execution duration and average verification duration.
- Planner, execution and verification timing uses monotonic elapsed time. Trace failures are isolated from task execution.
- Read-only retry backoff checks cancellation/deadline in short intervals; interruption prevents another retry dispatch.
- Tests cover trace privacy boundaries, failure isolation, analytics, latency aggregation, cancellation during retry backoff, provider protocol mapping and local-only visual routing.

## Privacy and Android constraints

1. Screen-bearing prompts and visual-analysis tasks must use the selected local model and fail closed when unavailable; never silently route screenshots/OCR to cloud providers.
2. Trace capture is disabled unless the application explicitly supplies an enabled sink. Traces never store prompts, action arguments, screen contents, audio, provider output or credentials.
3. API credentials remain encrypted with Android Keystore-backed AES-GCM storage.
4. AccessibilityService and Android system permissions remain the only device-control route; this framework does not bypass OS restrictions.
5. Banking/secure windows, lock screen, protected content and OEM restrictions can block screen inspection or actions.
6. Use current available RAM, storage and thermal state, not advertised physical RAM, for local model admission.
7. Serialize heavyweight LLM, ASR, TTS, OCR and embedding sessions through the existing runtime arbiter.
8. External side effects require exact-target checks, risk gating and independent verification. Never retry when a side effect may already have happened.

## Remaining work

- Add cancellation-aware streaming to provider requests and local inference where the existing UI contract supports it.
- Add provider health/smoke-test readiness to the JARVIS Setup UI; do not show a provider as ready solely because credentials are saved.
- Wire trace capture to the user's explicit Diagnostics preference and expose a visible clear-traces control. Keep capture disabled by default.
- Complete Android Gradle/JVM tests, both distribution-flavor manifest checks and APK build; then physically test on RMX3999.
- Verify real Gemini, Groq and Cloudflare credentials/endpoints with explicit user-owned API configuration; no live provider credentials are available in this code review.

## Verification boundary

This branch is a code change, not a release. No APK is installed on the user's phone, no external account is connected, and no real-world device-control workflow is claimed as verified until the build and device tests complete.
