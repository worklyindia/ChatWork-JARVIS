package com.worklyindia.aivoice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Meeting STT follows the saved JARVIS Setup engine and language.
 * Mobile uses Android ASR, offline/Shruti use the selected local model, and
 * Sarvam is the only cloud provider with a supported realtime WebSocket path.
 */
class TeamContinuousSpeechController(
    context: Context,
    private val languageTag: String,
    private val onSpeech: (String) -> Unit,
    private val onPartialSpeech: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val engine: String = "mobile",
    private val languageCode: String = "hi",
    private val cloudEntry: JarvisMediaApiStore.Entry? = null
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val recognizer: SpeechRecognizer? =
        if (engine == "mobile" && cloudEntry == null && SpeechRecognizer.isRecognitionAvailable(appContext))
            SpeechRecognizer.createSpeechRecognizer(appContext) else null
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var active = false
    @Volatile private var pausedForAssistant = false
    @Volatile private var recorder: AudioRecord? = null
    private val workerRunning = AtomicBoolean(false)
    private val mobileSegments = StringBuilder()
    private var mobileFinalizeRunnable: Runnable? = null

    init {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                if (active && !pausedForAssistant) onStatus("MIC ON · Listening continuously")
            }
            override fun onBeginningOfSpeech() { if (active && !pausedForAssistant) onStatus("Hearing you…") }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { if (active && !pausedForAssistant) onStatus("Processing voice…") }
            override fun onError(error: Int) {
                if (active && !pausedForAssistant) {
                    onStatus("MIC ON · Reconnecting…")
                    main.postDelayed({ if (active && !pausedForAssistant) startRecognition() },
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 450L)
                }
            }
            override fun onResults(results: android.os.Bundle?) {
                if (!active || pausedForAssistant) return
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (phrase.isNotBlank()) {
                    synchronized(mobileSegments) {
                        val delta = removeOverlap(mobileSegments.toString(), phrase)
                        if (delta.isNotBlank()) {
                            if (mobileSegments.isNotEmpty()) mobileSegments.append(" ")
                            mobileSegments.append(delta)
                        }
                    }
                    scheduleMobileFinalize()
                    onPartialSpeech(synchronized(mobileSegments) { mobileSegments.toString() })
                }
                main.postDelayed({ if (active && !pausedForAssistant) startRecognition() }, 280L)
            }
            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (!active || pausedForAssistant) return
                val phrase = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (phrase.isNotBlank()) {
                    mobileFinalizeRunnable?.let(main::removeCallbacks)
                    mobileFinalizeRunnable = null
                    val committed = synchronized(mobileSegments) { mobileSegments.toString() }
                    onPartialSpeech(listOf(committed, phrase).filter(String::isNotBlank).joinToString(" "))
                }
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
        })
    }

    fun start() {
        if (active) return
        if (cloudEntry != null) {
            check(cloudEntry.provider.id == "sarvam-stt") {
                "Selected cloud STT provider supports file transcription only. Choose Sarvam Saaras for live meeting captions or select an offline model."
            }
        }
        if (cloudEntry == null && engine == "mobile") check(recognizer != null) {
            "Android speech recognition is unavailable on this device."
        }
        active = true
        pausedForAssistant = false
        when {
            cloudEntry != null -> startSarvamLoop(cloudEntry)
            engine == "mobile" -> startRecognition()
            else -> startOfflineLoop()
        }
    }

    private fun startSarvamLoop(entry: JarvisMediaApiStore.Entry) {
        if (!workerRunning.compareAndSet(false, true)) return
        worker.execute {
            try {
                while (active && !Thread.currentThread().isInterrupted) {
                    if (pausedForAssistant) { Thread.sleep(100); continue }
                    try {
                        val finalText = JarvisRealtimeSttClient.transcribe(
                            appContext, entry, languageCode,
                            shouldContinue = { active && !pausedForAssistant },
                            onPartial = { partial -> if (active && !pausedForAssistant) main.post { onPartialSpeech(partial) } }
                        )
                        if (active && !pausedForAssistant && finalText.isNotBlank()) {
                            main.post { if (active && !pausedForAssistant) { onPartialSpeech(""); onSpeech(finalText) } }
                        }
                    } catch (error: Throwable) {
                        if (!active) break
                        if (pausedForAssistant) continue
                        main.post { if (active) onStatus("Sarvam realtime STT failed · " + (error.message ?: error.javaClass.simpleName)) }
                        active = false
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally { workerRunning.set(false) }
        }
    }

    private fun startOfflineLoop() {
        if (!workerRunning.compareAndSet(false, true)) return
        worker.execute {
            var mic: AudioRecord? = null
            var indic: OfflineSpeechRecognizer? = null
            var shruti: ShrutiEngine? = null
            var reservedShruti = false
            try {
                val manager = SpeechPackDownloadManager(appContext)
                val pack = if (engine == "shruti") SpeechModelCatalog.shruti(languageCode)
                    else SpeechModelCatalog.indicConformer(languageCode)
                if (engine == "shruti") {
                    check(manager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE &&
                        pack.files.all { File(manager.modelDirectory(pack), it.relativePath).let { file -> file.isFile && file.length() > 0L } }) {
                        "Selected Shruti " + languageCode + " model is not downloaded. Download it in Model Downloads."
                    }
                    check(JarvisRuntimeArbiter.acquireSpeech(appContext)) { "Shruti is paused by the shared RAM/thermal budget." }
                    reservedShruti = true
                    shruti = ShrutiEngine(manager.modelDirectory(pack), 2)
                } else {
                    check(OfflineSpeechEngineFactory.isReady(appContext, pack)) {
                        "Selected Indic Conformer " + languageCode + " model is not downloaded. Download it in Model Downloads."
                    }
                    indic = OfflineSpeechEngineFactory.openIndicConformer(appContext, languageCode)
                }
                val rate = 16000
                val frameSamples = rate * 2
                val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                check(minBuffer > 0) { "16 kHz microphone capture is not supported." }
                val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, frameSamples * 2))
                mic = audio
                recorder = audio
                check(audio.state == AudioRecord.STATE_INITIALIZED) { "Android could not open the microphone." }
                audio.startRecording()
                val pcm = ShortArray(frameSamples)
                val overlap = ShortArray(rate / 2)
                val transcript = StringBuilder()
                var previousChunkText = ""
                var hasPreviousChunk = false
                var silentSamples = 0L
                onStatus("Listening · selected " + if (engine == "shruti") "Shruti" else "Indic Conformer")
                while (active && !Thread.currentThread().isInterrupted) {
                    val count = audio.read(pcm, 0, pcm.size)
                    if (count < 0) throw IllegalStateException("Microphone read failed (" + count + ").")
                    if (count == 0) continue
                    if (pausedForAssistant) {
                        transcript.clear(); previousChunkText = ""; hasPreviousChunk = false; silentSamples = 0L
                        continue
                    }
                    var sum = 0.0
                    for (i in 0 until count) { val value = pcm[i].toInt(); sum += value.toDouble() * value }
                    val rms = sqrt(sum / count)
                    if (rms < 420.0) {
                        if (transcript.isNotBlank()) {
                            silentSamples += count
                            if (silentSamples >= rate * 3L) {
                                val finalText = transcript.toString().trim()
                                transcript.clear(); previousChunkText = ""; hasPreviousChunk = false; silentSamples = 0L
                                main.post { if (active && !pausedForAssistant) { onPartialSpeech(""); onSpeech(finalText) } }
                            }
                        }
                        continue
                    }
                    silentSamples = 0L
                    val samples = if (hasPreviousChunk) FloatArray(overlap.size + count).also { combined ->
                        for (i in overlap.indices) combined[i] = overlap[i] / 32768f
                        for (i in 0 until count) combined[overlap.size + i] = pcm[i] / 32768f
                    } else FloatArray(count) { pcm[it] / 32768f }
                    val decoded = if (engine == "shruti") shruti!!.decode(samples) else indic!!.transcribe(samples)
                    samples.fill(0f)
                    val previous = previousChunkText
                    val keep = minOf(overlap.size, count)
                    for (i in 0 until keep) overlap[i] = pcm[count - keep + i]
                    previousChunkText = decoded
                    hasPreviousChunk = true
                    val delta = removeOverlap(previous, decoded)
                    if (delta.isNotBlank()) {
                        if (transcript.isNotEmpty()) transcript.append(" ")
                        transcript.append(delta)
                        val preview = transcript.toString().trim()
                        main.post { if (active && !pausedForAssistant) { onPartialSpeech(preview); onStatus("Live transcription · " + preview.length + " characters") } }
                    }
                }
            } catch (error: Throwable) {
                if (active) main.post { onStatus("Selected offline STT failed · " + (error.message ?: error.javaClass.simpleName)) }
                active = false
            } finally {
                recorder = null
                runCatching { mic?.stop() }; runCatching { mic?.release() }
                runCatching { indic?.close() }; runCatching { shruti?.close() }
                if (reservedShruti) JarvisRuntimeArbiter.releaseSpeech()
                workerRunning.set(false)
            }
        }
    }

    private fun removeOverlap(previous: String, current: String): String {
        if (previous.isBlank() || current.isBlank()) return current
        val left = previous.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val right = current.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        for (count in minOf(8, left.size, right.size) downTo 1) {
            if ((0 until count).all { left[left.size - count + it].equals(right[it], ignoreCase = true) })
                return right.drop(count).joinToString(" ")
        }
        return current
    }

    fun pauseForAssistant() {
        if (!active || pausedForAssistant) return
        pausedForAssistant = true
        mobileFinalizeRunnable?.let(main::removeCallbacks)
        mobileFinalizeRunnable = null
        synchronized(mobileSegments) { mobileSegments.clear() }
        onPartialSpeech("")
        onStatus("AI speaking")
        runCatching { recognizer?.cancel() }
    }

    fun resumeAfterAssistant() {
        if (!active || !pausedForAssistant) return
        pausedForAssistant = false
        onStatus("MIC ON · Listening continuously")
        if (engine == "mobile" && cloudEntry == null) startRecognition()
    }

    fun stop() {
        active = false
        pausedForAssistant = false
        mobileFinalizeRunnable?.let(main::removeCallbacks)
        mobileFinalizeRunnable = null
        synchronized(mobileSegments) { mobileSegments.clear() }
        onPartialSpeech("")
        runCatching { recognizer?.cancel() }
        runCatching { recorder?.stop() }
    }

    private fun startRecognition() {
        val current = recognizer ?: return
        if (!active || pausedForAssistant) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 250L)
        }
        runCatching { current.startListening(intent) }.onFailure {
            onStatus("Reconnecting microphone…")
            main.postDelayed({ if (active && !pausedForAssistant) startRecognition() }, 650L)
        }
    }

    private fun scheduleMobileFinalize() {
        mobileFinalizeRunnable?.let(main::removeCallbacks)
        val task = Runnable {
            if (!active || pausedForAssistant) return@Runnable
            val finalText = synchronized(mobileSegments) {
                mobileSegments.toString().trim().also { mobileSegments.clear() }
            }
            mobileFinalizeRunnable = null
            if (finalText.isNotBlank()) {
                onPartialSpeech("")
                onSpeech(finalText)
            }
        }
        mobileFinalizeRunnable = task
        main.postDelayed(task, 3_000L)
    }

    override fun close() {
        stop()
        worker.shutdownNow()
        runCatching { recognizer?.destroy() }
    }
}
