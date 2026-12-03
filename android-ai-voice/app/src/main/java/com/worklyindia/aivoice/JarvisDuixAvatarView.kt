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
        // Keep the avatar video clean: no Sophie/Standby status overlay on the call screen.
        statusLabel.visibility = View.GONE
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
private class TalkingPortraitView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    @Volatile private var speaking = false
    private var frame = 0
    private var phase = 0f

    fun setSpeaking(value: Boolean) {
        if (speaking != value) {
            speaking = value
            invalidate()
        }
    }

    private fun fill(color: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.strokeWidth = 1f
    }

    private fun oval(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
        fill(color)
        canvas.drawOval(l, t, r, b, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val s = minOf(w / 390f, h / 560f).coerceAtLeast(0.48f)
        fun p(v: Float) = v * s
        val cx = w * 0.5f
        val bob = if (speaking) kotlin.math.sin(phase.toDouble()).toFloat() * p(2.2f)
                  else kotlin.math.sin(frame * 0.035).toFloat() * p(1.2f)
        val breath = kotlin.math.sin(frame * 0.028).toFloat() * p(1.8f)
        val hairSway = kotlin.math.sin(frame * 0.022).toFloat() * p(1.6f)
        val cy = h * 0.405f + bob

        // Deep, softly lit video-call background.
        fill(Color.rgb(5, 10, 20))
        paint.shader = LinearGradient(0f, 0f, w, h,
            intArrayOf(Color.rgb(15, 55, 76), Color.rgb(7, 20, 37), Color.rgb(4, 9, 18)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        paint.shader = LinearGradient(cx, h * 0.18f, cx, h,
            0x0039D8F5, 0x4439D8F5, Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(190f), cy-p(230f), cx+p(190f), h+p(100f), paint)
        // Soft radial projector bloom behind the subject; no bitmap or GPU model.
        val bloom = 0.78f + 0.22f*kotlin.math.sin(phase.toDouble()*0.55).toFloat()
        paint.shader = RadialGradient(cx, cy-p(28f), p(210f),
            intArrayOf(0x4436DFFF,0x1B20B8E8,0x0010A9D8),
            floatArrayOf(0f,0.58f,1f), Shader.TileMode.CLAMP)
        paint.alpha = (190*bloom).toInt()
        canvas.drawCircle(cx,cy-p(28f),p(210f),paint)
        paint.alpha = 255
        paint.shader = null

        // Subtle head sway; keep the movement restrained so it feels human, not robotic.
        val headTilt = if (speaking) kotlin.math.sin(phase.toDouble() * 0.42).toFloat() * 1.35f
                       else kotlin.math.sin(frame * 0.018).toFloat() * 0.65f
        canvas.save()
        canvas.rotate(headTilt, cx, cy)

        // Shoulders, clothing and neck.
        fill(Color.rgb(8, 48, 72))
        val shoulders = Path().apply {
            moveTo(cx-p(155f), h+p(45f))
            quadTo(cx-p(148f), cy+p(210f)+breath, cx-p(65f), cy+p(185f)+breath)
            lineTo(cx+p(65f), cy+p(185f)+breath)
            quadTo(cx+p(148f), cy+p(210f)+breath, cx+p(155f), h+p(45f))
            close()
        }
        canvas.drawPath(shoulders, paint)
        paint.shader = LinearGradient(cx-p(110f), cy+p(170f), cx+p(100f), h,
            Color.rgb(25, 139, 174), Color.rgb(5, 27, 55), Shader.TileMode.CLAMP)
        canvas.drawPath(shoulders, paint)
        paint.shader = null
        fill(Color.rgb(68, 151, 174))
        canvas.drawRoundRect(RectF(cx-p(34f),cy+p(103f),cx+p(34f),cy+p(218f)),p(22f),p(22f),paint)
        paint.shader = LinearGradient(cx-p(30f),cy+p(110f),cx+p(35f),cy+p(205f),
            Color.rgb(174,239,245),Color.rgb(34,104,145),Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(cx-p(31f),cy+p(105f)+breath*0.45f,cx+p(31f),cy+p(218f)+breath),p(20f),p(20f),paint)
        paint.shader = null

        // Two animated holographic arms and hands. Gestures stay subtle and
        // lightweight: a gentle alternating welcome/explanatory motion.
        val gesture = kotlin.math.sin(frame * 0.045).toFloat()
        val gesture2 = kotlin.math.sin(frame * 0.045 + 1.25).toFloat()
        for (side in listOf(-1f, 1f)) {
            val motion = if (side < 0f) gesture else gesture2
            val shoulderX = cx + side*p(112f)
            val shoulderY = cy + p(171f) + breath
            val elbowX = cx + side*p(91f) - side*motion*p(8f)
            val elbowY = cy + p(222f) - motion*p(7f)
            val wristX = cx + side*p(53f) - side*motion*p(15f)
            val wristY = cy + p(241f) - motion*p(12f)
            val arm = Path().apply {
                moveTo(shoulderX, shoulderY)
                cubicTo(shoulderX-side*p(4f), shoulderY+p(28f),
                    elbowX+side*p(13f), elbowY-p(10f), elbowX, elbowY)
                cubicTo(elbowX-side*p(12f), elbowY+p(13f),
                    wristX-side*p(10f), wristY-p(8f), wristX, wristY)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = p(23f)
            paint.color = 0x8847BFEA.toInt()
            canvas.drawPath(arm, paint)
            paint.strokeWidth = p(15f)
            paint.color = 0xAA8CEFFF.toInt()
            canvas.drawPath(arm, paint)
            paint.strokeWidth = p(2f)
            paint.color = 0xDDF0FFFF.toInt()
            canvas.drawPath(arm, paint)
            paint.style = Paint.Style.FILL

            // Palm and five individually moving fingers.
            val palm = RectF(wristX-p(13f), wristY-p(11f), wristX+p(13f), wristY+p(17f))
            paint.shader = LinearGradient(palm.left,palm.top,palm.right,palm.bottom,
                Color.rgb(218,255,255), Color.rgb(50,151,194), Shader.TileMode.CLAMP)
            canvas.drawOval(palm, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = p(5.5f)
            paint.color = 0xBB8CEFFF.toInt()
            for (finger in -2..2) {
                val spread = p(finger*5.2f)
                val lift = p((2- kotlin.math.abs(finger))*4f) + motion*p(3f)
                val startX = wristX + spread*0.55f
                val startY = wristY-p(5f)
                val endX = wristX + spread + side*motion*p(2f)
                val endY = wristY-p(20f)-lift
                canvas.drawLine(startX,startY,endX,endY,paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(endX,endY,p(2.7f),paint)
                paint.style = Paint.Style.STROKE
            }
            paint.style = Paint.Style.FILL
            paint.color = 0x8868E8FF.toInt()
            canvas.drawCircle(wristX,wristY+p(5f),p(3f),paint)
        }

        // Hair silhouette behind the face.
        fill(Color.rgb(5, 30, 56))
        canvas.drawOval(cx-p(119f),cy-p(183f),cx+p(119f),cy+p(177f),paint)
        paint.shader = LinearGradient(cx-p(110f),cy-p(170f),cx+p(115f),cy+p(175f),
            Color.rgb(72, 205, 231),Color.rgb(4, 24, 58),Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(114f),cy-p(178f),cx+p(114f),cy+p(174f),paint)
        paint.shader = null

        // Ears and face with warm multi-stop skin shading.
        oval(canvas,cx-p(91f),cy-p(10f),cx-p(67f),cy+p(43f),Color.rgb(87, 177, 194))
        oval(canvas,cx+p(67f),cy-p(10f),cx+p(91f),cy+p(43f),Color.rgb(87, 177, 194))
        // Sculpted face contour: narrower temples, soft cheek volume and a tapered jaw.
        val faceShape = Path().apply {
            moveTo(cx, cy-p(133f))
            cubicTo(cx-p(47f),cy-p(137f),cx-p(81f),cy-p(99f),cx-p(79f),cy-p(42f))
            cubicTo(cx-p(78f),cy+p(28f),cx-p(54f),cy+p(91f),cx-p(19f),cy+p(126f))
            cubicTo(cx-p(8f),cy+p(137f),cx+p(8f),cy+p(137f),cx+p(19f),cy+p(126f))
            cubicTo(cx+p(54f),cy+p(91f),cx+p(78f),cy+p(28f),cx+p(79f),cy-p(42f))
            cubicTo(cx+p(81f),cy-p(99f),cx+p(47f),cy-p(137f),cx,cy-p(133f)
            close()
        }
        paint.shader = LinearGradient(cx-p(75f),cy-p(116f),cx+p(68f),cy+p(132f),
            intArrayOf(Color.rgb(229,255,255),Color.rgb(158,226,239),Color.rgb(94,166,199),Color.rgb(39,91,137)),
            floatArrayOf(0f,0.43f,0.78f,1f),Shader.TileMode.CLAMP)
        canvas.drawPath(faceShape,paint)
        paint.shader = null

        // Port of the supplied HTML holographic surface mesh.
        // The Android version keeps the same face silhouette and uses a compact
        // parametric wireframe so it remains suitable for 6 GB devices.
        canvas.save()
        canvas.clipPath(faceShape)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = p(0.62f)
        for (row in 0..18) {
            val ny = -0.94f + row * 0.104f
            val y = cy + ny * p(132f)
            val taper = kotlin.math.sqrt((1f - ny * ny).coerceAtLeast(0.04f))
            val half = p(77f) * taper
            val points = Path()
            for (col in 0..24) {
                val u = -1f + col * (2f / 24f)
                val x = cx + u * half
                val depth = kotlin.math.cos(u * 1.35f) * (0.35f + 0.65f * taper)
                val yy = y + kotlin.math.abs(u) * p(2.2f) - depth * p(1.2f)
                if (col == 0) points.moveTo(x, yy) else points.lineTo(x, yy)
            }
            val alpha = (38f + 62f * taper).toInt().coerceIn(0, 100)
            paint.color = (alpha shl 24) or 0x005CEBFF
            canvas.drawPath(points, paint)
        }
        for (col in 0..20) {
            val u = -0.96f + col * 0.096f
            val points = Path()
            for (row in 0..22) {
                val ny = -0.96f + row * (1.92f / 22f)
                val taper = kotlin.math.sqrt((1f - ny * ny).coerceAtLeast(0.035f))
                val x = cx + u * p(77f) * taper
                val y = cy + ny * p(132f) + kotlin.math.abs(u) * p(1.8f)
                if (row == 0) points.moveTo(x, y) else points.lineTo(x, y)
            }
            paint.color = 0x335CEBFF
            canvas.drawPath(points, paint)
        }
        // Sparse luminous vertices make the surface read as a live projection.
        paint.style = Paint.Style.FILL
        for (row in 1..17 step 2) {
            val ny = -0.94f + row * 0.104f
            val taper = kotlin.math.sqrt((1f - ny * ny).coerceAtLeast(0.04f))
            for (col in 0..12) {
                val u = -1f + col * (2f / 12f)
                val x = cx + u * p(77f) * taper
                val y = cy + ny * p(132f) + kotlin.math.abs(u) * p(2f)
                paint.color = if ((row + col) % 3 == 0) 0x8868F2FF.toInt() else 0x445CEBFF
                canvas.drawCircle(x, y, p(0.75f), paint)
            }
        }
        canvas.restore()
        paint.style = Paint.Style.FILL

        // Natural cheek and jaw modelling, kept translucent rather than cartoon blush.
        paint.shader = LinearGradient(cx-p(67f),cy+p(17f),cx-p(28f),cy+p(78f),
            0x3347D9F5,0x0047D9F5,Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(76f),cy+p(12f),cx-p(24f),cy+p(83f),paint)
        paint.shader = LinearGradient(cx+p(67f),cy+p(17f),cx+p(28f),cy+p(78f),
            0x3347D9F5,0x0047D9F5,Shader.TileMode.CLAMP)
        canvas.drawOval(cx+p(24f),cy+p(12f),cx+p(76f),cy+p(83f),paint)
        paint.shader = LinearGradient(cx-p(28f),cy-p(120f),cx+p(26f),cy-p(35f),
            0x66E8FFFF,0x00E8FFFF,Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(38f),cy-p(119f),cx+p(27f),cy-p(36f),paint)
        paint.shader = null

        // Side locks frame the face.
        paint.shader = LinearGradient(cx-p(105f),cy-p(90f),cx-p(72f),cy+p(145f),
            Color.rgb(20,105,143),Color.rgb(3,25,55),Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(cx-p(105f),cy-p(91f),cx-p(76f),cy+p(151f)),p(23f),p(23f),paint)
        paint.shader = LinearGradient(cx+p(76f),cy-p(90f),cx+p(105f),cy+p(145f),
            Color.rgb(14,83,129),Color.rgb(2,22,49),Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(cx+p(76f),cy-p(91f),cx+p(105f),cy+p(151f)),p(23f),p(23f),paint)
        paint.shader = null

        // Brows.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = p(4.2f)
        paint.color = Color.rgb(17,67,100)
        canvas.drawPath(Path().apply {
            moveTo(cx-p(58f),cy-p(49f)); quadTo(cx-p(40f),cy-p(59f),cx-p(22f),cy-p(49f))
        },paint)
        canvas.drawPath(Path().apply {
            moveTo(cx+p(22f),cy-p(49f)); quadTo(cx+p(40f),cy-p(59f),cx+p(58f),cy-p(49f))
        },paint)
        paint.style = Paint.Style.FILL

        // Eyes: blink every few seconds, with a gentle gaze shift.
        val blinkCycle=frame%83
        val blink=when(blinkCycle) { 0 -> 0.78f; 1 -> 0.34f; 2 -> 0.72f; else -> 1f }
        val gaze = if (speaking) kotlin.math.sin(phase.toDouble()*0.55).toFloat()*p(2f)
                   else kotlin.math.sin(frame*0.025).toFloat()*p(1.8f)
        for (side in listOf(-1f,1f)) {
            val ex = cx + side*p(40f)
            val eyeTop = cy-p(35f)
            val eyeBottom = eyeTop + p(23f*blink)
            // Soft socket shadow and almond-shaped eye.
            paint.shader = LinearGradient(ex,eyeTop-p(5f),ex,eyeTop+p(29f),
                0x557A4544,0x007A4544,Shader.TileMode.CLAMP)
            canvas.drawOval(ex-p(21f),eyeTop-p(5f),ex+p(21f),eyeTop+p(31f),paint)
            paint.shader = null
            fill(Color.rgb(255,250,245))
            canvas.drawOval(ex-p(17f),eyeTop,ex+p(17f),eyeBottom,paint)
            if (blink > 0.35f) {
                val irisTop=eyeTop+p(2f)
                val irisBottom=eyeTop+p(21f*blink)
                paint.shader=LinearGradient(ex,irisTop,ex,irisBottom,
                    intArrayOf(Color.rgb(92,226,244),Color.rgb(21,115,164),Color.rgb(8,39,76)),
                    null,Shader.TileMode.CLAMP)
                canvas.drawOval(ex-p(8f)+gaze,irisTop,ex+p(8f)+gaze,irisBottom,paint)
                paint.shader=null
                oval(canvas,ex-p(4.4f)+gaze,eyeTop+p(5f),ex+p(4.4f)+gaze,eyeTop+p(18f*blink),Color.rgb(4,35,66))
                oval(canvas,ex-p(3.1f)+gaze,eyeTop+p(5f),ex+p(0.4f)+gaze,eyeTop+p(9f),Color.WHITE)
                oval(canvas,ex+p(2f)+gaze,eyeTop+p(12f),ex+p(4f)+gaze,eyeTop+p(15f),0x99FFFFFF.toInt())
            }
            // Fine upper lashes give the eyes more definition at call-screen size.
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = p(0.8f)
            paint.color = 0xAA49343A.toInt()
            for (lashIndex in 0..2) {
                val lx = ex + p(10f + lashIndex*3.2f)
                canvas.drawLine(lx,eyeTop+p(2f),lx+p(2.5f),eyeTop-p(3f+lashIndex),paint)
            }
            // Upper eyeliner, tapered outer corner and lower waterline.
            paint.style=Paint.Style.STROKE
            paint.strokeCap=Paint.Cap.ROUND
            paint.strokeWidth=p(2.5f)
            paint.color=Color.rgb(12,64,94)
            canvas.drawPath(Path().apply {
                moveTo(ex-p(18f),eyeTop+p(5f))
                quadTo(ex,eyeTop-p(5f),ex+p(19f),eyeTop+p(5f))
                moveTo(ex+p(15f),eyeTop+p(4f)); lineTo(ex+p(21f),eyeTop-p(1f))
            },paint)
            paint.strokeWidth=p(1.1f)
            paint.color=0x8871D9E8.toInt()
            canvas.drawPath(Path().apply {
                moveTo(ex-p(14f),eyeTop+p(19f*blink))
                quadTo(ex,eyeTop+p(27f*blink),ex+p(14f),eyeTop+p(19f*blink))
            },paint)
            paint.style=Paint.Style.FILL
        }

        // Softly sculpted nose: bridge highlight, alar shadows and subtle nostrils.
        paint.shader=LinearGradient(cx-p(13f),cy-p(18f),cx+p(12f),cy+p(39f),
            intArrayOf(0x00FFFFFF,0x22FFFFFF,0x338A514B,0x008A514B),
            floatArrayOf(0f,0.42f,0.82f,1f),Shader.TileMode.CLAMP)
        canvas.drawOval(cx-p(12f),cy-p(16f),cx+p(12f),cy+p(39f),paint)
        paint.shader=null
        paint.style=Paint.Style.STROKE
        paint.strokeCap=Paint.Cap.ROUND
        paint.strokeWidth=p(1.5f)
        paint.color=0x668D5A55
        canvas.drawPath(Path().apply {
            moveTo(cx+p(1f),cy-p(12f)); quadTo(cx-p(1f),cy+p(15f),cx-p(8f),cy+p(29f))
            quadTo(cx-p(5f),cy+p(36f),cx,cy+p(36f))
            quadTo(cx+p(6f),cy+p(36f),cx+p(10f),cy+p(29f))
        },paint)
        paint.strokeWidth=p(1.15f)
        paint.color=0x77834F4A
        canvas.drawPath(Path().apply {
            moveTo(cx-p(10f),cy+p(29f)); quadTo(cx-p(6f),cy+p(34f),cx-p(3f),cy+p(30f))
            moveTo(cx+p(4f),cy+p(30f)); quadTo(cx+p(8f),cy+p(34f),cx+p(11f),cy+p(29f))
        },paint)
        paint.strokeWidth=p(1.0f)
        paint.color=0x55FFFFFF
        canvas.drawLine(cx-p(1f),cy-p(8f),cx-p(3f),cy+p(16f),paint)
        paint.style=Paint.Style.FILL

        // Defined cupid's-bow lips with speech-driven opening.
        val mouthOpen=if(speaking) (0.5f+0.5f*kotlin.math.sin(phase.toDouble()*2.8).toFloat()) else 0.035f
        val mouthY=cy+p(70f)
        val lipPath=Path().apply {
            moveTo(cx-p(21f),mouthY)
            cubicTo(cx-p(13f),mouthY-p(7f),cx-p(7f),mouthY-p(8f),cx,mouthY-p(3.5f))
            cubicTo(cx+p(7f),mouthY-p(8f),cx+p(13f),mouthY-p(7f),cx+p(21f),mouthY)
            cubicTo(cx+p(13f),mouthY+p(7f+mouthOpen*7f),cx-p(13f),mouthY+p(7f+mouthOpen*7f),cx-p(21f),mouthY)
            close()
        }
        paint.shader=LinearGradient(cx,mouthY-p(8f),cx,mouthY+p(15f),
            intArrayOf(Color.rgb(151,231,239),Color.rgb(27,104,150)),null,Shader.TileMode.CLAMP)
        canvas.drawPath(lipPath,paint)
        paint.shader=null
        if(mouthOpen>0.28f) {
            fill(Color.rgb(4,34,61))
            canvas.drawOval(RectF(cx-p(13f),mouthY-p(1f),cx+p(13f),mouthY+p(4f+mouthOpen*7f)),paint)
            oval(canvas,cx-p(10f),mouthY+p(1f),cx+p(10f),mouthY+p(4f),0xFFEBD9D0.toInt())
        } else {
            paint.style=Paint.Style.STROKE
            paint.strokeWidth=p(1.1f)
            paint.color=0x99D8FFFF.toInt()
            canvas.drawLine(cx-p(10f),mouthY+p(1f),cx+p(10f),mouthY+p(1f),paint)
            paint.style=Paint.Style.FILL
        }
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=p(0.9f)
        paint.color=0x66C8FFFF
        canvas.drawPath(Path().apply {
            moveTo(cx-p(14f),mouthY-p(3f)); quadTo(cx-p(5f),mouthY-p(7f),cx,mouthY-p(3.5f))
            quadTo(cx+p(8f),mouthY-p(7f),cx+p(14f),mouthY-p(3f))
        },paint)
        paint.style=Paint.Style.FILL

        // Front fringe with layered locks and subtle highlights.
        fill(Color.rgb(4,35,63))
        val fringe = Path().apply {
            moveTo(cx-p(82f),cy-p(64f))
            quadTo(cx-p(78f),cy-p(180f),cx-p(7f),cy-p(163f))
            quadTo(cx+p(61f),cy-p(164f),cx+p(84f),cy-p(55f))
            quadTo(cx+p(54f),cy-p(91f),cx+p(22f),cy-p(91f))
            quadTo(cx-p(2f),cy-p(86f),cx-p(24f),cy-p(67f))
            quadTo(cx-p(50f),cy-p(49f),cx-p(82f),cy-p(64f))
            close()
        }
        paint.shader = LinearGradient(cx-p(65f),cy-p(170f),cx+p(75f),cy-p(48f),
            intArrayOf(Color.rgb(136,244,255),Color.rgb(28,126,177),Color.rgb(3,24,57)),
            null,Shader.TileMode.CLAMP)
        canvas.drawPath(fringe,paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = p(1.4f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0x66A7F7FF
        canvas.drawPath(Path().apply {
            moveTo(cx-p(53f),cy-p(126f)); quadTo(cx-p(21f),cy-p(151f),cx-p(9f),cy-p(103f))
            moveTo(cx+p(13f),cy-p(145f)); quadTo(cx+p(65f),cy-p(128f),cx+p(67f),cy-p(83f))
        },paint)
        paint.style = Paint.Style.FILL

        // Fine hair strands add depth without expensive bitmap/model assets.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = p(1.1f)
        paint.color = 0x66A7F7FF
        canvas.drawPath(Path().apply {
            moveTo(cx-p(96f)+hairSway,cy-p(48f)); quadTo(cx-p(120f)+hairSway,cy+p(42f),cx-p(88f)+hairSway,cy+p(124f))
            moveTo(cx+p(96f)+hairSway,cy-p(45f)); quadTo(cx+p(120f)+hairSway,cy+p(40f),cx+p(88f)+hairSway,cy+p(124f))
            moveTo(cx-p(42f),cy-p(174f)); quadTo(cx+p(3f),cy-p(191f),cx+p(43f),cy-p(165f))
        },paint)
        paint.style = Paint.Style.FILL

        // Holographic finishing: restrained cyan rim light keeps the face human,
        // while scan lines and a few floating points create a live AI projection.
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = p(2.0f)
        paint.color = 0xAA56E9FF.toInt()
        canvas.drawPath(faceShape, paint)
        // Fine luminous hairline accents and temple highlights.
        paint.strokeWidth = p(1.05f)
        paint.color = 0x8873EFFF.toInt()
        canvas.drawPath(Path().apply {
            moveTo(cx-p(82f),cy-p(62f))
            quadTo(cx-p(99f),cy+p(18f),cx-p(82f),cy+p(111f))
            moveTo(cx+p(82f),cy-p(62f))
            quadTo(cx+p(99f),cy+p(18f),cx+p(82f),cy+p(111f))
            moveTo(cx-p(48f),cy-p(120f))
            quadTo(cx,cy-p(145f),cx+p(48f),cy-p(120f))
        },paint)
        paint.strokeWidth = p(0.8f)
        paint.color = 0x5568E8FF.toInt()
        canvas.save()
        canvas.clipPath(faceShape)
        var scanY = cy-p(112f)
        while (scanY < cy+p(119f)) {
            canvas.drawLine(cx-p(76f), scanY, cx+p(76f), scanY, paint)
            scanY += p(11f)
        }
        canvas.restore()
        paint.style = Paint.Style.FILL
        // Sparse particles drift slowly around the silhouette, not across facial features.
        val shimmer = (0.55f + 0.45f*kotlin.math.sin(phase.toDouble()*0.7).toFloat())
        val glints = arrayOf(
            floatArrayOf(-96f,-72f), floatArrayOf(94f,-54f),
            floatArrayOf(-101f,24f), floatArrayOf(102f,67f),
            floatArrayOf(-67f,139f), floatArrayOf(72f,151f)
        )
        for (i in glints.indices) {
            val g = glints[i]
            val drift = kotlin.math.sin(phase.toDouble()*0.22+i*1.7).toFloat()*p(4f)
            paint.color = if (i % 2 == 0) 0xAA63EDFF.toInt() else 0x7766DFFF.toInt()
            canvas.drawCircle(cx+p(g[0])+drift, cy+p(g[1])-drift*0.45f,
                p((1.2f+shimmer)*if(i%2==0) 1f else 0.75f), paint)
        }
        // A moving luminous scan band gives the projection a premium hologram feel.
        val scanProgress = ((phase*0.035f) % 1f)
        val scanBandY = h*0.19f + (h*0.61f)*scanProgress
        paint.shader = LinearGradient(0f,scanBandY-p(13f),0f,scanBandY+p(13f),
            0x003CEBFF,0x443CEBFF,Shader.TileMode.CLAMP)
        canvas.drawRect(cx-p(148f),scanBandY-p(13f),cx+p(148f),scanBandY+p(13f),paint)
        paint.shader = null
        // Thin holographic floor/grid lines anchor the projected bust in the call view.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = p(0.7f)
        paint.color = 0x223CDFFF
        for (grid in 0..3) {
            val gy = h-p(18f+grid*8f)
            canvas.drawLine(cx-p(115f-grid*8f),gy,cx+p(115f-grid*8f),gy,paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0x3370EFFF
        paint.strokeWidth = p(5f)
        paint.style = Paint.Style.STROKE
        canvas.drawArc(RectF(cx-p(91f),cy-p(143f),cx+p(91f),cy+p(143f)),205f,42f,false,paint)
        canvas.drawArc(RectF(cx-p(91f),cy-p(143f),cx+p(91f),cy+p(143f)),293f,42f,false,paint)
        // Wider projection rings echo the premium holographic video-call mockup.
        paint.strokeWidth = p(1.0f)
        paint.color = 0x554CEBFF
        canvas.drawArc(RectF(cx-p(142f),cy-p(202f),cx+p(142f),cy+p(238f)),198f,54f,false,paint)
        canvas.drawArc(RectF(cx-p(142f),cy-p(202f),cx+p(142f),cy+p(238f)),288f,54f,false,paint)
        // Small luminous floor ellipse anchors the bust like a projected avatar.
        paint.strokeWidth = p(1.1f)
        paint.color = 0x7765EFFF
        canvas.drawOval(RectF(cx-p(128f),h-p(42f),cx+p(128f),h-p(13f)),paint)
        paint.style = Paint.Style.FILL

        // Voice-reactive holographic equalizer halo, enabled only while speaking.
        if (speaking) {
            val pulse = 0.5f + 0.5f*kotlin.math.sin(phase.toDouble()*1.8).toFloat()
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = p(1.4f + pulse*0.8f)
            paint.color = 0x6671EFFF
            val ring = RectF(cx-p(153f-pulse*5f),cy-p(178f-pulse*4f),cx+p(153f-pulse*5f),cy+p(205f-pulse*4f))
            canvas.drawArc(ring,210f,42f,false,paint)
            canvas.drawArc(ring,288f,42f,false,paint)
            paint.strokeWidth = p(2f)
            for (i in 0 until 15) {
                val x = cx + (i-7)*p(8f)
                val energy = kotlin.math.abs(kotlin.math.sin(phase.toDouble()*1.25+i*0.72)).toFloat()
                val bar = p(4f + energy*(if (i%3==0) 15f else 9f))
                paint.color = if (i%3==0) 0xBB65EFFF.toInt() else 0x7765DFFF
                canvas.drawLine(x,h-p(25f),x,h-p(25f)-bar,paint)
            }
            paint.style = Paint.Style.FILL
        }

        // Soft collarbone light follows the breathing motion.
        paint.shader = LinearGradient(cx-p(72f),cy+p(171f)+breath,cx+p(72f),cy+p(171f)+breath,
            0x007BEFFF,0x447BEFFF,Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(cx-p(70f),cy+p(166f)+breath,cx+p(70f),cy+p(170f)+breath),p(3f),p(3f),paint)
        paint.shader = null
        canvas.restore()

        frame++
        phase += if (speaking) 0.34f else 0.045f
        // 11 fps is enough for blink/lip movement while keeping CPU and battery modest.
        postInvalidateDelayed(90L)
    }
}
