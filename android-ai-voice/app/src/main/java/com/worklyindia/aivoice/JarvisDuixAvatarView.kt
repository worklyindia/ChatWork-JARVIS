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
import android.graphics.RadialGradient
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
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random
import kotlin.math.roundToInt

/** Duix-backed local avatar view using the smallest bundled female model (Sophie). */
internal class JarvisDuixAvatarView(
    context: Context,
    private val avatarModelUrl: String,
    private val avatarName: String,
    private val onAudioStart: () -> Unit,
    private val onAudioEnd: () -> Unit,
    private val onError: (String) -> Unit,
    private var portraitGender: String = "female"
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
        if (avatarModelUrl.isBlank() && avatarName == "Hologram Face") {
            showTalkingPortrait()
        } else if (avatarModelUrl.isNotBlank() && supportedOnDevice && portraitGender != "male") {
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
        }
        // No other avatar is substituted when the selected model is unavailable.
        // Keep the avatar video clean: no Sophie/Standby status overlay on the call screen.
        statusLabel.visibility = View.GONE
    }

    fun prepare() {
        if (avatarModelUrl.isBlank()) {
            if (avatarName == "Hologram Face") return
            onError("$avatarName is an API avatar. Its live-call renderer is not available in this build.")
            return
        }
        if (portraitGender == "male") {
            onError("$avatarName requires a supported female Duix model.")
            return
        }
        if (!supportedOnDevice) {
            onError("$avatarName requires a device with at least 8 GB RAM. No substitute avatar was loaded.")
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
                    statusLabel.text = "$avatarName · UNAVAILABLE"
                    onError("$avatarName could not be loaded. No fallback avatar was shown.")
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
        val portrait = TalkingPortraitView(context, portraitGender == "male")
        portraitView = portrait
        addView(portrait, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Keep the local portrait aligned with the voice Android actually selected. */
    fun setPortraitGender(gender: String) {
        val resolved = if (gender == "male") "male" else "female"
        if (portraitGender == resolved) return
        portraitGender = resolved
        portraitView?.let { removeView(it) }
        portraitView = null
        // Mobile TTS fallback is used in lightweight call mode; rebuild only the
        // local portrait and do not initialize or download another avatar engine.
        showTalkingPortrait()
    }

    fun setMode(mode: Mode) {
        portraitView?.setSpeaking(mode == Mode.SPEAKING)
        // Avatar state is intentionally not printed over the live video.
        statusLabel.visibility = View.GONE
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
 * Lightweight locally rendered female talking portrait for lower-memory devices.
 * Adds layered skin/hair shading, eye highlights, blinking, subtle gaze/head motion,
 * and speech-synchronised mouth shapes. No model files, network, neural inference,
 * or dedicated GPU are required. This remains a stylised 2D portrait, not photorealistic 3D.
 */
/**
 * Offline semi-realistic female portrait with a restrained holographic projection layer.
 * The face, skin grain and hair are pre-rendered to bitmaps; only eyes, lips and holographic
 * accents animate. This is a lightweight 2D Canvas portrait, not a 3D model.
 */
private class TalkingPortraitView(context: Context, private val male: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    @Volatile private var speaking = false
    private var base: Bitmap? = null
    private var frontHair: Bitmap? = null
    private var mouthOpen = 0f
    private var nextBlink = SystemClock.uptimeMillis() + 2200L
    private var blinkUntil = 0L
    private var nextGaze = 0L
    private var gaze = 0f
    private var gazeTarget = 0f
    private var frame = 0
    private val facePath = Path().apply {
        moveTo(200f, 92f)
        cubicTo(144f, 92f, 112f, 135f, 112f, 205f)
        cubicTo(112f, 252f, 120f, 290f, 141f, 320f)
        cubicTo(160f, 346f, 181f, 364f, 200f, 364f)
        cubicTo(219f, 364f, 240f, 346f, 259f, 320f)
        cubicTo(280f, 290f, 288f, 252f, 288f, 205f)
        cubicTo(288f, 135f, 256f, 92f, 200f, 92f)
        close()
    }

    fun setSpeaking(value: Boolean) {
        if (speaking != value) {
            speaking = value
            postInvalidateOnAnimation()
        }
    }

    private fun color(hex: Long) = (hex or 0xFF000000L).toInt()

    private fun fill(c: Canvas, path: Path, value: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = value
        paint.alpha = 255
        c.drawPath(path, paint)
    }

    private fun gradient(c: Canvas, path: Path, top: Float, bottom: Float, colors: IntArray) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, top, 0f, bottom, colors, null, Shader.TileMode.CLAMP)
        c.drawPath(path, paint)
        paint.shader = null
    }

    private fun oval(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, value: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = value
        paint.alpha = 255
        c.drawOval(x-rx, y-ry, x+rx, y+ry, paint)
    }

    private fun stroke(c: Canvas, path: Path, value: Int, width: Float, alpha: Int = 255) {
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = width
        paint.color = value
        paint.alpha = alpha
        c.drawPath(path, paint)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
    }

    private fun soft(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, value: Int, alpha: Int) {
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(0f, 0f, 1f,
            intArrayOf((alpha shl 24) or (value and 0x00FFFFFF),
                ((alpha * 0.48f).toInt() shl 24) or (value and 0x00FFFFFF), 0x00000000),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
        c.save()
        c.translate(x, y)
        c.scale(rx, ry)
        c.drawCircle(0f, 0f, 1f, paint)
        c.restore()
        paint.shader = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) buildLayers()
    }


    /** Procedural male portrait: no external PNG assets or model download required. */
    private fun buildMaleLayers() {
        base = Bitmap.createBitmap(400, 560, Bitmap.Config.ARGB_8888).also { bitmap ->
            val c = Canvas(bitmap)
            paint.shader = LinearGradient(0f, 0f, 400f, 560f,
                intArrayOf(color(0xFF07111F), color(0xFF101B2B), color(0xFF050A13)),
                null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, 400f, 560f, paint)
            paint.shader = null
            val backHair = Path().apply {
                moveTo(116f,205f); cubicTo(100f,120f,118f,54f,200f,52f)
                cubicTo(282f,54f,300f,120f,284f,205f)
                lineTo(270f,285f); lineTo(130f,285f); close()
            }
            gradient(c,backHair,52f,290f,intArrayOf(color(0xFF30251F),color(0xFF120D0B)))
            fill(c,Path().apply {
                moveTo(12f,560f); cubicTo(24f,462f,78f,430f,145f,416f)
                lineTo(255f,416f); cubicTo(322f,430f,376f,462f,388f,560f); close()
            },color(0xFFB77E65))
            gradient(c,Path().apply {
                moveTo(10f,560f); cubicTo(24f,470f,70f,438f,132f,426f)
                lineTo(200f,505f); lineTo(268f,426f)
                cubicTo(330f,438f,376f,470f,390f,560f); close()
            },426f,560f,intArrayOf(color(0xFF314A68),color(0xFF101B2C)))
            fill(c,Path().apply {
                moveTo(164f,394f); lineTo(236f,394f); lineTo(252f,450f)
                lineTo(200f,510f); lineTo(148f,450f); close()
            },color(0xFFE4E8EE))
            stroke(c,Path().apply { moveTo(164f,402f); lineTo(200f,510f); lineTo(236f,402f) },
                color(0xFF91A8C2),2f,150)
            val neck=Path().apply {
                moveTo(169f,320f); lineTo(167f,405f); cubicTo(165f,425f,150f,430f,135f,438f)
                quadTo(200f,480f,265f,438f); cubicTo(250f,430f,235f,425f,233f,405f)
                lineTo(231f,320f); close()
            }
            gradient(c,neck,320f,452f,intArrayOf(color(0xFF87533F),color(0xFFCA9679),color(0xFFB77D64)))
            for(side in listOf(-1f,1f)) {
                oval(c,200f+side*86f,234f,12f,25f,color(0xFFB77E65))
                soft(c,200f+side*88f,235f,6f,15f,color(0xFF70402F),115)
            }
            gradient(c,facePath,92f,366f,intArrayOf(color(0xFFE2B394),color(0xFFD3A082),color(0xFFB97F65)))
            c.save(); c.clipPath(facePath)
            soft(c,116f,224f,42f,150f,color(0xFF70402F),75)
            soft(c,285f,224f,48f,150f,color(0xFF70402F),75)
            soft(c,200f,140f,70f,42f,color(0xFFFFE3CE),95)
            soft(c,200f,354f,82f,28f,color(0xFF754533),60)
            val random=Random(29)
            repeat(1050) {
                val x=128f+random.nextFloat()*144f; val y=286f+random.nextFloat()*78f
                val dx=(x-200f)/70f; val dy=(y-320f)/45f
                if(dx*dx+dy*dy<1.15f) {
                    val hair=Path().apply { moveTo(x,y); rLineTo(random.nextFloat()*1.1f-0.55f,1f+random.nextFloat()*2.2f) }
                    stroke(c,hair,color(0xFF38251D),0.65f,95)
                }
            }
            c.restore()
            for(x in listOf(161f,239f)) stroke(c,Path().apply {
                moveTo(x-25f,190f); quadTo(x,178f,x+25f,190f)
            },color(0xFF493027),4f,225)
            soft(c,188f,238f,7f,34f,color(0xFF9A624B),75)
            soft(c,204f,232f,4f,34f,color(0xFFFFE7D5),90)
            soft(c,200f,276f,22f,7f,color(0xFF87513D),75)
            stroke(c,Path().apply { moveTo(185f,264f); quadTo(178f,275f,191f,275f) },color(0xFF87513D),1.5f,180)
            stroke(c,Path().apply { moveTo(215f,264f); quadTo(222f,275f,209f,275f) },color(0xFF87513D),1.5f,180)
        }
        frontHair = Bitmap.createBitmap(400,560,Bitmap.Config.ARGB_8888).also { bitmap ->
            val c=Canvas(bitmap)
            val cap=Path().apply {
                moveTo(112f,205f); cubicTo(103f,128f,122f,64f,180f,58f)
                cubicTo(225f,45f,278f,70f,290f,133f)
                lineTo(284f,188f); cubicTo(260f,154f,236f,139f,204f,142f)
                cubicTo(168f,140f,137f,157f,112f,205f); close()
            }
            gradient(c,cap,52f,208f,intArrayOf(color(0xFF39291F),color(0xFF120C09)))
            val random=Random(31)
            val shades=intArrayOf(color(0xFF1B120E),color(0xFF493326),color(0xFF725039),color(0xFF0D0907))
            repeat(850) {
                val x=118f+random.nextFloat()*164f; val y=66f+random.nextFloat()*112f
                val strand=Path().apply { moveTo(x,y); quadTo(x+random.nextFloat()*10f-5f,y-9f,x+random.nextFloat()*18f-9f,y-16f) }
                stroke(c,strand,shades[random.nextInt(shades.size)],0.55f,100+random.nextInt(100))
            }
            for(side in listOf(-1f,1f)) {
                val lock=Path().apply { moveTo(120f,145f); quadTo(108f,190f,120f,244f) }
                stroke(c,lock,color(0xFF241711),10f,220)
            }
        }
    }

    private fun buildLayers() {
        base?.recycle()
        frontHair?.recycle()
        if (male) {
            buildMaleLayers()
            return
        }
        base = Bitmap.createBitmap(400, 560, Bitmap.Config.ARGB_8888).also { bitmap ->
            val c = Canvas(bitmap)
            paint.shader = LinearGradient(0f, 0f, 400f, 560f,
                intArrayOf(color(0xFF07111F), color(0xFF101B2B), color(0xFF050A13)),
                null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, 400f, 560f, paint)
            paint.shader = null

            // Back hair mass.
            val backHair = Path().apply {
                moveTo(200f, 55f)
                cubicTo(105f, 55f, 76f, 135f, 82f, 220f)
                cubicTo(87f, 300f, 55f, 350f, 62f, 430f)
                cubicTo(68f, 490f, 100f, 520f, 140f, 505f)
                lineTo(260f, 505f)
                cubicTo(300f, 520f, 334f, 488f, 338f, 430f)
                cubicTo(345f, 350f, 313f, 300f, 318f, 220f)
                cubicTo(324f, 135f, 295f, 55f, 200f, 55f)
                close()
            }
            gradient(c, backHair, 55f, 510f,
                intArrayOf(color(0xFF4A2B20), color(0xFF291810), color(0xFF100A09)))

            // Upper body, neck and clothing; intentionally no arms or hands.
            fill(c, Path().apply {
                moveTo(20f,560f); cubicTo(28f,468f,78f,436f,160f,415f)
                lineTo(240f,415f); cubicTo(322f,436f,372f,468f,380f,560f); close()
            }, color(0xFFE7B79C))
            val neck = Path().apply {
                moveTo(169f,300f); lineTo(167f,390f); cubicTo(165f,412f,150f,420f,118f,436f)
                quadTo(200f,480f,282f,436f); cubicTo(250f,420f,235f,412f,233f,390f)
                lineTo(231f,300f); close()
            }
            gradient(c, neck, 300f, 465f,
                intArrayOf(color(0xFF9E6553), color(0xFFD19A80), color(0xFFE9B99D)))
            val top = Path().apply {
                moveTo(20f,560f); cubicTo(28f,475f,70f,445f,126f,430f)
                cubicTo(140f,490f,168f,512f,200f,512f)
                cubicTo(232f,512f,260f,490f,274f,430f)
                cubicTo(330f,445f,372f,475f,380f,560f); close()
            }
            gradient(c, top, 430f, 560f,
                intArrayOf(color(0xFF772F48), color(0xFF321522)))
            soft(c, 200f, 366f, 52f, 34f, color(0xFF8F5646), 95)

            // Ears and face.
            for (side in listOf(-1f, 1f)) {
                oval(c, 200f + side*85f, 232f, 11f, 24f, color(0xFFDFA68B))
                oval(c, 202f + side*85f, 266f, 3.5f, 3.5f, color(0xFFF4D58A))
            }
            gradient(c, facePath, 92f, 364f,
                intArrayOf(color(0xFFF1C8AD), color(0xFFE8B89B), color(0xFFD79D82)))
            c.save()
            c.clipPath(facePath)
            soft(c, 110f,220f,45f,150f,color(0xFF8E4E3D),80)
            soft(c, 295f,215f,70f,170f,color(0xFF7A3F30),92)
            soft(c, 200f,375f,95f,38f,color(0xFF8E4E3D),72)
            soft(c, 200f,140f,70f,45f,color(0xFFFFE6D4),100)
            soft(c, 148f,250f,34f,24f,color(0xFFFFE6D4),65)
            soft(c, 143f,264f,38f,28f,color(0xFFCF6A5E),62)
            soft(c, 257f,264f,38f,28f,color(0xFFCF6A5E),62)
            soft(c, 200f,347f,28f,17f,color(0xFFFFE6D4),75)

            // Fine skin grain and a light scatter of freckles.
            val random = Random(7)
            repeat(650) {
                val px = 112f + random.nextFloat()*176f
                val py = 92f + random.nextFloat()*272f
                val shade = if (random.nextBoolean()) color(0xFF8F4F3A) else color(0xFFFFE9DA)
                oval(c, px, py, 0.42f, 0.42f, (shade and 0x00FFFFFF) or
                    ((18 + random.nextInt(28)) shl 24))
            }
            c.restore()

            // Soft hair shadow around the face.
            stroke(c, Path().apply {
                moveTo(212f,80f); cubicTo(175f,108f,128f,135f,121f,215f)
                cubicTo(118f,260f,112f,290f,104f,315f)
            }, color(0xFF5A2C20), 16f, 38)
            stroke(c, Path().apply {
                moveTo(212f,80f); cubicTo(250f,108f,276f,138f,279f,215f)
                cubicTo(281f,262f,288f,292f,298f,318f)
            }, color(0xFF5A2C20), 16f, 38)

            // Eye sockets, brows and nose shading.
            for (x in listOf(161f,239f)) {
                soft(c,x,202f,31f,15f,color(0xFF8D4F41),80)
                soft(c,x,230f,24f,6f,color(0xFFA0604E),55)
                stroke(c,Path().apply {
                    moveTo(x-21f,190f); quadTo(x,175f,x+27f,187f)
                },color(0xFF5A3828),4f,95)
            }
            soft(c,188f,238f,7f,36f,color(0xFFB0735C),75)
            soft(c,204f,232f,4f,36f,color(0xFFFFF1E4),100)
            soft(c,201f,263f,10f,8f,color(0xFFFFE6D4),110)
            soft(c,201f,278f,21f,7f,color(0xFFA86852),85)
            stroke(c,Path().apply { moveTo(185f,262f); quadTo(178f,275f,190f,274f) },
                color(0xFFA96750),1.4f,170)
            stroke(c,Path().apply { moveTo(215f,262f); quadTo(222f,275f,210f,274f) },
                color(0xFFA96750),1.4f,170)
        }

        frontHair = Bitmap.createBitmap(400, 560, Bitmap.Config.ARGB_8888).also { bitmap ->
            val c = Canvas(bitmap)
            val left = Path().apply {
                moveTo(214f,68f); cubicTo(150f,62f,98f,105f,98f,195f)
                cubicTo(98f,250f,92f,300f,78f,345f)
                cubicTo(112f,320f,120f,270f,119f,225f)
                cubicTo(122f,175f,135f,150f,160f,132f)
                cubicTo(185f,114f,205f,95f,214f,68f); close()
            }
            val right = Path().apply {
                moveTo(208f,68f); cubicTo(275f,66f,306f,118f,303f,200f)
                cubicTo(301f,262f,312f,305f,326f,348f)
                cubicTo(290f,325f,280f,270f,280f,220f)
                cubicTo(278f,180f,270f,152f,250f,134f)
                cubicTo(228f,115f,212f,95f,208f,68f); close()
            }
            gradient(c,left,62f,345f,intArrayOf(color(0xFF43291E),color(0xFF1D110D)))
            gradient(c,right,62f,348f,intArrayOf(color(0xFF43291E),color(0xFF1D110D)))
            val random = Random(11)
            val shades = intArrayOf(color(0xFF2A1710),color(0xFF3A2116),
                color(0xFF4D2E1E),color(0xFF1A0E09),color(0xFF6A432B))
            repeat(420) {
                val side = if (it%2==0) -1f else 1f
                val k = random.nextFloat()
                val strand = Path().apply {
                    moveTo(211f + random.nextFloat()*18f-9f,66f+random.nextFloat()*16f)
                    cubicTo(200f+side*(50f+k*55f),75f+random.nextFloat()*50f,
                        200f+side*(88f+k*36f),165f+random.nextFloat()*85f,
                        200f+side*(90f+k*44f),330f+random.nextFloat()*175f)
                }
                stroke(c,strand,shades[random.nextInt(shades.size)],
                    0.35f+random.nextFloat()*0.6f,90+random.nextInt(90))
            }
            for (side in listOf(-1f,1f)) {
                val shine = Path().apply {
                    moveTo(208f+side*8f,78f)
                    cubicTo(200f+side*55f,92f,200f+side*88f,130f,200f+side*96f,190f)
                }
                stroke(c,shine,color(0xFFC08A62),7f,18)
                stroke(c,shine,color(0xFFC08A62),3f,18)
            }
        }
    }

    private fun drawEyes(c: Canvas, now: Long) {
        val closed = now < blinkUntil
        for (x in listOf(161f,239f)) {
            val left = x-23f
            val right = x+23f
            if (closed) {
                stroke(c,Path().apply { moveTo(left,214f); quadTo(x,224f,right,210f) },
                    color(0xFF2A1510),2.4f)
                continue
            }
            val eye = Path().apply {
                moveTo(left,214f); cubicTo(x-13f,201f,x+10f,199f,right,209f)
                cubicTo(x+12f,222f,x-11f,224f,left,214f); close()
            }
            fill(c,eye,color(0xFFDDD0CC))
            c.save()
            c.clipPath(eye)
            val ix=x+gaze
            paint.shader=RadialGradient(ix,211f,11f,
                intArrayOf(color(0xFF2A140A),color(0xFF7A4A26),color(0xFF5A331A),color(0xFF22110A)),
                floatArrayOf(0.25f,0.6f,0.88f,1f),Shader.TileMode.CLAMP)
            c.drawCircle(ix,211f,11f,paint)
            paint.shader=null
            oval(c,ix,211f,4.6f,4.6f,color(0xFF0D0604))
            oval(c,ix-4f,207f,2.5f,2.5f,Color.WHITE)
            oval(c,ix+4f,215f,1.1f,1.1f,color(0xFFB3FFFFFF))
            c.restore()
            stroke(c,Path().apply {
                moveTo(left,214f); cubicTo(x-13f,201f,x+10f,199f,right,209f)
            },color(0xFF241410),1.9f,235)
            for (i in 0..10) {
                val t=i/10f
                val px=x-13f+26f*t
                val py=205f-5f*(1f-(2f*t-1f)*(2f*t-1f))
                stroke(c,Path().apply {
                    moveTo(px,py); quadTo(px+1.5f,py-3f,px+3f,py-5f)
                },color(0xFF1D0F0B),0.65f,180)
            }
        }
    }

    private fun drawMouth(c: Canvas) {
        val opening = mouthOpen
        val d=opening*13f
        fill(c,Path().apply {
            moveTo(172f,305f); quadTo(200f,303f-d*0.2f,228f,305f)
            quadTo(200f,309f+d*1.5f,172f,305f); close()
        },color(0xFF4A171B))
        if (opening>0.2f) {
            fill(c,Path().apply {
                moveTo(183f,305f); quadTo(200f,304f,217f,305f)
                quadTo(200f,305f+d*0.75f,183f,305f); close()
            },color(0xFFEFE4DD))
        }
        val upper=Path().apply {
            moveTo(172f,305f); quadTo(186f,300f,192f,296f)
            quadTo(196f,294f,200f,298f); quadTo(204f,294f,208f,296f)
            quadTo(214f,300f,228f,305f)
            quadTo(214f,306f-opening*2f,200f,306f-opening*2f)
            quadTo(186f,306f-opening*2f,172f,305f); close()
        }
        gradient(c,upper,294f,307f,if(male) intArrayOf(color(0xFF874D45),color(0xFF985C52)) else intArrayOf(color(0xFFA8484F),color(0xFFBD5B61)))
        val lower=Path().apply {
            moveTo(172f,305f); quadTo(186f,306f+d,200f,306f+d)
            quadTo(214f,306f+d,228f,305f)
            quadTo(217f,322f+d,200f,323f+d)
            quadTo(183f,322f+d,172f,305f); close()
        }
        gradient(c,lower,306f+d,323f+d,
            if(male) intArrayOf(color(0xFF9C6258),color(0xFFB8796D),color(0xFF92584F)) else intArrayOf(color(0xFFBC555C),color(0xFFD4777A),color(0xFFB95A5F)))
        if (opening<0.12f) stroke(c,Path().apply {
            moveTo(172f,305f); quadTo(200f,308f,228f,305f)
        },if(male) color(0xFF633A32) else color(0xFF74292F),1.3f,230)
        soft(c,204f,314f+d,13f,4f,color(0xFFFFD9D4),100)
        soft(c,200f,331f+d,23f,5f,color(0xFFA4624E),65)
    }

    private fun drawHologram(c: Canvas, now: Long) {
        // Face-clipped cyan wireframe, matching the supplied holographic HTML concept.
        c.save()
        c.clipPath(facePath)
        paint.style=Paint.Style.STROKE
        paint.strokeCap=Paint.Cap.ROUND
        paint.strokeWidth=0.62f
        for (row in 0..18) {
            val ny=-0.94f+row*0.104f
            val y=228f+ny*136f
            val taper=kotlin.math.sqrt((1f-ny*ny).coerceAtLeast(0.04f))
            val path=Path()
            for (col in 0..24) {
                val u=-1f+col*(2f/24f)
                val x=200f+u*77f*taper
                val yy=y+abs(u)*2.2f-kotlin.math.cos(u*1.35f)*(0.35f+0.65f*taper)*1.2f
                if(col==0) path.moveTo(x,yy) else path.lineTo(x,yy)
            }
            paint.color=(38+(62f*taper).toInt()).coerceIn(0,100) shl 24 or 0x005CEBFF
            c.drawPath(path,paint)
        }
        for (col in 0..20) {
            val u=-0.96f+col*0.096f
            val path=Path()
            for (row in 0..22) {
                val ny=-0.96f+row*(1.92f/22f)
                val taper=kotlin.math.sqrt((1f-ny*ny).coerceAtLeast(0.035f))
                val x=200f+u*77f*taper
                val y=228f+ny*136f+abs(u)*1.8f
                if(row==0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            paint.color=0x335CEBFF
            c.drawPath(path,paint)
        }
        paint.style=Paint.Style.FILL
        for(row in 1..17 step 2) {
            val ny=-0.94f+row*0.104f
            val taper=kotlin.math.sqrt((1f-ny*ny).coerceAtLeast(0.04f))
            for(col in 0..12) {
                val u=-1f+col*(2f/12f)
                paint.color=if((row+col)%3==0) 0x8868F2FF.toInt() else 0x445CEBFF
                c.drawCircle(200f+u*77f*taper,228f+ny*136f+abs(u)*2f,0.75f,paint)
            }
        }
        c.restore()
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=1.7f
        paint.color=0xAA56E9FF.toInt()
        c.drawPath(facePath,paint)
        paint.strokeWidth=0.7f
        paint.color=0x5568E8FF
        var y=116f
        while(y<347f) { c.drawLine(124f,y,276f,y,paint); y+=11f }
        paint.style=Paint.Style.FILL

        val shimmer=0.55f+0.45f*sin(now/700.0).toFloat()
        val glints=arrayOf(floatArrayOf(96f,150f),floatArrayOf(304f,174f),
            floatArrayOf(99f,252f),floatArrayOf(301f,293f),floatArrayOf(133f,367f),floatArrayOf(269f,379f))
        for(i in glints.indices) {
            paint.color=if(i%2==0) 0xAA63EDFF.toInt() else 0x7766DFFF
            c.drawCircle(glints[i][0],glints[i][1],(1.2f+shimmer)*(if(i%2==0) 1f else 0.75f),paint)
        }
        val progress=(now%4200L)/4200f
        val scanY=106f+progress*330f
        paint.shader=LinearGradient(0f,scanY-13f,0f,scanY+13f,
            0x003CEBFF,0x443CEBFF,Shader.TileMode.CLAMP)
        c.drawRect(50f,scanY-13f,350f,scanY+13f,paint)
        paint.shader=null
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=1f
        paint.color=0x554CEBFF
        c.drawArc(RectF(58f,26f,342f,520f),198f,54f,false,paint)
        c.drawArc(RectF(58f,26f,342f,520f),288f,54f,false,paint)
        paint.color=0x7765EFFF
        paint.strokeWidth=1.1f
        c.drawOval(RectF(72f,516f,328f,545f),paint)
        if(speaking) {
            val pulse=0.5f+0.5f*sin(now/180.0).toFloat()
            paint.color=0x8871EFFF.toInt()
            paint.strokeWidth=1.4f
            c.drawArc(RectF(46f-pulse*4f,44f,354f+pulse*4f,510f),210f,42f,false,paint)
            c.drawArc(RectF(46f-pulse*4f,44f,354f+pulse*4f,510f),288f,42f,false,paint)
            paint.strokeWidth=2f
            for(i in 0 until 15) {
                val energy=abs(sin(now/150.0+i*0.72)).toFloat()
                val bar=4f+energy*(if(i%3==0) 15f else 9f)
                paint.color=if(i%3==0) 0xBB65EFFF.toInt() else 0x7765DFFF
                c.drawLine(144f+i*8f,538f,144f+i*8f,538f-bar,paint)
            }
        }
        paint.style=Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val under=base ?: return
        val over=frontHair ?: return
        val now=SystemClock.uptimeMillis()
        val target=if(speaking) abs(sin(now/95.0)*sin(now/260.0)).toFloat() else 0f
        mouthOpen+=(target-mouthOpen)*0.35f
        if(now>=nextBlink && blinkUntil==0L) {
            blinkUntil=now+145L
            nextBlink=now+2400L+Random.nextLong(2600L)
        }
        if(blinkUntil!=0L && now>=blinkUntil) blinkUntil=0L
        if(now>=nextGaze) {
            gazeTarget=if(Random.nextFloat()<0.65f) 0f else Random.nextFloat()*4f-2f
            nextGaze=now+1200L+Random.nextLong(2000L)
        }
        gaze+=(gazeTarget-gaze)*0.15f

        val scale=max(width/400f,height/560f)
        val dx=(width-400f*scale)/2f
        val dy=(height-560f*scale)/2f
        canvas.save()
        canvas.translate(dx,dy)
        canvas.scale(scale,scale)
        val breath=1f+sin(now/660.0).toFloat()*0.003f
        canvas.save()
        canvas.scale(breath,breath,200f,560f)
        canvas.drawBitmap(under,0f,0f,bitmapPaint)
        drawEyes(canvas,now)
        drawMouth(canvas)
        canvas.drawBitmap(over,0f,0f,bitmapPaint)
        canvas.restore()
        drawHologram(canvas,now)
        canvas.restore()
        postInvalidateDelayed(90L)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        base?.recycle()
        frontHair?.recycle()
        base=null
        frontHair=null
    }
}
