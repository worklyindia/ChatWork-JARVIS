# External JARVIS Repository Comparison — ChatWork Integration Audit

**Reviewed on:** 2026-12-03  
**Target:** ChatWork Android / Kotlin runtime  
**Repositories reviewed:**
- https://github.com/krinry/Jarvis-android (default branch `main`)
- https://github.com/open-jarvis/OpenJarvis (default branch `main`)

## Executive decision

Do not clone either project into the ChatWork APK and do not copy source from `krinry/Jarvis-android`.

Use independent Kotlin implementations of suitable architectural ideas, preserving ChatWork's existing permission model, skill allow-list, confirmation gate, local-only screen inference policy and plan/execute/verify coordinator.

## Important licensing finding: Jarvis-android

The Jarvis-android README says "MIT License", but the repository's actual root `LICENSE` file says "All Rights Reserved" and prohibits copying, modifying, distributing or publishing the software without the author's written permission. The repository metadata also reports no recognized SPDX license. These statements conflict. Treat the source as **not licensed for reuse** unless the author supplies written permission or a corrected, verifiable permissive license.

No Jarvis-android source code, assets, prompts or binaries are copied into ChatWork by this audit.

OpenJarvis has an Apache-2.0 license. Its reusable source can be considered only with the applicable license and NOTICE obligations. This branch continues to port architecture contracts independently rather than bundling its Python/Rust/host runtime.

## Capability comparison

| Area | Jarvis-android | OpenJarvis | ChatWork status / decision |
|---|---|---|---|
| Android UI access | AccessibilityService, UI tree and gesture actions | Host/desktop agent tools; not an Android AccessibilityService | ChatWork has an explicit Accessibility disclosure and screen-intent detector, but the inspected Android manifest does not declare a ChatWork AccessibilityService. A native, opt-in service is a real remaining implementation gap. |
| Agent execution | Up to 30 LLM/action iterations | Pluggable simple, orchestrator, ReAct and long-running agents | Keep ChatWork's bounded Kotlin plan/execute/verify loop; do not import an unbounded action loop. |
| Tool model | Large action switch in ActionExecutor | Typed BaseTool + registry | Keep ChatWork's JarvisSkillRegistry and JarvisSkillHandlerRegistry; bind only explicit, capability-checked handlers. |
| Inference | Groq/OpenRouter direct calls; separate Gemini Live path | Common InferenceEngine contract with local and cloud backends | ChatWork now has a native provider contract and Gemini/Groq/Cloudflare protocol adapters. |
| Memory | Conversation history in agent process | SQLite/FTS5, vector and hybrid retrieval backends | Keep ChatWork's device-local SQLite and semantic memory; do not add duplicate stores. |
| Learning / telemetry | Limited status/logging | SQLite traces and trace-driven routing policies | ChatWork has opt-in metadata-only SQLite traces and bounded analytics. No prompt, screen, audio or action-input logging. |
| Device resource management | Android app/runtime | Hardware-aware engine selection and cost/energy metrics | Adapt only Android-appropriate RAM/thermal admission and inference arbitration. Do not bundle host services. |

## Security findings from Jarvis-android source review

These are reasons **not** to copy its implementation unchanged:

1. `AgentLlmEngine` serializes the current Accessibility UI tree into `userMessage` and sends it through `GroqApiClient.agentChat`. That conflicts with ChatWork's local-only handling of screen-derived evidence.
2. The agent loop accepts `status == "done"` before a separate independent verification step. ChatWork must keep verification as a required executor result before reporting completion.
3. `ActionExecutor` includes coordinate taps and fallback typing into the first editable node when the requested node ID is missing. This can target the wrong control or recipient; ChatWork must require exact target resolution and re-check the screen before sensitive typing or sending.
4. The manifest requests broad capabilities including SMS, call handling, all-files access, secure settings, device administration and Shizuku. These are not needed for a basic screen reader and must not be imported as a blanket permission set.
5. The floating-bubble service owns microphone capture and a hard-coded wake-word list. ChatWork's microphone must remain user-enabled, foreground-notified, and governed by its editable wake-word setting.

## Safe patterns to adapt independently

- Bounded UI-tree extraction: cap traversal depth, node count and text length; omit password/sensitive nodes and avoid logging snapshots.
- Fresh-screen validation: resolve targets against the latest tree immediately before acting; reject stale node IDs and ambiguous matches.
- Action result contract: distinguish dispatch accepted, asynchronous gesture completion and independently verified state change.
- Explicit task state and cancellation: stop before the next action after cancellation or deadline; never retry uncertain side effects.
- Provider abstraction and health checks: use the already-added ChatWork inference contract; credentials saved must not imply provider readiness.
- Hardware-aware routing: check available memory and thermal pressure before loading local models; serialize heavyweight model sessions.

## ChatWork integration status

Already present on the reviewed PR head:
- `JarvisAgentLoop`: bounded planning, allow-list, capability checks, confirmation, idempotency, cancellation/deadline, independent verification.
- `JarvisSkillRegistry` and `JarvisSkillHandlerRegistry`: explicit skill metadata and handler binding.
- `JarvisAccessibilityDisclosure`: affirmative explanation before accessibility capability is enabled.
- `JarvisScreenInspectionIntent`: English, Hindi and Gujarati explicit screen-inspection intent detection.
- `JarvisApiStore` / `JarvisInferenceEngine`: provider routing with local-only screen evidence.
- `JarvisAgentTraceStore`: opt-in metadata-only local traces and bounded analytics.

Still required before claiming full screen control:
1. Implement and declare a native ChatWork AccessibilityService behind the existing disclosure and Android Settings enablement flow.
2. Add on-demand, bounded UI-tree snapshot extraction with sensitive-field exclusion and no cloud transmission.
3. Bind read-only screen-inspection and narrowly scoped action skills to the real service.
4. Add exact-target/stale-tree/ambiguous-target tests and instrumented Android tests.
5. Verify on Android 16 / RMX3999, including OEM background restrictions.

## Verification boundary

This is a source-level audit and integration plan. It does not mean either upstream repository was cloned, that upstream code was copied, that Android Accessibility is already enabled, or that any APK/device test has passed.


## 2026-12-03 Accessibility registration integration
- Registered the existing `.ChatWorkMobileControlService` in `AndroidManifest.xml` with `BIND_ACCESSIBILITY_SERVICE`; did not create a second competing AccessibilityService.
- Added `res/xml/jarvis_accessibility_service.xml` with bounded event types and declared window-content, gesture and screenshot capabilities required by existing methods.
- Added user-visible service label/description resources.
- Added a distribution-policy guard to `onServiceConnected()`: the Play Store flavor disables the service; Direct flavor still requires prior affirmative in-app disclosure and the user must separately enable it in Android settings.
- Removed the temporary duplicate `JarvisAccessibilityService.kt` implementation.
- Static source checks confirm manifest registration points to the existing service and both distribution/disclosure guards remain present. No Android build or physical-device verification is available yet.
