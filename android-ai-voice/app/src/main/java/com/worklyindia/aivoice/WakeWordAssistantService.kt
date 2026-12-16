package com.worklyindia.aivoice

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.graphics.Color
import android.widget.RemoteViews
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import org.json.JSONObject

/**
 * Explicitly user-started foreground microphone service.
 * Wake-word and speech recognition run on-device; AI replies use the user's selected cloud API.
 */
class WakeWordAssistantService : Service() {
    private val running = AtomicBoolean(false)
    private val diagnosticsSessionId = JarvisConversationDiagnostics.newSessionId()
    @Volatile private var worker = Executors.newSingleThreadExecutor()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile private var echoCanceler: AcousticEchoCanceler? = null
    @Volatile private var automaticGainControl: AutomaticGainControl? = null
    @Volatile private var cpuWakeLock: PowerManager.WakeLock? = null
    @Volatile private var stopRequested = false
    @Volatile private var continuousConversation = false
    @Volatile private var serviceDestroyed = false
    @Volatile private var pendingBargeInSamples: FloatArray? = null
    @Volatile private var bargeInWakeDetected = false

    override fun onCreate() {
        super.onCreate()
        serviceDestroyed = false
        // A sticky service can be recreated after Android destroys its process.
        // Always give the new service instance a live worker executor.
        if (worker.isShutdown || worker.isTerminated) worker = Executors.newSingleThreadExecutor()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android may recreate a sticky foreground service with a null Intent.
        // Resume only when the user has not explicitly deactivated JARVIS.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val persistedActivation = JarvisSettingsStore.read(this).active ||
            prefs.getBoolean(KEY_ACTIVE, false)
        if (intent == null && !persistedActivation) {
            prefs.edit()
                .putBoolean(KEY_ACTIVE, false)
                .putString(KEY_STATUS, STATUS_STOPPED)
                .putString(KEY_STATUS_MESSAGE, "JARVIS is stopped.")
                .apply()
            stopSelf()
            return START_NOT_STICKY
        }
        // The app-level toggle and service-level sticky-restart flag are a
        // single user opt-in. Reconcile either durable copy before Android
        // recreates this foreground microphone service with a null Intent.
        if (intent == null && persistedActivation) {
            JarvisSettingsStore.setActive(this, true)
            prefs.edit().putBoolean(KEY_ACTIVE, true).apply()
        }
        if (intent?.action == ACTION_TOGGLE_MODE ||
            intent?.action == ACTION_SET_WAKE_MODE ||
            intent?.action == ACTION_SET_CONTINUOUS_MODE) {
            // Continue / hands-free mode is disabled: Wake Word is always required.
            setConversationMode(false)
            return START_STICKY
        }
        if (intent?.action == ACTION_RESTORE_NOTIFICATION && persistedActivation && running.get()) {
            val message = prefs.getString(KEY_STATUS_MESSAGE, "Wake Word listening").orEmpty()
            val notification = buildNotification(message)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            updateNotification(message)
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopAssistant()
            return START_NOT_STICKY
        }
        // A non-null start Intent is an explicit start request from the visible
        // JARVIS UI or its notification action. Persist consent in the same store
        // used by the sticky-service recreation path before launching the worker.
        if (intent != null) JarvisSettingsStore.setActive(this, true)
        stopRequested = false
        // Every explicit activation starts in Wake Word mode. Continuous mode is
        // opt-in from the ongoing notification after JARVIS is already active.
        continuousConversation = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_CONTINUOUS_MODE, false)
            .apply()
        if (!running.compareAndSet(false, true)) {
            // Reconcile the visible notification when Activate is tapped while
            // the microphone service is already running.
            if (intent != null) updateNotification("Wake Word listening")
            return START_STICKY
        }
        JarvisCrashBreadcrumbs.recordStage(this, "service_started")
        isRunning = true
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, true)
            .putString(KEY_STATUS, STATUS_STARTING).putString(KEY_STATUS_MESSAGE, "Starting JARVIS…")
            .remove(KEY_ERROR).apply()
        val notification = buildNotification("Preparing JARVIS AI and speech models…")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (error: Exception) {
            running.set(false)
            isRunning = false
            publishStatus(STATUS_ERROR, "Could not start microphone service.", error.message)
            JarvisSettingsStore.setActive(this, false)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_ACTIVE, false)
                .putString(KEY_STATUS, STATUS_ERROR)
                .putString(KEY_STATUS_MESSAGE, "Could not start microphone service. Open JARVIS and enable it again.")
                .apply()
            stopSelf()
            return START_NOT_STICKY
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, true).apply()
        acquireCpuWakeLock()
        worker.execute {
            JarvisCrashBreadcrumbs.recordStage(this, "worker_started")
            // Restore the signed-in profile name before the first spoken turn.
            // This is a best-effort authenticated read; offline local memory still works.
            runAssistantLoop()
        }
        return START_STICKY
    }

    private fun runAssistantLoop() {
        var wakeSession: WakeWordEngineFactory.Session? = null
        var audio: AudioRecord? = null
        var reachedListeningState = false
        try {
            publishStatus(STATUS_LOADING, "Checking downloaded voice and AI models…")
            check(running.get()) { "JARVIS listening was stopped." }
            check(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                "Microphone permission is missing. Open ChatWork and enable JARVIS again."
            }
            val jarvisConfig = JarvisSettingsStore.read(this)
            check(jarvisConfig.active) { "JARVIS is deactivated. Open JARVIS Active · Setup to activate it." }
            val hasAiBackend = JarvisApiStore.entries(this).isNotEmpty() ||
                JarvisSettingsStore.selectedLocalQwenModel(this) != null ||
                jarvisConfig.apiKey.isNotBlank()
            check(hasAiBackend) {
                "JARVIS AI Manager mein kam se kam ek cloud API save karein ya downloaded local AI model select karein."
            }
            val sttLanguages = jarvisConfig.sttLanguages
            val ttsLanguages = jarvisConfig.ttsLanguages
            val sttLanguage = sttLanguages.first()
            val ttsLanguage = ttsLanguages.first()
            val ttsModel = jarvisConfig.ttsModel
            val speechManager = SpeechPackDownloadManager(this)
            if (jarvisConfig.sttEngine == "offline") sttLanguages.forEach { code ->
                val pack = SpeechModelCatalog.indicConformer(code)
                check(OfflineSpeechEngineFactory.isReady(this, pack)) { "Download AI4Bharat IndicConformer ${code.uppercase(Locale.ROOT)} first." }
            }
            if (jarvisConfig.sttEngine == "shruti") sttLanguages.forEach { code ->
                check(code == "hi" || code == "gu") { "Shruti supports Hindi and Gujarati packs in this ChatWork setup." }
                val pack = SpeechModelCatalog.shruti(code)
                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE &&
                    pack.files.all { file -> java.io.File(speechManager.modelDirectory(pack), file.relativePath).let { it.isFile && it.length() > 0L } }) {
                    "Download Shruti ${code.uppercase(Locale.ROOT)} first."
                }
            }
            if (jarvisConfig.ttsEngine == "offline") ttsLanguages.forEach { code ->
                val pack = when(ttsModel) { "mithi" -> SpeechModelCatalog.mithiV1Edge(); "indic" -> SpeechModelCatalog.indicTinyTts(code); "kokoro" -> SpeechModelCatalog.kokoro82m(); "supertonic" -> if (code == "gu") SpeechModelCatalog.itantraVits("gu") else SpeechModelCatalog.supertonic3(); else -> SpeechModelCatalog.itantraVits(code) }
                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) { "Download ${pack.title} first." }
            }
            val selectedWakePack = WakeWordEngineFactory.modelPack(jarvisConfig.wakeWordModel)
            check(WakeWordEngineFactory.isReady(this, jarvisConfig.wakeWordModel)) { "Download the selected JARVIS wake-word model first." }
            // A live microphone test is diagnostic only; a downloaded, compatible model is sufficient to start.
            // Do not make a blocking LLM round-trip during microphone startup.
            // Backend presence was checked above; real provider/model errors are reported
            // against the user's command so startup stays responsive.
            publishStatus(STATUS_LOADING, "AI backend ready · preparing voice session…")
            check(running.get()) { "JARVIS listening was stopped." }

            publishStatus(STATUS_LOADING, "Preparing selected speech languages…")
            check(running.get()) { "JARVIS listening was stopped." }
            publishStatus(STATUS_LOADING, "Loading JARVIS wake-word model…")
            JarvisCrashBreadcrumbs.recordStage(this, "wakeword_engine_open_entered")
            val activeWakeSession = WakeWordEngineFactory.open(this,jarvisConfig.wakeWordModel,jarvisConfig.wakeWordPhrase)
            wakeSession = activeWakeSession
            JarvisCrashBreadcrumbs.recordStage(this, "wakeword_engine_open_returned")
            check(running.get()) { "JARVIS listening was stopped." }

            JarvisCrashBreadcrumbs.recordStage(this, "microphone_start_entered")
            var activeAudio = createWakeWordRecorder()
            audio = activeAudio
            JarvisCrashBreadcrumbs.recordStage(this, "microphone_recording_started")
            publishStatus(
                STATUS_LISTENING,
                "Wake Word listening"
            )
            reachedListeningState = true

            val history = StringBuilder()
            history.append("System: You are JARVIS, an independent AI assistant. Your general intelligence, language understanding, reasoning and command execution must never depend on Personal Memory. Think carefully and privately: understand intent, relevant context, constraints and likely outcomes before acting; give concise conclusions without exposing hidden chain-of-thought. If memory is empty, disabled or unavailable, use only the current request and conversation; never invent personal facts. You are the assistant itself, not a separate person. Speak naturally in first person (I / main); never repeatedly announce 'JARVIS stopped' or describe yourself as an outside service. Understand Hindi, Hinglish, Gujarati and English and keep spoken answers clear. For freshness-sensitive questions mentioning latest, current, today, recent or new updates, automatically use the live Research Team; if live Google Search is unavailable, say so and never guess. Treat research as a sourced answer, not as a silent update to model weights. Keep simple commands fast; do not create an Agent Team Plan for simple app open, search or navigation. When a phone task starts, stay focused on that exact goal until it is completed or a genuine blocker requires the user's choice. Do not switch topics or abandon the task after one action. Use JARVIS Mobile Control for installed apps, navigation, scrolling, visible non-sensitive controls, focused text entry, and supported Settings pages. Re-plan from the live screen after each action. Never claim success unless verified. Ask before consequential actions. If a task is paused and the user gives a different request, focus only on the new request and never bring up the old task unless asked. Report a technical blocker once, briefly; do not repeat the same error on later turns.\\n")
            // Restore recent text-only conversation context across service/app restarts.
            val persistedConversation = JarvisConversationMemory.context(this, limit = 8)
            if (persistedConversation.isNotBlank()) history.append(persistedConversation).append("\n")
            val buffer = ShortArray(1600)
            val session = activeWakeSession
            var consecutiveEmptyReads = 0
            JarvisCrashBreadcrumbs.recordStage(this, "audio_loop_started")
            while (running.get()) {
                if (pendingBargeInSamples == null && bargeInWakeDetected) {
                    // The wake phrase interrupted the previous operation, but no command followed.
                    bargeInWakeDetected = false
                    JarvisInterruptionSignal.clear()
                    session.reset()
                    publishStatus(STATUS_LISTENING, "Wake phrase detected · waiting for your command")
                    continue
                }
                val queuedBargeIn = pendingBargeInSamples
                // AudioRecord can leave RECORDING state after an OEM/audio-route
                // interruption. Feed that condition into the same bounded reconnect
                // path as a negative read result instead of terminating the service.
                val recorderInvalid = queuedBargeIn == null &&
                    activeAudio.recordingState != AudioRecord.RECORDSTATE_RECORDING
                var count = when {
                    queuedBargeIn != null -> 0
                    recorderInvalid -> AudioRecord.ERROR_INVALID_OPERATION
                    else -> runCatching { activeAudio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING) }.getOrDefault(AudioRecord.ERROR_DEAD_OBJECT)
                }
                if (queuedBargeIn == null && count == 0) {
                    // A zero-length blocking read is not silence (silence arrives as PCM
                    // samples). Avoid spinning forever with a stale LISTENING notification
                    // if the input pipeline has stopped delivering frames after task removal.
                    consecutiveEmptyReads++
                    if (consecutiveEmptyReads >= 100) {
                        count = AudioRecord.ERROR_DEAD_OBJECT
                    } else {
                        continue
                    }
                }
                if (count > 0) consecutiveEmptyReads = 0
                                if (queuedBargeIn == null && count < 0) {
                    // Android can invalidate AudioRecord after an input-route change,
                    // Bluetooth handoff or temporary microphone interruption. Recover
                    // the recorder in-place instead of ending the always-on assistant.
                    updateNotification("Microphone interrupted · reconnecting…")
                    publishStatus(STATUS_LOADING, "Reconnecting the microphone…")
                    runCatching { if (activeAudio.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeAudio.stop() }
                    runCatching { releaseAudioEffects(); activeAudio.release() }
                    recorder = null
                    var replacement: AudioRecord? = null
                    var lastFailure: Exception? = null
                    for (attempt in 1..8) {
                        if (!running.get()) break
                        try {
                            Thread.sleep((400L * attempt).coerceAtMost(2400L))
                            replacement = createWakeWordRecorder()
                            break
                        } catch (failure: Exception) {
                            lastFailure = failure
                        }
                    }
                    activeAudio = replacement ?: throw IllegalStateException(
                        "Microphone could not reconnect after 8 attempts: ${lastFailure?.message ?: "recording was interrupted"}"
                    )
                    audio = activeAudio
                    publishStatus(STATUS_LISTENING, "Listening for ${jarvisConfig.wakeWordPhrase} · ${WakeWordEngineFactory.modelDisplayName(jarvisConfig.wakeWordModel)} · STT ${jarvisConfig.sttEngine} · TTS ${jarvisConfig.ttsEngine}")
                    continue
                }
                if (queuedBargeIn == null && count == 0) continue
                // Only the fixed English wake phrase can open a command turn.
                // Every command turn requires the configured Wake Word.
                // Barge-in is also gated by JarvisBargeInMonitor's Wake Word detector.
                val wakeDetected = if (queuedBargeIn == null) session.accept(buffer, count).orEmpty() else ""
                val detected = if (queuedBargeIn != null) "BARGE_IN" else wakeDetected
                if (detected.isNotBlank()) {
                        session.reset()
                        clearVoicePreview()
                        wakeDisplayForWakeWord()
                        updateNotification("JARVIS detected · Speak now")
                        val recognized = if (detected == "BARGE_IN") {
                            val commandSamples = pendingBargeInSamples.also { pendingBargeInSamples = null } ?: FloatArray(0)
                            updateNotification("Converting your interruption…")
                            val offline = if (commandSamples.isEmpty()) "" to sttLanguage
                                else transcribeSelectedLanguagesChunked(commandSamples, sttLanguages)
                            if (offline.first.isNotBlank()) offline
                            else if (jarvisConfig.sttEngine == "mobile") {
                                // If this device has no downloaded offline STT pack, use Android's
                                // recognizer as a fallback; the user may need to repeat the phrase.
                                runCatching {
                                    runCatching { if (activeAudio.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeAudio.stop() }
                                    runCatching { activeAudio.release() }
                                    recorder = null
                                    audio = null
                                    val result = MobileSpeechBridge.recognizeContinuous(this, sttLanguage) to sttLanguage
                                    activeAudio = createWakeWordRecorder()
                                    audio = activeAudio
                                    result
                                }.getOrDefault("" to sttLanguage)
                            } else "" to sttLanguage
                        } else if (jarvisConfig.sttEngine == "mobile") {
                            updateNotification("Mobile Google Mic · Speak now")
                            runCatching { if (activeAudio.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeAudio.stop() }
                            runCatching { activeAudio.release() }
                            recorder = null
                            audio = null
                            val text = runCatching { MobileSpeechBridge.recognizeContinuous(this, sttLanguage) }
                                .onFailure { updateNotification("Mobile Google Mic error · ${it.message ?: "Try again"}") }
                                .getOrDefault("")
                            activeAudio = createWakeWordRecorder()
                            audio = activeAudio
                            text to sttLanguage
                        } else {
                            val realtimeStt = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT)
                                ?.takeIf { it.provider.id == "sarvam-stt" }
                            if (realtimeStt != null) {
                                // Hand the microphone to the selected Sarvam WebSocket STT.
                                // Its VAD finalizes the utterance after the user stops speaking,
                                // while interim captions are published during the utterance.
                                runCatching { if (activeAudio.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeAudio.stop() }
                                runCatching { releaseAudioEffects(); activeAudio.release() }
                                recorder = null
                                audio = null
                                val liveText = try {
                                    updateNotification("Live voice transcription · speak now")
                                    JarvisRealtimeSttClient.transcribe(
                                        this,
                                        realtimeStt,
                                        sttLanguage,
                                        shouldContinue = { running.get() && !bargeInWakeDetected },
                                        onRecorderReady = { liveRecorder -> recorder = liveRecorder },
                                        onPartial = { partial ->
                                            if (partial.isNotBlank()) {
                                                publishVoicePreview("INPUT", partial)
                                                updateNotification("Listening · live transcript updating")
                                            }
                                        }
                                    )
                                } catch (error: Throwable) {
                                    updateNotification("Live STT unavailable · please repeat your command")
                                    JarvisErrorReporter.report(this, error, "realtime_stt_turn")
                                    ""
                                } finally {
                                    if (running.get()) {
                                        activeAudio = createWakeWordRecorder()
                                        audio = activeAudio
                                    }
                                }
                                liveText to sttLanguage
                            } else {
                                val commandFile = captureCommand(activeAudio, buffer, count)
                                if (!commandFile.isFile || commandFile.length() < 2L) {
                                    commandFile.delete()
                                    "" to sttLanguage
                                } else {
                                    updateNotification("Converting your complete speech offline…")
                                    try { transcribeSelectedLanguagesFromFile(commandFile, sttLanguages) }
                                    finally { commandFile.delete() }
                                }
                            }
                        }
                        JarvisInterruptionSignal.clear()
                        val userText = recognized.first
                        val recognizedLanguage = recognized.second
                        if (detected == "BARGE_IN") bargeInWakeDetected = false
                        if (userText.isNotBlank()) {
                            publishVoicePreview("INPUT", userText)
                            updateNotification("Recognized speech · ${recognizedLanguage.uppercase(Locale.ROOT)}")
                        }
                        if (userText.isNotBlank()) {
                            val diagnosticsTurnStartedAt = SystemClock.elapsedRealtime()
                            JarvisApiStore.clearLastUsed(this)
                            if (isJarvisStopCommand(userText)) {
                                JarvisAgentTaskManager.current(this)?.let { task ->
                                    if (task.state == JarvisAgentTaskManager.State.RUNNING ||
                                        task.state == JarvisAgentTaskManager.State.PAUSED) {
                                        runCatching { JarvisAgentTaskManager.cancel(this) }
                                    }
                                }
                                pendingBargeInSamples = null
                                history.append("User: ").append(userText).append("\nAssistant: Stopped. I am listening.\n")
                                updateNotification("Stopped · Listening for your next command")
                                publishStatus(STATUS_LISTENING, "Stopped. Listening for your next command.")
                                session.reset()
                                continue
                            }
                            JarvisConversationDiagnostics.input(this, diagnosticsSessionId, userText, jarvisConfig.provider)
                            JarvisConversationDiagnostics.stage(this, diagnosticsSessionId, "speech_recognized")
                            // Persist only coarse JARVIS usage timing and explicit low-risk style preferences.
                            JarvisPersonalLearning.recordTurn(this, userText)
                            val savedTask = JarvisAgentTaskManager.current(this)
                            val isClarificationAnswer = savedTask?.state == JarvisAgentTaskManager.State.PAUSED &&
                                savedTask.lastError.startsWith("WAITING_FOR_USER:")
                            if (savedTask?.state == JarvisAgentTaskManager.State.PAUSED &&
                                !isClarificationAnswer &&
                                !MobileActionEngine.isPhoneActionRequest(userText) &&
                                !userText.contains("resume", true) &&
                                !userText.contains("continue task", true)) {
                                JarvisAgentTaskManager.discardPaused(this)
                            }
                            history.append("User: ").append(userText).append("\n")
                            if (history.length > MAX_HISTORY_CHARS) history.delete(0, history.length - MAX_HISTORY_CHARS)
                            updateNotification("JARVIS is processing your command…")
                            // Explicit user corrections update only local aggregate feedback counters.
                            JarvisSelfImprovement.recordCorrection(this, userText)
                            val memoryResult = JarvisVoiceMemory.handle(this, userText)
                            // Automatically retain clear first-person dated experiences (for example, “aaj main Ahmedabad gaya tha”).
                            runCatching { JarvisAutoEpisodicMemory.observe(this, userText) }
                                .onFailure { JarvisErrorReporter.report(this, it, "episodic_memory_persist") }
                            // Let the owner open editable role/rule settings by voice.
                            val roleRulesResult = if (memoryResult == null) JarvisRoleRules.handleVoiceCommand(this, userText) else null
                            // Built-in intelligence must work even when Personal Memory is empty or disabled.
                            val awayModeResult = if (memoryResult == null && roleRulesResult == null) JarvisAwayMode.handleVoiceCommand(this, userText) else null
                            val isPhoneCommand = MobileActionEngine.isPhoneActionRequest(userText)
                            JarvisConversationDiagnostics.stage(this, diagnosticsSessionId,
                                if (isPhoneCommand) "phone_action_route_selected" else "conversation_route_selected")
                            if (memoryResult == null && roleRulesResult == null && awayModeResult == null) {
                                updateNotification(if (isPhoneCommand) "Mobile action in progress" else "JARVIS is understanding your request…")
                            }
                            // Route app open/search/navigation commands directly; reserve specialist teams
                            // for non-phone tasks that genuinely need multi-step orchestration.
                            val actionStartedAt = SystemClock.elapsedRealtime()
                            val actionResult = if (memoryResult == null && roleRulesResult == null && awayModeResult == null && isPhoneCommand) {
                                JarvisConversationDiagnostics.stage(this, diagnosticsSessionId, "mobile_action_dispatch_started")
                                withBargeInMonitor(activeAudio, session) {
                                    runCatching { MobileActionEngine.execute(this, userText, jarvisConfig) }
                                        .getOrElse { failure ->
                                            JarvisErrorReporter.report(this, failure, "phone_action_turn")
                                            "Boss, phone action abhi complete nahi ho saka. Microphone listening jaari hai."
                                        }
                                }
                            } else null
                            if (actionResult != null) JarvisConversationDiagnostics.stage(this, diagnosticsSessionId, "mobile_action_dispatch_finished")
                            if (actionResult != null) JarvisConversationDiagnostics.action(
                                this, diagnosticsSessionId, userText, actionResult, jarvisConfig.provider,
                                SystemClock.elapsedRealtime() - actionStartedAt
                            )
                            // Only independently verifier-backed action success may update local learning.
                            // The learning store persists aggregate counters only, never command/result text.
                            if (actionResult != null) {
                                runCatching {
                                    JarvisSelfImprovement.recordVerifiedOutcome(
                                        this, userText, actionResult,
                                        verified = JarvisConversationDiagnostics.isVerifiedActionResult(actionResult)
                                    )
                                }.onFailure { JarvisErrorReporter.report(this, it, "verified_outcome_learning") }
                            }
                            val teamStartedAt = SystemClock.elapsedRealtime()
                            val teamResult = if (
                                memoryResult == null && roleRulesResult == null && awayModeResult == null &&
                                actionResult == null && !JarvisLiveResearch.isFreshnessRequest(userText)
                            ) {
                                withBargeInMonitor(activeAudio, session) {
                                    runCatching { JarvisAgentTeamManager.createFromVoice(this, userText, jarvisConfig) }
                                        .getOrElse { failure ->
                                            JarvisErrorReporter.report(this, failure, "agent_team_turn")
                                            "AI service abhi response nahi de pa rahi. Main sun raha hoon; aap dobara bol sakte hain."
                                        }
                                }
                            } else null
                            if (teamResult != null) JarvisConversationDiagnostics.action(
                                this, diagnosticsSessionId, userText, teamResult, jarvisConfig.provider,
                                SystemClock.elapsedRealtime() - teamStartedAt, actionName = "agent_team"
                            )
                            // The configured Primary Conversation Language is authoritative
                            // for every response, including phone-command confirmations.
                            // STT language detection must never silently switch a Hindi user
                            // into English/Gujarati for action status messages.
                            val deviceCapabilityContext = JarvisMobileCapabilitySnapshot.read(this)
                            val responseLanguage = JarvisSpeechText.responseLanguage(
                                userText, recognizedLanguage, jarvisConfig.primaryLanguage, ttsLanguages
                            )
                            val researchResult = if (
                                memoryResult == null && roleRulesResult == null && awayModeResult == null &&
                                actionResult == null && JarvisLiveResearch.isFreshnessRequest(userText)
                            ) {
                                updateNotification("JARVIS is checking current information and sources…")
                                val researchContext = listOf(
                                    JarvisVoiceMemory.context(this, userText),
                                    JarvisAutoEpisodicMemory.context(this, userText),
                                    JarvisPersonalLearning.context(this),
                                    JarvisSelfImprovement.context(this),
                                    JarvisRoleRules.promptContext(this),
                                    deviceCapabilityContext
                                ).filter { it.isNotBlank() }.joinToString("\n")
                                val researchPrompt = JarvisSpeechText.conversationPrompt(
                                    "Research the user's current-information request using Google Search grounding. Cite the returned source URLs and distinguish confirmed facts from uncertainty. If search fails or returns no sources, say so clearly; never invent current facts.\n\n" +
                                        (if (researchContext.isBlank()) "" else "Apply these relevant local preferences and user rules:\n$researchContext\n\n") +
                                        "Conversation:\n$history",
                                    responseLanguage
                                )
                                withBargeInMonitor(activeAudio, session) {
                                    runCatching { JarvisSettingsStore.generateResearchReply(this, researchPrompt, jarvisConfig) }
                                        .getOrElse { "Live research is unavailable. Please check the Gemini connection and try again." }
                                }
                            } else null
                            if (bargeInWakeDetected || pendingBargeInSamples != null) {
                                if (pendingBargeInSamples != null) JarvisInterruptionSignal.clear()
                                continue
                            }
                            val answerText = memoryResult ?: roleRulesResult ?: awayModeResult ?: actionResult ?: researchResult ?: teamResult ?: run {
                                updateNotification("JARVIS is thinking with ${jarvisConfig.provider.uppercase(Locale.ROOT)}…")
                                val memoryContext = JarvisVoiceMemory.context(this, userText)
                                val episodicContext = JarvisAutoEpisodicMemory.context(this, userText)
                                val knowledgeContext = JarvisKnowledgeRetrieval.context(this, userText)
                                val learnedContext = JarvisPersonalLearning.context(this)
                                val improvementContext = JarvisSelfImprovement.context(this)
                                val roleAndRules = JarvisRoleRules.promptContext(this)
                                val deviceContext = "LIVE ANDROID PERMISSIONS AND CAPABILITY SELF-AWARENESS (read at this turn):\n$deviceCapabilityContext\n\nTeach the user how to enable a missing permission only when the requested task needs it. Name the exact permission/service, explain what it enables and its privacy impact, then direct them to ChatWork → JARVIS System Permissions. Never say access is granted unless the live status says so. Distinguish app capability from permission readiness and platform restrictions."
                                val moodContext = JarvisMoodContinuity.promptContext(this)
                                val allMemoryContext = listOf(memoryContext, episodicContext, knowledgeContext, learnedContext, improvementContext, roleAndRules, deviceContext, moodContext).filter { it.isNotBlank() }.joinToString("\n")
                                val conversation = if (allMemoryContext.isBlank()) history.toString()
                                    else "Apply the following saved local context, roles and rules when relevant:\n$allMemoryContext\n\nConversation:\n$history"
                                withBargeInMonitor(activeAudio, session) {
                                    runCatching {
                                        JarvisSettingsStore.generateReply(this, JarvisSpeechText.conversationPrompt(conversation, responseLanguage), jarvisConfig)
                                    }.getOrElse { failure ->
                                        JarvisErrorReporter.report(this, failure, "ai_reply_turn")
                                        "AI service abhi temporarily unavailable hai. Microphone active hai; thodi der baad phir boliye."
                                    }
                                }
                            }
                            if (bargeInWakeDetected || pendingBargeInSamples != null) {
                                if (pendingBargeInSamples != null) JarvisInterruptionSignal.clear()
                                continue
                            }
                            // A native action/provider can return an empty string when it did
                            // not produce a user-facing result. Never let that blank value
                            // suppress the spoken reply or leave the recognized command hanging.
                            // Preserve the exact transcript in the fallback so the user can
                            // still see what JARVIS heard when no action/reply was confirmed.
                            val answer = answerText.takeIf { it.isNotBlank() }
                                ?: "Maine suna: $userText. Main is command ka result confirm nahi kar paaya."
                            val cleanAnswer = JarvisSpeechText.cleanForSpeech(answer)
                                .ifBlank { "Maine suna: $userText. Main is command ka result confirm nahi kar paaya." }
                            val moodState = JarvisMoodContinuity.observe(this, userText, cleanAnswer)
                            publishVoicePreview("REPLY", cleanAnswer)
                            val activeProvider = JarvisApiStore.lastUsedProvider(this)
                                ?: if (researchResult != null) "gemini"
                                else if (actionResult != null || memoryResult != null || roleRulesResult != null || awayModeResult != null) "native_action"
                                else jarvisConfig.provider
                            val activeModel = JarvisApiStore.lastUsedModel(this)
                                ?: JarvisSettingsStore.selectedLocalQwenModel(this)
                                ?: JarvisApiStore.entries(this).firstOrNull { it.provider.id == activeProvider }?.model
                                ?: if (activeProvider == "gemini") "gemini-2.5-flash" else "configured_default"
                            JarvisConversationDiagnostics.reply(
                                this, diagnosticsSessionId, cleanAnswer, activeProvider, activeModel,
                                SystemClock.elapsedRealtime() - diagnosticsTurnStartedAt
                            )
                            JarvisConversationDiagnostics.stage(this, diagnosticsSessionId, "ai_reply_ready")
                            // Persist a bounded local text transcript; audio is never stored.
                            runCatching { JarvisConversationMemory.remember(this, userText, cleanAnswer) }
                                .onFailure { JarvisErrorReporter.report(this, it, "conversation_memory_persist") }
                            history.append("Assistant: ").append(cleanAnswer).append("\n")
                            if (history.length > MAX_HISTORY_CHARS) history.delete(0, history.length - MAX_HISTORY_CHARS)
                            updateNotification(
                                when {
                                    actionResult != null -> "Speaking..."

                                    awayModeResult != null -> "JARVIS setting updated"
                                    else -> "Speaking with ${jarvisConfig.ttsEngine} voice…"
                                }
                            )
                            runCatching {
                                withBargeInMonitor(activeAudio, session) {
                                    speakWithSelectedLanguage(cleanAnswer, ttsLanguages, ttsModel, jarvisConfig.ttsEngine, responseLanguage, jarvisConfig.primaryLanguage, moodState.mood)
                                }
                            }.onFailure { failure ->
                                JarvisErrorReporter.report(this, failure, "tts_reply_turn")
                                updateNotification("Voice playback unavailable · Listening continues")
                            }
                            if (bargeInWakeDetected || pendingBargeInSamples != null) {
                                if (pendingBargeInSamples != null) JarvisInterruptionSignal.clear()
                                continue
                            }
                            discardPlaybackAudio(activeAudio, buffer)
                        } else {
                            // Empty/failed STT is not a user command. Do not speak a retry
                            // sentence on every false wake or failed decode: that creates a
                            // self-triggering audible loop and masks the real recognition issue.
                            // Keep the microphone session alive and wait for the next phrase.
                            updateNotification(
                                if (detected == "BARGE_IN") "Interruption not recognized · Listening again"
                                else "No clear speech · Listening again"
                            )
                            JarvisConversationDiagnostics.stage(
                                this, diagnosticsSessionId, "speech_not_recognized"
                            )
                            if (bargeInWakeDetected || pendingBargeInSamples != null) {
                                if (pendingBargeInSamples != null) JarvisInterruptionSignal.clear()
                                continue
                            }
                            // No assistant audio was played, so do not drain the microphone:
                            // the next user syllable must remain available to the wake/STT loop.
                        }
                        session.reset()
                        updateNotification("Listening for ${jarvisConfig.wakeWordPhrase} · ${sttLanguage.uppercase(Locale.ROOT)} · On-device")
                    }
            }
        } catch (error: Exception) {
            JarvisConversationDiagnostics.error(this, diagnosticsSessionId, "wake_word_assistant", error)
            JarvisCrashBreadcrumbs.recordStage(this, "handled_kotlin_exception", error.javaClass.simpleName + ": " + (error.message ?: ""))
            val recovery = JarvisSelfHealing.recover(this, error, "wake_word_assistant")
            runCatching {
                JarvisAgentTaskManager.current(this)?.takeIf {
                    it.state == JarvisAgentTaskManager.State.RUNNING
                }?.let { JarvisAgentTaskManager.pause(this, recovery.userMessage) }
            }
            if (running.get()) {
                val detail = error.message ?: error.javaClass.simpleName
                if (!reachedListeningState) {
                    // A startup failure (missing model, failed JNI/native load, invalid
                    // engine configuration or microphone initialization) is not a
                    // recoverable background interruption. Clear the active preference
                    // so Setup can switch engines or retry instead of being locked in
                    // an endless reconnect loop.
                    JarvisSettingsStore.setActive(this, false)
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_ACTIVE, false)
                        .putString(KEY_STATUS, STATUS_ERROR)
                        .putString(KEY_STATUS_MESSAGE, "JARVIS could not start: $detail")
                        .putString(KEY_ERROR, detail)
                        .apply()
                    publishStatus(STATUS_ERROR, "JARVIS could not start: $detail", detail)
                } else {
                    // Once listening has successfully started, preserve the user's
                    // active choice and retry transient runtime/audio interruptions.
                    publishStatus(STATUS_ERROR, "JARVIS recovery · reconnecting: ${recovery.userMessage}", detail)
                }
            }
            running.set(false)
        } finally {
            // Native audio effects are bound to the AudioRecord session. Release them
            // on every exit path (normal stop, failed startup, retry and service teardown)
            // rather than waiting for the next recorder to be created.
            recorder = null
            runCatching { if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
            runCatching { audio?.release() }
            releaseAudioEffects()
            runCatching { wakeSession?.close() }
            val shouldRetry = reachedListeningState && JarvisSettingsStore.read(this).active && !stopRequested && !serviceDestroyed
            if (serviceDestroyed) {
                // Android is reclaiming this service instance, not the user's JARVIS
                // preference. Keep the saved active flag for START_STICKY recreation.
                running.set(false)
                releaseCpuWakeLock()
                isRunning = false
            } else if (shouldRetry) {
                isRunning = true
                running.set(true)
                publishStatus(STATUS_STARTING, "JARVIS reconnecting · microphone and AI service retrying…")
                // Queue a fresh session on the same worker after native resources close.
                runCatching {
                    worker.execute {
                        try { Thread.sleep(2500L) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
                        if (running.get() && JarvisSettingsStore.read(this).active) runAssistantLoop()
                    }
                }.onFailure {
                    running.set(false)
                    isRunning = false
                    releaseCpuWakeLock()
                    publishStatus(STATUS_ERROR, "JARVIS could not restart.", it.message)
                }
            } else {
                running.set(false)
                releaseCpuWakeLock()
                JarvisSettingsStore.setActive(this, false)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, false).apply()
                if (getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_STATUS, null) != STATUS_ERROR) {
                    publishStatus(STATUS_STOPPED, "JARVIS is stopped.")
                }
                isRunning = false
            }
        }
    }

    /** Run each user-selected downloaded STT model and choose the transcript whose script matches its language. */
    private fun transcribeSelectedLanguages(samples: FloatArray, languages: List<String>): Pair<String, String> {
        val sttEngine = JarvisSettingsStore.read(this).sttEngine
        val candidates = languages.mapNotNull { code ->
            runCatching {
                val text = if (sttEngine == "shruti") {
                    val pack = SpeechModelCatalog.shruti(code)
                    check(JarvisRuntimeArbiter.acquireSpeech(this)) { "Shruti is paused by the available-memory budget." }
                    try { ShrutiEngine(SpeechPackDownloadManager(this).modelDirectory(pack), 2).use { it.decode(samples) } }
                    finally { JarvisRuntimeArbiter.releaseSpeech() }
                } else {
                    val recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, code)
                    try { recognizer.transcribe(samples) } finally { recognizer.close() }
                }
                if (text.isBlank()) null else Triple(code, text, scriptMatchScore(code, text))
            }.onFailure { error ->
                JarvisErrorReporter.report(this, error, "speech_transcription_$code")
            }.getOrNull()
        }
        val best = candidates.maxByOrNull { it.third }
        return if (best == null) "" to languages.first() else best.second to best.first
    }

    /** Prefer the transcript written in the selected language's expected script. */
    private fun scriptMatchScore(language: String, text: String): Int {
        val codePoints = text.codePoints().toArray()
        if (codePoints.isEmpty()) return 0
        fun count(range: IntRange) = codePoints.count { it in range }
        val expected = when (language) {
            "gu" -> count(0x0A80..0x0AFF)
            "hi", "mr", "ne", "sa", "kok", "brx", "doi", "mai", "sat" -> count(0x0900..0x097F)
            "bn", "as" -> count(0x0980..0x09FF)
            "pa" -> count(0x0A00..0x0A7F)
            "or" -> count(0x0B00..0x0B7F)
            "ta" -> count(0x0B80..0x0BFF)
            "te" -> count(0x0C00..0x0C7F)
            "kn" -> count(0x0C80..0x0CFF)
            "ml" -> count(0x0D00..0x0D7F)
            "ur", "ks", "sd" -> count(0x0600..0x06FF)
            "en" -> codePoints.count { it in 0x0041..0x007A || it in 0x0041..0x005A }
            "mni" -> count(0xABC0..0xABFF)
            else -> 0
        }
        return expected * 100 / codePoints.size
    }

    /** Select a downloaded voice matching the script of the AI response. */
    /**
     * Start playback as soon as the first sentence WAV is ready. Keep the selected
     * synthesis engine warm for the turn and generate later chunks without rebuilding it.
     */
    private fun speakWithSelectedLanguage(text: String, languages: List<String>, model: String, engine: String, responseLanguage: String, primaryLanguage: String, mood: JarvisMoodContinuity.Mood) {
        val language = responseLanguage.takeIf { it in languages } ?: primaryLanguage
        val chunks = splitSpeechIntoChunks(text)
        if (chunks.isEmpty()) return
        if (engine == "mobile") {
            chunks.forEach { chunk ->
                check(!JarvisInterruptionSignal.isRequested()) { "Voice reply interrupted." }
                MobileSpeechBridge.speak(this, chunk, language)
            }
            return
        }
        val speechAdmitted = if (model == "mithi") JarvisRuntimeArbiter.acquireMithiSpeech(this)
            else JarvisRuntimeArbiter.acquireSpeech(this)
        check(speechAdmitted) {
            "Local speech synthesis is paused by the available-memory budget. Close other local models and retry."
        }
        try {
            when (model) {
                "mithi" -> {
                    val savedVoice = getSharedPreferences("jarvis_voice_selection", MODE_PRIVATE)
                        .getString("tts_voice", "Charvi").orEmpty()
                    val selectedSpeaker = savedVoice.substringBefore(" ·").trim().lowercase()
                    val speaker = selectedSpeaker.takeIf {
                        it in setOf("satvik", "anirban", "nakul", "vasant", "siddhant", "charvi", "ahana", "vaidehi", "malini", "jahnavi")
                    } ?: "charvi"
                    val langCode = language.trim().lowercase().substringBefore('-')
                        .takeIf { it in setOf("hi", "gu", "en") } ?: "en"
                    val voiceId = "mithi:" + langCode + ":" + speaker
                    var tts: MithiTtsEngine? = null
                    try {
                        streamTtsChunks(chunks, mood) { chunk, output ->
                            val active = tts ?: MithiTtsEngine.create(this).also { tts = it }
                            active.synthesizeToWav(chunk, voiceId, output)
                        }
                    } finally { runCatching { tts?.close() } }
                }
                "indic" -> {
                    var playedAny = false
                    var tts: IndicTinyTtsEngine? = null
                    try {
                        streamTtsChunks(chunks, mood, onChunkPlayed = { playedAny = true }) { chunk, output ->
                            val active = tts ?: IndicTinyTtsEngine.create(this, language).also { tts = it }
                            active.synthesizeToWav(chunk, output, "female")
                        }
                    } catch (error: Throwable) {
                        if (error is InterruptedException || JarvisInterruptionSignal.isRequested() || playedAny) throw error
                        chunks.forEach { chunk ->
                            runCatching { MobileSpeechBridge.speak(this, chunk, language) }
                                .recoverCatching { MobileSpeechBridge.speak(this, chunk, "en-IN") }
                                .getOrThrow()
                        }
                    } finally { runCatching { tts?.close() } }
                }
                "supertonic" -> {
                    if (language == "gu") {
                        val pack = SpeechModelCatalog.itantraVits("gu")
                        var tts: SherpaVitsTtsEngine? = null
                        try {
                            streamTtsChunks(chunks, mood) { chunk, output ->
                                val active = tts ?: SherpaVitsTtsEngine.create(this, pack).also { tts = it }
                                active.synthesizeToWav(chunk, output)
                            }
                        } finally { runCatching { tts?.close() } }
                        return
                    }
                    val pack = SpeechModelCatalog.supertonic3()
                    val voice = if (JarvisSettingsStore.read(this).voiceGender == "male") "M1" else "F1"
                    val directory = SpeechPackDownloadManager(this).modelDirectory(pack)
                    var tts: SupertonicTtsEngine? = null
                    try {
                        streamTtsChunks(chunks, mood) { chunk, output ->
                            val active = tts ?: SupertonicTtsEngine(directory, java.io.File(directory, "voice_styles/$voice.json")).also { tts = it }
                            active.synthesizeToWav(chunk, language, voice, output)
                        }
                    } finally { runCatching { tts?.close() } }
                }
                else -> {
                    val pack = SpeechModelCatalog.itantraVits(language)
                    var tts: SherpaVitsTtsEngine? = null
                    try {
                        streamTtsChunks(chunks, JarvisMoodContinuity.current(this).mood) { chunk, output ->
                            val active = tts ?: SherpaVitsTtsEngine.create(this, pack).also { tts = it }
                            active.synthesizeToWav(chunk, output)
                        }
                    } finally { runCatching { tts?.close() } }
                }
            }
        } finally {
            JarvisRuntimeArbiter.releaseSpeech()
        }
    }

    /**
     * Producer synthesizes the next sentence while the playback thread speaks the
     * current WAV. The first sentence starts as soon as its own WAV is ready.
     */
    private fun streamTtsChunks(
        chunks: List<String>,
        mood: JarvisMoodContinuity.Mood,
        onChunkPlayed: () -> Unit = {},
        synthesize: (String, java.io.File) -> Unit
    ) {
        val queue = java.util.concurrent.ArrayBlockingQueue<Any>(2)
        val end = Any()
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val files = java.util.Collections.synchronizedList(mutableListOf<java.io.File>())
        val producer = Thread({
            try {
                chunks.forEachIndexed { index, chunk ->
                    check(!JarvisInterruptionSignal.isRequested()) { "Voice reply interrupted." }
                    val output = java.io.File(cacheDir, "jarvis_tts_stream_${System.nanoTime()}_${index}.wav")
                    files.add(output)
                    output.delete()
                    synthesize(chunk, output)
                    check(output.isFile && output.length() > 44L) { "TTS did not generate audio for a reply sentence." }
                    queue.put(output)
                }
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                runCatching { queue.put(end) }
            }
        }, "JARVIS-TTS-Producer")
        producer.start()
        try {
            while (true) {
                val item = queue.take()
                if (item === end) break
                check(!JarvisInterruptionSignal.isRequested()) { "Voice reply interrupted." }
                playJarvisWav(item as java.io.File, mood)
                onChunkPlayed()
            }
            producer.join()
            failure.get()?.let { throw it }
        } finally {
            if (producer.isAlive) producer.interrupt()
            synchronized(files) { files.forEach { runCatching { it.delete() } } }
            producer.join(2_000L)
        }
    }

    /** Split on sentence boundaries, with a bounded word-safe fallback for long sentences. */
    private fun splitSpeechIntoChunks(value: String): List<String> {
        val sentences = Regex("(?<=[.!?।])\\s+").split(value.trim()).filter { it.isNotBlank() }
        if (sentences.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var pending = StringBuilder()
        for (sentence in sentences) {
            val candidate = if (pending.isEmpty()) sentence else pending.toString() + " " + sentence
            if (candidate.length <= 220) {
                if (pending.isNotEmpty()) pending.append(' ')
                pending.append(sentence)
            } else {
                if (pending.isNotEmpty()) result.add(pending.toString().trim())
                pending = StringBuilder()
                if (sentence.length <= 220) {
                    pending.append(sentence)
                } else {
                    var part = StringBuilder()
                    sentence.split(Regex("\\s+")).forEach { word ->
                        if (part.isNotEmpty() && part.length + word.length + 1 > 220) {
                            result.add(part.toString())
                            part = StringBuilder()
                        }
                        if (part.isNotEmpty()) part.append(' ')
                        part.append(word)
                    }
                    if (part.isNotEmpty()) result.add(part.toString())
                }
            }
        }
        if (pending.isNotEmpty()) result.add(pending.toString().trim())
        return result
    }

    private fun playJarvisWav(file: java.io.File, mood: JarvisMoodContinuity.Mood) {
        check(file.isFile && file.length()>44L) { "Selected TTS model did not generate audio." }
        val player=android.media.MediaPlayer()
        try {
            player.setDataSource(file.absolutePath)
            player.prepare()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // Subtle playback prosody only; keep speed and pitch within a natural range.
                runCatching {
                    player.playbackParams = android.media.PlaybackParams()
                        .setSpeed(mood.speed.coerceIn(0.92f, 1.07f))
                        .setPitch(mood.pitch.coerceIn(0.94f, 1.06f))
                }
            }
            player.start()
            val deadline=SystemClock.elapsedRealtime()+180_000L
            while(player.isPlaying && SystemClock.elapsedRealtime()<deadline &&
                !JarvisInterruptionSignal.isRequested()) Thread.sleep(100L)
            check(SystemClock.elapsedRealtime()<deadline) { "Voice playback timed out." }
        } finally { runCatching{player.stop()};player.release();file.delete() }
    }

    /** Create and start a fresh 16 kHz voice-recognition recorder. */
    private fun createWakeWordRecorder(): AudioRecord {
        check(running.get()) { "JARVIS listening was stopped." }
        check(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            "Microphone permission was revoked while JARVIS was active."
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            WakeWordEngineFactory.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "This phone does not support 16 kHz microphone input (AudioRecord=$minBuffer)." }
        val next = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            WakeWordEngineFactory.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer * 2, 6400)
        )
        try {
            check(next.state == AudioRecord.STATE_INITIALIZED) { "Could not initialize the microphone (state=${next.state})." }
            // Attach supported device DSP to this AudioRecord session before recording.
            // Noise suppression targets steady background noise; AEC reduces speaker
            // feedback; AGC can lift a quiet speaker. Availability is device-dependent.
            releaseAudioEffects()
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = runCatching {
                    NoiseSuppressor.create(next.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = runCatching {
                    AcousticEchoCanceler.create(next.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            }
            if (AutomaticGainControl.isAvailable()) {
                automaticGainControl = runCatching {
                    AutomaticGainControl.create(next.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            }
            next.startRecording()
            check(next.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Android did not start microphone recording." }
            recorder = next
            return next
        } catch (failure: Exception) {
            runCatching { releaseAudioEffects(); next.release() }
            throw failure
        }
    }

    @Synchronized
    private fun releaseAudioEffects() {
        runCatching { noiseSuppressor?.enabled = false }
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { echoCanceler?.enabled = false }
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { automaticGainControl?.enabled = false }
        runCatching { automaticGainControl?.release() }
        automaticGainControl = null
    }

    /** Ignore the speaker's tail audio so the assistant does not wake itself after speaking. */
    private fun discardPlaybackAudio(audio: AudioRecord, buffer: ShortArray) {
        val until = SystemClock.elapsedRealtime() + PLAYBACK_COOLDOWN_MS
        while (running.get() && SystemClock.elapsedRealtime() < until) {
            val count = audio.read(buffer, 0, buffer.size)
            if (count < 0) break
        }
    }
    /** Capture the command after the wake phrase, retaining a short pre-roll so quiet first syllables are not clipped. */
    private fun captureCommand(audio: AudioRecord, buffer: ShortArray, initialCount: Int = 0): java.io.File {
        val sampleRate = WakeWordEngineFactory.SAMPLE_RATE
        val outputFile = java.io.File(cacheDir, "jarvis_wake_command_${System.currentTimeMillis()}.pcm")
        val preRoll = ShortArray(sampleRate / 3)
        var preRollSize = 0
        var preRollWrite = 0
        val startedAt = SystemClock.elapsedRealtime()
        var lastVoiceAt = 0L
        var voiceStarted = false

        fun rememberPreRoll(count: Int) {
            for (i in 0 until count) {
                preRoll[preRollWrite] = buffer[i]
                preRollWrite = (preRollWrite + 1) % preRoll.size
                if (preRollSize < preRoll.size) preRollSize++
            }
        }
        fun writePreRoll(output: java.io.DataOutputStream) {
            val first = if (preRollSize == preRoll.size) preRollWrite else 0
            for (i in 0 until preRollSize) output.writeShort(preRoll[(first + i) % preRoll.size].toInt())
        }
        try {
            java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(outputFile))).use { output ->
                // The wake phrase is only pre-roll; the first post-wake frame starts command detection.
                if (initialCount > 0) rememberPreRoll(initialCount.coerceAtMost(buffer.size))
                while (running.get()) {
                    val count = audio.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    if (count == 0) continue
                    var sum = 0.0
                    for (i in 0 until count) {
                        val value = buffer[i] / 32768.0
                        sum += value * value
                    }
                    val rms = sqrt(sum / count)
                    val now = SystemClock.elapsedRealtime()
                    if (!voiceStarted) {
                        rememberPreRoll(count)
                        if (rms >= VOICE_RMS_THRESHOLD) {
                            voiceStarted = true
                            lastVoiceAt = now
                            writePreRoll(output)
                        } else if (now - startedAt >= WAIT_FOR_COMMAND_MS) {
                            break
                        }
                    } else {
                        for (i in 0 until count) output.writeShort(buffer[i].toInt())
                        if (rms >= VOICE_RMS_THRESHOLD) lastVoiceAt = now
                        if (now - lastVoiceAt >= SILENCE_AFTER_SPEECH_MS) break
                    }
                }
                output.flush()
            }
            if (!voiceStarted) outputFile.delete()
            return outputFile
        } catch (error: Throwable) {
            outputFile.delete()
            throw error
        }
    }

    /**
     * Decode an arbitrarily long command from bounded PCM windows. Only one short
     * audio window is materialized in memory at a time; the complete recording stays on disk.
     */
    private fun transcribeSelectedLanguagesChunked(samples: FloatArray, languages: List<String>): Pair<String, String> {
        val windowSamples = WakeWordEngineFactory.SAMPLE_RATE * 10
        val overlapSamples = WakeWordEngineFactory.SAMPLE_RATE / 2
        val transcript = StringBuilder()
        var previousChunkText = ""
        var selectedLanguage = languages.firstOrNull() ?: "en"
        var bestLanguageScore = -1
        try {
            var offset = 0
            while (running.get() && offset < samples.size) {
                val end = minOf(samples.size, offset + windowSamples)
                val window = samples.copyOfRange(offset, end)
                val decoded = try { transcribeSelectedLanguages(window, languages) } finally { window.fill(0f) }
                val delta = removeTranscriptOverlap(previousChunkText, decoded.first)
                if (delta.isNotBlank()) {
                    if (transcript.isNotEmpty()) transcript.append(" ")
                    transcript.append(delta)
                    previousChunkText = decoded.first
                    val score = scriptMatchScore(decoded.second, decoded.first)
                    if (score > bestLanguageScore) {
                        bestLanguageScore = score
                        selectedLanguage = decoded.second
                    }
                }
                if (end >= samples.size) break
                offset = end - overlapSamples
            }
        } finally {
            samples.fill(0f)
        }
        return transcript.toString().trim() to selectedLanguage
    }

    private fun transcribeSelectedLanguagesFromFile(file: java.io.File, languages: List<String>): Pair<String, String> {
        val sampleRate = WakeWordEngineFactory.SAMPLE_RATE
        val windowSamples = sampleRate * 10
        val overlapSamples = sampleRate / 2
        val transcript = StringBuilder()
        var previousChunkText = ""
        var selectedLanguage = languages.firstOrNull() ?: "en"
        var bestLanguageScore = -1
        java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(file))).use { input ->
            var carry = ShortArray(0)
            var eof = false
            while (running.get() && !eof) {
                val chunk = ShortArray(windowSamples + carry.size)
                carry.copyInto(chunk)
                var count = carry.size
                while (count < chunk.size) {
                    val value = try { input.readShort() } catch (_: java.io.EOFException) { eof = true; break }
                    chunk[count++] = value
                }
                if (count <= carry.size) break
                val samples = FloatArray(count) { chunk[it].toFloat() / 32768.0f }
                val decoded = try { transcribeSelectedLanguages(samples, languages) } finally { samples.fill(0f) }
                val delta = removeTranscriptOverlap(previousChunkText, decoded.first)
                if (delta.isNotBlank()) {
                    if (transcript.isNotEmpty()) transcript.append(" ")
                    transcript.append(delta)
                    previousChunkText = decoded.first
                    val score = scriptMatchScore(decoded.second, decoded.first)
                    if (score > bestLanguageScore) {
                        bestLanguageScore = score
                        selectedLanguage = decoded.second
                    }
                }
                val tailCount = minOf(overlapSamples, count)
                carry = ShortArray(tailCount) { chunk[count - tailCount + it] }
                chunk.fill(0)
            }
        }
        return transcript.toString().trim() to selectedLanguage
    }

    private fun removeTranscriptOverlap(previous: String, current: String): String {
        if (previous.isBlank() || current.isBlank()) return current
        val left = previous.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val right = current.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        for (n in minOf(8, left.size, right.size) downTo 1) {
            if ((0 until n).all { left[left.size - n + it].equals(right[it], ignoreCase = true) })
                return right.drop(n).joinToString(" ")
        }
        return current
    }

    /**
     * Temporarily hands the microphone to the on-device English wake-word detector
     * while JARVIS is busy. Only speech after the exact wake phrase is queued for STT.
     */
    private fun <T> withBargeInMonitor(
        audio: AudioRecord,
        wakeSession: WakeWordEngineFactory.Session,
        block: () -> T
    ): T {
        if (!running.get() || pendingBargeInSamples != null ||
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return block()
        val wasRecording = audio.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (wasRecording) runCatching { audio.stop() }
        val monitor = JarvisBargeInMonitor(
            wakeSession = wakeSession,
            onWakeDetected = {
                bargeInWakeDetected = true
                JarvisInterruptionSignal.request()
                MobileSpeechBridge.stopAll()
            },
            onCommandCaptured = { samples -> pendingBargeInSamples = samples }
        )
        // Starting the parallel wake-word monitor can fail on OEM audio stacks.
        // Previously that exception escaped before the try/finally and left the
        // primary AudioRecord stopped, forcing the entire JARVIS service to reconnect.
        val monitorStarted = runCatching { monitor.start() }.isSuccess
        if (!monitorStarted) {
            JarvisErrorReporter.report(
                this,
                IllegalStateException("Barge-in monitor could not start; keeping the main microphone session."),
                "barge_in_monitor_start"
            )
            if (wasRecording && running.get() && audio.state == AudioRecord.STATE_INITIALIZED &&
                audio.recordingState != AudioRecord.RECORDSTATE_RECORDING
            ) runCatching { audio.startRecording() }
            return block()
        }
        try {
            return block()
        } finally {
            runCatching { monitor.stop() }
            // Always restore the original recorder after monitor shutdown, even when
            // the AI request or phone action throws. The main loop will recreate it
            // in-place if Android invalidated the recorder while it was handed off.
            if (wasRecording && running.get() && audio.state == AudioRecord.STATE_INITIALIZED &&
                audio.recordingState != AudioRecord.RECORDSTATE_RECORDING
            ) runCatching { audio.startRecording() }
        }
    }

    private fun isJarvisStopCommand(raw: String): Boolean {
        val normalized = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("hey ")
            .removePrefix("jarvis ")
            .removePrefix("chatwork ")
            .trim()
        return normalized in setOf(
            "stop", "stop it", "stop task", "stop talking", "stop speaking",
            "cancel task", "cancel it", "pause", "be quiet"
        )
    }

    private fun setConversationMode(@Suppress("UNUSED_PARAMETER") continuous: Boolean) {
        if (!running.get()) return
        continuousConversation = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_CONTINUOUS_MODE, false).apply()
        val message = "Wake Word listening"
        updateNotification(message)
        publishStatus(STATUS_LISTENING, message)
    }

    private fun hasVoice(buffer: ShortArray, count: Int): Boolean {
        if (count <= 0) return false
        var sum = 0.0
        for (i in 0 until count) {
            val value = buffer[i] / 32768.0
            sum += value * value
        }
        return sqrt(sum / count) >= VOICE_RMS_THRESHOLD
    }

    private fun stopAssistant() {
        stopRequested = true
        JarvisCrashBreadcrumbs.markCleanStop(this)
        JarvisSettingsStore.setActive(this, false)
        running.set(false)
        runCatching { recorder?.let { if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop() } }
        releaseAudioEffects()
        releaseCpuWakeLock()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, false)
            .putString(KEY_STATUS, STATUS_STOPPED)
            .putString(KEY_STATUS_MESSAGE, "JARVIS is stopped. The microphone is released.")
            .apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Wake the display briefly after an explicit JARVIS wake-word detection. */
    private fun wakeDisplayForWakeWord() {
        if (Build.VERSION.SDK_INT < 34 ||
            checkSelfPermission("android.permission.TURN_SCREEN_ON") != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val screenLock = power.newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "ChatWork:JARVISWakeWordDisplay"
            )
            screenLock.acquire(5_000L)
        }.onFailure { error ->
            JarvisCrashBreadcrumbs.recordStage(this, "wake_display_blocked", error.javaClass.simpleName)
        }
    }

    private fun acquireCpuWakeLock() {
        if (cpuWakeLock?.isHeld == true) return
        val power = getSystemService(POWER_SERVICE) as PowerManager
        cpuWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChatWork:HeyChatWork").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseCpuWakeLock() {
        val lock = cpuWakeLock
        cpuWakeLock = null
        if (lock?.isHeld == true) runCatching { lock.release() }
    }
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "ChatWork AI Assistant", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Visible notification while JARVIS wake-word listening is enabled."
                setShowBadge(false)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun notificationStatus(message: String): String {
        val status = message.lowercase(Locale.ROOT)
        return when {
            status.contains("speaking") || status.contains("voice playback") ->
                "🔊 Speaking..."
            status.contains("wake word") || status.contains("wake-word") ||
                status.contains("wake phrase") || status.contains("listening for") ||
                status.contains("continuous conversation") ->
                "♥️ Wake Word Listening..."
            status.contains("mobile action") || status.contains("phone command") ||
                status.contains("mobile control") || status.contains("device action") ->
                "📱 Working..."
            status.contains("detected") || status.contains("speak now") ||
                status.contains("recognized speech") || status.contains("listening again") ->
                "😊 Listening..."
            status.contains("stopped") || status.contains("error") ||
                status.contains("could not") || status.contains("unavailable") ->
                message.take(64)
            else -> "🤔 Thinking..."
        }
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, OfflineAiChatActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val restoreIntent = PendingIntent.getBroadcast(
            this, 7422,
            Intent(this, WakeWordNotificationRestoreReceiver::class.java).setAction(ACTION_RESTORE_NOTIFICATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Informational only: no CallStyle, action buttons, or custom action icons.
        // Android requires a small status-bar icon for every notification.
        return androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle("ChatWork")
            .setContentText(notificationStatus(message))
            .setContentIntent(openIntent)
            .setDeleteIntent(restoreIntent)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_SERVICE)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .build()
    }

    /**
     * Shares the exact recognized command with the foreground ChatWork screen.
     * The previous turn is cleared as soon as a fresh wake phrase is detected.
     */
    private fun publishVoicePreview(stage: String, text: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_VOICE_PREVIEW_STAGE, stage)
            .putString(KEY_VOICE_PREVIEW_TEXT, text.take(4000))
            .apply()
        sendBroadcast(Intent(ACTION_VOICE_PREVIEW_UPDATED).setPackage(packageName))
    }

    private fun clearVoicePreview() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_VOICE_PREVIEW_STAGE, "")
            .putString(KEY_VOICE_PREVIEW_TEXT, "")
            .apply()
        sendBroadcast(Intent(ACTION_VOICE_PREVIEW_UPDATED).setPackage(packageName))
    }

    private fun publishStatus(state: String, message: String, error: String? = null) {
        val editor = getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_STATUS, state).putString(KEY_STATUS_MESSAGE, message)
        if (error != null) editor.putString(KEY_ERROR, error)
        else if (state != STATUS_ERROR) editor.remove(KEY_ERROR)
        editor.apply()
        runCatching { updateNotification(message) }
    }

    private fun updateNotification(message: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_STATUS_MESSAGE, message).apply()
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    /**
     * Removing ChatWork from Android Recents removes its task, not the explicitly
     * enabled microphone foreground service. Keep the service foreground and leave
     * its persisted user opt-in untouched. This callback is diagnostic only; it
     * must never interpret a task swipe as the user's Stop command.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val active = JarvisSettingsStore.read(this).active || prefs.getBoolean(KEY_ACTIVE, false)
        if (active) {
            // Swiping the Activity task is not consent withdrawal. Keep both
            // durable opt-in flags aligned for a possible sticky recreation.
            JarvisSettingsStore.setActive(this, true)
            prefs.edit().putBoolean(KEY_ACTIVE, true).apply()
            WakeWordNotificationRestoreReceiver.scheduleRecovery(this)
        }
        JarvisCrashBreadcrumbs.recordStage(
            this,
            "recent_task_removed",
            "service_running=${running.get()}; user_active=$active; sdk=${Build.VERSION.SDK_INT}"
        )
        if (active && running.get()) {
            runCatching {
                val notification = buildNotification(
                    getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getString(KEY_STATUS_MESSAGE, "Listening for JARVIS wake word").orEmpty()
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }.onFailure { error ->
                JarvisCrashBreadcrumbs.recordStage(
                    this,
                    "recent_task_foreground_refresh_failed",
                    "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                )
            }
        } else if (active && !stopRequested) {
            // The diagnostic stream has shown task removal while the persisted
            // opt-in is still true but this instance's worker is no longer running.
            // Re-enter through Android's normal foreground-service start path;
            // permissions and the user's saved activation choice remain authoritative.
            runCatching {
                val restart = Intent(this, WakeWordAssistantService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(restart)
                else startService(restart)
                JarvisCrashBreadcrumbs.recordStage(this, "recent_task_service_restart_requested")
            }.onFailure { error ->
                JarvisCrashBreadcrumbs.recordStage(
                    this,
                    "recent_task_service_restart_failed",
                    "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                )
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        val userRequestedStop = stopRequested
        if (!userRequestedStop) {
            JarvisCrashBreadcrumbs.recordStage(
                this,
                "service_destroyed_without_user_stop",
                "active=${JarvisSettingsStore.read(this).active}; running=${running.get()}; sdk=${Build.VERSION.SDK_INT}"
            )
        }
        if (userRequestedStop) JarvisCrashBreadcrumbs.markCleanStop(this)
        // Android can destroy a service while reclaiming process resources. Do not
        // interpret that lifecycle callback as the user's Deactivate action:
        // preserve the saved active choice so START_STICKY can recreate the service.
        // This instance is going away. Prevent its worker's finally block from
        // scheduling a retry on a service that Android has already destroyed.
        // Keep the persisted user choice so START_STICKY can create a fresh instance.
        serviceDestroyed = true
        // Preserve both opt-in stores when Android/OEM destroys the service
        // without an explicit user Stop. START_STICKY may recreate this FGS.
        if (!userRequestedStop) {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            if (JarvisSettingsStore.read(this).active || prefs.getBoolean(KEY_ACTIVE, false)) {
                JarvisSettingsStore.setActive(this, true)
                prefs.edit().putBoolean(KEY_ACTIVE, true).apply()
                WakeWordNotificationRestoreReceiver.scheduleRecovery(this)
            }
        }
        stopRequested = true
        running.set(false)
        runCatching {
            recorder?.let { if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop() }
        }
        recorder = null
        // onDestroy can race the worker's finally block; release is serialized and
        // best-effort so a dead service instance never retains platform DSP handles.
        releaseAudioEffects()
        releaseCpuWakeLock()
        // Stop this instance's worker. If Android recreates the sticky service,
        // onCreate() supplies a fresh executor; never queue retries from this instance.
        worker.shutdownNow()
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_RESTORE_NOTIFICATION = "com.worklyindia.aivoice.action.RESTORE_WAKE_NOTIFICATION"
        const val ACTION_STOP = "com.worklyindia.aivoice.action.STOP_WAKE_ASSISTANT"
        const val ACTION_TOGGLE_MODE = "com.worklyindia.aivoice.action.TOGGLE_CONVERSATION_MODE"
        const val ACTION_SET_WAKE_MODE = "com.worklyindia.aivoice.action.SET_WAKE_MODE"
        const val ACTION_SET_CONTINUOUS_MODE = "com.worklyindia.aivoice.action.SET_CONTINUOUS_MODE"
        const val KEY_CONTINUOUS_MODE = "continuous_conversation_mode"
        const val PREFS = "chatwork_wake_word"
        const val KEY_ACTIVE = "active"
        const val KEY_LANGUAGE = "language"
        const val KEY_STATUS = "assistant_status"
        const val KEY_STATUS_MESSAGE = "assistant_status_message"
        const val KEY_ERROR = "assistant_last_error"
        const val KEY_VOICE_PREVIEW_STAGE = "voice_preview_stage"
        const val KEY_VOICE_PREVIEW_TEXT = "voice_preview_text"
        const val ACTION_VOICE_PREVIEW_UPDATED = "com.worklyindia.aivoice.action.VOICE_PREVIEW_UPDATED"
        const val STATUS_STARTING = "STARTING"
        const val STATUS_LOADING = "LOADING_MODELS"
        const val STATUS_LISTENING = "LISTENING"
        const val STATUS_ERROR = "ERROR"
        const val STATUS_STOPPED = "STOPPED"
        @Volatile var isRunning: Boolean = false
            private set
        private const val CHANNEL_ID = "chatwork_wake_assistant"
        private const val NOTIFICATION_ID = 7421
        private const val MAX_HISTORY_CHARS = 2500
        // Wait up to 15 seconds for the first command word after the wake phrase.
        // Once speech begins there is no fixed duration limit; trailing silence
        // finalizes the utterance and sends it to the assistant automatically.
        private const val WAIT_FOR_COMMAND_MS = 15_000L
        private const val SILENCE_AFTER_SPEECH_MS = 2_500L
        // Lower energy gate accepts softer speech while retaining the pre-roll and
        // a sustained-voice requirement to reduce accidental background activation.
        private const val VOICE_RMS_THRESHOLD = 0.0030
        private const val PLAYBACK_COOLDOWN_MS = 700L
    }
}


/**
 * Durable, privacy-safe breadcrumbs for diagnosing native process termination.
 * No microphone samples, transcripts, API keys or conversation text are stored.
 */
internal object JarvisCrashBreadcrumbs {
    private const val PREFS = "chatwork_jarvis_crash_breadcrumbs"
    private const val KEY_ACTIVE = "session_active"
    private const val KEY_STAGE = "last_stage"
    private const val KEY_DETAIL = "last_detail"
    private const val KEY_AT = "last_stage_at"
    private const val KEY_REPORTED_AT = "reported_stage_at"
    private const val KEY_REPORT_ERROR = "last_report_error"
    private const val KEY_REPORT_ATTEMPT_AT = "last_report_attempt_at"

    fun recordStage(context: android.content.Context, stage: String, detail: String = "") {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val previous = prefs.getString(KEY_STAGE, null)
        // Avoid synchronous disk writes on every audio frame.
        if (previous == stage) return
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_STAGE, stage.take(100))
            .putString(KEY_DETAIL, detail.take(300))
            .putLong(KEY_AT, System.currentTimeMillis())
            .commit()
    }

    fun markCleanStop(context: android.content.Context) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, false)
            .putString(KEY_STAGE, "clean_stop")
            .putLong(KEY_AT, System.currentTimeMillis())
            .remove(KEY_REPORT_ERROR)
            .commit()
    }

    fun reportIfUnclean(context: android.content.Context) {
        val app = context.applicationContext
        if (WakeWordAssistantService.isRunning) return
        val prefs = app.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return
        val stageAt = prefs.getLong(KEY_AT, 0L)
        val now = System.currentTimeMillis()
        if (stageAt <= 0L || now - stageAt < 20_000L) return
        if (prefs.getLong(KEY_REPORTED_AT, 0L) == stageAt) return
        // Avoid parallel uploads and retry no more than once every 30 seconds.
        if (now - prefs.getLong(KEY_REPORT_ATTEMPT_AT, 0L) < 30_000L) return

        val stage = prefs.getString(KEY_STAGE, "unknown") ?: "unknown"
        val detail = prefs.getString(KEY_DETAIL, "").orEmpty()
        val device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        val reportDetail = "last_stage=$stage; stage_time_ms=$stageAt; device=$device; app_version=${BuildConfig.VERSION_NAME}; detail=$detail"

        val token = SecureDeviceTokenStore.read(app)
        if (token.isNullOrBlank()) {
            val reason = "Device token missing or unreadable; crash breadcrumb retained locally."
            prefs.edit().putString(KEY_REPORT_ERROR, reason).putLong(KEY_REPORT_ATTEMPT_AT, now).commit()
            android.util.Log.e("JarvisCrashBreadcrumbs", reason)
            return
        }

        // Persist the attempt before starting the background request so repeated onResume
        // calls cannot launch duplicate uploads.
        prefs.edit().putLong(KEY_REPORT_ATTEMPT_AT, now).commit()
        Thread({
            try {
                VoiceRelayApi.reportDiagnostic(
                    token,
                    "jarvis_unexpected_termination",
                    "JARVIS service ended without a clean stop. Last recorded stage: $stage",
                    reportDetail,
                    "vosk-wake-word"
                )
                prefs.edit()
                    .putLong(KEY_REPORTED_AT, stageAt)
                    .remove(KEY_REPORT_ERROR)
                    .commit()
                android.util.Log.i("JarvisCrashBreadcrumbs", "Crash breadcrumb uploaded for stage=$stage")
            } catch (error: Exception) {
                val reason = "${error.javaClass.simpleName}: ${error.message ?: "diagnostic upload failed"}".take(300)
                prefs.edit().putString(KEY_REPORT_ERROR, reason).commit()
                android.util.Log.e("JarvisCrashBreadcrumbs", "Upload failed; breadcrumb retained for retry: $reason")
            }
        }, "jarvis-crash-report").start()
    }
}
