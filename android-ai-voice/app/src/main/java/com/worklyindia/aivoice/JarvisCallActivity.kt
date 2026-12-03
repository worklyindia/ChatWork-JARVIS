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
    @Volatile private var pendingBargeInSamples: FloatArray? = null
    @Volatile private var waitingForManualStep = false
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var reply: TextView
    private lateinit var hologram: Jarvis3DAvatarView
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
        status.text = "Preparing selected speech models…"
        if (offerInterruptedTaskRecovery(cfg)) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        } else {
            startListening()
        }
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
        val bg = 0xFF030B1A.toInt()
        val cyan = 0xFF27CFFF.toInt()
        val muted = 0xFF9CB6D5.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(8), dp(14), dp(12))
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(TextView(this).apply {
            text = "ChatWork"
            textSize = 20f
            setTextColor(0xFFF4F8FF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        brand.addView(TextView(this).apply {
            text = "VOICE CALL · LISA"
            textSize = 10f
            letterSpacing = 0.16f
            setTextColor(muted)
        })
        header.addView(brand, LinearLayout.LayoutParams(0, dp(52), 1f))
        header.addView(TextView(this).apply {
            text = "●  LIVE"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(0xFF66F2B0.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = callPanel(0xFF0C2330.toInt(), 0xFF176A83.toInt())
        })
        root.addView(header, LinearLayout.LayoutParams(-1, dp(56)))

        hologram = Jarvis3DAvatarView(this).apply {
            contentDescription = "Lisa, JARVIS female 3D holographic avatar"
            setMode(Jarvis3DAvatarView.Mode.IDLE)
        }
        root.addView(hologram, LinearLayout.LayoutParams(-1, 0, 4.8f))

        status = TextView(this).apply {
            text = "Preparing voice session…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(cyan)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = callPanel(0xFF0B1B30.toInt(), 0xFF15506C.toInt())
        }
        root.addView(status, LinearLayout.LayoutParams(-1, dp(42)).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })

        val scrollContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            addView(makeBodyText("YOU  ·  Waiting for your voice…").also { transcript = it })
            addView(makeBodyText("LISA  ·  Your reply will appear here.").also { reply = it })
        }
        root.addView(ScrollView(this).apply {
            isFillViewport = false
            addView(scrollContent)
        }, LinearLayout.LayoutParams(-1, 0, 1.7f))

        root.addView(TextView(this).apply {
            text = "LISTENING AUTOMATICALLY  ·  SPEAK NATURALLY"
            textSize = 10f
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(8), 0, dp(8))
        }, LinearLayout.LayoutParams(-1, dp(34)))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun actionButton(label: String, onClick: () -> Unit, emphasized: Boolean = false) {
            val button = android.widget.Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11f
                setTextColor(if (emphasized) 0xFFFFFFFF.toInt() else 0xFFDCEBFF.toInt())
                background = callPanel(
                    if (emphasized) 0xFF123D65.toInt() else 0xFF101F36.toInt(),
                    if (emphasized) cyan else 0xFF294A70.toInt()
                )
                setOnClickListener { onClick() }
                minHeight = dp(46)
                minimumHeight = dp(46)
                setPadding(dp(3), 0, dp(3), 0)
            }
            actions.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
        }
        actionButton("AI Vision", {
            startActivity(android.content.Intent(this@JarvisCallActivity, JarvisAiVisionActivity::class.java))
        })
        actionButton("Background", {
            finishCall()
            startActivity(android.content.Intent(this@JarvisCallActivity, AssistantToolsActivity::class.java))
        })
        actionButton("End Call", { finishCall() }, emphasized = true)
        root.addView(actions, LinearLayout.LayoutParams(-1, dp(54)))
        setContentView(root)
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
        if (ended.get() || isFinishing || !turnRunning.compareAndSet(false, true)) return
        val cfg = JarvisSettingsStore.read(this)
        status.text = "Listening automatically · Speak now"
        hologram.setMode(Jarvis3DAvatarView.Mode.LISTENING)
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
                            status.text = "I didn't hear clear speech. Listening again…"
                            status.postDelayed({ startListening() }, 800L)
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
                        hologram.setMode(Jarvis3DAvatarView.Mode.THINKING)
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
                            hologram.setMode(Jarvis3DAvatarView.Mode.LISTENING)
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
                        hologram.setMode(Jarvis3DAvatarView.Mode.SPEAKING)
                    }
                }
                if (cfg.ttsEngine == "mobile") {
                    startBargeInMonitoring()
                    MobileSpeechBridge.speak(this, cleanAnswer, responseLanguage, assistantEmotion)
                    stopBargeInMonitoring()
                    val interruptedDuringSpeech = JarvisInterruptionSignal.consume()
                    turnRunning.set(false)
                    runOnUiThread {
                        if (!ended.get()) {
                            hologram.setMode(Jarvis3DAvatarView.Mode.LISTENING)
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
                        hologram.setMode(Jarvis3DAvatarView.Mode.IDLE)
                        status.text = "Voice error: ${error.message ?: error.javaClass.simpleName}"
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
                engine.synthesizeToWav(text, output)
            }
            "kokoro" -> {
                val voice = if (language == "hi") "hf_alpha" else "af_heart"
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
        lipSyncTimeline: JarvisSpeechTimeline?,
        emotion: JarvisEmotionEngine.Emotion
    ) {
        if (ended.get()) return
        status.text = "Speaking with your selected offline voice model…"
        player?.release()
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(file.absolutePath)
            setOnPreparedListener { mp ->
                if (ended.get()) {
                    mp.release()
                } else {
                    runCatching { mp.setPlaybackParams(voicePlaybackParams(emotion)) }
                    if (lipSyncTimeline != null) hologram.startSpeech(lipSyncTimeline)
                    else hologram.setMode(Jarvis3DAvatarView.Mode.SPEAKING)
                    mp.start()
                    startBargeInMonitoring()
                    status.text = "ChatWork is speaking…"
                }
            }
            setOnCompletionListener { mp ->
                mp.release()
                if (player === mp) player = null
                hologram.stopSpeech()
                stopBargeInMonitoring()
                val interrupted = JarvisInterruptionSignal.consume()
                if (!ended.get()) {
                    hologram.setMode(Jarvis3DAvatarView.Mode.LISTENING)
                    status.text = if (interrupted) "I heard you. Finish your new instruction now…" else "Listening automatically…"
                    status.postDelayed({ startListening() }, 350L)
                }
            }
            setOnErrorListener { mp, what, extra ->
                mp.release()
                if (player === mp) player = null
                hologram.stopSpeech()
                stopBargeInMonitoring()
                JarvisInterruptionSignal.consume()
                if (!ended.get()) {
                    status.text = "Audio playback failed ($what/$extra). Listening again…"
                    status.postDelayed({ startListening() }, 500L)
                }
                true
            }
            prepareAsync()
        }
    }

    private fun startBargeInMonitoring() {
        stopBargeInMonitoring()
        if (ended.get() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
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
                            hologram.setMode(Jarvis3DAvatarView.Mode.LISTENING)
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
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListening()
            else status.text = "Microphone permission is required for a hands-free call."
        }
    }

    private fun finishCall() {
        if (!ended.compareAndSet(false, true)) return
        runCatching { activeRecorder?.stop() }
        stopBargeInMonitoring()
        JarvisInterruptionSignal.clear()
        MobileSpeechBridge.stopAll()
        player?.release()
        player = null
        hologram.setMode(Jarvis3DAvatarView.Mode.IDLE)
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
        hologram.setMode(Jarvis3DAvatarView.Mode.IDLE)
        executor.shutdownNow()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_VISION_CONTEXT = "com.worklyindia.aivoice.EXTRA_VISION_CONTEXT"
        private const val REQUEST_MIC = 4401
        private const val VOICE_RMS_THRESHOLD = 550.0
        private const val SILENCE_SECONDS = 1.1
        private const val MAX_UTTERANCE_SECONDS = 18
        private const val NO_SPEECH_TIMEOUT_MS = 8_000L
    }
}
