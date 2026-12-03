package com.worklyindia.aivoice

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.sqrt

/**
 * Local vector memory backed by embeddings supplied by the configured on-device
 * or approved embedding provider. This class never invents embeddings: callers
 * must provide a real vector and explicit user consent before storing content.
 */
class JarvisEmbeddingMemoryStore(context: Context) {
    data class Match(val id: String, val content: String, val similarity: Float, val createdAt: Long)
    private data class Record(val id: String, val content: String, val vector: FloatArray, val createdAt: Long)

    private val lock = Any()
    private val file = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
    private val records = linkedMapOf<String, Record>()

    init { synchronized(lock) { load() } }

    /** Store a user-approved memory and its actual model-generated embedding. */
    fun remember(content: String, embedding: FloatArray, explicitConsent: Boolean): String = synchronized(lock) {
        require(explicitConsent) { "Explicit user consent is required to save semantic memory." }
        val safeContent = content.trim()
        require(safeContent.isNotEmpty() && safeContent.length <= MAX_CONTENT_CHARS)
        require(JarvisAdvancedCorePolicy.isMemoryContentAllowed(safeContent)) {
            "Credentials, authentication codes and payment-card data cannot be saved as JARVIS memory."
        }
        validateVector(embedding)
        val id = java.util.UUID.randomUUID().toString()
        records[id] = Record(id, safeContent, embedding.copyOf(), System.currentTimeMillis())
        while (records.size > MAX_RECORDS) {
            val oldest = records.values.minByOrNull { it.createdAt } ?: break
            records.remove(oldest.id)
        }
        persist()
        id
    }

    /** Query using the same embedding model/version used to encode stored memories. */
    fun search(queryEmbedding: FloatArray, limit: Int = 5): List<Match> = synchronized(lock) {
        validateVector(queryEmbedding)
        require(limit in 1..20)
        records.values.asSequence()
            .filter { it.vector.size == queryEmbedding.size }
            .map { record ->
                Match(record.id, record.content, cosine(record.vector, queryEmbedding), record.createdAt)
            }
            .sortedByDescending { it.similarity }
            .take(limit)
            .toList()
    }

    fun forget(id: String): Boolean = synchronized(lock) {
        val removed = records.remove(id) != null
        if (removed) persist()
        removed
    }

    fun clear() = synchronized(lock) {
        records.clear()
        file.delete()
    }

    private fun validateVector(vector: FloatArray) {
        require(vector.size in 8..MAX_DIMENSIONS) { "Embedding dimension is outside supported bounds." }
        require(vector.all { it.isFinite() }) { "Embedding contains non-finite values." }
        require(vector.any { it != 0f }) { "Embedding cannot be a zero vector." }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i].toDouble()
            normA += a[i].toDouble() * a[i].toDouble()
            normB += b[i].toDouble() * b[i].toDouble()
        }
        if (normA <= 0.0 || normB <= 0.0) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).toFloat().coerceIn(-1f, 1f)
    }

    private fun persist() {
        val array = JSONArray()
        records.values.forEach { record ->
            val vector = JSONArray()
            record.vector.forEach { vector.put(it.toDouble()) }
            array.put(JSONObject()
                .put("id", record.id)
                .put("content", record.content)
                .put("embedding", vector)
                .put("createdAt", record.createdAt))
        }
        val bytes = array.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Semantic memory store exceeded its size limit." }
        var output: FileOutputStream? = null
        try {
            output = file.startWrite()
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
        } catch (error: Exception) {
            output?.let(file::failWrite)
            throw IllegalStateException("Could not persist semantic memory.", error)
        }
    }

    private fun load() {
        if (!file.baseFile.exists()) return
        val bytes = FileInputStream(file.baseFile).use { it.readBytes() }
        require(bytes.size <= MAX_BYTES) { "Stored semantic memory is too large." }
        val array = JSONArray(String(bytes, Charsets.UTF_8))
        require(array.length() <= MAX_RECORDS) { "Stored semantic memory has too many records." }
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val id = item.getString("id")
            require(id.length <= 64 && id !in records)
            val content = item.getString("content")
            require(content.isNotBlank() && content.length <= MAX_CONTENT_CHARS)
            val jsonVector = item.getJSONArray("embedding")
            require(jsonVector.length() in 8..MAX_DIMENSIONS)
            val vector = FloatArray(jsonVector.length()) { index -> jsonVector.getDouble(index).toFloat() }
            validateVector(vector)
            val createdAt = item.getLong("createdAt")
            require(createdAt > 0L)
            records[id] = Record(id, content, vector, createdAt)
        }
    }

    private companion object {
        const val FILE_NAME = "jarvis-semantic-memory-v1.json"
        const val MAX_RECORDS = 500
        const val MAX_CONTENT_CHARS = 2_000
        const val MAX_DIMENSIONS = 4_096
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
