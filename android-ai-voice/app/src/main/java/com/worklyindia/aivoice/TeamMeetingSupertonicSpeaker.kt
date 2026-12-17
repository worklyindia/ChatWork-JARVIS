package com.worklyindia.aivoice

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** One shared Supertonic ONNX session, with a distinct preset style for each AI meeting member. */
internal class TeamMeetingSupertonicSpeaker(
    context: Context,
    private val language: String,
    private val onSpeaking: (String) -> Unit,
    private val onProgress: (String, Int) -> Unit,
    private val onQueueDrained: () -> Unit,
    private val onError: (String) -> Unit
) : AutoCloseable {
    private data class Task(val memberId: String, val memberName: String, val text: String, val model: String, val language: String, val voice: String, val gender: String)

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val tasks = ConcurrentLinkedQueue<Task>()
    private val workerActive = AtomicBoolean(false)
    private val generation = AtomicInteger(0)
    private val pack = SpeechModelCatalog.supertonic3()
    private val modelDirectory = SpeechPackDownloadManager(appContext).modelDirectory(pack)
    private val requiredFiles = listOf(
        "onnx/duration_predictor.onnx",
        "onnx/text_encoder.onnx",
        "onnx/vector_estimator.onnx",
        "onnx/vocoder.onnx",
        "onnx/tts.json",
        "onnx/unicode_indexer.json"
    )
    val isReady: Boolean =
        requiredFiles.all { File(modelDirectory, it).let { f -> f.isFile && f.length() > 0L } } &&
        listOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5")
            .all { File(modelDirectory, "voice_styles/$it.json").let { f -> f.isFile && f.length() > 0L } }

    fun isReadyFor(model: String, language: String, gender: String): Boolean = runCatching {
        val manager = SpeechPackDownloadManager(appContext)
        when (model) {
            "mobile" -> true
            "supertonic" -> language in setOf("hi", "en") && isReady
            "indic" -> manager.snapshot(SpeechModelCatalog.indicTinyTts(language)).state == SpeechPackDownloadManager.State.COMPLETE
            "itantra" -> (language != "hi" || gender == "boy") &&
                manager.snapshot(SpeechModelCatalog.itantraVits(language)).state == SpeechPackDownloadManager.State.COMPLETE // Hindi VITS preset is male-only.
            "mithi" -> manager.snapshot(SpeechModelCatalog.mithiV1Edge()).state == SpeechPackDownloadManager.State.COMPLETE
            else -> false
        }
    }.getOrDefault(false)

    val isIdle: Boolean get() = !workerActive.get() && tasks.isEmpty()

    @Volatile private var player: MediaPlayer? = null
    @Volatile private var playbackLatch: CountDownLatch? = null
    @Volatile private var sharedEngine: SupertonicTtsEngine? = null

    fun enqueue(memberId: String, memberName: String, text: String, append: Boolean,
                 model: String = TeamMeetingProfiles.model(appContext, memberId),
                 language: String = TeamMeetingProfiles.language(appContext, memberId),
                 voice: String = TeamMeetingProfiles.selectedVoice(appContext, memberId),
                 gender: String = TeamMeetingProfiles.gender(appContext, memberId)) {
        if (!isReadyFor(model, language, gender)) {
            main.post { onError("Selected " + model + " TTS model is not ready for " + language + ". Download its model pack or choose another model.") }
            return
        }
        if (!append) {
            generation.incrementAndGet()
            tasks.clear()
            stopPlayback()
        }
        tasks.offer(Task(memberId, memberName, text, model, language, voice, gender))
        startWorker()
    }

    fun stop() {
        generation.incrementAndGet()
        tasks.clear()
        stopPlayback()
    }

    private fun startWorker() {
        if (!workerActive.compareAndSet(false, true)) return
        runCatching { executor.execute { processQueue() } }
            .onFailure {
                workerActive.set(false)
                main.post { onError(it.message ?: "Could not start Supertonic voice generation.") }
            }
    }

    private fun processQueue() {
        val token = generation.get()
        try {
            while (token == generation.get()) {
                val task = tasks.poll() ?: break
                val output = File(appContext.cacheDir, "meeting_voice_" + System.currentTimeMillis() + ".wav")
                try {
                    synthesizeTask(task, output)
                    if (token == generation.get()) playBlocking(output, task.memberName, token)
                } finally {
                    output.delete()
                }
            }
        } catch (error: Throwable) {
            val detail = generateSequence(error) { it.cause }
                .mapNotNull { it.message?.takeIf(String::isNotBlank) }
                .firstOrNull() ?: error.javaClass.simpleName
            main.post { if (token == generation.get()) onError(detail) }
        } finally {
            workerActive.set(false)
            if (tasks.isNotEmpty()) startWorker()
            else main.post { if (token == generation.get()) onQueueDrained() }
        }
    }

    private fun synthesizeTask(task: Task, output: File) {
        when (task.model) {
            "supertonic" -> {
                check(task.language in setOf("hi", "en")) { "Supertonic V3 supports Hindi and English in Meeting." }
                check(JarvisRuntimeArbiter.acquireSpeech(appContext)) { "Supertonic V3 is paused by the shared RAM/thermal budget." }
                try {
                    val directory = modelDirectory
                    SupertonicTtsEngine(directory, File(directory, "voice_styles/" + task.voice + ".json")).use { engine ->
                        engine.synthesizeToWav(
                            task.text, task.language, task.voice, output,
                            onProgress = { done, total ->
                                val percent = (done * 100 / total).coerceIn(0, 100)
                                main.post { onProgress(task.memberName, percent) }
                            }
                        )
                    }
                } finally { JarvisRuntimeArbiter.releaseSpeech() }
            }
            "indic" -> IndicTinyTtsEngine.create(appContext, task.language).use { engine ->
                engine.synthesizeToWav(task.text, output, voice = if (task.gender == "boy") "male" else "female")
            }
            "itantra" -> {
                check(task.language != "hi" || task.gender == "boy") { "iTantra Hindi uses a male voice. Choose Boy voice or another TTS model." }
                check(JarvisRuntimeArbiter.acquireSpeech(appContext)) { "iTantra VITS is paused by the shared RAM/thermal budget." }
                try {
                    SherpaVitsTtsEngine.create(appContext, SpeechModelCatalog.itantraVits(task.language)).use { engine ->
                        engine.synthesizeToWav(task.text, output)
                    }
                } finally { JarvisRuntimeArbiter.releaseSpeech() }
            }
            "mithi" -> {
                check(JarvisRuntimeArbiter.acquireSpeech(appContext)) { "Mithi v1 Edge is paused by the shared RAM/thermal budget." }
                try {
                    MithiTtsEngine.create(appContext).use { engine -> engine.synthesizeToWav(task.text, task.voice, output) }
                } finally { JarvisRuntimeArbiter.releaseSpeech() }
            }
            else -> error("Phone TTS is handled by Android TextToSpeech.")
        }
        check(output.isFile && output.length() > 44L) { "Selected meeting TTS model returned no playable audio." }
    }

    private fun playBlocking(file: File, name: String, token: Int) {
        val latch = CountDownLatch(1)
        playbackLatch = latch
        main.post {
            if (token != generation.get()) {
                latch.countDown()
                return@post
            }
            val media = MediaPlayer()
            player = media
            media.setOnPreparedListener {
                if (token == generation.get()) {
                    onSpeaking(name)
                    runCatching { it.start() }.onFailure {
                        runCatching { media.release() }
                        player = null
                        latch.countDown()
                    }
                } else {
                    runCatching { media.release() }
                    player = null
                    latch.countDown()
                }
            }
            media.setOnCompletionListener {
                runCatching { it.release() }
                if (player === it) player = null
                latch.countDown()
            }
            media.setOnErrorListener { mp, _, _ ->
                runCatching { mp.release() }
                if (player === mp) player = null
                latch.countDown()
                true
            }
            runCatching {
                media.setDataSource(file.absolutePath)
                media.prepareAsync()
            }.onFailure {
                runCatching { media.release() }
                if (player === media) player = null
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.MINUTES)
        playbackLatch = null
        if (token == generation.get()) main.post { onSpeaking("") }
    }

    private fun stopPlayback() {
        main.post {
            val current = player
            player = null
            runCatching { current?.stop() }
            runCatching { current?.release() }
            playbackLatch?.countDown()
        }
    }

    override fun close() {
        stop()
        executor.shutdownNow()
    }
}
