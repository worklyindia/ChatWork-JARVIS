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
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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
    @Volatile private var pendingBargeInSamples: FloatArray? = null
    @Volatile private var waitingForManualStep = false
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var reply: TextView
    private lateinit var hologram: JarvisDuixAvatarView
    private var activeAvatar: Pair<String, String> = "" to ""
    private val history = StringBuilder(
        "System: You are JARVIS, a warm and natural mobile AI companion. " +
            "Understand Hindi, Hinglish, Gujarati and English. Reply naturally in the user's language, " +
            "keep spoken answers brief, and use JARVIS Mobile Control for supported phone tasks.\n"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF080F1D.toInt()
        window.navigationBarColor = 0xFF080F1D.toInt()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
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

    private fun buildUi() {
        val bg = 0xFF050B16.toInt()
        val cyan = 0xFF39D8F5.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(10))
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
        }
        header.addView(TextView(this).apply {
            text = "ChatWork"
            textSize = 19f
            setTextColor(0xFFF4F8FF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(54), 1f))
        header.addView(TextView(this).apply {
            text = "● LIVE CALL"
            textSize = 11f
            letterSpacing = 0.05f
            setTextColor(0xFF69F2B0.toInt())
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(5), 0, 0)
        }, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP
            topMargin = dp(1)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, dp(46)))

        // Full-screen call stage: no chat bubbles, transcript or old avatar preview cards.
        val avatarPrefs = getSharedPreferences("chatwork_avatar_models", MODE_PRIVATE)
        val activeAvatarId = avatarPrefs.getString("active_id", "").orEmpty()
        activeAvatar = when (activeAvatarId) {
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
                        startBargeInMonitoring()
                    }
                }
            },
            onAudioEnd = {
                runOnUiThread {
                    stopBargeInMonitoring()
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
        root.addView(hologram, LinearLayout.LayoutParams(-1, 0, 1f))

        status = TextView(this).apply {
            text = "Connecting…"
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(cyan)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(status, LinearLayout.LayoutParams(-1, dp(34)))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun callButton(icon: String, label: String, fill: Int, stroke: Int, onClick: () -> Unit) {
            val button = TextView(this).apply {
                text = ""
                gravity = Gravity.CENTER
                setCompoundDrawablesWithIntrinsicBounds(null, CallControlDrawable(this@JarvisCallActivity, icon), null, null)
                setTextColor(0xFFFFFFFF.toInt())
                isClickable = true
                isFocusable = true
                contentDescription = label
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(fill)
                    setStroke(dp(1), stroke)
                }
                setOnClickListener { onClick() }
                val ripple = android.util.TypedValue()
                if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
                    foreground = ContextCompat.getDrawable(this@JarvisCallActivity, ripple.resourceId)
                }
            }
            actions.addView(button, LinearLayout.LayoutParams(dp(54), dp(54)).apply {
                marginStart = dp(5)
                marginEnd = dp(5)
            })
        }
        fun updateControl(index: Int, icon: String, label: String, active: Boolean) {
            val button = actions.getChildAt(index) as? TextView ?: return
            button.setCompoundDrawablesWithIntrinsicBounds(null, CallControlDrawable(this@JarvisCallActivity, icon), null, null)
            button.contentDescription = label
            button.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(if (active) 0xFF36546B.toInt() else 0xFF263548.toInt())
                setStroke(dp(1), if (active) 0xFF64DDF4.toInt() else 0xFF40546A.toInt())
            }
        }
        callButton("mic", "Microphone", 0xFF263548.toInt(), 0xFF40546A.toInt()) {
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
        callButton("camera", "Camera", 0xFF263548.toInt(), 0xFF40546A.toInt()) {
            cameraEnabled = !cameraEnabled
            if (cameraEnabled) {
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startFrontCamera()
                else requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            } else stopFrontCamera()
            status.text = if (cameraEnabled) "Front camera enabled" else "Camera turned off"
            updateControl(1, if (cameraEnabled) "camera" else "camera_off", if (cameraEnabled) "Turn camera off" else "Turn camera on", !cameraEnabled)
        }
        callButton("speaker", "Speaker", 0xFF263548.toInt(), 0xFF40546A.toInt()) {
            speakerEnabled = !speakerEnabled
            val audio = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            @Suppress("DEPRECATION")
            runCatching { audio.isSpeakerphoneOn = speakerEnabled }
            status.text = if (speakerEnabled) "Speaker enabled" else "Speaker disabled"
            updateControl(2, if (speakerEnabled) "speaker" else "speaker_off", if (speakerEnabled) "Turn speaker off" else "Turn speaker on", !speakerEnabled)
        }
        callButton("flip", "Switch camera", 0xFF263548.toInt(), 0xFF40546A.toInt()) {
            cameraLensFacing = if (cameraLensFacing == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
            if (cameraEnabled && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startFrontCamera()
            status.text = if (cameraLensFacing == CameraSelector.LENS_FACING_FRONT) "Front camera" else "Rear camera"
        }
        callButton("end", "End call", 0xFFEA4335.toInt(), 0xFFEA4335.toInt()) {
            finishCall()
        }
        root.addView(actions, LinearLayout.LayoutParams(-1, dp(70)).apply {
            topMargin = dp(8)
        })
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
        val selfLabel = TextView(this).apply {
            text = "YOU"
            textSize = 9f
            letterSpacing = 0.12f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(0xB8000000.toInt())
                setStroke(dp(1), 0x667FFFFFFF.toInt())
            }
        }
        cameraPreviewFrame?.addView(selfLabel, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(7)
            marginStart = dp(7)
        })
        val floatingParams = FrameLayout.LayoutParams(dp(88), dp(124), Gravity.TOP or Gravity.END).apply {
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
        // Keep the existing conversation pipeline, but never render spoken text or AI replies.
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
                provider.unbindAll()
                val selector = CameraSelector.Builder().requireLensFacing(cameraLensFacing).build()
                provider.bindToLifecycle(this, selector, preview)
            }.onFailure {
                status.text = "Front camera unavailable: ${it.message ?: "camera error"}"
                cameraPreviewFrame?.visibility = View.GONE
                view.visibility = View.GONE
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopFrontCamera() {
        cameraEnabled = false
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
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
            try {
                val queuedBargeIn = pendingBargeInSamples.also { pendingBargeInSamples = null }
                val spoken = if (queuedBargeIn != null && queuedBargeIn.isNotEmpty() && cfg.sttEngine != "mobile") {
                    val recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, cfg.sttLanguage)
                    try { recognizer.transcribe(queuedBargeIn) } finally { recognizer.close() }
                } else if (cfg.sttEngine == "mobile") {
                    runOnUiThread { status.text = "Mobile Google Mic · Speak now…" }
                    MobileSpeechBridge.recognize(this, cfg.sttLanguage)
                } else {
                    val samples = queuedBargeIn ?: captureUntilSilence()
                    if (samples.isEmpty()) "" else {
                        val recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, cfg.sttLanguage)
                        try { recognizer.transcribe(samples) } finally { recognizer.close() }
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
                val guidedConversation = "$conversation\n\n$emotionalContext"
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
                if (cfg.ttsEngine == "mobile") {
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
                                if (!ended.get()) hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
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
                    val audioFile = synthesizeWithSelectedModel(cleanAnswer, cfg.ttsModel, responseLanguage)
                    val lipSyncTimeline = runCatching {
                        JarvisSpeechTimeline.fromWav(cleanAnswer, audioFile)
                    }.getOrNull()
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
                        status.text = "Voice reconnecting…"
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun captureUntilSilence(): FloatArray {
        val sampleRate = OfflineSpeechRecognizer.SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "This phone does not support 16 kHz microphone recording (code $minBuffer)." }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, 4096)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "Microphone could not start. Check Android microphone permission."
        }
        activeRecorder = recorder
        val captured = ArrayList<Short>(sampleRate * 8)
        val buffer = ShortArray(2048)
        var speechStarted = false
        var silenceSamples = 0
        val startedAt = android.os.SystemClock.elapsedRealtime()
        try {
            recorder.startRecording()
            while (!ended.get()) {
                val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (count <= 0) break
                var energy = 0.0
                for (i in 0 until count) energy += buffer[i].toDouble() * buffer[i].toDouble()
                val rms = kotlin.math.sqrt(energy / count)
                for (i in 0 until count) captured.add(buffer[i])
                if (rms >= VOICE_RMS_THRESHOLD) {
                    speechStarted = true
                    silenceSamples = 0
                } else if (speechStarted) {
                    silenceSamples += count
                    if (silenceSamples >= sampleRate * SILENCE_SECONDS) break
                }
                if (captured.size >= sampleRate * MAX_UTTERANCE_SECONDS) break
                if (!speechStarted &&
                    android.os.SystemClock.elapsedRealtime() - startedAt >= NO_SPEECH_TIMEOUT_MS) break
            }
        } finally {
            activeRecorder = null
            runCatching { recorder.stop() }
            recorder.release()
        }
        if (!speechStarted || captured.size < sampleRate / 4) return FloatArray(0)
        return FloatArray(captured.size) { captured[it].toFloat() / Short.MAX_VALUE.toFloat() }
    }

    private fun cfgVoiceGender(): String = JarvisSettingsStore.read(this).voiceGender

    /**
     * The iTantra packs contain one fixed speaker per language, so the avatar
     * must follow that bundled speaker rather than the optional gender selector.
     * Indic/Kokoro and Mobile TTS support explicit male/female selection.
     */
    private fun portraitGenderFor(cfg: JarvisSettingsStore.Config): String {
        if (cfg.ttsEngine == "mobile") return cfg.voiceGender
        return when (cfg.ttsModel) {
            "indic", "kokoro" -> cfg.voiceGender
            else -> when (cfg.primaryLanguage.lowercase()) {
                "hi" -> "male"   // iTantra Hindi · Pratham
                "gu", "en" -> "female" // iTantra Gujarati · CMU-Indic; English · Lessac
                else -> cfg.voiceGender
            }
        }
    }

    private fun synthesizeWithSelectedModel(text: String, model: String, language: String): File {
        val manager = SpeechPackDownloadManager(this)
        val pack = when (model) {
            "indic" -> SpeechModelCatalog.indicTinyTts(language)
            "kokoro" -> SpeechModelCatalog.kokoro82m()
            else -> SpeechModelCatalog.itantraVits(language)
        }
        check(manager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
            "Selected Text To Voice model is not fully downloaded: ${pack.title}. Open JARVIS Setup."
        }
        val output = File(cacheDir, "chatwork_call_${System.currentTimeMillis()}.wav")
        when (model) {
            "indic" -> IndicTinyTtsEngine.create(this, language).use { engine ->
                engine.synthesizeToWav(text, output, voice = cfgVoiceGender())
            }
            "kokoro" -> {
                val voice = when {
                    cfgVoiceGender() == "male" && language == "hi" -> "hm_omega"
                    cfgVoiceGender() == "male" -> "am_adam"
                    language == "hi" -> "hf_alpha"
                    else -> "af_heart"
                }
                KokoroTtsEngine(this).use { engine ->
                    engine.synthesizeToWav(pack, manager.modelDirectory(pack), text, voice, output)
                }
            }
            else -> SherpaVitsTtsEngine.create(this, pack).use { engine ->
                engine.synthesizeToWav(text, output)
            }
        }
        check(output.isFile && output.length() > 44L) {
            "Selected Text To Voice model generated no playable audio."
        }
        return output
    }

    private fun playReply(
        file: File,
        @Suppress("UNUSED_PARAMETER") lipSyncTimeline: JarvisSpeechTimeline?,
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
                            hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                            status.text = "Listening automatically…"
                            status.postDelayed({ startListening() }, 350L)
                        }
                    }
                    audio.setOnErrorListener { mp, _, _ ->
                        runCatching { mp.release() }
                        if (player === mp) player = null
                        if (!ended.get()) {
                            status.text = "Voice playback failed; listening continues."
                            startListening()
                        }
                        true
                    }
                    audio.prepareAsync()
                    audio.setOnPreparedListener { if (!ended.get()) it.start() else it.release() }
                }
            }.onFailure {
                status.text = "Voice playback unavailable: ${it.message ?: "audio error"}"
                hologram.setMode(JarvisDuixAvatarView.Mode.LISTENING)
                startListening()
            }
        } else {
            status.text = "Speaking · Duix avatar"
            hologram.speakWav(file)
        }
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
        private const val SILENCE_SECONDS = 1.1
        private const val MAX_UTTERANCE_SECONDS = 18
        private const val NO_SPEECH_TIMEOUT_MS = 8_000L
    }
}


/** WhatsApp-style monochrome line icons for the live-call controls. */
private class CallControlDrawable(context: android.content.Context, private val kind: String) : android.graphics.drawable.Drawable() {
    private val density = context.resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2.1f
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    override fun getIntrinsicWidth() = (27 * density).toInt()
    override fun getIntrinsicHeight() = (27 * density).toInt()
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated by Android")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    override fun draw(canvas: android.graphics.Canvas) {
        val save = canvas.save()
        val b = bounds
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(b.width() / 24f, b.height() / 24f)
        val p = android.graphics.Path()
        fun line(vararg xy: Float) {
            p.reset(); p.moveTo(xy[0], xy[1])
            var i = 2
            while (i < xy.size) { p.lineTo(xy[i], xy[i + 1]); i += 2 }
            canvas.drawPath(p, paint)
        }
        when (kind) {
            "mic", "mic_off" -> {
                canvas.drawRoundRect(9f, 3f, 15f, 14f, 3f, 3f, paint)
                line(6f, 11f, 6f, 13f, 7f, 17f, 12f, 19f, 17f, 17f, 18f, 13f, 18f, 11f)
                line(12f, 19f, 12f, 22f); line(9f, 22f, 15f, 22f)
                if (kind == "mic_off") line(4f, 4f, 20f, 20f)
            }
            "camera", "camera_off" -> {
                canvas.drawRoundRect(2.5f, 6f, 15.5f, 18f, 2f, 2f, paint)
                line(15.5f, 10f, 21.5f, 6.5f, 21.5f, 17.5f, 15.5f, 14f)
                if (kind == "camera_off") line(4f, 4f, 20f, 20f)
            }
            "speaker", "speaker_off" -> {
                line(3f, 9f, 7f, 9f, 12f, 5f, 12f, 19f, 7f, 15f, 3f, 15f, 3f, 9f)
                if (kind == "speaker") {
                    p.reset(); p.moveTo(16f, 9f); p.quadTo(20f, 12f, 16f, 15f); canvas.drawPath(p, paint)
                    p.reset(); p.moveTo(18f, 6f); p.quadTo(24f, 12f, 18f, 18f); canvas.drawPath(p, paint)
                } else line(16f, 9f, 21f, 15f)
                if (kind == "speaker_off") line(21f, 9f, 16f, 15f)
            }
            "flip" -> {
                // Two curved arrows indicate front/rear camera switching.
                p.reset(); p.arcTo(5f, 5f, 19f, 19f, 205f, 225f, false)
                canvas.drawPath(p, paint)
                line(4.5f, 7f, 4.5f, 3.5f, 8f, 4.5f)
                p.reset(); p.arcTo(5f, 5f, 19f, 19f, 25f, 225f, false)
                canvas.drawPath(p, paint)
                line(19.5f, 17f, 19.5f, 20.5f, 16f, 19.5f)
            }
            "end" -> {
                // Handset rotated into the familiar hang-up orientation.
                p.reset(); p.moveTo(4f, 8f); p.cubicTo(3f, 6f, 5f, 4f, 7f, 5f); p.lineTo(10f, 8f); p.cubicTo(11f, 9f, 10f, 11f, 9f, 12f); p.cubicTo(10.5f, 14f, 12f, 15.5f, 14f, 17f); p.cubicTo(15f, 16f, 17f, 15f, 18f, 16f); p.lineTo(20f, 19f); p.cubicTo(21f, 21f, 19f, 23f, 17f, 22f); p.cubicTo(11f, 20f, 5f, 14f, 4f, 8f); p.close(); canvas.drawPath(p, paint)
                line(4f, 9f, 6f, 13f, 9f, 12f, 10f, 10f, 14f, 10f, 15f, 12f, 18f, 13f, 20f, 9f)
                canvas.drawPath(p, paint)
            }
        }
        canvas.restoreToCount(save)
    }
}
