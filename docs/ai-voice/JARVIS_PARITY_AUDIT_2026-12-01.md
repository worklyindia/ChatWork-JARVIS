# ChatWork JARVIS parity audit and completion gates

Audit date: 2026-12-01  
Target branch: `feat/jarvis-special-permissions-setup`  
App: `android-ai-voice/` (`com.worklyindia.chatwork`)

This document distinguishes code found in the repository from behaviour proven by CI or a physical Android device. A feature is not considered complete merely because a class, screen, prompt, manifest entry, or README description exists.

## Current implementation verified in source

| Capability | Source evidence | Current assessment |
|---|---|---|
| User-started wake-word listener | `WakeWordAssistantService.kt`, `WakeWordEngineFactory.kt` | Implemented in source; Android/OEM lifecycle and false-positive testing still required |
| Voice interruption / barge-in | `JarvisBargeInMonitor.kt`, `JarvisInterruptionSignal.kt` | Implemented in source; long-session and device tests required |
| Hindi/Hinglish/Gujarati/English planning | `MobileActionEngine.kt` prompts and command normalizers | Partial; maintain a regression corpus for real speech/transcription variants |
| Fast app, Google and YouTube routing | `MobileActionEngine.kt` | Dedicated routes exist; test wrong-app and ambiguous-intent cases |
| WhatsApp message execution | `executeDirectMediaOrMessageIntent` and `ChatWorkMobileControlService.sendVerifiedWhatsAppDraft` | Dedicated guarded flow exists; verify recipient, exact draft, send and outgoing-message evidence on-device |
| Adaptive phone actions | `MobileActionEngine.executeAdaptive` | Re-reads accessibility screen and plans one action at a time; accessibility coverage is incomplete for custom/visual-only UI |
| Task journal and resume | `JarvisAgentTaskManager.kt`, `ChatWorkApplication.kt` | Local SharedPreferences journal and safe pause/review on process restart; this is not a background execution worker |
| Completion verification | `verifyCheckpointCompletion`, `verifyActionOutcome`, `verifyTaskCompletion` in `MobileActionEngine.kt` | AI-assisted visible-screen verification exists; cannot independently prove invisible side effects such as remote delivery or payment settlement |
| Explicit voice memory | `JarvisVoiceMemory.kt` | Local text memory exists; no semantic/vector retrieval demonstrated |
| Personal learning | `JarvisPersonalLearning.kt`, `JarvisSelfImprovement.kt` | Coarse counters and user-confirmed corrections exist; not autonomous model training |
| Provider routing | `JarvisApiStore.kt`, `JarvisSettingsStore.kt` | Configurable provider list and local model fallback exist; test every configured provider and quota/network failure |
| Conversation diagnostics | `JarvisConversationDiagnostics.kt`, `JarvisErrorReporter.kt` | Redacted, authenticated upload code exists; live Supabase schema, RLS, cron retention and account isolation still require deployment checks |

## Parity gaps to close

### P0 — Release correctness and phone safety
- Complete signed APK and Play App Bundle workflows; verify signatures, package ID, versionCode/versionName and artifacts.
- Verify Cloudflare R2 upload and owner-page metadata independently from build success.
- Audit every declared Android permission against actual call sites and distribution policy. Do not remove permissions blindly; document the feature that needs each one and provide a least-privilege fallback.
- Add deterministic intent-routing tests: WhatsApp message vs WhatsApp call vs cellular call; YouTube search vs playback; app open vs search; Hindi/Gujarati/English variants.
- Add tests for sensitive-action gates and ensure irreversible actions never proceed on ambiguous intent.
- Test on Android 16 physical devices, including the target Realme/Oppo background restrictions.

### P1 — Agent engine parity (Mika / OpenDroid concepts)
- Separate intent classification, planning, tool selection, execution and verification into testable interfaces.
- Add bounded re-planning with explicit stop conditions, idempotency keys and per-action deadlines.
- Persist task state before/after every side effect; on process death, re-read the current screen before deciding whether to retry.
- Add deterministic tests for interruption, app switch, stale accessibility tree, duplicated action, invalid planner JSON, permission denial and resume.
- Add a reusable skill registry only for workflows the user explicitly saves or approves. Skills must declare required permissions, inputs, side effects and verification evidence.

### P1 — Memory and knowledge parity (Ultron concepts)
- Keep explicit user memories separate from transient conversation history and task logs.
- Local document retrieval is now implemented in `JarvisKnowledgeRetrieval.kt`: imported PDF/text content is chunked on-device, ranked with bounded BM25/phrase and Hindi/Gujarati alias expansion, and only the top relevant excerpts are injected into voice replies, offline chat and the mobile-action planner. Source filenames and chunk numbers are retained; document text stays in app-private SharedPreferences and is not uploaded by this path.
- Saved explicit memories are now query-ranked rather than blindly appending every memory to the prompt.
- This is local hybrid lexical retrieval/RAG, **not learned embedding-based semantic search**. A multilingual embedding model and vector similarity layer remain a separate P1 task. Do not claim vector RAG or embedding-based semantics yet.
- Supabase currently reports the `vector` extension as available by default but not installed in the Workly India project. Any future cloud vector sync must be opt-in, owner-scoped with RLS, and must include deletion semantics; do not upload documents or transcripts without clear user consent.

### P1 — MCP / connectors parity (Ultron concepts)
- No native Android MCP client/server integration is established by this audit. The website's MCP code is not proof of an Android JARVIS connector.
- Implement only a user-configured, authenticated MCP client with explicit server trust, tool allow-lists, schema validation, timeouts, cancellation and per-tool confirmation policies.
- Treat tool descriptions and remote results as untrusted data. Never allow remote tool content to override the user's request or app safety policy.
- Add a local mock MCP server and protocol/authorization tests before enabling real connectors.

### P2 — Background reliability (ULTRON Mesh concepts)
- Current task journal is not a continuously running task supervisor.
- Use Android WorkManager for deferrable, resumable background work; use a foreground service only for user-visible ongoing work that Android permits.
- Add bounded retry/backoff, health breadcrumbs, crash-loop suppression and a user-visible stop control.
- Do not promise guaranteed 24/7 microphone listening or unattended phone actions; Android and OEM policies constrain these behaviours.

### P2 — Local model and memory budget
- Select local models using available RAM, ABI, free storage and thermal state, not total RAM alone.
- Load one large model at a time, unload on idle/memory pressure, and record measured peak memory and latency.
- Verify the 6 GB device profile on the physical target phone; CI cannot prove runtime memory safety.

## Mandatory completion evidence

A release may be called complete only when all applicable gates have evidence:

1. Source review: every changed file reviewed; no duplicate/unused feature or unsafe permission.
2. Automated tests: routing, planner parsing, safety policy, task state, provider fallback and MCP mock tests pass.
3. Android build: signed update APK and Play Store AAB both succeed; package/signature/version checks pass.
4. Backend: Supabase migration applied to the intended project; RLS and retention verified; no secrets in client or logs.
5. Distribution: R2 object and owner-page metadata verified; artifact is downloadable and update-compatible.
6. Device: install/update, wake word, speech, WhatsApp, YouTube, accessibility actions, process interruption, resume, dark mode and memory-pressure tests pass on physical Android devices.

## Current CI snapshot

At audit time, GitHub Actions run `46606196309` had:
- JARVIS core JVM unit tests: passed.
- Signed update APK build: passed.
- Google Play App Bundle build: in progress.
- No final workflow conclusion or uploaded artifacts observed yet.

PR #279 remains draft/open and is not merged. This audit does not authorize a merge.


## Follow-up changes after the initial audit

- WhatsApp call intent is explicitly excluded from the direct WhatsApp message parser. Hindi/Hinglish/Gujarati voice-call phrases stay on the WhatsApp phone-action path; the planner instructions forbid falling back to Android Dialer/SIM calling. Automated coverage now checks call-vs-message classification and YouTube search routing.
- `JarvisTaskStatePolicy.kt` centralizes task-journal invariants: an interrupted RUNNING step returns to PENDING for a fresh screen check, terminal successful/skipped steps remain terminal, and a task cannot complete while any step is pending, running or failed. JVM tests cover these rules.
- These are code and test changes only. They do not prove a real WhatsApp call or device-side task recovery; physical-device verification remains required.

## Follow-up change committed after the initial audit

- `QwenMemoryBudget.kt` now computes a conservative admission threshold as model file size + 1 GiB runtime headroom, bounded by any larger catalog minimum.
- `QwenModelManager.isSupported` uses this threshold instead of the previous 512 MiB-only check.
- `JarvisApiStore` reports the calculated RAM requirement and allows the configured cloud fallback to continue when local memory is insufficient.
- Four JVM tests cover the calculated threshold, larger configured minimums, overflow saturation and invalid negative sizes.
- This is a conservative guardrail, not a runtime guarantee. Validate with peak RSS, load latency, inference latency and thermal measurements on the actual 6 GB handset.


## Unified agent foundation added

- `JarvisSkillRegistry.kt` adds an explicit in-memory allow-list with stable skill IDs, versions, required capability declarations, risk labels, confirmation metadata, and monotonic replacement rules. It is a registry foundation; existing phone workflows are not automatically registered or converted into skills yet.
- `JarvisAgentLoop.kt` adds a bounded planner/executor/verifier coordinator. It rejects unknown skills, missing capabilities, duplicate idempotency keys and unconfirmed sensitive/irreversible actions. It declares success only when each accepted action has verification evidence and the planner returns no further action.
- `JarvisAgentCoreTest.kt` covers duplicate registration, capability checks, confirmation gates, verified completion and failed verification.
- This is a reusable orchestration core, not yet the production JARVIS end-to-end loop: platform adapters, actual skill bindings, durable per-action checkpoints, cancellation/deadlines and live UI/device verification still need integration.

## Remaining implementation is not yet complete

- **MCP:** no production MCP transport, server trust UI, OAuth/token lifecycle, JSON-RPC negotiation or tool execution adapter has been added.
- **Background Supervisor:** no WorkManager worker chain, persistent scheduling policy, retry/backoff state or user stop/resume UI has been integrated.
- **True semantic memory:** current retrieval remains BM25/phrase/alias lexical ranking. No learned multilingual embedding model, tokenizer/runtime integration, vector index, embedding persistence, model license/package-size review or on-device latency/RAM tests are present. Do not label this semantic embedding search.
- **Skill adoption:** registry currently has no built-in mappings to WhatsApp, YouTube, contacts, app launch or settings workflows. Those integrations must be added individually with exact capability and verification contracts.
- **Build evidence:** these new Kotlin sources and tests must pass the current Android JVM test/build workflow before they are considered validated.


## Follow-up implementation batch (2026-12-01)

- `JarvisSkillHandlerRegistry.kt` adds explicit per-skill handler binding, required-capability checks, and a separate verification callback. Unbound skills fail closed. Existing WhatsApp/YouTube/Android workflows still need individual production bindings and end-to-end call sites.
- `JarvisMcpClient.kt` adds a restricted JSON-RPC Streamable HTTP client for initialize, tools/list, and tools/call. It requires HTTPS and an exact endpoint in the caller-provided trust set, rejects redirects, bounds request/response sizes, applies connect/read timeouts, and permits only configured tool names. It does not yet provide a server-management UI, credential vault/OAuth lifecycle, complete JSON Schema validation, cancellation propagation, or a mock-server integration suite. Treat server output as untrusted.
- `JarvisBackgroundSupervisor.kt` adds a WorkManager periodic journal check (15-minute minimum cadence). It pauses a stale RUNNING journal after 20 minutes and never replays a phone action or starts microphone capture. It is a safe recovery monitor, not a continuous autonomous execution service. WorkManager is scheduled at app startup; user-visible stop/resume controls and richer durable task scheduling remain to be built.
- `JarvisSemanticMemory.kt` adds a local normalized-vector index with cosine ranking, bounded persistence and deletion. The embedder is injected and MUST be a real on-device multilingual embedding model. No model weights/tokenizer/runtime adapter is currently bundled or downloaded, and no existing document/memory ingestion path calls this store. Therefore true embedding-based semantic memory is NOT complete; current live retrieval remains lexical BM25/phrase/alias retrieval. No cloud embedding or document upload is enabled.
- Added JVM tests for skill handler binding and vector-index contracts. The Android CI workflow run for head commit `894fd47d23925adf7bb5482ab387c8f6353e3bf4` was created as run #1499 and was pending at audit time; do not claim build/test success until it finishes.


## Additional end-to-end integration batch (2026-12-01)

- **AgentLoop integration:** the existing adaptive Android task workflow is now invoked through a registered `mobile.adaptive_task` skill and the bounded `JarvisAgentLoop`. The skill verifier accepts completion only when the existing task journal reaches `COMPLETED`, which is set only after the current screen-based final-goal verification. Existing WhatsApp/YouTube deterministic routes remain ahead of this compatibility bridge and retain their specialized safeguards.
- **MCP skill bridge:** `JarvisMcpSkillBridge.kt` lets a locally configured, allow-listed MCP tool become a JARVIS skill only when a local risk level, required capabilities and independent local verifier are supplied. Remote descriptions cannot lower risk or self-certify success. Server configuration/credential UI and a concrete trusted MCP server connection remain outstanding.
- **Real semantic embedding runtime:** `JarvisE5OnnxEmbedder.kt` uses ONNX Runtime plus the app's existing native SentencePiece JNI tokenizer to run the MIT-licensed `intfloat/multilingual-e5-small` model locally. It applies E5 query/passage prefixes, masked mean pooling and L2 normalization (384 dimensions). The model and tokenizer are pinned to revision `fd1525a9fd15316a2d503bf26ab031a61d056e98` and verified by SHA-256 before installation.
- **User-controlled model installation:** Assistant Tools now exposes a confirmation step for an approximately 475 MB download. WorkManager waits for unmetered Wi-Fi, shows foreground download progress, and verifies both assets. The model is not downloaded automatically. Imported documents and saved voice memories are separately indexed with local vectors; retrieval fuses semantic similarity with lexical ranking. Deleted/changed source chunks are pruned from their namespace.
- **RAM guard:** the E5 runtime requires at least 1.2 GB currently available RAM before loading and releases its session on Android `TRIM_MEMORY_RUNNING_LOW`. If the model is absent or RAM is low, existing lexical retrieval remains the fallback. This threshold is conservative, not a measured guarantee for the user's handset.
- **Remaining validation:** Android CI must compile the native SentencePiece/ONNX code and execute JVM tests. The 470 MB ONNX model plus its 5 MB SentencePiece tokenizer must then be downloaded on Wi-Fi and tested on the real 6 GB Android 16 device for SentencePiece/XLM-R tokenization parity, Hindi/Gujarati/English retrieval quality, latency, peak RSS, interaction with Qwen3 and thermal behavior. Until those checks pass, semantic code is implemented but device readiness is unverified.
- **Remaining background/MCP work:** WorkManager journal recovery remains a 15-minute stale-task monitor, not a continuously autonomous supervisor. Add explicit task stop/resume UI, durable execution leases and lifecycle tests. MCP still needs a server trust/credential management UI, cancellation propagation and mock-server protocol tests.


## Semantic memory model download and UI polish
- Added a dedicated Download Model page for the multilingual E5 semantic retrieval model (approximately 475 MB plus tokenizer).
- Users explicitly choose unmetered Wi-Fi or a metered-capable connected network (including mobile data); mobile-data downloads display a data-usage confirmation.
- WorkManager applies the selected network constraint and replaces an older queued request when the user changes the policy. Model files remain SHA-256 verified before installation is accepted.
- The page explains semantic retrieval benefits, local inference/privacy, storage requirements, and download progress/status.
- Replaced the JARVIS chat Assistant Tools shortcut with the direct Download Model page. Assistant Tools remains available within its own workflows, with English UI/help copy; JARVIS Mobile Control help is English as well.
- Light/dark rendering uses the existing day/night application themes and theme-default text colors for readable contrast. Physical Android 16 visual testing is still required.

## Screen inspection and Android control follow-up — 2 December 2026

- Traced the chat screen-inspection path from Hindi/Gujarati/English intent detection through \`MobileControlServiceRegistry\`, \`ChatWorkMobileControlService.describeActiveScreen()\`, foreground-window accessibility labels, Android 11+ screenshot capture, multilingual local OCR, and the local visual-analysis model.
- Fixed the live chat prompt marker so the exact screen-evidence header emitted by \`OfflineAiChatActivity\` is recognized by \`JarvisLocalScreenPrompt\`. The local fallback now retains the captured screen text instead of treating it as an ordinary chat prompt. Added a regression assertion for this exact marker and its extracted evidence.
- Screen-inspection prompts now include the saved Primary Conversation Language and Typing Letters settings. The local screen assistant is instructed to answer in the primary language and use the selected script for newly composed text, without transliterating exact on-screen labels.
- Updated Mobile Control diagnostics so a missing service distinguishes the in-app explanation step, Android Accessibility enablement, and a service that is enabled but not connected.
- Restored the earlier API-first screen-analysis routing: when the user explicitly asks JARVIS to inspect the current screen, captured screen evidence is passed to the configured AI provider chain. A downloaded local model remains the fallback/offline route, not a mandatory prerequisite. No separate cloud-screen toggle or new privacy settings were added.
- Screen reading still depends on the Direct distribution flavor, acceptance of the in-app Accessibility explanation, and enabling ChatWork JARVIS Mobile Control in Android Accessibility settings. Android secure/protected screens and sensitive fields may prevent screenshot OCR; Android controls these restrictions.
- **Verification status:** source changes and regression tests are committed on \`feat/jarvis-completion-code-pass\`. GitHub Actions has not produced a run for the latest commits; the last Android run is for an older commit and failed the Play Store merged-manifest gate. No latest-commit Android build, APK, or realme RMX3999 device pass is claimed.
