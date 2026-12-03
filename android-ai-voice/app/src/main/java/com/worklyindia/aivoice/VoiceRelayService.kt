package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.PowerManager
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

class VoiceRelayService : Service() {
    private val running = AtomicBoolean(false)
    private val diagnosticsExecutor = Executors.newSingleThreadExecutor()
    private val activeJobIds = ConcurrentHashMap.newKeySet<String>()
    private val kokoroSynthesisLock = Any()
    private val speechManager by lazy { SpeechPackDownloadManager(this) }
    // Keep the 295 MB Kokoro runtime alive between website jobs. Recreating it
    // for every request forces the model to reload and makes Hindi/English slow.
    @Volatile private var kokoroTtsEngine: KokoroTtsEngine? = null
    private var pollThread: Thread? = null
    private var activeToken: String? = null
    private var relayWakeLock: PowerManager.WakeLock? = null
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val relayEnabled = getSharedPreferences(STATUS_PREFS, MODE_PRIVATE)
            .getBoolean(RELAY_ENABLED_KEY, false)
        if (!relayEnabled) {
            val pairedToken = SecureDeviceTokenStore.read(this)
            if (!pairedToken.isNullOrBlank()) Thread({
                runCatching { VoiceRelayApi.setWorkerState(pairedToken, false, org.json.JSONArray()) }
                runCatching { VoiceRelayApi.unregisterFcmToken(pairedToken) }
            }, "ChatWork-relay-disable-stale-worker").start()
            setStatus("Website voice relay is OFF. Enable it from ChatWork Settings after reviewing the data-use notice.")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val token = SecureDeviceTokenStore.read(this)
        if (token.isNullOrBlank()) {
            setStatus("Phone server stopped: connect the owner account first.")
            stopSelf()
            return START_NOT_STICKY
        }
        activeToken = token
        val initialStatus = currentConnectionNotificationText()
        startForeground(NOTIFICATION_ID, buildNotification(initialStatus))
        registerNetworkCallback()
        setStatus(if (hasValidatedInternet()) "Worker service started • online" else initialStatus)
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        relayWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:WorklyVoiceRelay").apply {
            setReferenceCounted(false)
            acquire()
        }
        if (running.compareAndSet(false, true)) {
            pollThread = Thread { pollLoop(token) }.apply {
                name = "WorklyVoiceRelay"
                start()
            }
        }
        return START_STICKY
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val manager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { publishNetworkState() }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { publishNetworkState() }
            override fun onLost(network: Network) { publishNetworkState() }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(callback)
            } else {
                @Suppress("DEPRECATION")
                manager.registerNetworkCallback(
                    android.net.NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                    callback
                )
            }
            networkCallback = callback
        } catch (error: Exception) {
            recordEvent("Error / connection", "Could not monitor network changes", error.message.orEmpty())
        }
    }

    private fun publishNetworkState() {
        val online = hasValidatedInternet()
        val message = if (online) ONLINE_NOTIFICATION_TEXT else WAITING_NOTIFICATION_TEXT
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
        setStatus(if (online) "Shared phone server is online. Waiting for website requests…" else WAITING_NOTIFICATION_TEXT)
        val token = activeToken
        if (online && !token.isNullOrBlank()) {
            diagnosticsExecutor.execute {
                runCatching {
                    val enabled = getSharedPreferences(VoiceWorkerCapabilityRegistry.WORKER_PREFS, MODE_PRIVATE)
                        .getBoolean(VoiceWorkerCapabilityRegistry.WORKER_ENABLED_KEY, false)
                    val capabilities = if (enabled) VoiceWorkerCapabilityRegistry.downloadedRelayCapabilities(this) else org.json.JSONArray()
                    VoiceRelayApi.setWorkerState(token, enabled, capabilities, WorkerDeviceMetrics.snapshot(this))
                }.onFailure { error ->
                    setStatus("Relay reconnecting: " + (error.message ?: "network unavailable"))
                }
            }
        }
    }

    private fun hasValidatedInternet(): Boolean {
        val manager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Re-evaluates device headroom before every claim. Heavy inference is never
     * assigned just because the worker is online: free RAM, CPU pressure,
     * thermal state and battery determine how many jobs may run concurrently.
     */
    private fun maxConcurrentJobs(): Int {
        val metrics = WorkerDeviceMetrics.snapshot(this)
        val totalRam = metrics.optLong("ram_total_bytes", 0L)
        val freeRam = metrics.optLong("ram_available_bytes", 0L)
        val cpu = metrics.optDouble("app_cpu_usage_percent", 0.0)
        val thermal = metrics.optString("thermal_status", "unknown")
        val battery = metrics.optInt("battery_percent", -1)
        val discharging = metrics.optString("battery_status") == "Discharging"
        val gib = 1024L * 1024L * 1024L

        if (freeRam < gib) return 0
        if (thermal in setOf("severe", "critical", "emergency", "shutdown")) return 0

        var slots = when {
            totalRam >= 8L * gib && freeRam >= 5L * gib -> 3
            totalRam >= 6L * gib && freeRam >= 2L * gib -> 2
            else -> 1
        }
        if (metrics.optBoolean("low_memory")) slots = minOf(slots, 1)
        if (thermal == "moderate") slots = minOf(slots, 1)
        else if (thermal == "light") slots = minOf(slots, 2)
        if (cpu >= 85.0) slots = minOf(slots, 1)
        else if (cpu >= 65.0) slots = minOf(slots, 2)
        if (discharging && battery in 0..15) return 0
        if (discharging && battery in 0..25) slots = minOf(slots, 1)
        return slots.coerceIn(1, 3)
    }

    private fun pollLoop(token: String) {
        setStatus(if (hasValidatedInternet()) "Connecting to Supabase relay…" else "Waiting for Data on…")
        var wasWaitingForData = !hasValidatedInternet()
        var idlePollDelayMs = POLL_INTERVAL_MS
        var lastCapabilityRefresh = 0L
        var lastMetricsRefresh = 0L
        var capabilitiesSnapshot = org.json.JSONArray()
        while (running.get()) {
            if (!hasValidatedInternet()) {
                wasWaitingForData = true
                setStatus("Waiting for Data on…")
                try { Thread.sleep(POLL_INTERVAL_MS) } catch (_: InterruptedException) { break }
                continue
            }
            if (wasWaitingForData) {
                wasWaitingForData = false
                setStatus("Shared phone server is online")
            }
            try {
                val workerPrefs = getSharedPreferences(VoiceWorkerCapabilityRegistry.WORKER_PREFS, MODE_PRIVATE)
                val workerEnabled = workerPrefs.getBoolean(VoiceWorkerCapabilityRegistry.WORKER_ENABLED_KEY, false)
                val refreshNow = System.currentTimeMillis()
                if (workerEnabled) {
                    val capabilitiesChanged = refreshNow - lastCapabilityRefresh >= WORKER_CAPABILITY_REFRESH_MS
                    if (capabilitiesChanged) {
                        capabilitiesSnapshot = VoiceWorkerCapabilityRegistry.downloadedRelayCapabilities(this)
                        lastCapabilityRefresh = refreshNow
                    }
                    if (capabilitiesChanged || refreshNow - lastMetricsRefresh >= WORKER_METRICS_REFRESH_MS) {
                        VoiceRelayApi.setWorkerState(
                            token,
                            true,
                            capabilitiesSnapshot,
                            WorkerDeviceMetrics.snapshot(this)
                        )
                        lastMetricsRefresh = refreshNow
                    }
                }
                val allowedJobs = maxConcurrentJobs()
                if (allowedJobs == 0 || activeJobIds.size >= allowedJobs) {
                    Thread.sleep(750)
                    continue
                }
                val response = VoiceRelayApi.poll(token)
                getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit().putLong(LAST_POLL_KEY, System.currentTimeMillis()).apply()
                val job = response.optJSONObject("job")
                if (job != null) {
                    idlePollDelayMs = POLL_INTERVAL_MS
                    val jobId = job.optString("id")
                    activeJobIds.add(jobId)
                    val requestPayload = job.optJSONObject("payload")
                    val requestModel = requestPayload?.optString("pack_id")?.takeIf { it.isNotBlank() }
                        ?: requestPayload?.optString("model").orEmpty()
                    recordEvent("Website request", "Received " + job.optString("job_type").uppercase(Locale.ROOT) + " request", "Request ID: " + jobId, requestModel)
                    when (job.optString("job_type")) {
                        "tts" -> handleTtsJob(token, jobId, job.optJSONObject("payload") ?: JSONObject())
                        "ai" -> handleAiJob(token, jobId, job.optJSONObject("payload") ?: JSONObject())
                        "stt" -> handleSttJob(token, jobId, job.optJSONObject("payload") ?: JSONObject())
                        "translate" -> handleTranslationJob(token, jobId, job.optJSONObject("payload") ?: JSONObject())
                        else -> {
                            runCatching { VoiceRelayApi.fail(token, jobId, "Unsupported voice job type.") }
                            activeJobIds.remove(jobId)
                        }
                    }
                } else {
                    idlePollDelayMs = (idlePollDelayMs * 3 / 2).coerceAtMost(5_000L)
                    setStatus("Shared phone server is online. Waiting for website requests…")
                }
            } catch (error: Exception) {
                if (error is RelayApiException && error.statusCode == 401) {
                    SecureDeviceTokenStore.clear(this)
                    setStatus("Phone access was revoked or the device token is invalid. Sign in again.")
                    diagnosticsExecutor.shutdown()
        running.set(false)
                    stopSelf()
                    break
                }
                idlePollDelayMs = (idlePollDelayMs * 2).coerceAtMost(10_000L)
                setStatus("Relay reconnecting: ${error.message ?: "network unavailable"}")
            }
            try { Thread.sleep(idlePollDelayMs) } catch (_: InterruptedException) { break }
        }
    }

    private fun handleSttJob(token: String, jobId: String, payload: JSONObject) {
        Thread {
            var recognizer: OfflineSpeechRecognizer? = null
            try {
                val audioUrl = payload.optString("audio_url")
                if (audioUrl.isBlank()) throw IllegalStateException("Caller audio URL is missing.")
                val requestedModel = payload.optString("model")
                val language = payload.optString("language").lowercase().substringBefore("-")
                    .takeIf { it.isNotBlank() && it != "auto" }
                    ?: requestedModel.removePrefix("indicconformer-")
                require(requestedModel == "indicconformer-" + language) {
                    "This phone was not assigned a compatible IndicConformer model."
                }
                val pack = SpeechModelCatalog.indicConformer(language)
                check(OfflineSpeechEngineFactory.isReady(this, pack)) {
                    "The assigned IndicConformer model is no longer available on this phone."
                }
                setStatus("Transcribing audio locally with IndicConformer " + language.uppercase(Locale.ROOT) + "…")
                val audio = VoiceRelayApi.downloadAudio(audioUrl)
                val samples = decodePcm16MonoWav(audio)
                recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, language)
                val inferenceStartedAt = SystemClock.elapsedRealtime()
                val transcript = recognizer.transcribe(samples).trim()
                if (transcript.isBlank()) throw IllegalStateException("No speech was detected in the caller audio.")
                ModelUsageTracker.record(this, pack.id, pack.title, "stt", "Website", inferenceStartedAt, samples.size, transcript.toByteArray().size.toLong())
                VoiceRelayApi.complete(token, jobId, JSONObject()
                    .put("text", transcript.take(4000))
                    .put("languageTag", language + "-IN")
                    .put("provider", "local-indicconformer"))
                setStatus("Speech transcribed locally by IndicConformer. Waiting for next request…")
            } catch (error: Exception) {
                runCatching { VoiceRelayApi.fail(token, jobId, error.message ?: "Local speech transcription failed.") }
                setStatus("Speech recognition failed: " + (error.message ?: "model or audio error"))
            } finally {
                runCatching { recognizer?.close() }
                activeJobIds.remove(jobId)
            }
        }.start()
    }

    /** Accepts only standard PCM16, mono, 16 kHz WAV to avoid silently mis-decoding audio. */
    private fun decodePcm16MonoWav(bytes: ByteArray): FloatArray {
        require(bytes.size >= 44) { "Recorded audio is too short to be a WAV file." }
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fun fourCc(offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
        require(fourCc(0) == "RIFF" && fourCc(8) == "WAVE") { "Audio must be a standard WAV file." }
        var offset = 12
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var audioFormat = 0
        var dataOffset = -1
        var dataLength = 0
        while (offset + 8 <= bytes.size) {
            val chunkId = fourCc(offset)
            val chunkSize = buffer.getInt(offset + 4).toLong() and 0xffffffffL
            val start = offset + 8
            val end = start.toLong() + chunkSize
            if (end > bytes.size || chunkSize > Int.MAX_VALUE) break
            when (chunkId) {
                "fmt " -> if (chunkSize >= 16) {
                    audioFormat = buffer.getShort(start).toInt() and 0xffff
                    channels = buffer.getShort(start + 2).toInt() and 0xffff
                    sampleRate = buffer.getInt(start + 4)
                    bitsPerSample = buffer.getShort(start + 14).toInt() and 0xffff
                }
                "data" -> { dataOffset = start; dataLength = chunkSize.toInt(); break }
            }
            offset = (end.toInt() + (chunkSize.toInt() and 1))
        }
        require(audioFormat == 1 && channels == 1 && sampleRate == 16000 && bitsPerSample == 16) {
            "This worker accepts PCM16 mono 16 kHz WAV audio only."
        }
        require(dataOffset >= 0 && dataLength >= 2 && dataLength % 2 == 0) { "WAV audio data chunk is missing or invalid." }
        val count = dataLength / 2
        return FloatArray(count) { index ->
            (buffer.getShort(dataOffset + index * 2).toInt() / 32768.0f).coerceIn(-1.0f, 1.0f)
        }
    }

    private fun handleAiJob(token: String, jobId: String, payload: JSONObject) {
        Thread {
            val engine = OfflineAiEngine()
            try {
                val requestedModel = payload.optString("model")
                val model = QwenModelManager(this).models.firstOrNull { "qwen-" + it.id == requestedModel }
                    ?: throw IllegalStateException("The assigned Qwen model is not supported by this app version.")
                val modelManager = QwenModelManager(this)
                check(modelManager.snapshot(model).state == QwenModelManager.State.READY) {
                    "The assigned Qwen model is no longer downloaded on this phone."
                }
                val memoryInfo = android.app.ActivityManager.MemoryInfo()
                (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(memoryInfo)
                check(modelManager.isSupported(model, memoryInfo.availMem)) {
                    "There is not enough free memory to safely run the assigned Qwen model."
                }
                check(engine.loadModel(modelManager.file(model), this)) { "Qwen could not load the downloaded model." }
                val userText = payload.optString("text").trim().take(4000)
                require(userText.isNotBlank()) { "AI request text is empty." }
                setStatus("Generating AI reply locally with " + model.title + "…")
                val prompt = "You are Workly AI, a helpful assistant. Answer the user's latest message directly, accurately and concisely. Reply in the same language and script as the user. Do not invent facts.\nUser: " + userText + "\nAssistant:"
                val inferenceStartedAt = SystemClock.elapsedRealtime()
                val reply = engine.generate(prompt).trim()
                if (reply.isBlank()) throw IllegalStateException("Qwen returned an empty reply.")
                ModelUsageTracker.record(this, "qwen-" + model.id, model.title, "ai", "Website", inferenceStartedAt, userText.length, reply.toByteArray().size.toLong())
                VoiceRelayApi.complete(token, jobId, JSONObject()
                    .put("reply", reply.take(6000))
                    .put("languageTag", payload.optString("languageTag", "auto"))
                    .put("provider", "local-qwen"))
                setStatus("AI reply generated locally by Qwen. Waiting for next request…")
            } catch (error: Exception) {
                runCatching { VoiceRelayApi.fail(token, jobId, error.message ?: "Local Qwen inference failed.") }
                setStatus("Local AI request failed: " + (error.message ?: "model error"))
            } finally {
                runCatching { engine.unload() }
                activeJobIds.remove(jobId)
            }
        }.start()
    }

    /** Offline ML Kit translation worker; only already-downloaded language pairs are accepted. */
    private fun handleTranslationJob(token: String, jobId: String, payload: JSONObject) {
        Thread {
            var translator: com.google.mlkit.nl.translate.Translator? = null
            try {
                val text = payload.optString("text").trim()
                require(text.isNotBlank() && text.length <= 4000) { "Translation text must contain 1–4,000 characters." }
                require(payload.optString("model") == "mlkit-translation") { "This phone was not assigned the ML Kit translation adapter." }
                val sourceTag = payload.optString("source_language").trim()
                val targetTag = payload.optString("target_language").trim()
                val source = com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(sourceTag)
                    ?: throw IllegalArgumentException("Unsupported source language: " + sourceTag)
                val target = com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(targetTag)
                    ?: throw IllegalArgumentException("Unsupported target language: " + targetTag)
                require(source != target) { "Choose two different languages to translate." }
                setStatus("Translating locally with downloaded ML Kit language packs…")
                translator = com.google.mlkit.nl.translate.Translation.getClient(
                    com.google.mlkit.nl.translate.TranslatorOptions.Builder()
                        .setSourceLanguage(source)
                        .setTargetLanguage(target)
                        .build()
                )
                val inferenceStartedAt = SystemClock.elapsedRealtime()
                val translated = com.google.android.gms.tasks.Tasks.await(translator.translate(text)).trim()
                if (translated.isBlank()) throw IllegalStateException("The offline translation model returned an empty result.")
                ModelUsageTracker.record(this, "mlkit-translation", "ML Kit Translation", "translate", "Website", inferenceStartedAt, text.length, translated.toByteArray().size.toLong())
                VoiceRelayApi.complete(token, jobId, JSONObject()
                    .put("translated_text", translated.take(8000))
                    .put("source_language", sourceTag)
                    .put("target_language", targetTag)
                    .put("provider", "local-mlkit"))
                setStatus("Text translated locally. Waiting for next request…")
            } catch (error: Exception) {
                runCatching { VoiceRelayApi.fail(token, jobId, error.message ?: "Offline translation failed.") }
                setStatus("Translation failed: " + (error.message ?: "model or language error"))
            } finally {
                runCatching { translator?.close() }
                activeJobIds.remove(jobId)
            }
        }.start()
    }

    /** Website Text To Voice uses only the two approved offline model families. */
    private fun handleTtsJob(token: String, jobId: String, payload: JSONObject) {
        Thread {
            val outputFile = File(cacheDir, "workly-voice-$jobId.wav")
            try {
                val text = payload.optString("text").trim()
                require(text.isNotEmpty()) { "TTS request has no text." }
                val languageTag = payload.optString("language", "hi-IN")
                val language = Locale.forLanguageTag(languageTag).language
                val voiceId = payload.optString("voice").trim()
                val requestedModel = payload.optString("model").trim().ifBlank {
                    if (language == "gu") "indic" else "kokoro"
                }
                outputFile.delete()
                val usagePack = when (requestedModel) {
                    "indic" -> SpeechModelCatalog.indicTinyTts(language)
                    "kokoro" -> SpeechModelCatalog.kokoro82m()
                    "itantra" -> SpeechModelCatalog.itantraVits(language)
                    else -> null
                }
                val inferenceStartedAt = SystemClock.elapsedRealtime()
                when (language) {
                    "gu" -> {
                        when (requestedModel) {
                            "indic" -> {
                                val pack = SpeechModelCatalog.indicTinyTts("gu")
                                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
                                    "Indic Tiny TTS Gujarati is not downloaded. Download it from ChatWork → Model Downloads."
                                }
                                val selectedVoice = voiceId.ifBlank { "female" }
                                check(selectedVoice == "female" || selectedVoice == "male") {
                                    "Selected Gujarati voice is not available in Indic Tiny TTS."
                                }
                                IndicTinyTtsEngine.create(this, "gu").use { engine ->
                                    engine.synthesizeToWav(text, outputFile, selectedVoice)
                                }
                            }
                            "itantra" -> {
                                val pack = SpeechModelCatalog.itantraVits("gu")
                                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
                                    "iTantra VITS model files are not fully downloaded. Check ChatWork → Model Downloads."
                                }
                                SherpaVitsTtsEngine.create(this, pack).use { engine ->
                                    engine.synthesizeToWav(text, outputFile)
                                }
                            }
                            else -> throw IllegalArgumentException("Select Indic Tiny TTS or iTantra VITS for Gujarati.")
                        }
                    }
                    "hi", "en" -> {
                        when (requestedModel) {
                            "indic" -> {
                                val pack = SpeechModelCatalog.indicTinyTts(language)
                                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
                                    "Indic Tiny TTS ${language.uppercase()} is not downloaded. Download it from ChatWork → Model Downloads."
                                }
                                val selectedVoice = voiceId.ifBlank { "female" }.lowercase()
                                check(selectedVoice == "female" || selectedVoice == "male") {
                                    "Select Female or Male for Indic Tiny TTS."
                                }
                                IndicTinyTtsEngine.create(this@VoiceRelayService, language).use { engine ->
                                    engine.synthesizeToWav(text, outputFile, selectedVoice)
                                }
                            }
                            "kokoro" -> {
                                val pack = SpeechModelCatalog.kokoro82m()
                                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
                                    "Kokoro-82M is not downloaded. Download it from ChatWork → Model Downloads."
                                }
                                val defaultVoice = if (language == "hi") "hf_alpha" else "af_heart"
                                val selectedVoice = voiceId.ifBlank { defaultVoice }
                                val engine = kokoroTtsEngine ?: synchronized(this@VoiceRelayService) {
                                    kokoroTtsEngine ?: KokoroTtsEngine(this@VoiceRelayService).also { kokoroTtsEngine = it }
                                }
                                synchronized(kokoroSynthesisLock) {
                                    engine.synthesizeToWav(
                                        pack = pack,
                                        modelDirectory = speechManager.modelDirectory(pack),
                                        text = text,
                                        voiceId = selectedVoice,
                                        outputFile = outputFile
                                    )
                                }
                            }
                            "itantra" -> {
                                val pack = SpeechModelCatalog.itantraVits(language)
                                check(speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
                                    "iTantra VITS model files are not fully downloaded. Check ChatWork → Model Downloads."
                                }
                                SherpaVitsTtsEngine.create(this@VoiceRelayService, pack).use { engine ->
                                    engine.synthesizeToWav(text, outputFile)
                                }
                            }
                            else -> throw IllegalArgumentException("Select Kokoro-82M, Indic Tiny TTS or iTantra VITS for Hindi and English.")
                        }
                    }
                    else -> throw IllegalArgumentException("Only Gujarati (Indic Tiny TTS), Hindi and English (Kokoro-82M) are supported.")
                }
                check(outputFile.isFile && outputFile.length() > 44L) { "The selected offline model returned empty audio." }
                usagePack?.let { pack ->
                    ModelUsageTracker.record(this, pack.id, pack.title, "tts", "Website", inferenceStartedAt, text.length, outputFile.length())
                    }
                VoiceRelayApi.uploadAudio(token, jobId, outputFile.readBytes())
                setStatus("Offline model voice audio delivered to website. Waiting for next request…")
            } catch (error: Exception) {
                runCatching { VoiceRelayApi.fail(token, jobId, error.message ?: "Offline TTS synthesis failed.") }
                setStatus("Voice conversion failed: " + (error.message ?: "unknown error"))
            } finally {
                outputFile.delete()

                activeJobIds.remove(jobId)
            }
        }.start()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        running.set(false)
        pollThread?.interrupt()
        getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit()
            .putString(STATUS_KEY, "Android stopped the phone server after its foreground-service time limit. Open the app to start it again.")
            .apply()
        stopSelf(startId)
    }

    override fun onDestroy() {
        running.set(false)
        pollThread?.interrupt()
        networkCallback?.let { callback ->
            runCatching { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        if (relayWakeLock?.isHeld == true) relayWakeLock?.release()
        relayWakeLock = null
        kokoroTtsEngine?.close()
        kokoroTtsEngine = null
        getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit().putString(STATUS_KEY, "Phone server stopped.").apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else stopForeground(true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun setStatus(value: String) {
        val prefs = getSharedPreferences(STATUS_PREFS, MODE_PRIVATE)
        val previous = prefs.getString(STATUS_KEY, null)
        prefs.edit().putString(STATUS_KEY, value).apply()
        if (previous != value) recordEvent(
            if (value.contains("failed", true) || value.contains("error", true) || value.contains("reconnect", true)) "Error / connection" else "Server status",
            value
        )
    }

    private fun recordEvent(kind: String, message: String, detail: String = "", model: String = "") {
        val prefs = getSharedPreferences(STATUS_PREFS, MODE_PRIVATE)
        val events = try { org.json.JSONArray(prefs.getString(EVENTS_KEY, "[]") ?: "[]") } catch (_: Exception) { org.json.JSONArray() }
        events.put(org.json.JSONObject().put("at", System.currentTimeMillis()).put("kind", kind).put("message", message).put("detail", detail).put("error", kind.contains("error", true)))
        val trimmed = org.json.JSONArray()
        val cutoff = System.currentTimeMillis() - 86_400_000L
        for (i in 0 until events.length()) {
            val item = events.optJSONObject(i) ?: continue
            if (item.optLong("at") >= cutoff) trimmed.put(item)
        }
        prefs.edit().putString(EVENTS_KEY, trimmed.toString()).apply()
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(message))
        val token = activeToken
        if (!token.isNullOrBlank()) {
            diagnosticsExecutor.execute {
                runCatching { VoiceRelayApi.reportDiagnostic(token, kind, message, detail, model) }
            }
        }
    }

    private fun currentConnectionNotificationText(): String =
        if (hasValidatedInternet()) ONLINE_NOTIFICATION_TEXT else WAITING_NOTIFICATION_TEXT

    private fun buildNotification(@Suppress("UNUSED_PARAMETER") message: String): Notification {
        val restoreIntent = Intent(this, VoiceRelayNotificationRestoreReceiver::class.java)
            .setAction(ACTION_RESTORE_NOTIFICATION)
        val restorePendingIntent = PendingIntent.getBroadcast(
            this, NOTIFICATION_ID, restoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ChatWork")
            .setContentText(currentConnectionNotificationText())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setDeleteIntent(restorePendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "ChatWork server", NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "workly_ai_voice_server"
        const val NOTIFICATION_ID = 6401
        const val STATUS_PREFS = "workly_ai_voice_status"
        const val STATUS_KEY = "server_status"
        const val RELAY_ENABLED_KEY = "website_voice_relay_enabled"
        const val RELAY_PRIVACY_MIGRATION_KEY = "relay_privacy_optin_migration_v1"
        const val LAST_POLL_KEY = "last_successful_relay_poll"
        const val EVENTS_KEY = "recent_activity_events"
        const val POLL_INTERVAL_MS = 1_000L
        const val WORKER_CAPABILITY_REFRESH_MS = 5 * 60 * 1_000L
        const val WORKER_METRICS_REFRESH_MS = 30 * 1_000L
        const val ACTION_RESTORE_NOTIFICATION = "com.worklyindia.aivoice.RESTORE_SERVER_NOTIFICATION"
        const val ONLINE_NOTIFICATION_TEXT = "Shared phone server is online."
        const val WAITING_NOTIFICATION_TEXT = "Waiting for Data on..."
    }
}
