package com.worklyindia.aivoice

import ai.guiji.duix.sdk.client.Constant
import ai.guiji.duix.sdk.client.DUIX
import ai.guiji.duix.sdk.client.VirtualModelUtil
import ai.guiji.duix.sdk.client.render.DUIXRenderer
import android.content.Context
import ai.guiji.duix.sdk.client.render.DUIXTextureView
import android.view.Gravity
import android.view.View
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.LinearGradient
import android.graphics.Shader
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
    private var portraitView: TalkingPortraitView? = null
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
            showTalkingPortrait()
        }
        statusLabel.text = if (avatarModelUrl.isBlank()) "AVATAR OFF" else if (supportedOnDevice) "${avatarName.uppercase()} · PREPARING" else "TALKING PORTRAIT · READY"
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
            statusLabel.text = "TALKING PORTRAIT · LOW-RAM MODE"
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
                    showTalkingPortrait()
                    statusLabel.text = "TALKING PORTRAIT · FALLBACK"
                    onError("Duix unavailable. Switched to lightweight Talking Portrait.")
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

    private fun showTalkingPortrait() {
        if (portraitView != null) return
        val portrait = TalkingPortraitView(context)
        portraitView = portrait
        addView(portrait, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setMode(mode: Mode) {
        portraitView?.setSpeaking(mode == Mode.SPEAKING)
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
        portraitView?.setSpeaking(false)
        portraitView = null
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


/**
 * Lightweight local animated female portrait. Mouth movement follows TTS speaking
 * state. No model download, network, neural inference or dedicated GPU is needed.
 * This is a stylized 2D fallback, not a photorealistic avatar or VRM renderer.
 */
private class TalkingPortraitView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    @Volatile private var speaking = false
    private var phase = 0f

    fun setSpeaking(value: Boolean) { speaking = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Color.rgb(5, 11, 22))
        val cx = w * 0.5f
        val cy = h * 0.43f
        val scale = minOf(w / 390f, h / 560f).coerceAtLeast(0.55f)
        fun p(v: Float) = v * scale

        paint.shader = LinearGradient(0f, cy-p(210f), w, cy+p(250f),
            intArrayOf(Color.rgb(20,72,100), Color.rgb(7,18,34)), null, Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(158f),cy-p(218f),cx+p(158f),cy+p(230f),paint)
        paint.shader = null
        paint.color = Color.rgb(30,61,83)
        canvas.drawOval(cx-p(142f),cy+p(145f),cx+p(142f),cy+p(355f),paint)
        paint.color = Color.rgb(9,19,34)
        canvas.drawRoundRect(RectF(cx-p(48f),cy+p(120f),cx+p(48f),cy+p(220f)),p(18f),p(18f),paint)

        paint.color = Color.rgb(37,27,38)
        canvas.drawOval(cx-p(112f),cy-p(158f),cx+p(112f),cy+p(160f),paint)
        paint.shader = LinearGradient(cx-p(70f),cy-p(120f),cx+p(80f),cy+p(135f),
            Color.rgb(255,220,198),Color.rgb(210,151,137),Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(82f),cy-p(126f),cx+p(82f),cy+p(132f),paint)
        paint.shader = null
        paint.color = Color.rgb(42,29,40)
        val fringe = Path().apply {
            moveTo(cx-p(82f),cy-p(64f))
            quadTo(cx-p(60f),cy-p(170f),cx+p(8f),cy-p(146f))
            quadTo(cx+p(72f),cy-p(150f),cx+p(84f),cy-p(58f))
            quadTo(cx+p(32f),cy-p(93f),cx-p(10f),cy-p(80f))
            quadTo(cx-p(48f),cy-p(56f),cx-p(82f),cy-p(64f))
            close()
        }
        canvas.drawPath(fringe,paint)
        canvas.drawOval(cx-p(106f),cy-p(80f),cx-p(75f),cy+p(145f),paint)
        canvas.drawOval(cx+p(75f),cy-p(80f),cx+p(106f),cy+p(145f),paint)

        paint.color = Color.rgb(64,42,43)
        paint.strokeWidth = p(4f)
        paint.style = Paint.Style.STROKE
        canvas.drawLine(cx-p(58f),cy-p(43f),cx-p(22f),cy-p(47f),paint)
        canvas.drawLine(cx+p(22f),cy-p(47f),cx+p(58f),cy-p(43f),paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(53,39,42)
        canvas.drawOval(cx-p(49f),cy-p(25f),cx-p(27f),cy-p(12f),paint)
        canvas.drawOval(cx+p(27f),cy-p(25f),cx+p(49f),cy-p(12f),paint)
        paint.color = Color.rgb(190,119,111)
        canvas.drawLine(cx,cy-p(4f),cx-p(5f),cy+p(29f),paint)
        val open = if (speaking) (0.5f+0.5f*kotlin.math.sin(phase.toDouble()*2.4).toFloat()) else 0.08f
        val mouthHeight = p(5f+open*23f)
        paint.color = Color.rgb(111,43,54)
        canvas.drawOval(RectF(cx-p(19f),cy+p(62f)-mouthHeight/2f,cx+p(19f),cy+p(62f)+mouthHeight/2f),paint)
        if (speaking) { phase += 0.42f; postInvalidateDelayed(70L) }
    }
}
