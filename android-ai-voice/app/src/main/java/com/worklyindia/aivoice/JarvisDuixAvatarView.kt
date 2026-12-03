package com.worklyindia.aivoice

import ai.guiji.duix.sdk.client.Constant
import ai.guiji.duix.sdk.client.DUIX
import ai.guiji.duix.sdk.client.VirtualModelUtil
import ai.guiji.duix.sdk.client.render.DUIXRenderer
import android.content.Context
import ai.guiji.duix.sdk.client.render.DUIXTextureView
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Duix-backed local avatar view using the smallest bundled female model (Sophie). */
internal class JarvisDuixAvatarView(
    context: Context,
    private val avatarModelUrl: String,
    private val avatarName: String,
    private val onAudioStart: () -> Unit,
    private val onAudioEnd: () -> Unit,
    private val onError: (String) -> Unit
) : FrameLayout(context) {

    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }

    private val supportedOnDevice: Boolean = run {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(memory)
        // Duix/PocketCompanion upstream requires at least 8 GB RAM. Keep lower-memory
        // phones on the normal voice-call path instead of risking an app-wide OOM.
        manager != null && memory.totalMem >= 8L * 1024L * 1024L * 1024L
    }
    private var glView: DUIXTextureView? = null
    private var renderer: DUIXRenderer? = null
    private val statusLabel = TextView(context)
    @Volatile private var duix: DUIX? = null
    @Volatile var isSpeaking: Boolean = false
        private set

    init {
        setBackgroundColor(0xFF050B16.toInt())
        if (supportedOnDevice) {
            val surface = DUIXTextureView(context)
            surface.setEGLContextClientVersion(2)
            surface.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            surface.isOpaque = false
            val duixRenderer = DUIXRenderer(context, surface)
            surface.setRenderer(duixRenderer)
            surface.renderMode = DUIXTextureView.RENDERMODE_WHEN_DIRTY
            glView = surface
            renderer = duixRenderer
            addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            statusLabel.text = "VOICE CALL · LIGHTWEIGHT MODE"
        }
        statusLabel.text = if (avatarModelUrl.isBlank()) "AVATAR OFF" else "${avatarName.uppercase()} · PREPARING"
        statusLabel.textSize = 10f
        statusLabel.letterSpacing = 0.12f
        statusLabel.setTextColor(0xFF72E8F8.toInt())
        statusLabel.gravity = Gravity.CENTER
        statusLabel.setPadding(dp(10), dp(8), dp(10), dp(8))
        addView(statusLabel, LayoutParams(LayoutParams.MATCH_PARENT, dp(38), Gravity.BOTTOM))
    }

    fun prepare() {
        if (avatarModelUrl.isBlank()) {
            statusLabel.text = "AVATAR OFF"
            return
        }
        if (!supportedOnDevice) {
            statusLabel.text = "VOICE CALL · LIGHTWEIGHT MODE"
            onError("Duix avatar needs 8 GB RAM. ChatWork voice call will continue without the 3D avatar.")
            return
        }
        Thread({
            try {
                if (!VirtualModelUtil.checkBaseConfig(context)) {
                    downloadAndWait("Downloading Duix avatar engine") { callback ->
                        VirtualModelUtil.baseConfigDownload(context, BASE_CONFIG_URL, callback)
                    }
                }
                if (!VirtualModelUtil.checkModel(context, avatarModelUrl)) {
                    downloadAndWait("Preparing $avatarName avatar") { callback ->
                        VirtualModelUtil.modelDownload(context, avatarModelUrl, callback)
                    }
                }
                val ready = CountDownLatch(1)
                var failure: String? = null
                post {
                    try {
                        val instance = DUIX(context, avatarModelUrl, renderer ?: error("Duix renderer is unavailable")) { event, message, _ ->
                            when (event) {
                                Constant.CALLBACK_EVENT_INIT_READY -> {
                                    statusLabel.text = "${avatarName.uppercase()} · READY"
                                    ready.countDown()
                                }
                                Constant.CALLBACK_EVENT_INIT_ERROR -> {
                                    failure = message ?: "Duix avatar initialization failed"
                                    ready.countDown()
                                }
                                Constant.CALLBACK_EVENT_AUDIO_PLAY_START -> {
                                    isSpeaking = true
                                    onAudioStart()
                                }
                                Constant.CALLBACK_EVENT_AUDIO_PLAY_END -> {
                                    isSpeaking = false
                                    onAudioEnd()
                                }
                                Constant.CALLBACK_EVENT_AUDIO_PLAY_ERROR -> {
                                    isSpeaking = false
                                    onError(message ?: "Duix audio playback failed")
                                }
                            }
                        }
                        duix = instance
                        instance.init()
                    } catch (error: Throwable) {
                        failure = error.message ?: error.javaClass.simpleName
                        ready.countDown()
                    }
                }
                check(ready.await(180, TimeUnit.SECONDS)) { "Timed out initializing Duix avatar." }
                failure?.let { throw IllegalStateException(it) }
                duix?.setVolume(1.0f)
            } catch (error: Throwable) {
                post {
                    statusLabel.text = "DUИX · AVATAR ERROR"
                    onError(error.message ?: "Could not prepare Duix avatar")
                }
            }
        }, "ChatWork-Duix-Prepare").start()
    }

    private fun downloadAndWait(label: String, start: (VirtualModelUtil.ModelDownloadCallback) -> Unit) {
        post { statusLabel.text = label.uppercase() }
        val done = CountDownLatch(1)
        var failure: String? = null
        start(object : VirtualModelUtil.ModelDownloadCallback {
            override fun onDownloadProgress(url: String?, current: Long, total: Long) {
                if (total > 0L) {
                    val percent = (current * 100L / total).toInt().coerceIn(0, 100)
                    post { statusLabel.text = "$label · $percent%" }
                }
            }
            override fun onUnzipProgress(url: String?, current: Long, total: Long) {
                if (total > 0L) {
                    val percent = (current * 100L / total).toInt().coerceIn(0, 100)
                    post { statusLabel.text = "Unpacking avatar · $percent%" }
                }
            }
            override fun onDownloadComplete(url: String?, dir: File?) { done.countDown() }
            override fun onDownloadFail(url: String?, code: Int, msg: String?) {
                failure = msg ?: "Download failed ($code)"
                done.countDown()
            }
        })
        check(done.await(12, TimeUnit.MINUTES)) { "$label timed out." }
        failure?.let { throw IllegalStateException(it) }
    }

    fun setMode(mode: Mode) {
        statusLabel.text = when (mode) {
            Mode.IDLE -> "${avatarName.uppercase()} · STANDBY"
            Mode.LISTENING -> "${avatarName.uppercase()} · LISTENING"
            Mode.THINKING -> "${avatarName.uppercase()} · THINKING"
            Mode.SPEAKING -> "${avatarName.uppercase()} · SPEAKING"
        }
    }

    fun setEmotion(@Suppress("UNUSED_PARAMETER") emotion: JarvisEmotionEngine.Emotion) = Unit

    /** Duix's playAudio API requires a 16 kHz mono 16-bit PCM WAV. Convert locally. */
    fun speakWav(source: File) {
        Thread({
            try {
                val wav = readPcm16Wav(source)
                val pcm16k = resampleTo16k(wav.samples, wav.sampleRate)
                val padded = if (pcm16k.size < 16_000) pcm16k.copyOf(16_000) else pcm16k
                val output = File(context.getExternalFilesDir("duix_audio"), "chatwork_duix_${System.currentTimeMillis()}.wav")
                output.parentFile?.mkdirs()
                writeWav16k(output, padded)
                val avatar = duix ?: throw IllegalStateException("Duix avatar is not ready yet.")
                check(avatar.isReady) { "Duix avatar is still loading." }
                avatar.playAudio(output.absolutePath)
            } catch (error: Throwable) {
                post { onError(error.message ?: "Could not play speech through Duix") }
            }
        }, "ChatWork-Duix-Speech").start()
    }

    fun stopSpeech() {
        isSpeaking = false
        runCatching { duix?.stopAudio() }
        runCatching { duix?.stopPush() }
    }

    fun onHostResume() { glView?.onResume() }
    fun onHostPause() { glView?.onPause() }

    fun release() {
        isSpeaking = false
        runCatching { duix?.stopAudio() }
        runCatching { duix?.release() }
        duix = null
        runCatching { glView?.onPause() }
    }

    private data class PcmWav(val samples: ShortArray, val sampleRate: Int)

    private fun readPcm16Wav(file: File): PcmWav {
        require(file.isFile && file.length() > 44L) { "Generated speech WAV is missing or empty." }
        RandomAccessFile(file, "r").use { wav ->
            fun ascii(n: Int) = ByteArray(n).also { wav.readFully(it) }.toString(Charsets.US_ASCII)
            fun intLe() = Integer.reverseBytes(wav.readInt())
            fun shortLe() = java.lang.Short.reverseBytes(wav.readShort()).toInt() and 0xffff
            require(ascii(4) == "RIFF") { "Speech output is not a RIFF WAV file." }
            intLe()
            require(ascii(4) == "WAVE") { "Speech output is not a WAV file." }
            var format = 0
            var channels = 0
            var rate = 0
            var bits = 0
            var data = ByteArray(0)
            while (wav.filePointer + 8L <= wav.length()) {
                val id = ascii(4)
                val size = intLe().toLong() and 0xffffffffL
                require(size <= wav.length() - wav.filePointer) { "Invalid WAV chunk size." }
                when (id) {
                    "fmt " -> {
                        format = shortLe()
                        channels = shortLe()
                        rate = intLe()
                        intLe()
                        shortLe()
                        bits = shortLe()
                        val extra = size - 16L
                        if (extra > 0L) wav.seek(wav.filePointer + extra)
                    }
                    "data" -> {
                        require(size <= Int.MAX_VALUE) { "Speech WAV is too large." }
                        data = ByteArray(size.toInt())
                        wav.readFully(data)
                        break
                    }
                    else -> wav.seek(wav.filePointer + size)
                }
                if (size % 2L == 1L && wav.filePointer < wav.length()) wav.seek(wav.filePointer + 1L)
            }
            require(format == 1 && bits == 16 && channels in 1..2 && rate > 0) {
                "Duix audio bridge needs 16-bit PCM mono/stereo WAV output."
            }
            val frames = data.size / (channels * 2)
            val input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val samples = ShortArray(frames)
            for (i in 0 until frames) {
                var total = 0
                repeat(channels) { total += input.short.toInt() }
                samples[i] = (total / channels).toShort()
            }
            require(samples.isNotEmpty()) { "Speech WAV contains no PCM samples." }
            return PcmWav(samples, rate)
        }
    }

    private fun resampleTo16k(input: ShortArray, sourceRate: Int): ShortArray {
        if (sourceRate == 16_000) return input
        val outputCount = (input.size.toLong() * 16_000L / sourceRate).coerceAtLeast(1L).toInt()
        return ShortArray(outputCount) { index ->
            val position = index.toDouble() * sourceRate / 16_000.0
            val left = position.toInt().coerceIn(0, input.lastIndex)
            val right = (left + 1).coerceAtMost(input.lastIndex)
            val fraction = (position - left).toFloat()
            (input[left] * (1f - fraction) + input[right] * fraction).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun writeWav16k(file: File, samples: ShortArray) {
        val pcmBytes = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(16_000)
            putInt(32_000)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes)
        }.array()
        file.outputStream().buffered().use { out ->
            out.write(header)
            val pcm = ByteBuffer.allocate(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
            samples.forEach(pcm::putShort)
            out.write(pcm.array())
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val BASE_CONFIG_URL = "https://github.com/duixcom/Duix-Mobile/releases/download/v1.0.0/gj_dh_res.zip"
        const val SOPHIE_MODEL_URL = "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193425133/sufei_20240409.zip"
    }
}
