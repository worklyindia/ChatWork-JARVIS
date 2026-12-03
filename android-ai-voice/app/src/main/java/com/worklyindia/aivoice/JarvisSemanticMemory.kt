package com.worklyindia.aivoice

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** A genuine local embedding provider. Implementations must return model-produced vectors. */
/** Shared validation for model-produced embeddings and their unit tests. */
internal fun normalizeJarvisEmbedding(input: FloatArray): FloatArray {
    require(input.isNotEmpty() && input.size <= 2_048) { "Embedding dimensions are invalid." }
    require(input.all { it.isFinite() }) { "Embedding contains non-finite values." }
    val norm = sqrt(input.sumOf { it.toDouble() * it.toDouble() }).toFloat()
    require(norm > 1e-8f && norm.isFinite()) { "Embedding vector has zero or invalid magnitude." }
    return FloatArray(input.size) { input[it] / norm }
}

fun interface JarvisLocalEmbedder {
    fun embed(text: String): FloatArray
    fun embedQuery(text: String): FloatArray = embed(text)
}

data class JarvisSemanticHit(val id: String, val source: String, val text: String, val score: Float)

/**
 * Bounded SQLite vector index. Float vectors are stored as compact binary blobs rather
 * than JSON/SharedPreferences, avoiding large synchronous XML writes on the UI thread.
 * All source text and embeddings stay in app-private database files.
 */
class JarvisSemanticMemory(
    context: Context,
    private val embedder: JarvisLocalEmbedder? = null,
    namespace: String = "documents"
) {
    private val databaseFile: File
    private val lock = Any()

    init {
        require(namespace.matches(Regex("[a-zA-Z0-9_-]{1,48}"))) { "Invalid semantic index namespace." }
        databaseFile = context.applicationContext.getDatabasePath("jarvis_semantic_$namespace.db")
        databaseFile.parentFile?.mkdirs()
        openDatabase().use { db ->
            db.execSQL("""CREATE TABLE IF NOT EXISTS vectors (
                id TEXT PRIMARY KEY NOT NULL,
                source TEXT NOT NULL,
                body TEXT NOT NULL,
                vector BLOB NOT NULL,
                dimensions INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_vectors_source ON vectors(source)")
            migrateLegacyPreferences(context.applicationContext, db, namespace)
        }
    }

    private fun migrateLegacyPreferences(context: Context, db: SQLiteDatabase, namespace: String) {
        val prefs = context.getSharedPreferences("jarvis_semantic_memory:$namespace", Context.MODE_PRIVATE)
        if (prefs.getBoolean("sqlite_migrated_v1", false)) return
        val legacy = runCatching { JSONArray(prefs.getString("vectors_v1", "[]")) }.getOrElse { JSONArray() }
        db.beginTransaction()
        try {
            for (index in 0 until legacy.length()) {
                val item = legacy.optJSONObject(index) ?: continue
                val values = item.optJSONArray("vector") ?: continue
                if (values.length() !in 1..2_048) continue
                val vector = FloatArray(values.length()) { values.optDouble(it).toFloat() }
                if (vector.any { !it.isFinite() }) continue
                val id = item.optString("id")
                val source = item.optString("source")
                val body = item.optString("text")
                if (id.isBlank() || source.isBlank() || body.isBlank()) continue
                db.execSQL(
                    "INSERT OR IGNORE INTO vectors(id,source,body,vector,dimensions,updated_at) VALUES(?,?,?,?,?,?)",
                    arrayOf(id, source, body.take(4_000), encode(vector), vector.size, System.currentTimeMillis())
                )
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        check(prefs.edit().putBoolean("sqlite_migrated_v1", true).remove("vectors_v1").commit()) {
            "Could not complete semantic vector migration."
        }
    }

    fun upsert(id: String, source: String, text: String) = synchronized(lock) {
        require(id.isNotBlank() && id.length <= 160)
        require(source.isNotBlank() && source.length <= 180)
        require(text.isNotBlank() && text.length <= 4_000)
        val vector = normalize(requireNotNull(embedder) { "A real local embedder is required to index vectors." }.embed(text))
        val db = openDatabase()
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO vectors(id,source,body,vector,dimensions,updated_at) VALUES(?,?,?,?,?,?)",
                arrayOf(id, source, text, encode(vector), vector.size, System.currentTimeMillis())
            )
            db.execSQL("""DELETE FROM vectors WHERE id IN (
                SELECT id FROM vectors ORDER BY updated_at DESC LIMIT -1 OFFSET ?
            )""", arrayOf(MAX_ITEMS))
        } finally { db.close() }
    }

    fun search(query: String, limit: Int = 5): List<JarvisSemanticHit> = synchronized(lock) {
        if (query.isBlank() || limit <= 0) return@synchronized emptyList()
        val queryVector = normalize(requireNotNull(embedder) { "A real local embedder is required to search vectors." }.embedQuery(query))
        val db = openDatabase()
        try {
            val hits = mutableListOf<JarvisSemanticHit>()
            db.rawQuery("SELECT id,source,body,vector,dimensions FROM vectors", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val dimensions = cursor.getInt(4)
                    if (dimensions != queryVector.size || dimensions !in 1..MAX_DIMENSIONS) continue
                    val vector = decode(cursor.getBlob(3), dimensions) ?: continue
                    val score = cosine(queryVector, vector)
                    if (score > 0f) hits += JarvisSemanticHit(
                        cursor.getString(0), cursor.getString(1), cursor.getString(2), score
                    )
                }
            }
            hits.sortedByDescending { it.score }.take(limit)
        } finally { db.close() }
    }

    fun contains(id: String): Boolean = synchronized(lock) {
        val db = openDatabase()
        try {
            db.rawQuery("SELECT 1 FROM vectors WHERE id=? LIMIT 1", arrayOf(id)).use { it.moveToFirst() }
        } finally { db.close() }
    }

    fun retainIds(validIds: Set<String>): Int = synchronized(lock) {
        val db = openDatabase()
        var removed = 0
        try {
            db.beginTransaction()
            val stale = mutableListOf<String>()
            db.rawQuery("SELECT id FROM vectors", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    if (id !in validIds) stale += id
                }
            }
            stale.forEach { db.delete("vectors", "id=?", arrayOf(it)); removed++ }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            db.close()
        }
        removed
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val db = openDatabase()
        try { db.delete("vectors", "id=?", arrayOf(id)) > 0 }
        finally { db.close() }
    }

    private fun openDatabase(): SQLiteDatabase =
        SQLiteDatabase.openOrCreateDatabase(databaseFile, null)

    private fun encode(values: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    private fun decode(bytes: ByteArray, dimensions: Int): FloatArray? {
        if (bytes.size != dimensions * 4) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(dimensions) { buffer.float }.takeIf { values -> values.all { it.isFinite() } }
    }

    private fun normalize(input: FloatArray): FloatArray = normalizeJarvisEmbedding(input)

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        return a.indices.sumOf { a[it].toDouble() * b[it].toDouble() }.toFloat()
    }

    companion object {
        private const val MAX_ITEMS = 500
        private const val MAX_DIMENSIONS = 2_048
    }
}
