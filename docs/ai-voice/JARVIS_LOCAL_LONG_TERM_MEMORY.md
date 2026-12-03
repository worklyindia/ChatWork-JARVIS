# JARVIS local long-term memory

## Storage and retrieval responsibilities

- Android personal facts and preferences are stored in the app-private SQLite database `jarvis_personal_memory.db`. This database is the source of truth for the original memory text and profile name.
- `JarvisPersonalMemoryStore` performs local CRUD, normalized deduplication, bounded retention, and one-time migration from the former `chatwork_user_memory` SharedPreferences store. Legacy copies are removed only after the SQLite migration transaction commits.
- The separate `jarvis_semantic_personal_memory_search.db` SQLite index stores E5-generated vectors and text chunks for retrieval. It is a rebuildable index, not the authoritative personal-memory store.
- Multilingual E5 Small ONNX runs locally. It uses `query:` and `passage:` prefixes, masked mean pooling, and normalized vectors. The retrieval path fuses semantic similarity with lexical ranking.
- When E5 assets are missing, Qwen owns the local inference budget, RAM is low, or thermal pressure is severe, JARVIS falls back to lexical retrieval rather than claiming semantic search succeeded.
- Indexing is bounded to the 500 most recent personal memories. Background indexing is scheduled by WorkManager; a query can also index a small bounded batch.

## Memory maintenance and deletion policy

- Explicit voice requests can save or remove memories. Duplicate saves update the existing row rather than creating another copy.
- AI maintenance may add, correct, and deduplicate memories. AI deletion remains denied unless the caller supplies explicit user approval for the exact target.
- Clearing all memories requires a separate confirmation phrase. The SQLite records and saved profile name are cleared only after confirmation.
- Deleting an assistant response or chat turn does not delete rows from the personal-memory database.

## PC storage

- The PC companion stores that PC's memories in `~/.workly-jarvis/memory.sqlite3` using SQLite.
- PC memory is isolated to that host. Android and PC databases are not automatically synchronized.
- The PC companion does not use Android's E5 ONNX model; its recall path currently uses bounded local SQLite keyword matching.

## Diagnostics and limits

- The E5 diagnostics panel reports model asset verification, ONNX session state, embedding counts/dimensions, semantic searches/hits, indexed vector counts, fallback counts/reasons, and inference latency. It does not record memory text, prompts, or vectors.
- SQLite persists across ordinary app restarts and app updates. Android uninstall, clearing ChatWork app data, device loss, or storage corruption can still remove local-only memories. Export/restore backup is a separate future safeguard and is not implied by local SQLite persistence.
- CI compilation/unit tests and real-device retrieval/thermal/RAM behavior must be checked independently. A successful build alone does not prove E5 retrieval quality or RMX3999 performance.
## Advanced JARVIS autonomy and learning safeguards

The advanced core now has a deterministic task classifier and adaptive model-tier policy:
- Routine conversation prefers the selected local Qwen model when the runtime budget permits; otherwise it uses the configured cloud order.
- Complex reasoning and freshness-sensitive research prefer configured cloud reasoning routes while preserving the user's provider ordering and explicit local-fallback priority.
- Device actions remain constrained by the registered skill catalog, live permission/capability checks, confirmation gates, and independent verification.
- The local Qwen text model is never treated as a vision model. Offline visual work is limited to on-device OCR/text extraction; full image reasoning requires a configured vision-capable route.
- Runtime routing checks available RAM and severe thermal pressure. The Qwen model manager still performs its own model-specific RAM/file validation before loading.

Verified self-improvement is opt-in and disabled on fresh installs. When enabled, only aggregate success counters are retained after the action diagnostics classify an independently verified result. Command and result text are evaluated transiently and are not stored by the learning counter. Sensitive requests, credential-like text, and unverified outcomes are ignored. User-entered corrections remain separately editable local guidance.

The voice service delegates runtime failures to the self-healing policy. It releases reclaimable semantic/local-model resources for memory pressure, reports a classified recovery message, and pauses a running task journal rather than replaying an uncertain action. This does not guarantee Android will keep the microphone service alive; foreground-service policy, user permissions, OEM battery management and device testing still apply.

The PC companion is a separate local agent. Its cross-platform unit suite runs on Windows, Linux and macOS. A passing PC suite does not prove a PC is connected to a particular phone or that a real-world PC action succeeded; live connection and action verification remain necessary.

## Verification boundary

CI build/test success is necessary but not sufficient. Real RMX3999 Android 16 tests are still required for microphone/background lifecycle, local Qwen memory pressure, E5 indexing/retrieval, notification delivery, accessibility/OCR, and end-to-end phone/PC workflows. Never label a feature production-verified solely because its code exists or a CI workflow is queued.
