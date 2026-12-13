package com.worklyindia.aivoice

import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.security.MessageDigest

/**
 * Fuses real on-device E5 vectors with the existing lexical ranker.
 * Indexing is incremental (at most 24 new chunks per query) to protect mobile RAM
 * and latency. If the model is absent or memory is low, callers keep lexical RAG.
 */
object JarvisSemanticRuntime {
    private const val MAX_INDEXED_CHUNKS = 500
    private const val INDEX_BATCH = 24
    @Volatile private var embedder: JarvisE5OnnxEmbedder? = null
    @Volatile private var embeddingLeaseHeld = false

    fun isLoaded(): Boolean = embedder != null

    /** Hold the shared RAM lease for the full resident lifetime of the E5 session. */
    @Synchronized
    private fun getOrLoadEmbedder(context: Context): JarvisE5OnnxEmbedder {
        embedder?.let { active ->
            val budgetFailure = JarvisRuntimeArbiter.embeddingBudgetFailure(context)
            if (budgetFailure != null) {
                close()
                throw IllegalStateException(budgetFailure)
            }
            return active
        }
        check(JarvisRuntimeArbiter.acquireEmbedding(context)) {
            JarvisRuntimeArbiter.embeddingBudgetFailure(context)
                ?: "E5 semantic inference is waiting for the shared device memory budget."
        }
        embeddingLeaseHeld = true
        return try {
            JarvisE5OnnxEmbedder(context).also { embedder = it }
        } catch (failure: Throwable) {
            embeddingLeaseHeld = false
            JarvisRuntimeArbiter.releaseEmbedding()
            throw failure
        }
    }

    /**
     * Avoid loading/running the extra E5 model while Android reports severe
     * thermal pressure. Callers retain the lexical-memory fallback.
     */
    private fun isThermalPressureHigh(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching {
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        }.getOrDefault(false)
    }

    @Synchronized
    fun rank(
        context: Context,
        query: String,
        chunks: List<JarvisKnowledgeChunk>,
        limit: Int,
        namespace: String = "documents"
    ): List<JarvisRankedChunk>? {
        if (isThermalPressureHigh(context)) { JarvisSemanticDiagnostics.fallback(context, "Thermal pressure is high"); return null }
        if (!JarvisSemanticModelManager.isInstalled(context)) { JarvisSemanticDiagnostics.fallback(context, "E5 assets are not installed or verified"); return null }
        if (query.isBlank() || chunks.isEmpty()) { JarvisSemanticDiagnostics.fallback(context, "Query or memory collection is empty"); return null }
        val model = try {
            getOrLoadEmbedder(context)
        } catch (failure: Exception) {
            JarvisSemanticDiagnostics.fallback(context, failure.message ?: "E5 model could not load")
            return null
        } catch (_: OutOfMemoryError) {
            JarvisSemanticDiagnostics.fallback(context, "Insufficient RAM to load E5")
            close()
            return null
        }
        val searchStartedAt = System.nanoTime()
        return try {
            val store = JarvisSemanticMemory(context, model, namespace)
            val eligible = chunks.take(MAX_INDEXED_CHUNKS)
            val validIds = eligible.map(::chunkId).toSet()
            store.retainIds(validIds)
            var indexed = 0
            for (chunk in eligible) {
                val id = chunkId(chunk)
                if (!store.contains(id)) {
                    store.upsert(id, chunk.source, chunk.text)
                    indexed++
                    if (indexed >= INDEX_BATCH) break
                }
            }
            JarvisSemanticDiagnostics.indexed(context, indexed)
            val lookup = eligible.associateBy(::chunkId)
            val hits = store.search(query, (limit * 3).coerceAtLeast(limit))
                .mapNotNull { hit -> lookup[hit.id]?.let { JarvisRankedChunk(it, hit.score.toDouble()) } }
                .take(limit)
            JarvisSemanticDiagnostics.search(context, hits.size, (System.nanoTime() - searchStartedAt) / 1_000_000L)
            hits
        } catch (failure: Exception) {
            JarvisSemanticDiagnostics.fallback(context, failure.message ?: "E5 semantic search failed")
            null
        } catch (_: OutOfMemoryError) {
            JarvisSemanticDiagnostics.fallback(context, "Insufficient RAM during E5 search")
            close()
            null
        }
    }


    @Synchronized
    fun indexAll(context: Context, chunks: List<JarvisKnowledgeChunk>, namespace: String): Int? {
        if (chunks.isEmpty()) {
            JarvisSemanticMemory(context, namespace = namespace).retainIds(emptySet())
            return 0
        }
        if (isThermalPressureHigh(context)) { JarvisSemanticDiagnostics.fallback(context, "Indexing paused: thermal pressure is high"); return null }
        if (!JarvisSemanticModelManager.isInstalled(context)) { JarvisSemanticDiagnostics.fallback(context, "Indexing paused: E5 assets are not installed or verified"); return null }
        if (OfflineAiEngine().isLoaded) { JarvisSemanticDiagnostics.fallback(context, "Indexing paused while local Qwen is loaded"); return null }
        val model = try {
            getOrLoadEmbedder(context)
        } catch (failure: Exception) {
            JarvisSemanticDiagnostics.fallback(context, failure.message ?: "E5 model could not load for indexing")
            return null
        } catch (_: OutOfMemoryError) {
            JarvisSemanticDiagnostics.fallback(context, "Indexing paused: insufficient RAM")
            close()
            return null
        }
        return try {
            val eligible = chunks.take(MAX_INDEXED_CHUNKS)
            val store = JarvisSemanticMemory(context, model, namespace)
            store.retainIds(eligible.map(::chunkId).toSet())
            var indexed = 0
            for (chunk in eligible) {
                val id = chunkId(chunk)
                if (!store.contains(id)) {
                    store.upsert(id, chunk.source, chunk.text)
                    indexed++
                }
            }
            JarvisSemanticDiagnostics.indexed(context, indexed)
            indexed
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            close()
            null
        }
    }

    /**
     * Persist a user-approved personal memory using the real local multilingual
     * E5 model and the existing SQLite vector index. No remote embedding call
     * is made. The caller must obtain explicit consent before invoking this.
     */
    @Synchronized
    fun rememberApprovedText(context: Context, content: String, explicitConsent: Boolean): String? {
        require(explicitConsent) { "Explicit user consent is required to save a personal memory." }
        val safe = content.trim()
        require(safe.isNotEmpty() && safe.length <= 2_000) { "Memory text is empty or too long." }
        if (isThermalPressureHigh(context) || OfflineAiEngine().isLoaded ||
            !JarvisSemanticModelManager.isInstalled(context)
        ) return null
        val model = try {
            getOrLoadEmbedder(context)
        } catch (_: Exception) {
            return null
        } catch (_: OutOfMemoryError) {
            close()
            return null
        }
        return try {
            val id = java.util.UUID.randomUUID().toString()
            JarvisSemanticMemory(context, model, "saved_memories")
                .upsert(id, "user-approved-memory", safe)
            id
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            close()
            null
        }
    }

    /** Retrieve actual E5 nearest-neighbour memories; null means model unavailable. */
    @Synchronized
    fun searchApprovedMemories(context: Context, query: String, limit: Int = 5): List<JarvisSemanticHit>? {
        require(query.isNotBlank() && query.length <= 2_000)
        require(limit in 1..20)
        if (isThermalPressureHigh(context)) { JarvisSemanticDiagnostics.fallback(context, "Approved-memory search paused: thermal pressure is high"); return null }
        if (OfflineAiEngine().isLoaded) { JarvisSemanticDiagnostics.fallback(context, "Approved-memory search paused while local Qwen is loaded"); return null }
        if (!JarvisSemanticModelManager.isInstalled(context)) { JarvisSemanticDiagnostics.fallback(context, "Approved-memory search paused: E5 assets are not installed"); return null }
        val model = try {
            getOrLoadEmbedder(context)
        } catch (failure: Exception) {
            JarvisSemanticDiagnostics.fallback(context, failure.message ?: "E5 model could not load for approved-memory search")
            return null
        } catch (_: OutOfMemoryError) {
            JarvisSemanticDiagnostics.fallback(context, "Approved-memory search paused: insufficient RAM")
            close()
            return null
        }
        val startedAt = System.nanoTime()
        return try {
            val hits = JarvisSemanticMemory(context, model, "saved_memories").search(query, limit)
                .filter { it.source == "user-approved-memory" }
            JarvisSemanticDiagnostics.search(context, hits.size, (System.nanoTime() - startedAt) / 1_000_000L)
            hits
        } catch (failure: Exception) {
            JarvisSemanticDiagnostics.fallback(context, failure.message ?: "Approved-memory semantic search failed")
            null
        } catch (_: OutOfMemoryError) {
            JarvisSemanticDiagnostics.fallback(context, "Approved-memory search failed: insufficient RAM")
            close()
            null
        }
    }

    /** Delete one explicitly identified personal-memory vector. */
    fun forgetApprovedMemory(context: Context, id: String): Boolean {
        require(id.matches(Regex("[A-Fa-f0-9-]{36}"))) { "Invalid memory identifier." }
        return JarvisSemanticMemory(context, namespace = "saved_memories").delete(id)
    }

    fun rankTexts(context: Context, query: String, items: List<String>, limit: Int = 8): List<String>? {
        if (items.isEmpty()) {
            JarvisSemanticMemory(context, namespace = "personal_memory_search").retainIds(emptySet())
            return emptyList()
        }
        val chunks = items.takeLast(MAX_INDEXED_CHUNKS).mapIndexed { index, value -> JarvisKnowledgeChunk("Saved JARVIS memory", index + 1, value) }
        val semantic = rank(context, query, chunks, limit * 2, namespace = "personal_memory_search") ?: run {
            JarvisSemanticDiagnostics.fallback(context, "E5 unavailable; lexical memory retrieval selected")
            return null
        }
        val lexical = JarvisKnowledgeRetrieval.rank(query, chunks, limit * 2)
        val lexicalScores = lexical.associate { chunkId(it.chunk) to it.score }
        val maxLexical = lexical.maxOfOrNull { it.score }?.takeIf { it > 0.0 } ?: 1.0
        val semanticScores = semantic.associate { chunkId(it.chunk) to it.score }
        val byId = (lexical + semantic).associateBy { chunkId(it.chunk) }
        return byId.values.map { item ->
            val id = chunkId(item.chunk)
            val lexicalScore = (lexicalScores[id] ?: 0.0) / maxLexical
            val semanticScore = (semanticScores[id] ?: 0.0).coerceIn(0.0, 1.0)
            item.chunk to (lexicalScore * 0.35 + semanticScore * 0.65)
        }.sortedByDescending { it.second }.take(limit).map { it.first.text }
    }

    @Synchronized
    fun close() {
        runCatching { embedder?.close() }
        embedder = null
        if (embeddingLeaseHeld) {
            embeddingLeaseHeld = false
            JarvisRuntimeArbiter.releaseEmbedding()
        }
    }

    private fun chunkId(chunk: JarvisKnowledgeChunk): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${chunk.source}\u0000${chunk.text}".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
