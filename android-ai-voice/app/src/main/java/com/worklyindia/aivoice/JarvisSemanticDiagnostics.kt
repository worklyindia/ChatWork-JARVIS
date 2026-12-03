package com.worklyindia.aivoice

import android.content.Context

/**
 * Device-local, content-free diagnostics for the E5 semantic memory pipeline.
 * Never stores prompts, memory text, vectors, or personal data.
 */
object JarvisSemanticDiagnostics {
    private const val PREFS = "jarvis_semantic_diagnostics"
    private const val KEY_LOADS = "loads"
    private const val KEY_PASSAGES = "passage_embeddings"
    private const val KEY_QUERIES = "query_embeddings"
    private const val KEY_SEARCHES = "semantic_searches"
    private const val KEY_HITS = "semantic_hits"
    private const val KEY_INDEXED = "indexed_vectors"
    private const val KEY_FALLBACKS = "fallbacks"
    private const val KEY_LAST_EVENT = "last_event"
    private const val KEY_LAST_REASON = "last_reason"
    private const val KEY_LAST_LATENCY = "last_latency_ms"
    private const val KEY_DIMENSIONS = "dimensions"
    private const val KEY_LAST_USED = "last_used_at"

    fun modelLoaded(context: Context) {
        val p = prefs(context)
        p.edit().putInt(KEY_LOADS, p.getInt(KEY_LOADS, 0) + 1)
            .putString(KEY_LAST_EVENT, "E5 ONNX session loaded")
            .putString(KEY_LAST_REASON, "").apply()
    }

    fun embedding(context: Context, query: Boolean, dimensions: Int, latencyMs: Long) {
        val p = prefs(context)
        val key = if (query) KEY_QUERIES else KEY_PASSAGES
        p.edit().putInt(key, p.getInt(key, 0) + 1)
            .putInt(KEY_DIMENSIONS, dimensions)
            .putLong(KEY_LAST_LATENCY, latencyMs)
            .putLong(KEY_LAST_USED, System.currentTimeMillis())
            .putString(KEY_LAST_EVENT, if (query) "E5 query embedding generated" else "E5 passage embedding generated")
            .putString(KEY_LAST_REASON, "").apply()
    }

    fun search(context: Context, hits: Int, latencyMs: Long) {
        val p = prefs(context)
        p.edit().putInt(KEY_SEARCHES, p.getInt(KEY_SEARCHES, 0) + 1)
            .putInt(KEY_HITS, p.getInt(KEY_HITS, 0) + hits)
            .putLong(KEY_LAST_LATENCY, latencyMs)
            .putLong(KEY_LAST_USED, System.currentTimeMillis())
            .putString(KEY_LAST_EVENT, "E5 semantic search completed ($hits hits)")
            .putString(KEY_LAST_REASON, "").apply()
    }

    fun indexed(context: Context, count: Int) {
        if (count <= 0) return
        val p = prefs(context)
        p.edit().putInt(KEY_INDEXED, p.getInt(KEY_INDEXED, 0) + count)
            .putString(KEY_LAST_EVENT, "E5 indexed $count local chunks").apply()
    }

    fun fallback(context: Context, reason: String) {
        val p = prefs(context)
        p.edit().putInt(KEY_FALLBACKS, p.getInt(KEY_FALLBACKS, 0) + 1)
            .putString(KEY_LAST_EVENT, "Lexical fallback used")
            .putString(KEY_LAST_REASON, reason.take(240)).apply()
    }

    fun report(context: Context): String {
        val p = prefs(context)
        val installed = JarvisSemanticModelManager.isInstalled(context)
        val loaded = JarvisSemanticRuntime.isLoaded()
        val lastUsed = p.getLong(KEY_LAST_USED, 0L).takeIf { it > 0L }
        return buildString {
            appendLine("Model assets: " + if (installed) "Downloaded and SHA-256 verified" else "Not installed / verification failed")
            appendLine("ONNX session: " + if (loaded) "Loaded in this app process" else "Not currently loaded")
            appendLine("Model load count: " + p.getInt(KEY_LOADS, 0))
            appendLine("Passage embeddings: " + p.getInt(KEY_PASSAGES, 0))
            appendLine("Query embeddings: " + p.getInt(KEY_QUERIES, 0))
            appendLine("Embedding dimensions: " + p.getInt(KEY_DIMENSIONS, 0).takeIf { it > 0 }?.toString().orEmpty().ifBlank { "Not measured yet" })
            appendLine("Semantic searches: " + p.getInt(KEY_SEARCHES, 0))
            appendLine("Total semantic hits: " + p.getInt(KEY_HITS, 0))
            appendLine("Indexed vectors this install: " + p.getInt(KEY_INDEXED, 0))
            appendLine("Lexical fallbacks: " + p.getInt(KEY_FALLBACKS, 0))
            appendLine("Last event: " + (p.getString(KEY_LAST_EVENT, "No E5 activity recorded") ?: "No E5 activity recorded"))
            appendLine("Last fallback reason: " + (p.getString(KEY_LAST_REASON, "")?.ifBlank { "None recorded" } ?: "None recorded"))
            appendLine("Last inference latency: " + p.getLong(KEY_LAST_LATENCY, 0L).takeIf { it > 0L }?.let { "$it ms" }.orEmpty().ifBlank { "Not measured" })
            appendLine("Last E5 use: " + (lastUsed?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "Never"))
            appendLine()
            append("Diagnostics stay on this phone. Prompts, saved memory text, and embeddings are not recorded.")
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
