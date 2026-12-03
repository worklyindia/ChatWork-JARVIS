package com.worklyindia.aivoice

import android.app.ActivityManager
import android.content.Context
import android.net.Network
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer
import java.security.MessageDigest
import kotlin.math.sqrt

/**
 * Offline multilingual E5-small embedder.
 *
 * Model and tokenizer files are installed explicitly by the user. No user text is sent
 * over the network. Query/passage prefixes and masked mean pooling follow E5 usage.
 */
internal fun buildE5InputIds(sentencePieceIds: IntArray, maxTokens: Int = 512): LongArray {
    require(maxTokens >= 2) { "E5 input length must allow BOS and EOS tokens." }
    require(sentencePieceIds.isNotEmpty()) { "SentencePiece returned no E5 tokens." }
    val bounded = sentencePieceIds.take(maxTokens - 2)
    return (listOf(0) + bounded + 2).map { it.toLong() }.toLongArray()
}

class JarvisE5OnnxEmbedder(
    context: Context,
    private val minimumAvailableRamBytes: Long = 1_500_000_000L
) : JarvisLocalEmbedder, AutoCloseable {
    private val appContext = context.applicationContext
    private val modelFile = JarvisSemanticModelManager.modelFile(appContext)
    private val sentencePieceFile = JarvisSemanticModelManager.sentencePieceFile(appContext)
    private val environment: OrtEnvironment
    private val session: OrtSession

    init {
        require(modelFile.isFile && sentencePieceFile.isFile) { "Download the on-device semantic model and SentencePiece tokenizer first." }
        check(!OfflineAiEngine().isLoaded) {
            "Semantic search is paused while the local Qwen model is loaded. Unload Qwen first to protect device RAM."
        }
        val memory = ActivityManager.MemoryInfo()
        (appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        require(memory.availMem >= minimumAvailableRamBytes) {
            "Semantic model paused to protect RAM. Need at least ${minimumAvailableRamBytes / 1_000_000_000.0} GB free."
        }
        check(JarvisRuntimeArbiter.acquireEmbedding(appContext)) {
            JarvisRuntimeArbiter.embeddingBudgetFailure(appContext)
                ?: "Another local model currently owns the inference memory budget."
        }
        val createdEnvironment = try {
            OrtEnvironment.getEnvironment()
        } catch (failure: Throwable) {
            JarvisRuntimeArbiter.releaseEmbedding()
            throw failure
        }
        environment = createdEnvironment
        val options = try {
            OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setInterOpNumThreads(1)
            }
        } catch (failure: Throwable) {
            JarvisRuntimeArbiter.releaseEmbedding()
            throw failure
        }
        val createdSession = try {
            environment.createSession(modelFile.absolutePath, options)
        } catch (failure: Throwable) {
            JarvisRuntimeArbiter.releaseEmbedding()
            throw failure
        } finally {
            options.close()
        }
        session = createdSession
        JarvisSemanticDiagnostics.modelLoaded(appContext)
    }

    override fun embed(text: String): FloatArray = embedPrefixed("passage: ", text)

    override fun embedQuery(text: String): FloatArray = embedPrefixed("query: ", text)

    private fun embedPrefixed(prefix: String, text: String): FloatArray {
        val startedAt = System.nanoTime()
        require(text.isNotBlank()) { "Embedding text cannot be blank." }
        val pieces = NativeSentencePiece.encode(sentencePieceFile.absolutePath, prefix + text.take(6_000))
        // XLM-RoBERTa special token IDs: <s>=0, <pad>=1, </s>=2.
        val ids = buildE5InputIds(pieces)
        val mask = LongArray(ids.size) { 1L }
        require(ids.isNotEmpty() && ids.size == mask.size) { "Tokenizer returned invalid input." }
        val shape = longArrayOf(1L, ids.size.toLong())
        val tensors = linkedMapOf<String, OnnxTensor>()
        try {
            for (name in session.inputNames) {
                val values = when (name) {
                    "input_ids" -> ids
                    "attention_mask" -> mask
                    "token_type_ids" -> LongArray(ids.size)
                    else -> error("Unsupported E5 ONNX input: $name")
                }
                tensors[name] = OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)
            }
            session.run(tensors).use { result ->
                val outputName = session.outputNames.first()
                val raw = result.get(outputName).orElseThrow().value
                val batch = raw as? Array<*> ?: error("E5 output is not a batch tensor.")
                val sequence = batch.firstOrNull() as? Array<*> ?: error("E5 output sequence is missing.")
                val pooled = FloatArray(384)
                var count = 0
                for (index in sequence.indices) {
                    if (index >= mask.size || mask[index] == 0L) continue
                    val token = sequence[index] as? FloatArray ?: error("E5 output token is not a float vector.")
                    require(token.size == pooled.size) { "Unexpected E5 embedding dimension: ${token.size}" }
                    for (dimension in pooled.indices) pooled[dimension] += token[dimension]
                    count++
                }
                require(count > 0) { "E5 produced no unmasked tokens." }
                for (dimension in pooled.indices) pooled[dimension] /= count.toFloat()
                val norm = sqrt(pooled.sumOf { it.toDouble() * it.toDouble() }).toFloat()
                require(norm > 1e-8f && norm.isFinite()) { "E5 produced an invalid embedding." }
                val embedding = FloatArray(pooled.size) { pooled[it] / norm }
                JarvisSemanticDiagnostics.embedding(appContext, prefix == "query: ", embedding.size, (System.nanoTime() - startedAt) / 1_000_000L)
                return embedding
            }
        } finally {
            tensors.values.forEach { runCatching { it.close() } }
        }
    }

    override fun close() {
        runCatching { session.close() }
        JarvisRuntimeArbiter.releaseEmbedding()
        // OrtEnvironment is process-shared; do not close the singleton.
    }
}

object JarvisSemanticModelManager {
    private const val DIRECTORY = "jarvis-semantic-e5"
    private const val MODEL_NAME = "model.onnx"
    private const val SENTENCEPIECE_NAME = "sentencepiece.bpe.model"
    private const val MODEL_SHA256 = "ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665"
    private const val SENTENCEPIECE_SHA256 = "cfc8146abe2a0488e9e2a0c56de7952f7c11ab059eca145a0a727afce0db2865"
    private const val MODEL_URL = "https://huggingface.co/intfloat/multilingual-e5-small/resolve/fd1525a9fd15316a2d503bf26ab031a61d056e98/onnx/model.onnx"
    private const val SENTENCEPIECE_URL = "https://huggingface.co/intfloat/multilingual-e5-small/resolve/fd1525a9fd15316a2d503bf26ab031a61d056e98/onnx/sentencepiece.bpe.model"

    fun modelFile(context: Context) = File(File(context.filesDir, DIRECTORY), MODEL_NAME)
    fun sentencePieceFile(context: Context) = File(File(context.filesDir, DIRECTORY), SENTENCEPIECE_NAME)
    private fun verifiedMarker(context: Context) = File(File(context.filesDir, DIRECTORY), ".verified")

    fun isInstalled(context: Context): Boolean {
        val marker = verifiedMarker(context)
        return modelFile(context).length() in 450_000_000L..500_000_000L &&
            sentencePieceFile(context).length() in 4_500_000L..6_000_000L &&
            runCatching { marker.readText() == MODEL_SHA256 + "\\n" + SENTENCEPIECE_SHA256 }.getOrDefault(false)
    }

    fun enqueueDownload(context: Context) = JarvisSemanticModelDownloadWorker.enqueue(context)

    internal fun downloadAssets(context: Context, network: Network, progress: (Int) -> Unit = {}) {
        val directory = File(context.filesDir, DIRECTORY).apply { mkdirs() }
        downloadVerified(network, File(directory, MODEL_NAME), MODEL_URL, MODEL_SHA256, 450_000_000L, 500_000_000L) { fraction -> progress((fraction * 80f).toInt()) }
        progress(80)
        downloadVerified(network, File(directory, SENTENCEPIECE_NAME), SENTENCEPIECE_URL, SENTENCEPIECE_SHA256, 4_500_000L, 6_000_000L) { fraction -> progress(80 + (fraction * 20f).toInt()) }
        verifiedMarker(context).writeText(MODEL_SHA256 + "\\n" + SENTENCEPIECE_SHA256)
        progress(100)
    }

    private fun downloadVerified(
        network: Network,
        target: File,
        url: String,
        expectedSha: String,
        minBytes: Long,
        maxBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        if (isValid(target, expectedSha)) { onProgress(1f); return }
        val partial = File(target.parentFile, target.name + ".part")
        partial.delete()
        // Pin the HTTP request to the selected cellular transport, even if Wi-Fi is also active.
        val connection = network.openConnection(java.net.URL(url)) as java.net.HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        connection.instanceFollowRedirects = true
        try {
            connection.setRequestProperty("User-Agent", "ChatWork-JARVIS/1.0")
            connection.connect()
            check(connection.responseCode in 200..299) { "Semantic model download HTTP ${connection.responseCode}" }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastReported = -1
            val expectedLength = connection.contentLengthLong.takeIf { it > 0L } ?: maxBytes
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= maxBytes) { "Semantic model asset exceeded its size limit." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        val percent = ((total.toDouble() / expectedLength).coerceIn(0.0, 1.0) * 100).toInt()
                        if (percent != lastReported) { lastReported = percent; onProgress(percent / 100f) }
                    }
                }
            }
            check(total in minBytes..maxBytes) { "Semantic model asset size is invalid: $total" }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual.equals(expectedSha, true)) { "Semantic model asset SHA-256 verification failed." }
            check(partial.renameTo(target)) { "Could not finalize semantic model asset." }
        } finally {
            connection.disconnect()
            if (partial.exists()) partial.delete()
        }
    }

    private fun isValid(file: File, sha: String): Boolean {
        if (!file.isFile) return false
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }.equals(sha, true)
        }.getOrDefault(false)
    }
}
