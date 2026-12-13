package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

/**
 * On-device JARVIS wake-word engine. Vosk English is the sole supported engine.
 */
object WakeWordEngineFactory {
    const val DEFAULT_MODEL_ID = "chatwork-wake-word-vosk-en"
    const val SAMPLE_RATE = 16_000
    const val WAKE_PHRASE = "JARVIS"

    private const val ARCHIVE_NAME = "vosk-model-small-en-us-0.15.zip"
    private const val MODEL_FOLDER = "model"

    internal interface WakeSession : AutoCloseable {
        fun accept(samples: ShortArray, count: Int): String?
        fun reset()
    }

    class Session internal constructor(
        private val delegate: WakeSession,
        private val onClose: () -> Unit = {}
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        fun accept(samples: ShortArray, count: Int): String? = delegate.accept(samples, count)
        fun reset() = delegate.reset()
        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try { delegate.close() } finally { onClose() }
        }
    }

    private class VoskSession(
        private val model: Model,
        private val recognizer: Recognizer,
        private val wakePhrase: String
    ) : WakeSession {
        override fun accept(samples: ShortArray, count: Int): String? {
            require(count in 1..samples.size) { "Invalid microphone sample count: $count" }
            // Accept an exact partial wake phrase as soon as Vosk hears it. Waiting
            // for end-of-utterance can merge "JARVIS" with the following command and
            // reject the whole phrase, so the user never gets a command capture window.
            // Equality is still strict: ordinary sentences or "JARVIS, do X" are not
            // accepted as the wake token itself.
            val completed = recognizer.acceptWaveForm(samples, count)
            val hypothesis = if (completed) recognizer.result else recognizer.partialResult
            val text = runCatching {
                JSONObject(hypothesis).optString("text")
            }.getOrDefault("")
            return text.takeIf { matchesWakePhrase(it, wakePhrase) }
        }

        override fun reset() = recognizer.reset()
        override fun close() {
            runCatching { recognizer.close() }
            runCatching { model.close() }
        }
    }

    fun supportedModelIds(): List<String> = listOf(DEFAULT_MODEL_ID)

    fun modelDisplayName(modelId: String): String = when (modelId) {
        DEFAULT_MODEL_ID -> "Vosk English"
        else -> "Unknown wake-word engine"
    }

    fun modelPack(modelId: String): SpeechModelCatalog.Pack = when (modelId) {
        DEFAULT_MODEL_ID -> SpeechModelCatalog.chatWorkWakeWord()
        else -> throw IllegalArgumentException("Unsupported JARVIS wake-word model: $modelId")
    }

    fun isReady(context: Context, modelId: String = DEFAULT_MODEL_ID): Boolean {
        require(modelId in supportedModelIds()) { "Unsupported JARVIS wake-word model: $modelId" }
        val pack = modelPack(modelId)
        val manager = SpeechPackDownloadManager(context)
        if (manager.snapshot(pack).state != SpeechPackDownloadManager.State.COMPLETE) return false
        val downloadDir = manager.modelDirectory(pack)
        return when (modelId) {
            DEFAULT_MODEL_ID -> {
                val dir = File(downloadDir, MODEL_FOLDER)
                isCompatibleVoskDirectory(dir) ||
                    File(downloadDir, ARCHIVE_NAME).let { it.isFile && it.length() == 41_205_931L }
            }
            else -> false
        }
    }

    fun open(context: Context, modelId: String = DEFAULT_MODEL_ID, wakePhrase: String = WAKE_PHRASE): Session {
        val normalizedPhrase = normalizePhrase(wakePhrase)
        require(normalizedPhrase.isNotBlank()) { "Enter an English JARVIS wake phrase." }
        require(modelId in supportedModelIds()) { "Unsupported JARVIS wake-word model: $modelId" }
        val app = context.applicationContext
        val pack = modelPack(modelId)
        val manager = SpeechPackDownloadManager(app)
        check(manager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
            "Download the ${modelDisplayName(modelId)} wake-word model from Download Models first."
        }
        check(JarvisRuntimeArbiter.acquireWakeWord(app)) {
            "JARVIS wake-word listening is paused because Android reports low memory or severe thermal pressure."
        }
        return try {
            when (modelId) {
                DEFAULT_MODEL_ID -> openVosk(manager, pack, normalizedPhrase)
                else -> error("Unsupported JARVIS wake-word model.")
            }
        } catch (error: Throwable) {
            JarvisRuntimeArbiter.releaseWakeWord()
            throw error
        }
    }

    private fun openVosk(
        manager: SpeechPackDownloadManager,
        pack: SpeechModelCatalog.Pack,
        phrase: String
    ): Session {
        val downloadDir = manager.modelDirectory(pack)
        val modelDir = File(downloadDir, MODEL_FOLDER)
        installArchive(downloadDir, modelDir)
        check(isCompatibleVoskDirectory(modelDir)) {
            "The Vosk English model is incomplete. Delete the model and download it again."
        }
        val model = Model(modelDir.absolutePath)
        return try {
            val grammar = org.json.JSONArray().put(phrase).put("[unk]").toString()
            Session(VoskSession(model, Recognizer(model, SAMPLE_RATE.toFloat(), grammar), phrase)) {
                JarvisRuntimeArbiter.releaseWakeWord()
            }
        } catch (error: Throwable) {
            model.close()
            throw error
        }
    }

    fun normalizePhrase(value: String): String =
        value.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex("\\s+"), " ")

    internal fun matchesWakePhrase(text: String, wakePhrase: String): Boolean =
        normalizePhrase(text) == normalizePhrase(wakePhrase)

    private fun isCompatibleVoskDirectory(dir: File): Boolean =
        File(dir, "am/final.mdl").isFile &&
            File(dir, "conf/mfcc.conf").isFile &&
            File(dir, "graph/HCLr.fst").isFile &&
            File(dir, "graph/Gr.fst").isFile &&
            File(dir, "graph/phones/word_boundary.int").isFile

    private fun installArchive(downloadDir: File, modelDir: File) {
        if (isCompatibleVoskDirectory(modelDir)) return
        val archive = File(downloadDir, ARCHIVE_NAME)
        check(archive.isFile && archive.length() == 41_205_931L) {
            "The Vosk English model archive is incomplete. Delete it and download again."
        }
        val staging = File(downloadDir, "vosk-unpack")
        staging.deleteRecursively()
        check(staging.mkdirs() || staging.isDirectory) { "Could not create the Vosk model folder." }
        try {
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val segments = entry.name.replace('\\', '/').split('/').filter { it.isNotBlank() }
                    if (segments.size <= 1) continue
                    val relative = segments.drop(1).joinToString("/")
                    val target = File(staging, relative)
                    check(target.canonicalPath.startsWith(staging.canonicalPath + File.separator) || target.canonicalPath == staging.canonicalPath) {
                        "Unsafe path in Vosk model archive."
                    }
                    if (entry.isDirectory) target.mkdirs() else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { output -> zip.copyTo(output) }
                    }
                    zip.closeEntry()
                }
            }
            check(isCompatibleVoskDirectory(staging)) {
                "The downloaded archive is not a compatible Vosk English model."
            }
            modelDir.deleteRecursively()
            check(staging.renameTo(modelDir)) { "Could not install the Vosk English model." }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }
}
