package com.worklyindia.aivoice

import android.Manifest
import android.annotation.SuppressLint
import androidx.activity.ComponentActivity
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.View
import android.widget.FrameLayout
import android.graphics.drawable.Drawable
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Tasks

/**
 * Hands-free foreground voice conversation. Uses the exact downloaded STT/TTS
 * packs selected in JARVIS Setup. Background wake-word listening is enabled separately
 * through Assistant Tools so Android can show its persistent microphone notification.
 */
class JarvisCallActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val ended = AtomicBoolean(false)
    private val turnRunning = AtomicBoolean(false)
    @Volatile private var activeRecorder: AudioRecord? = null
    @Volatile private var bargeInMonitor: JarvisBargeInMonitor? = null
    private var player: MediaPlayer? = null
    @Volatile private var micMuted = false
    @Volatile private var speakerEnabled = true
    @Volatile private var cameraEnabled = true
    private var cameraPreview: PreviewView? = null
    private var cameraPreviewFrame: FrameLayout? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraLensFacing = CameraSelector.LENS_FACING_FRONT
    private val cameraAnalysisBusy = AtomicBoolean(false)
    @Volatile private var lastCameraAnalysisAt = 0L
    @Volatile private var liveCameraContext = "No live camera scene has been analyzed yet."
    private var liveObjectDetector: ObjectDetector? = null
    private var liveTextRecognizer: TextRecognizer? = null
    @Volatile private var pendingBargeInSamples: FloatArray? = null
    @Volatile private var waitingForManualStep = false
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var reply: TextView
    private lateinit var liveCaption: TextView
    private val captionHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var captionPlayback: Runnable? = null
    private var captionHiding = false
    private var mobileCaptionText = ""
    @Volatile private var pendingCaptionTimeline: JarvisSpeechTimeline? = null
    private lateinit var hologram: JarvisDuixAvatarView
    private var activeAvatar: Pair<String, String> = "" to ""
    private val history = StringBuilder(
        "System: You are JARVIS, a warm and natural mobile AI companion. " +
            "Understand Hindi, Hinglish, Gujarati and English. Reply naturally in the user's language, " +
            "keep spoken answers brief, and use JARVIS Mobile Control for supported phone tasks.\n"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        applyImmersiveCallUi()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        // Reuse the shared AI Chat conversation context in Video Call.
        JarvisConversationMemory.recentTurns(this, 100).forEach { turn ->
            history.append("User: ").append(turn.user).append("\n")
                .append("Assistant: ").append(turn.assistant).append("\n")
        }
        intent.getStringExtra(EXTRA_VISION_CONTEXT)?.takeIf { it.isNotBlank() }?.let {
            history.append("Visual context from the user's live camera analysis (text only; no image was shared): ")
                .append(it).append("\n")
        }

        val cfg = JarvisSettingsStore.read(this)
        if (cfg.apiKey.isBlank() && JarvisApiStore.entries(this).isEmpty() &&
            JarvisSettingsStore.selectedLocalQwenModel(this) == null
        ) {
            status.text = "JARVIS Setup incomplete. Save an AI provider in AI API Manager or select a downloaded Local Qwen model first."
            return
        }
        status.text = if (activeAvatar.second.isBlank()) "No Active Avatar. Open Avatar Downloads and set one active." else "Preparing " + activeAvatar.first + " avatar and speech models…"
        hologram.prepare()
        if (offerInterruptedTaskRecovery(cfg)) return
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.RECORD_AUDIO
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.CAMERA
        if (needed.isEmpty()) {
            startListening()
            startFrontCamera()
        } else requestPermissions(needed.toTypedArray(), REQUEST_MIC)
    }

    /** Recover a task interrupted by process death before reopening the microphone. */
    private fun offerInterruptedTaskRecovery(cfg: JarvisSettingsStore.Config): Boolean {
        val task = JarvisAgentTaskManager.recoverInterrupted(this) ?: return false
        if (task.state != JarvisAgentTaskManager.State.PAUSED) return false
        android.app.AlertDialog.Builder(this)
            .setTitle("Resume previous JARVIS task?")
            .setMessage(
                "Task: ${task.request.take(260)}\n\nProgress: ${task.completedSteps}/${task.totalSteps} steps. " +
                    "The interrupted step will be checked again against the current phone screen."
            )
            .setPositiveButton("Review & resume") { _, _ ->
                status.text = "Recovering saved task…"
                executor.execute {
                    val result = runCatching {
                        MobileActionEngine.execute(this, "continue task", cfg)
                    }.getOrElse { "Task recovery paused: ${it.message ?: "unknown error"}" }
                    runOnUiThread {
                        if (!ended.get()) {
                            reply.text = "JARVIS: $result"
                            status.text = "Recovery result ready. Review the screen before continuing."
                            startListening()
                        }
                    }
                }
            }
            .setNegativeButton("Keep paused") { _, _ ->
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening()
            }
            .setOnCancelListener {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening()
            }
            .show()
        return true
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveCallUi()
        if (::hologram.isInitialized) hologram.onHostResume()
        if (waitingForManualStep && !ended.get()) {
            waitingForManualStep = false
            status.postDelayed({ startListening() }, 450L)
        }
    }

    /** Native approval gate for consequential steps. Sensitive actions remain manual. */
    private fun showNativeActionConfirmation(reason: String) {
        runOnUiThread {
            if (ended.get() || isFinishing) return@runOnUiThread
            android.app.AlertDialog.Builder(this)
                .setTitle("JARVIS needs your confirmation")
                .setMessage(
                    "$reason\n\nFor your safety, JARVIS will not automatically send, pay, delete, publish, install, or change security settings. " +
                        "Complete the sensitive step yourself, then return to ChatWork and say 'continue task'."
                )
                .setPositiveButton("I'll do it manually") { _, _ ->
                    waitingForManualStep = true
                    status.text = "Complete the step in the other app, then return and say 'continue task'."
                }
                .setNegativeButton("Cancel task") { _, _ ->
                    runCatching { JarvisAgentTaskManager.cancel(this) }
                    status.text = "JARVIS task cancelled."
                    turnRunning.set(false)
                }
                .setOnCancelListener {
                    status.text = "Task remains paused. Say 'continue task' when ready."
                    turnRunning.set(false)
                }
                .show()
        }
    }

    private fun applyImmersiveCallUi() {
        // Keep Android's real status bar visible (time, network, battery and
        // notifications). Only hide the navigation bar for the call experience.
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        window.statusBarColor = if (night) 0xFF0F1014.toInt() else 0xFFF4F7FB.toInt()
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                (if (!night) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0)
            )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveCallUi()
    }

    private fun buildUi() {
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val avatarPrefs = getSharedPreferences("chatwork_avatar_models", MODE_PRIVATE)
        val activeAvatarId = avatarPrefs.getString("active_id", "").orEmpty()
        val accent = when (activeAvatarId) {
            "sophie", "amelia", "dearsister" -> 0xFFB58CFF.toInt()
            "coldflame" -> 0xFFFF8B72.toInt()
            "yiyao", "murongxiao", "zhaoya" -> 0xFF65D9C1.toInt()
            "xinyan", "xiaoxuan", "siyao", "shiya" -> 0xFF72B8FF.toInt()
            else -> 0xFF39D8F5.toInt()
        }
        val bg = if (night) 0xFF050B16.toInt() else 0xFFF4F7FB.toInt()
        val buttonFill = if (night) 0xFF263548.toInt() else 0xFFE7EEF5.toInt()
        val buttonActive = if (night) 0xFF36546B.toInt() else 0xFFD9F2F7.toInt()
        val buttonStroke = if (night) 0xFF40546A.toInt() else 0xFFC5D3DF.toInt()
        val textPrimary = if (night) 0xFFFFFFFF.toInt() else 0xFF172A3A.toInt()
        val iconTint = if (night) 0xFFFFFFFF.toInt() else 0xFF20384A.toInt()
        val captionFill = if (night) 0xD9000812.toInt() else 0xF2FFFFFF.toInt()
        val cyan = accent
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, 0)
            setBackgroundColor(bg)
        }
        // Full-screen call stage: no chat bubbles, transcript or old avatar preview cards.
        activeAvatar = if (JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.AVATAR) != null) {
            "Selected Avatar API" to ""
        } else when (activeAvatarId) {
            "hologram" -> "Hologram Face" to ""
            "yiyao" -> "Yi Yao" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194263441/yiyao_20240418.zip"
            "sophie" -> "Sophie" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193425133/sufei_20240409.zip"
            "murongxiao" -> "Mu Rong Xiao" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193516102/murongxiao_20240410.zip"
            "coldflame" -> "Cold Flame" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193451931/lengyan_20240407.zip"
            "amelia" -> "Amelia" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193625986/amelia_20240411.zip"
            "zhaoya" -> "Zhao Ya" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194234727/zhaoya_20240411.zip"
            "xinyan" -> "Xin Yan" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194373660/xinyan_20240411.zip"
            "xiaoxuan" -> "Xiao Xuan" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194313414/xiaoxuan_20240418.zip"
            "siyao" -> "Si Yao" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194450521/siyao_20240418.zip"
            "shiya" -> "Shi Ya" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194516880/shiya_20240409.zip"
            "dearsister" -> "Dear Sister" to "https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194007931/bendi1_0329.zip"
            else -> "" to ""
        }
        hologram = JarvisDuixAvatarView(
            this,
            activeAvatar.second,
            activeAvatar.first,
            portraitGender = portraitGenderFor(JarvisSettingsStore.read(this)),
            onAudioStart = {
                runOnUiThread {
                    if (!ended.get()) {
                        hologram.setMode(JarvisDuixAvatarView.Mode.SPEAKING)
                        status.text = "ChatWork is speaking…"
                        pendingCaptionTimeline?.let { scheduleCaptionClock(it) }
                        startBargeInMonitoring()
                    }
                }
            },
            onAudioEnd = {
                runOnUiThread {
                    stopBargeInMonitoring()
                    captionPlayback?.let { captionHandler.removeCallbacks(it) }
                    captionPlayback = null
                    pendingCaptionTimeline = null
                    clearLiveCaption()
                    val interrupted = JarvisInterruptionSignal.consume()
                    if (!ended.get()) {
                        hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                        status.text = if (interrupted) "I heard you. Finish your new instruction now…" else "Listening automatically…"
                        status.postDelayed({ startListening() }, 350L)
                    }
                }
            },
            onError = { message -> runOnUiThread { if (!ended.get()) status.text = "Duix avatar: " + message } }
        ).apply {
            contentDescription = "Live JARVIS video-call avatar"
            setMode(JarvisDuixAvatarView.Mode.IDLE)
        }
        val avatarStage = FrameLayout(this)
        avatarStage.addView(hologram, FrameLayout.LayoutParams(-1, -1))
        liveCaption = TextView(this).apply {
            text = ""
            textSize = 17f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(textPrimary)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(16), dp(4), dp(16), dp(4))
            // Plain subtitle text only: no speech bubble, pill, card or background.
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            visibility = View.GONE
            alpha = 0f
            elevation = 0f
        }
        root.addView(avatarStage, LinearLayout.LayoutParams(-1, 0, 1f))

        status = TextView(this).apply {
            text = "Connecting…"
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(cyan)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        // No status/caption text in the full-screen avatar call UI.

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(if (night) 0xFF111C2B.toInt() else 0xFFE6EDF4.toInt())
        }
        fun controlBackground(fill: Int, stroke: Int): Drawable =
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(fill)
                setStroke(dp(1), stroke)
            }
        fun callIcon(icon: String): Drawable? {
            val drawableId = when (icon) {
                "mic" -> R.drawable.cw_call_mic
                "mic_off" -> R.drawable.cw_call_mic_off
                "camera" -> R.drawable.cw_call_video
                "camera_off" -> R.drawable.cw_call_video_off
                "speaker" -> R.drawable.cw_call_volume
                "speaker_off" -> R.drawable.cw_call_volume_off
                "flip" -> R.drawable.cw_call_switch
                else -> R.drawable.cw_call_end
            }
            return ContextCompat.getDrawable(this@JarvisCallActivity, drawableId)?.mutate()?.apply {
                setTint(if (icon == "end") 0xFFFFFFFF.toInt() else iconTint)
            }
        }
        fun callButton(icon: String, label: String, fill: Int, stroke: Int, onClick: () -> Unit) {
            val button = FrameLayout(this).apply {
                isClickable = true
                isFocusable = true
                contentDescription = label
                background = controlBackground(fill, stroke)
                foreground = null
                val glyph = android.widget.ImageView(this@JarvisCallActivity).apply {
                    setImageDrawable(callIcon(icon))
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    contentDescription = label
                }
                addView(glyph, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                setOnClickListener { onClick() }
            }
            actions.addView(button, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            })
        }
        fun updateControl(index: Int, icon: String, label: String, active: Boolean) {
            val button = actions.getChildAt(index) as? FrameLayout ?: return
            val glyph = button.getChildAt(0) as? android.widget.ImageView ?: return
            glyph.setImageDrawable(callIcon(icon))
            glyph.contentDescription = label
            button.contentDescription = label
            button.background = controlBackground(
                if (active) buttonActive else buttonFill,
                buttonStroke
            )
        }
        callButton("mic", "Microphone", buttonFill, buttonStroke) {
            micMuted = !micMuted
            if (micMuted) {
                runCatching { activeRecorder?.stop() }
                stopBargeInMonitoring()
                status.text = "Microphone muted"
            } else {
                status.text = "Microphone on · Listening…"
                if (!turnRunning.get()) startListening()
            }
            updateControl(0, if (micMuted) "mic_off" else "mic", if (micMuted) "Unmute microphone" else "Mute microphone", micMuted)
        }
        callButton("camera", "Camera", buttonFill, buttonStroke) {
            cameraEnabled = !cameraEnabled
            if (cameraEnabled) {
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startFrontCamera()
                else requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            } else stopFrontCamera()
            status.text = if (cameraEnabled) "Front camera enabled" else "Camera turned off"
            updateControl(1, if (cameraEnabled) "camera" else "camera_off", if (cameraEnabled) "Turn camera off" else "Turn camera on", !cameraEnabled)
        }
        callButton("speaker", "Speaker", buttonFill, buttonStroke) {
            speakerEnabled = !speakerEnabled
            val audio = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            @Suppress("DEPRECATION")
            runCatching { audio.isSpeakerphoneOn = speakerEnabled }
            status.text = if (speakerEnabled) "Speaker enabled" else "Speaker disabled"
            updateControl(2, if (speakerEnabled) "speaker" else "speaker_off", if (speakerEnabled) "Turn speaker off" else "Turn speaker on", !speakerEnabled)
        }
        callButton("flip", "Switch camera", buttonFill, buttonStroke) {
            cameraLensFacing = if (cameraLensFacing == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
            if (cameraEnabled && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startFrontCamera()
            status.text = if (cameraLensFacing == CameraSelector.LENS_FACING_FRONT) "Front camera" else "Rear camera"
        }
        callButton("end", "End call", 0xFFEA4335.toInt(), 0xFFEA4335.toInt()) {
            finishCall()
        }
        // Keep the call controls in a fixed bottom bar, like the earlier layout.
        // The avatar stage ends exactly where this bar begins.
        root.addView(actions, LinearLayout.LayoutParams(-1, dp(72)))
        val callRoot = FrameLayout(this)
        callRoot.addView(root, FrameLayout.LayoutParams(-1, -1))
        cameraPreviewFrame = FrameLayout(this).apply {
            background = callPanel(0xFF101B2B.toInt(), 0xFF65DDF4.toInt())
            clipToOutline = true
            elevation = dp(12).toFloat()
            visibility = View.GONE
            contentDescription = "Draggable floating self camera preview"
        }
        cameraPreview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            contentDescription = "Your live camera preview"
        }
        cameraPreviewFrame?.addView(cameraPreview, FrameLayout.LayoutParams(-1, -1))
        // Compact camera tile: no YOU badge or text overlay; keep more of the avatar visible.
        val floatingParams = FrameLayout.LayoutParams(dp(72), dp(96), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(72)
            marginEnd = dp(14)
        }
        cameraPreviewFrame?.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0f
            private var startY = 0f
            override fun onTouch(view: View, event: android.view.MotionEvent): Boolean {
                val parent = view.parent as? FrameLayout ?: return false
                val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return false
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        startX = view.x
                        startY = view.y
                        return true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        val maxX = (parent.width - view.width).coerceAtLeast(0)
                        val maxY = (parent.height - view.height).coerceAtLeast(0)
                        val x = (startX + dx).toInt().coerceIn(0, maxX)
                        val y = (startY + dy).toInt().coerceIn(0, maxY)
                        lp.gravity = Gravity.TOP or Gravity.START
                        lp.leftMargin = x
                        lp.topMargin = y
                        view.layoutParams = lp
                        return true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> return true
                }
                return true
            }
        })
        callRoot.addView(cameraPreviewFrame, floatingParams)
        setContentView(callRoot)
        // Spoken captions are rendered only while the selected TTS engine is actually speaking.
        transcript = TextView(this)
        reply = TextView(this)
    }

    private fun startFrontCamera() {
        if (!cameraEnabled || isFinishing || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val view = cameraPreview ?: return
        cameraPreviewFrame?.visibility = View.VISIBLE
        view.visibility = View.VISIBLE
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!cameraEnabled || isFinishing) return@addListener
            runCatching {
                val provider = future.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build().also { useCase -> useCase.setAnalyzer(executor) { image -> analyzeLiveCameraFrame(image) } }
                provider.unbindAll()
                val selector = CameraSelector.Builder().requireLensFacing(cameraLensFacing).build()
                provider.bindToLifecycle(this, selector, preview, analysis)
            }.onFailure {
                status.text = "Front camera unavailable: ${it.message ?: "camera error"}"
                cameraPreviewFrame?.visibility = View.GONE
                view.visibility = View.GONE
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Analyze a throttled stream of live camera frames on-device. Frames are never saved or uploaded. */
    private fun analyzeLiveCameraFrame(proxy: ImageProxy) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!cameraEnabled || ended.get() || now - lastCameraAnalysisAt < 2500L ||
            !cameraAnalysisBusy.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        lastCameraAnalysisAt = now
        val mediaImage = proxy.image
        if (mediaImage == null) {
            cameraAnalysisBusy.set(false)
            proxy.close()
            return
        }
        try {
            val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
            val objectTask = getLiveObjectDetector().process(input)
            val textTask = getLiveTextRecognizer().process(input)
            Tasks.whenAllComplete(objectTask, textTask).addOnCompleteListener(executor) {
                try {
                    if (!cameraEnabled || ended.get()) return@addOnCompleteListener
                    val objects = if (objectTask.isSuccessful) objectTask.result.orEmpty() else emptyList()
                    val labels = objects.flatMap { it.labels }.map { it.text }.distinct().take(6)
                    val readableText = if (textTask.isSuccessful) textTask.result?.text.orEmpty()
                        .replace(Regex("\\s+"), " ").trim().take(420) else ""
                    val details = buildList {
                        if (labels.isNotEmpty()) add("Visible objects: " + labels.joinToString(", "))
                        if (readableText.isNotBlank()) add("Visible text: " + readableText)
                    }
                    if (details.isNotEmpty()) {
                        liveCameraContext = details.joinToString(". ").take(700)
                    }
                } catch (_: Exception) {
                    // A failed frame must not interrupt the active voice conversation.
                } finally {
                    cameraAnalysisBusy.set(false)
                    proxy.close()
                }
            }
        } catch (_: Exception) {
            cameraAnalysisBusy.set(false)
            proxy.close()
        }
    }

    private fun getLiveObjectDetector(): ObjectDetector {
        if (liveObjectDetector == null) {
            liveObjectDetector = ObjectDetection.getClient(
                ObjectDetectorOptions.Builder()
                    .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                    .enableClassification()
                    .enableMultipleObjects()
                    .build()
            )
        }
        return liveObjectDetector!!
    }

    private fun getLiveTextRecognizer(): TextRecognizer {
        if (liveTextRecognizer == null) {
            liveTextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
        return liveTextRecognizer!!
    }

    private fun stopFrontCamera() {
        cameraEnabled = false
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        liveCameraContext = "Camera is off; no current scene is available."
        cameraPreviewFrame?.visibility = View.GONE
        cameraPreview?.visibility = View.GONE
    }

    private fun callPanel(fill: Int, stroke: Int): android.graphics.drawable.Drawable =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    private fun makeBodyText(value: String) = TextView(this).apply {
        text = value
        textSize = 16f
        setTextColor(0xFFE4ECF7.toInt())
        setPadding(dp(14), dp(14), dp(14), dp(14))
        setBackgroundColor(0xFF121F32.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
    }

    private fun startListening() {
        if (ended.get() || isFinishing || micMuted || !turnRunning.compareAndSet(false, true)) return
        val cfg = JarvisSettingsStore.read(this)
        status.text = "Listening automatically · Speak now"
        hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
        executor.execute {
            var cloudSttWasSelected = false
            try {
                val queuedBargeIn = pendingBargeInSamples.also { pendingBargeInSamples = null }
                val cloudSttEntry = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT)
                cloudSttWasSelected = cloudSttEntry != null
                val spoken = if (cloudSttEntry != null) {
                    runOnUiThread { status.text = "Cloud listening · ${cloudSttEntry.provider.label}" }
                    if (queuedBargeIn != null) {
                        if (queuedBargeIn.isEmpty()) "" else
                            JarvisCloudSpeechClient.transcribePcm16(this, cloudSttEntry, queuedBargeIn, cfg.sttLanguage)
                    } else if (cloudSttEntry.provider.id == "sarvam-stt") {
                        JarvisRealtimeSttClient.transcribe(this, cloudSttEntry, cfg.sttLanguage) { partial ->
                            runOnUiThread {
                                if (!ended.get() && partial.isNotBlank()) {
                                    transcript.text = "You: $partial"
                                    showLiveCaption(partial)
                                }
                            }
                        }
                    } else {
                        captureAndTranscribeLongSpeech { samples ->
                            JarvisCloudSpeechClient.transcribePcm16(this, cloudSttEntry, samples, cfg.sttLanguage)
                        }
                    }
                } else if (queuedBargeIn != null && queuedBargeIn.isNotEmpty() && cfg.sttEngine != "mobile") {
                    transcribeWithSelectedLocalStt(queuedBargeIn, cfg.sttEngine, cfg.sttLanguage)
                } else if (cfg.sttEngine == "mobile") {
                    runOnUiThread { status.text = "Mobile Google Mic · Speak now…" }
                    MobileSpeechBridge.recognizeContinuous(this, cfg.sttLanguage)
                } else if (queuedBargeIn != null) {
                    transcribeWithSelectedLocalStt(queuedBargeIn, cfg.sttEngine, cfg.sttLanguage)
                } else {
                    captureAndTranscribeLongSpeech { samples ->
                        transcribeWithSelectedLocalStt(samples, cfg.sttEngine, cfg.sttLanguage)
                    }
                }
                if (ended.get()) return@execute
                if (spoken.isBlank()) {
                    turnRunning.set(false)
                    runOnUiThread {
                        if (!ended.get()) {
                            status.text = if (micMuted) "Microphone muted" else "Listening again…"
                            if (!micMuted) status.postDelayed({ startListening() }, 800L)
                        }
                    }
                    return@execute
                }
                val userEmotion = JarvisEmotionEngine.detect(spoken)
                val assistantEmotion = JarvisEmotionEngine.assistantResponse(userEmotion)
                history.append("User: ").append(spoken).append("\n")
                runOnUiThread {
                    if (!ended.get()) {
                        transcript.text = "You: $spoken"
                        status.text = "ChatWork is thinking…"
                        hologram.setEmotion(userEmotion)
                        hologram.setMode(JarvisDuixAvatarView.Mode.THINKING)
                    }
                }

                JarvisInterruptionSignal.clear()
                startBargeInMonitoring()
                val memoryResult = JarvisVoiceMemory.handle(this, spoken)
                val actionResult = if (memoryResult == null) MobileActionEngine.execute(this, spoken, cfg) else null
                if (actionResult?.startsWith("JARVIS needs your answer:", ignoreCase = true) == true) {
                    val reason = actionResult.substringAfter(':').trim()
                    turnRunning.set(false)
                    showNativeActionConfirmation(reason)
                    return@execute
                }
                val responseLanguage = JarvisSpeechText.responseLanguage(spoken, cfg.sttLanguage, cfg.primaryLanguage, cfg.ttsLanguages)
                val memoryContext = JarvisVoiceMemory.context(this)
                val emotionalContext = "Current emotional cue (heuristic, uncertain): ${userEmotion.name}. " +
                    JarvisEmotionEngine.guidance(userEmotion)
                val conversation = if (memoryContext.isBlank()) history.toString()
                    else "User-approved long-term memory (use only when relevant):\n$memoryContext\n\nConversation:\n$history"
                val cameraContext = if (cameraEnabled && liveCameraContext != "No live camera scene has been analyzed yet.")
                    "Current live camera scene, detected on this phone (may be incomplete): $liveCameraContext" else ""
                val guidedConversation = listOf(conversation, emotionalContext, cameraContext).filter { it.isNotBlank() }.joinToString("\n\n")
                var rawAnswer = memoryResult ?: actionResult ?: JarvisSettingsStore.generateReply(
                    this, JarvisSpeechText.conversationPrompt(guidedConversation, responseLanguage), cfg
                )
                stopBargeInMonitoring()
                val interruptedDuringThinking = JarvisInterruptionSignal.consume()
                if (interruptedDuringThinking) {
                    turnRunning.set(false)
                    runOnUiThread {
                        if (!ended.get()) {
                            status.text = "I heard you. Finish your new instruction now…"
                            hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                            status.postDelayed({ startListening() }, 180L)
                        }
                    }
                    return@execute
                }
                val answer = if (memoryResult != null || actionResult != null) JarvisSettingsStore.generateReply(
                    this,
                    "In ${JarvisSpeechText.languageName(responseLanguage)}, say this result naturally and briefly. Do not add facts or claim anything beyond it: $rawAnswer",
                    cfg
                ) else rawAnswer
                val cleanAnswer = JarvisSpeechText.cleanForSpeech(answer)
                history.append("Assistant: ").append(cleanAnswer).append("\n")
                // Save completed Video Call turns into the same local history shown in AI Chat.
                JarvisConversationMemory.remember(this, spoken, cleanAnswer)
                if (ended.get()) return@execute
                runOnUiThread {
                    if (!ended.get()) {
                        reply.text = "JARVIS: $cleanAnswer"
                        status.text = "Speaking in ${JarvisSpeechText.languageName(responseLanguage)}…"
                        hologram.setEmotion(assistantEmotion)
                        // Mobile TTS must wait for Android's real utterance onStart callback.
                        hologram.setMode(
                            if (cfg.ttsEngine == "mobile") JarvisDuixAvatarView.Mode.THINKING
                            else JarvisDuixAvatarView.Mode.SPEAKING
                        )
                    }
                }
                val cloudTtsEntry = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.TTS)
                if (cloudTtsEntry == null && cfg.ttsEngine == "mobile") {
                    startBargeInMonitoring()
                    MobileSpeechBridge.speak(
                        this, cleanAnswer, responseLanguage, assistantEmotion,
                        voiceGender = cfg.voiceGender,
                        onPlaybackStart = {
                            runOnUiThread {
                                if (!ended.get()) {
                                    hologram.setMode(JarvisDuixAvatarView.Mode.SPEAKING)
                                    status.text = "ChatWork is speaking…"
                                }
                            }
                        },
                        onPlaybackEnd = {
                            runOnUiThread {
                                clearLiveCaption()
                                if (!ended.get()) hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                            }
                        },
                        onWord = { word ->
                            runOnUiThread {
                                if (!ended.get()) {
                                    val nextCaption = if (mobileCaptionText.isBlank()) word else "$mobileCaptionText $word"
                                    val rollingWords = nextCaption.split(Regex("\\s+")).toMutableList()
                                    while (rollingWords.joinToString(" ").length > 54 && rollingWords.size > 1) rollingWords.removeAt(0)
                                    mobileCaptionText = rollingWords.joinToString(" ")
                                    showLiveCaption(mobileCaptionText)
                                }
                            }
                        },
                        onVoiceResolved = { resolvedGender ->
                            runOnUiThread {
                                if (!ended.get()) hologram.setPortraitGender(resolvedGender)
                            }
                        }
                    )
                    stopBargeInMonitoring()
                    val interruptedDuringSpeech = JarvisInterruptionSignal.consume()
                    turnRunning.set(false)
                    runOnUiThread {
                        if (!ended.get()) {
                            hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                            status.text = if (interruptedDuringSpeech) "I heard you. Finish your new instruction now…" else "Listening automatically…"
                            status.postDelayed({ startListening() }, 350L)
                        }
                    }
                } else {
                    val audioFile = if (cloudTtsEntry != null) {
                        runCatching {
                            JarvisCloudSpeechClient.synthesize(
                                this, cloudTtsEntry, cleanAnswer, responseLanguage,
                                File(cacheDir, "chatwork_cloud_call_${System.currentTimeMillis()}.wav")
                            )
                        }.getOrElse { cloudError ->
                            throw IllegalStateException(
                                "Selected cloud TTS " + cloudTtsEntry.provider.label + " failed: " +
                                    (cloudError.message ?: cloudError.javaClass.simpleName),
                                cloudError
                            )
                        }
                    } else synthesizeWithSelectedModel(cleanAnswer, cfg.ttsModel, responseLanguage)
                    val lipSyncTimeline = if (audioFile.extension.equals("wav", ignoreCase = true)) runCatching {
                        JarvisSpeechTimeline.fromWav(cleanAnswer, audioFile)
                    }.getOrNull() else null
                    turnRunning.set(false)
                    runOnUiThread {
                        if (!ended.get()) playReply(audioFile, lipSyncTimeline, assistantEmotion)
                    }
                }
            } catch (error: Throwable) {
                stopBargeInMonitoring()
                JarvisInterruptionSignal.consume()
                turnRunning.set(false)
                runOnUiThread {
                    if (!ended.get()) {
                        hologram.setMode(JarvisDuixAvatarView.Mode.IDLE)
                        val detail = error.message?.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/-]+=*"), "$1[REDACTED]")?.take(180)
                        status.text = if (detail.isNullOrBlank()) "Voice error · reconnecting…" else "Voice error · $detail"
                        // Do not repeatedly spend cloud STT quota after an authentication,
                        // billing, network or provider error. The user can unmute/retry.
                        if (!micMuted && !cloudSttWasSelected) status.postDelayed({ startListening() }, 1800L)
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun transcribeWithSelectedLocalStt(samples: FloatArray, engine: String, language: String): String {
        return if (engine == "shruti") {
            val pack = SpeechModelCatalog.shruti(language)
            val manager = SpeechPackDownloadManager(this)
            check(manager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE &&
                pack.files.all { File(manager.modelDirectory(pack), it.relativePath).let { file -> file.isFile && file.length() > 0L } }) {
                "Selected Shruti " + language + " model is not downloaded. Open JARVIS Setup."
            }
            check(JarvisRuntimeArbiter.acquireSpeech(this)) { "Shruti is paused by the shared RAM/thermal budget." }
            try {
                ShrutiEngine(manager.modelDirectory(pack), 2).use { it.decode(samples) }
            } finally {
                JarvisRuntimeArbiter.releaseSpeech()
            }
        } else {
            val recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, language)
            try { recognizer.transcribe(samples) } finally { recognizer.close() }
        }
    }

    /**
     * Disk-backed long-utterance capture for Video Call.
     * PCM is written continuously to app cache; after trailing silence, bounded
     * 10-second windows are transcribed one at a time and assembled into one turn.
     * This avoids retaining a 1–10+ minute FloatArray in the 6 GB device heap.
     */
    private fun captureAndTranscribeLongSpeech(transcribe: (FloatArray) -> String): String {
        val sampleRate = OfflineSpeechRecognizer.SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "This phone does not support 16 kHz microphone recording (code $minBuffer)." }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, 8192)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "Microphone could not start. Check Android microphone permission."
        }
        val audioFile = File(cacheDir, "jarvis_call_utterance_${System.currentTimeMillis()}.pcm")
        activeRecorder = recorder
        var speechStarted = false
        var silenceSamples = 0L
        val buffer = ShortArray(2048)
        try {
            java.io.FileOutputStream(audioFile).use { output ->
                recorder.startRecording()
                while (!ended.get()) {
                    val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (count < 0) throw IllegalStateException("Microphone read failed ($count).")
                    if (count == 0) continue
                    var energy = 0.0
                    for (i in 0 until count) energy += buffer[i].toDouble() * buffer[i].toDouble()
                    val rms = kotlin.math.sqrt(energy / count)
                    if (rms >= VOICE_RMS_THRESHOLD) {
                        speechStarted = true
                        silenceSamples = 0L
                    } else if (speechStarted) {
                        silenceSamples += count
                    }
                    // Preserve a short trailing-silence tail for natural word endings.
                    val bytes = java.nio.ByteBuffer.allocate(count * 2).order(java.nio.ByteOrder.BIG_ENDIAN)
                    for (i in 0 until count) bytes.putShort(buffer[i])
                    output.write(bytes.array())
                    if (speechStarted && silenceSamples >= sampleRate * SILENCE_SECONDS) break
                    if (!speechStarted && audioFile.length() / 2 >= sampleRate * (NO_SPEECH_TIMEOUT_MS / 1000L)) break
                }
                output.flush()
            }
        } finally {
            activeRecorder = null
            runCatching { recorder.stop() }
            recorder.release()
        }
        if (!speechStarted || !audioFile.isFile || audioFile.length() < sampleRate / 2 * 2L) {
            audioFile.delete()
            return ""
        }
        val chunkSamples = sampleRate * 10
        val overlapSamples = sampleRate / 2
        val assembled = StringBuilder()
        var previousText = ""
        try {
            java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(audioFile))).use { input ->
                var carry = ShortArray(0)
                var eof = false
                while (!eof && !ended.get()) {
                    val chunk = ShortArray(chunkSamples + carry.size)
                    carry.copyInto(chunk)
                    var count = carry.size
                    while (count < chunkSamples + carry.size) {
                        val value = try { input.readShort() } catch (_: java.io.EOFException) { eof = true; break }
                        chunk[count++] = value
                    }
                    if (count <= carry.size) break
                    val samples = FloatArray(count) { chunk[it].toFloat() / Short.MAX_VALUE.toFloat() }
                    val decoded = try { transcribe(samples).trim() } finally { samples.fill(0f) }
                    if (decoded.isNotBlank()) {
                        val delta = removeTranscriptOverlap(previousText, decoded)
                        if (delta.isNotBlank()) {
                            if (assembled.isNotEmpty()) assembled.append(" ")
                            assembled.append(delta)
                            previousText = decoded
                            runOnUiThread {
                                if (!ended.get()) {
                                    transcript.text = "You: " + assembled.toString().takeLast(1800)
                                    showLiveCaption(assembled.toString().takeLast(180))
                                }
                            }
                        }
                    }
                    val tailCount = minOf(overlapSamples, count)
                    carry = ShortArray(tailCount) { chunk[count - tailCount + it] }
                    chunk.fill(0)
                    if (eof) break
                }
            }
        } finally {
            audioFile.delete()
        }
        return assembled.toString().trim()
    }

    private fun removeTranscriptOverlap(previous: String, current: String): String {
        if (previous.isBlank() || current.isBlank()) return current
        val left = previous.split(Regex("\\s+")).filter(String::isNotBlank)
        val right = current.split(Regex("\\s+")).filter(String::isNotBlank)
        for (n in minOf(8, left.size, right.size) downTo 1) {
            if ((0 until n).all { left[left.size - n + it].equals(right[it], ignoreCase = true) })
                return right.drop(n).joinToString(" ")
        }
        return current
    }

    private fun cfgVoiceGender(): String = JarvisSettingsStore.read(this).voiceGender

    /** Keep the Video Call portrait aligned with the saved JARVIS Setup voice gender. */
    private fun portraitGenderFor(cfg: JarvisSettingsStore.Config): String = cfg.voiceGender

    private fun synthesizeWithSelectedModel(text: String, model: String, language: String): File {
        check(!(model == "itantra" && language == "hi")) {
            "iTantra Hindi uses a fixed male speaker. Choose Indic Tiny TTS or Supertonic V3 for the female JARVIS voice."
        }
        val manager = SpeechPackDownloadManager(this)
        val pack = when (model) {
            "indic" -> SpeechModelCatalog.indicTinyTts(language)
            "supertonic" -> SpeechModelCatalog.supertonic3()
            "itantra" -> SpeechModelCatalog.itantraVits(language)
            "mithi" -> SpeechModelCatalog.mithiV1Edge()
            else -> error("Unsupported selected TTS model: " + model)
        }
        check(manager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
            "Selected Text To Voice model is not fully downloaded: ${pack.title}. Open JARVIS Setup."
        }
        val output = File(cacheDir, "chatwork_call_${System.currentTimeMillis()}.wav")
        when (model) {
            "indic" -> IndicTinyTtsEngine.create(this, language).use { engine ->
                engine.synthesizeToWav(text, output, voice = cfgVoiceGender())
            }
            "itantra" -> SherpaVitsTtsEngine.create(this, pack).use { engine ->
                engine.synthesizeToWav(text, output)
            }
            "supertonic" -> {
                val voiceId = if (cfgVoiceGender() == "male") "M1" else "F1"
                val modelDirectory = manager.modelDirectory(pack)
                check(JarvisRuntimeArbiter.acquireSpeech(this)) {
                    "Selected Supertonic V3 is paused by the shared RAM/thermal budget. Close other local models and retry."
                }
                try {
                    SupertonicTtsEngine(modelDirectory, File(modelDirectory, "voice_styles/" + voiceId + ".json")).use { engine ->
                        engine.synthesizeToWav(text, language, voiceId, output)
                    }
                } finally {
                    JarvisRuntimeArbiter.releaseSpeech()
                }
            }
            "mithi" -> {
                val voices = listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant", "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi")
                val savedVoice = getSharedPreferences("jarvis_voice_selection", MODE_PRIVATE).getString("tts_voice", null)
                val voice = savedVoice?.takeIf { it in voices }
                    ?: if (cfgVoiceGender() == "male") "Satvik" else "Charvi"
                MithiTtsEngine.create(this).use { engine -> engine.synthesizeToWav(text, voice, output) }
            }
            else -> error("Unsupported selected TTS model: " + model)
        }
        check(output.isFile && output.length() > 44L) {
            "Selected Text To Voice model generated no playable audio."
        }
        return output
    }

    private fun playReply(
        file: File,
        lipSyncTimeline: JarvisSpeechTimeline?,
        @Suppress("UNUSED_PARAMETER") emotion: JarvisEmotionEngine.Emotion
    ) {
        if (ended.get()) return
        player?.release()
        player = null
        hologram.setMode(JarvisDuixAvatarView.Mode.SPEAKING)
        val memory = android.app.ActivityManager.MemoryInfo()
        (getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memory)
        if (memory.totalMem < 8L * 1024L * 1024L * 1024L || JarvisSettingsStore.read(this).voiceGender == "male") {
            // Low-RAM fallback: play the selected TTS WAV directly. Never initialize
            // Duix or let its memory requirement take down the whole voice call.
            status.text = "Speaking · lightweight voice mode"
            runCatching {
                MediaPlayer().also { audio ->
                    player = audio
                    audio.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    audio.setDataSource(file.absolutePath)
                    audio.setOnCompletionListener {
                        runCatching { it.release() }
                        if (player === it) player = null
                        if (!ended.get()) {
                            clearLiveCaption()
                            hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                            status.text = "Listening automatically…"
                            status.postDelayed({ startListening() }, 350L)
                        }
                    }
                    audio.setOnErrorListener { mp, _, _ ->
                        clearLiveCaption()
                        runCatching { mp.release() }
                        if (player === mp) player = null
                        if (!ended.get()) {
                            status.text = "Voice playback failed; listening continues."
                            startListening()
                        }
                        true
                    }
                    audio.setOnPreparedListener {
                        if (!ended.get()) {
                            it.start()
                            scheduleCaptionPlayback(it, lipSyncTimeline)
                        } else it.release()
                    }
                    audio.prepareAsync()
                }
            }.onFailure {
                status.text = "Voice playback unavailable: ${it.message ?: "audio error"}"
                hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                startListening()
            }
        } else {
            status.text = "Speaking · Duix avatar"
            pendingCaptionTimeline = lipSyncTimeline
            hologram.speakWav(file)
        }
    }
    private fun showLiveCaption(value: String) {
        val clean = value.trim()
        if (clean.isEmpty() || !::liveCaption.isInitialized) return
        if (liveCaption.text.toString() == clean && liveCaption.visibility == View.VISIBLE) return
        captionHiding = false
        if (::status.isInitialized) status.visibility = View.INVISIBLE
        liveCaption.text = clean
        liveCaption.visibility = View.VISIBLE
        liveCaption.animate().cancel()
        liveCaption.alpha = 0f
        liveCaption.translationX = -dp(7).toFloat()
        liveCaption.animate().alpha(1f).translationX(0f).setDuration(85L).start()
    }

    private fun clearLiveCaption() {
        if (!::liveCaption.isInitialized) return
        if (::status.isInitialized) status.visibility = View.VISIBLE
        if (liveCaption.visibility != View.VISIBLE || captionHiding) {
            mobileCaptionText = ""
            return
        }
        captionHiding = true
        mobileCaptionText = ""
        liveCaption.animate().cancel()
        liveCaption.animate().alpha(0f).setDuration(90L).withEndAction {
            liveCaption.text = ""
            liveCaption.visibility = View.GONE
            captionHiding = false
        }.start()
    }

    /** Reveal only the word currently aligned to the real WAV playback clock. */
    private fun scheduleCaptionPlayback(audio: MediaPlayer, timeline: JarvisSpeechTimeline?) {
        captionPlayback?.let { captionHandler.removeCallbacks(it) }
        val task = object : Runnable {
            override fun run() {
                if (ended.get() || player !== audio || !audio.isPlaying) {
                    clearLiveCaption()
                    return
                }
                val active = timeline?.captionAt(audio.currentPosition.toLong())
                if (!active.isNullOrBlank()) showLiveCaption(active)
                // Keep the previous phrase visible during natural pauses.
                captionHandler.postDelayed(this, 28L)
            }
        }
        captionPlayback = task
        captionHandler.post(task)
    }

    /** Duix reports real audio start/end; align its captions to the same WAV timeline. */
    private fun scheduleCaptionClock(timeline: JarvisSpeechTimeline) {
        captionPlayback?.let { captionHandler.removeCallbacks(it) }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val task = object : Runnable {
            override fun run() {
                if (ended.get()) {
                    clearLiveCaption()
                    return
                }
                val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
                val active = timeline.captionAt(elapsed)
                if (!active.isNullOrBlank()) showLiveCaption(active)
                // Keep the final rolling line visible until Duix reports real audio end.
                // The estimated WAV timeline can finish slightly before the rendered voice.
                if (elapsed < timeline.durationMs) captionHandler.postDelayed(this, 28L)
            }
        }
        captionPlayback = task
        captionHandler.post(task)
    }

    private fun startBargeInMonitoring() {
        stopBargeInMonitoring()
        if (ended.get() || micMuted || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val config = JarvisSettingsStore.read(this)
        val wakeSession = runCatching {
            WakeWordEngineFactory.open(this, config.wakeWordModel, config.wakeWordPhrase)
        }.getOrElse {
            status.text = "Wake-word monitor unavailable: ${it.message ?: "model not ready"}"
            return
        }
        bargeInMonitor = JarvisBargeInMonitor(
            wakeSession = wakeSession,
            onWakeDetected = {
                JarvisInterruptionSignal.request()
                MobileSpeechBridge.stopAll()
                runOnUiThread {
                    if (!ended.get()) {
                        status.text = "I heard you. Pausing JARVIS…"
                        val currentPlayer = player
                        val wasPlaying = runCatching { currentPlayer?.isPlaying == true }.getOrDefault(false)
                        if (wasPlaying && currentPlayer != null) {
                            runCatching { currentPlayer.stop() }
                            runCatching { currentPlayer.release() }
                            if (player === currentPlayer) player = null
                            hologram.stopSpeech()
                            hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                            status.text = "I heard you. Capturing your instruction…"
                        }
                        // If the wake phrase is not followed by a command, resume normal
                        // listening after the monitor's six-second command window expires.
                        status.postDelayed({
                            if (!ended.get() && !turnRunning.get()) startListening()
                        }, 6_500L)
                    }
                }
            },
            onCommandCaptured = { samples ->
                pendingBargeInSamples = samples
                runOnUiThread {
                    if (!ended.get()) {
                        stopBargeInMonitoring()
                        turnRunning.set(false)
                        status.text = "I heard your instruction. Processing…"
                        startListening()
                    }
                }
            }
        ).also { it.start() }
    }

    private fun stopBargeInMonitoring() {
        bargeInMonitor?.stop()
        bargeInMonitor = null
    }

    private fun voicePlaybackParams(emotion: JarvisEmotionEngine.Emotion): PlaybackParams {
        val (speed, pitch) = when (emotion) {
            JarvisEmotionEngine.Emotion.HAPPY -> 1.04f to 1.06f
            JarvisEmotionEngine.Emotion.SAD -> 0.92f to 0.94f
            JarvisEmotionEngine.Emotion.ANGRY -> 0.97f to 0.94f
            JarvisEmotionEngine.Emotion.FRUSTRATED -> 0.95f to 0.97f
            JarvisEmotionEngine.Emotion.SURPRISED -> 1.07f to 1.09f
            JarvisEmotionEngine.Emotion.AFFECTIONATE -> 0.97f to 1.03f
            JarvisEmotionEngine.Emotion.PLAYFUL -> 1.07f to 1.07f
            JarvisEmotionEngine.Emotion.SHY -> 0.94f to 1.01f
            JarvisEmotionEngine.Emotion.LAUGHING -> 1.10f to 1.10f
            JarvisEmotionEngine.Emotion.NEUTRAL -> 1.0f to 1.0f
        }
        return PlaybackParams().setSpeed(speed).setPitch(pitch)
    }

    @Deprecated("Deprecated in Android API; retained for the existing contact-picker flow.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != MobileActionEngine.REQUEST_WHATSAPP_CONTACT) return
        if (resultCode != RESULT_OK || data?.data == null) {
            getSharedPreferences("jarvis_pending_whatsapp", MODE_PRIVATE).edit().remove("message").apply()
            status.text = "WhatsApp contact selection cancelled."
            return
        }
        val message = getSharedPreferences("jarvis_pending_whatsapp", MODE_PRIVATE)
            .getString("message", null).orEmpty()
        if (message.isBlank()) {
            status.text = "WhatsApp draft expired. Please say the command again."
            return
        }
        val contactUri = data.data!!
        var contactName = "selected contact"
        var phone = ""
        runCatching {
            contentResolver.query(
                contactUri,
                arrayOf(
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    contactName = cursor.getString(0).orEmpty().ifBlank { contactName }
                    phone = cursor.getString(1).orEmpty()
                }
            }
        }
        val rawDigits = phone.filter { it.isDigit() }
        val digits = when {
            rawDigits.length == 10 -> "91$rawDigits"
            rawDigits.length == 11 && rawDigits.startsWith("0") -> "91" + rawDigits.drop(1)
            else -> rawDigits
        }
        if (digits.length < 7) {
            status.text = "Selected contact has no usable phone number."
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("WhatsApp message confirmation")
            .setMessage("Open WhatsApp chat with $contactName and prepare this message?\n\n$message\n\nJARVIS will not press Send.")
            .setNegativeButton("Cancel") { _, _ ->
                getSharedPreferences("jarvis_pending_whatsapp", MODE_PRIVATE).edit().remove("message").apply()
                status.text = "WhatsApp message cancelled."
            }
            .setPositiveButton("Continue") { _, _ ->
                val link = android.net.Uri.parse("https://wa.me/$digits")
                    .buildUpon().appendQueryParameter("text", message).build()
                runCatching {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, link))
                    getSharedPreferences("jarvis_pending_whatsapp", MODE_PRIVATE).edit().remove("message").apply()
                    status.text = "WhatsApp draft opened for $contactName. Review it and tap Send yourself."
                }.onFailure {
                    status.text = "Could not open WhatsApp: ${it.message ?: "unknown error"}"
                }
            }
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC) {
            val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (mic) startListening() else status.text = "Microphone permission is required for the voice call."
            if (cam && cameraEnabled) startFrontCamera()
            else if (!cam) status.text = "Allow camera permission to show your live video."
        } else if (requestCode == REQUEST_CAMERA) {
            cameraEnabled = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            if (cameraEnabled) startFrontCamera() else {
                stopFrontCamera()
                status.text = "Camera permission denied; voice call can continue."
            }
        }
    }

    override fun onPause() {
        if (::hologram.isInitialized) hologram.onHostPause()
        super.onPause()
    }

    private fun finishCall() {
        if (!ended.compareAndSet(false, true)) return
        runCatching { activeRecorder?.stop() }
        stopBargeInMonitoring()
        stopFrontCamera()
        JarvisInterruptionSignal.clear()
        MobileSpeechBridge.stopAll()
        player?.release()
        player = null
        hologram.setMode(JarvisDuixAvatarView.Mode.IDLE)
        finish()
    }

    override fun onDestroy() {
        ended.set(true)
        runCatching { activeRecorder?.stop() }
        stopBargeInMonitoring()
        JarvisInterruptionSignal.clear()
        MobileSpeechBridge.stopAll()
        player?.release()
        player = null
        hologram.setMode(JarvisDuixAvatarView.Mode.IDLE)
        runCatching { liveObjectDetector?.close() }
        runCatching { liveTextRecognizer?.close() }
        liveObjectDetector = null
        liveTextRecognizer = null
        executor.shutdownNow()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_VISION_CONTEXT = "com.worklyindia.aivoice.EXTRA_VISION_CONTEXT"
        private const val REQUEST_MIC = 4401
        private const val REQUEST_CAMERA = 4402
        private const val VOICE_RMS_THRESHOLD = 550.0
        private const val SILENCE_SECONDS = 3.0
        private const val NO_SPEECH_TIMEOUT_MS = 8_000L
    }
}