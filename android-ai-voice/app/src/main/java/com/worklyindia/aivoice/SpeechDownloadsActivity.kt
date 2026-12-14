package com.worklyindia.aivoice

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.content.res.Configuration
import android.content.Intent
import android.net.Uri
import android.media.MediaPlayer
import android.os.Bundle
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.ImageView
import android.graphics.BitmapFactory
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import java.util.Locale
import java.io.File
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.sqrt

class SpeechDownloadsActivity : Activity() {
    private val speechManager by lazy { SpeechPackDownloadManager(this) }
    private val qwenManager by lazy { QwenModelManager(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val ttsExecutor = Executors.newSingleThreadExecutor()
    private val rows = mutableListOf<DownloadRow>()
    private var dark = false
    private var choiceShowing = false
    private var availableRam = 0L
    private var activeMossPlayer: MediaPlayer? = null
    private var pendingWakeWordTest = false
    private var pendingWakeWordPack: SpeechModelCatalog.Pack? = null
    private val linuxRunner by lazy { JarvisLinuxCommandRunner(this) }
    private var linuxRuntimeStatus: TextView? = null
    private var linuxRuntimeProgress: ProgressBar? = null
    private var linuxRuntimeAction: Button? = null
    @Volatile private var linuxRuntimeInstalling = false
    private data class DownloadRow(val status: TextView, val progress: ProgressBar, val action: Button, val updateStatus: TextView? = null, val refresh: () -> Unit)
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = if (dark) 0xFF1B293B.toInt() else 0xFFFFFFFF.toInt()
    private val primary get() = if (dark) 0xFFE8EEF7.toInt() else 0xFF142033.toInt()
    private val secondary get() = if (dark) 0xFFB5C1D1.toInt() else 0xFF65748B.toInt()
    private val poll = object : Runnable { override fun run() { rows.forEach { it.refresh() }; refreshInlineAvatarCards(); val pendingAvatar = getSharedPreferences("chatwork_avatar_models", MODE_PRIVATE).getStringSet("pending_downloads", emptySet())?.isNotEmpty() == true; if (pendingAvatar || linuxRuntimeInstalling || rows.any { it.status.text.contains("Downloading") || it.status.text.contains("Waiting") || it.status.text.contains("Paused") || it.updateStatus?.text?.contains("Downloading AI update") == true || it.updateStatus?.text?.contains("queued") == true || it.updateStatus?.text?.contains("paused") == true }) handler.postDelayed(this, 1000L) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Migrate an in-flight download from the previous single-avatar preference format.
        val legacyAvatarId = avatarPrefs.getString("pending_id","").orEmpty()
        val legacyDownloadId = avatarPrefs.getLong("download_id",-1L)
        if (legacyAvatarId.isNotBlank() && legacyDownloadId > 0L) {
            saveAvatarPending(avatarPendingEntries() + ("$legacyDownloadId|$legacyAvatarId"))
            avatarPrefs.edit().remove("pending_id").remove("download_id").remove("replace_id").remove("downloaded_id").apply()
        }
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val info = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        availableRam = info.availMem
        // Remove only the exact legacy Qwen GGUF files; keep all speech packs and user files.
        runCatching { qwenManager.removeLegacyModels() }
        // Retire Kokoro-82M and remove any old downloaded pack from this phone.
        runCatching { speechManager.delete(SpeechModelCatalog.kokoro82m()); ModelUsageTracker.clear(this, "kokoro-82m") }
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(true)
        window.statusBarColor = bg; window.navigationBarColor = bg
        if (android.os.Build.VERSION.SDK_INT >= 23) { @Suppress("DEPRECATION") window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR }
        buildUi()
        refreshAll()
        // Check immediately when the user opens Downloads; automatic background model updates
        // are restricted to mobile data only, matching the user's download preference.
        ttsExecutor.execute {
            runCatching { qwenManager.checkAndQueueUpdates() }
            runOnUiThread { refreshAll() }
        }
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)); setBackgroundColor(bg) }
        header.addView(TextView(this).apply { text = "‹"; textSize = 36f; gravity = android.view.Gravity.CENTER; translationY = -dp(4).toFloat(); setTextColor(primary); setOnClickListener { finish() } }, LinearLayout.LayoutParams(dp(42), dp(48)))
        header.addView(TextView(this).apply { text = "Download Models"; textSize = 18f; typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = android.view.Gravity.CENTER_VERTICAL; setTextColor(primary) }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        page.addView(View(this).apply { setBackgroundColor(if (dark) 0xFF29384D.toInt() else 0x2234475E) }, LinearLayout.LayoutParams(-1, dp(1)))
        ensureCommunityWorkerEnabled()
        val scroll=ScrollView(this).apply {
            isFillViewport = false
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(12), dp(24), dp(12), dp(28)) }
        scroll.addView(list)
        page.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val categories = listOf("WAKE WORD", "STT", "TTS", "AI", "AVATAR", "CODING")
        val categoryStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val categoryScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(categoryStrip) }
        val categoryContainers = linkedMapOf<String, LinearLayout>()
        val categoryChips = linkedMapOf<String, TextView>()
        fun styleCategoryChip(chip: TextView, selected: Boolean) {
            chip.setTextColor(if (selected) 0xFFFFFFFF.toInt() else primary)
            chip.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(if (selected) 0xFF315F9D.toInt() else surface)
                setStroke(dp(1), if (selected) 0xFF315F9D.toInt() else if (dark) 0xFF34465F.toInt() else 0xFFDCE5F0.toInt())
            }
        }
        categories.forEach { category ->
            val chip = TextView(this).apply {
                text = category; textSize = 13f; typeface = android.graphics.Typeface.DEFAULT_BOLD
                setPadding(dp(16), dp(10), dp(16), dp(10)); isClickable = true
                setOnClickListener {
                    categoryContainers.forEach { (name, section) -> section.visibility = if (name == category) View.VISIBLE else View.GONE }
                    categoryChips.forEach { (name, item) -> styleCategoryChip(item, name == category) }
                    categoryStrip.tag = category
                }
            }
            categoryChips[category] = chip
            styleCategoryChip(chip, category == "WAKE WORD")
            categoryStrip.addView(chip, LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(8) })
        }
        list.addView(categoryScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(18) })
        fun section(name: String): LinearLayout {
            val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (name == "WAKE WORD") View.VISIBLE else View.GONE }
            categoryContainers[name] = container
            list.addView(container)
            return container
        }
        val wakeSection = section("WAKE WORD")
        val sttSection = section("STT")
        val ttsSection = section("TTS")
        val aiSection = section("AI")
        val avatarSection = section("AVATAR")
        val codingSection = section("CODING")
        addInlineAvatarCatalog(avatarSection)
        val linuxCard = card(codingSection, "Debian ARM64", "")
        val linuxStatus = label("", 12, secondary, false).apply { visibility = View.GONE }
        val linuxProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        val linuxAction = JarvisUiStyle.styleButton(this, Button(this).apply {
            isAllCaps = false
            minHeight = dp(42)
            text = "Download Model · size varies"
            setOnClickListener { confirmLinuxDownload() }
        })
        linuxCard.addView(linuxStatus)
        linuxCard.addView(linuxProgress, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(8); bottomMargin = dp(8) })
        linuxCard.addView(linuxAction)
        linuxRuntimeStatus = linuxStatus
        linuxRuntimeProgress = linuxProgress
        linuxRuntimeAction = linuxAction
        refreshLinuxRuntimeCard()
        val wakePhraseLabel = JarvisSettingsStore.read(this).wakeWordPhrase.trim().ifBlank { "JARVIS" }
        addSpeechPack(wakeSection,"$wakePhraseLabel · Vosk English Wake Word","",SpeechModelCatalog.chatWorkWakeWord())
        addSpeechPack(sttSection,"Shruti Hindi · English · Hinglish","Official Shruti sherpa-onnx Moonshine pack · approximately 54 MB · offline automatic language detection",SpeechModelCatalog.shruti("hi"))
        addSpeechPack(sttSection,"Shruti Gujarati · English","Official Shruti sherpa-onnx Moonshine pack · approximately 54 MB · offline automatic language detection",SpeechModelCatalog.shruti("gu"))
        val recognitionLanguages = listOf("gu" to "Gujarati", "hi" to "Hindi", "en" to "English")
        recognitionLanguages.forEach { (code, language) ->
            addSpeechPack(sttSection,"IndicConformer · $language","AI4Bharat IndicConformer INT8 · $language offline speech-to-text",SpeechModelCatalog.indicConformer(code))
        }
        addSpeechPack(ttsSection, "Mithi v1 Edge · 10 voices", "Hindi, Gujarati and English · 24 kHz · Apache-2.0. Checksum-verified ONNX pack for on-device CPU synthesis.", SpeechModelCatalog.mithiV1Edge())
        addSpeechPack(ttsSection,"Indic Tiny TTS · Gujarati","Gujarati offline text-to-speech",SpeechModelCatalog.indicTinyTts("gu"))
        addSpeechPack(ttsSection,"Indic Tiny TTS · Hindi","Hindi offline text-to-speech",SpeechModelCatalog.indicTinyTts("hi"))
        addSpeechPack(ttsSection,"Indic Tiny TTS · English","English offline text-to-speech",SpeechModelCatalog.indicTinyTts("en"))
        addSpeechPack(ttsSection,"iTantra VITS · Gujarati","Sherpa-ONNX · Mimic3/CMU-Indic · offline voice",SpeechModelCatalog.itantraVits("gu"))
        addSpeechPack(ttsSection,"iTantra VITS · Hindi","Sherpa-ONNX · Piper Pratham · offline voice",SpeechModelCatalog.itantraVits("hi"))
        addSpeechPack(ttsSection,"iTantra VITS · English","Sherpa-ONNX · Piper Lessac · offline voice",SpeechModelCatalog.itantraVits("en"))
        addSpeechPack(ttsSection,"Supertonic V3 · Hindi & English · 10 voices","31-language model · Hindi and English supported · 5 male + 5 female preset voices · approximately 402 MB · offline ONNX. Gujarati remains on the existing Gujarati TTS engine.",SpeechModelCatalog.supertonic3())
        // Keep the speech models near the top so they are easy to find without scrolling through chat-model cards.
        qwenManager.models.forEach { addQwenCard(aiSection,it) }

        
        setContentView(page)
    }
    /**
     * Automatically enables the relay for a signed-in, paired installation.
     * If the encrypted device token is missing but the saved Supabase session
     * remains available, pair the device again before publishing capabilities.
     */
    private fun ensureCommunityWorkerEnabled() {
        getSharedPreferences(VoiceWorkerCapabilityRegistry.WORKER_PREFS, MODE_PRIVATE).edit()
            .putBoolean(VoiceWorkerCapabilityRegistry.WORKER_ENABLED_KEY, true).apply()
        ttsExecutor.execute {
            try {
                var deviceToken = SecureDeviceTokenStore.read(this)
                if (deviceToken.isNullOrBlank()) {
                    val accessToken = SecureDeviceTokenStore.readAccessToken(this)
                    if (accessToken.isNullOrBlank()) {
                        android.util.Log.w("ChatWorkWorker", "No saved account session; worker pairing will retry after sign-in.")
                        return@execute
                    }
                    deviceToken = VoiceRelayApi.registerDevice(accessToken, WorkerDeviceMetrics.deviceDisplayName(this))
                    SecureDeviceTokenStore.save(this, deviceToken)
                }
                val capabilities = VoiceWorkerCapabilityRegistry.downloadedRelayCapabilities(this)
                VoiceRelayApi.setWorkerState(deviceToken, true, capabilities)
            } catch (error: Exception) {
                android.util.Log.w("ChatWorkWorker", "Automatic community-worker setup will retry.", error)
            }
        }
    }

    private fun addLocalOnlyCard(parent:LinearLayout,title:String,reason:String) {
        val c=card(parent,title,reason)
        c.addView(label("On-device · Not available",12,secondary,true))
        c.addView(JarvisUiStyle.styleButton(this, Button(this).apply { text="Not supported on this phone"; isEnabled=false }))
    }
    private fun addServerModelCard(parent:LinearLayout,title:String,subtitle:String,downloadUrl:String) {
        val c=card(parent,title,subtitle)
        c.addView(label("Official model source · Runtime compatibility required",12,secondary,true))
        c.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text="Open Model Download"
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))) }
                    .onFailure { Toast.makeText(this@SpeechDownloadsActivity,"Could not open model source.",Toast.LENGTH_SHORT).show() }
            }
        }))
    }
    private fun addQwenCard(parent: LinearLayout, model: QwenModelManager.Model) {
        val modelCard = card(parent, model.title + if (model.premium) " · PREMIUM" else "", "")
        val status = label("", 12, secondary, false).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        val action = JarvisUiStyle.styleButton(this, Button(this).apply { minHeight = dp(48) })
        val test = JarvisUiStyle.styleButton(this, Button(this).apply { visibility = View.GONE })
        val updateStatus = label("", 12, secondary, false).apply { visibility = View.GONE; maxLines = 2 }
        val updateAction = JarvisUiStyle.styleButton(this, Button(this).apply { visibility = View.GONE })
        modelCard.addView(status)
        modelCard.addView(progress)
        modelCard.addView(action)
        modelCard.addView(test)
        modelCard.addView(updateStatus)
        modelCard.addView(updateAction)
        val row = DownloadRow(status, progress, action, updateStatus) {
            val snapshot = runCatching { qwenManager.snapshot(model) }.getOrNull() ?: return@DownloadRow
            val storageOk = availableStorageBytes() >= model.size + 512L * 1024L * 1024L
            val ramOk = qwenManager.isSupported(model, availableRam)
            val supported = storageOk && ramOk
            progress.progress = snapshot.progressPercent
            progress.visibility = if (snapshot.state == QwenModelManager.State.RUNNING) View.VISIBLE else View.GONE
            test.visibility = View.GONE
            val updateText = qwenManager.updateStatus(model)
            updateStatus.text = updateText
            updateStatus.visibility = if (snapshot.state == QwenModelManager.State.READY && updateText != "Automatic model updates check daily using mobile data.") View.VISIBLE else View.GONE
            val updateDownloaded = qwenManager.updateDownloadComplete(model)
            val updateTested = qwenManager.updateTested(model)
            updateAction.visibility = if (snapshot.state == QwenModelManager.State.READY && updateDownloaded) View.VISIBLE else View.GONE
            updateAction.text = if (updateTested) "Install Update" else "Verify & Install"
            updateAction.setOnClickListener {
                if (updateTested) {
                    if (WakeWordAssistantService.isRunning) {
                        Toast.makeText(this, "Stop Hey ChatWork before installing a model update.", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    AlertDialog.Builder(this).setTitle("Install verified AI update?")
                        .setMessage("The new model passed its checksum and local inference test. JARVIS will preserve the current model until the replacement is installed. Continue?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Install Update") { _, _ ->
                            runCatching { qwenManager.installVerifiedUpdate(model); ModelUsageTracker.clear(this, "qwen-" + model.id) }
                                .onSuccess { Toast.makeText(this, "AI model updated successfully.", Toast.LENGTH_LONG).show(); refreshAll() }
                                .onFailure { Toast.makeText(this, it.message ?: "Could not install update.", Toast.LENGTH_LONG).show() }
                        }.show()
                } else {
                    runQwenModelTest(model, updateStatus, updateAction, action, isUpdate = true)
                }
            }
            when (snapshot.state) {
                QwenModelManager.State.READY -> {
                    val savedTest = qwenManager.testResult(model)
                    status.visibility = if (savedTest.isNullOrBlank()) View.GONE else View.VISIBLE
                    if (!savedTest.isNullOrBlank()) {
                        status.text = savedTest
                        val deferred = savedTest.startsWith("Test paused ·")
                        status.setTextColor(if (deferred) android.graphics.Color.rgb(205, 145, 35) else android.graphics.Color.rgb(35, 135, 75))
                    }
                    test.text = if (savedTest?.startsWith("Test paused ·") == true) "Retry Test" else "Test Again"
                    action.text = "Delete"
                    action.isEnabled = true
                    action.setOnClickListener {
                        if (WakeWordAssistantService.isRunning || OfflineAiChatActivity.isOpen) {
                            Toast.makeText(this, "Close JARVIS and Offline AI Chat before deleting this local model.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        AlertDialog.Builder(this).setTitle("Delete ${model.title}?")
                            .setMessage("This removes the downloaded model file from this phone.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                qwenManager.cancelAndDelete(model)
                                ModelUsageTracker.clear(this, "qwen-" + model.id)
                                refreshAll()
                            }
                            .show()
                    }
                    test.setOnClickListener { }
                }
                QwenModelManager.State.NEEDS_TEST -> {
                    status.visibility = View.VISIBLE
                    val previousFailure = qwenManager.testResult(model)
                    val deferred = previousFailure?.startsWith("Test paused ·") == true
                    status.text = if (previousFailure.isNullOrBlank())
                        "Download complete · Run the local inference test before this model can be used."
                    else if (deferred) previousFailure
                    else "Test failed · $previousFailure"
                    if (!previousFailure.isNullOrBlank()) {
                        status.setTextColor(if (deferred) android.graphics.Color.rgb(205, 145, 35) else android.graphics.Color.rgb(190, 45, 45))
                    }
                    action.text = "Download"
                    action.isEnabled = true
                    action.setOnClickListener { runQwenModelTest(model, status, action, test) }
                }
                QwenModelManager.State.RUNNING, QwenModelManager.State.PENDING, QwenModelManager.State.PAUSED -> {
                    status.visibility = View.VISIBLE
                    status.text = when (snapshot.state) {
                        QwenModelManager.State.RUNNING -> "Downloading · ${snapshot.progressPercent}%"
                        QwenModelManager.State.PENDING -> "Waiting for network"
                        else -> "Paused · waiting for network"
                    }
                    action.text = "Downloading · ${snapshot.progressPercent}%"
                    action.isEnabled = false
                }
                else -> {
                    status.visibility = View.VISIBLE
                    status.text = when {
                        !storageOk -> "Not supported on this phone · Requires ${formatModelSize(model.size + 512L * 1024L * 1024L)} free storage; available ${formatModelSize(availableStorageBytes())}."
                        !ramOk -> "Not enough currently available RAM · This model needs at least ${formatModelSize(qwenManager.requiredAvailableRam(model))} free. Close other apps and retry."
                        snapshot.state == QwenModelManager.State.FAILED -> "Download failed · Check internet and retry."
                        else -> ""
                    }
                    if (supported && snapshot.state == QwenModelManager.State.NOT_DOWNLOADED) status.visibility = View.GONE
                    action.text = if (!supported) "Unlock Model" else if (snapshot.state == QwenModelManager.State.FAILED) "Retry · ${formatModelSize(model.size)}" else "Download · ${formatModelSize(model.size)}"
                    action.isEnabled = true
                    action.setOnClickListener {
                        if (!supported) {
                            val guidance = if (!storageOk) "Free up at least ${formatModelSize(model.size + 512L * 1024L * 1024L)} of phone storage, then reopen Download Models." else "Close other apps to make at least ${formatModelSize(qwenManager.requiredAvailableRam(model))} of real RAM available, then reopen Download Models."
                            AlertDialog.Builder(this).setTitle("Unlock ${model.title}").setMessage(guidance).setPositiveButton("OK", null).show()
                            return@setOnClickListener
                        }
                        withNetworkChoice { allow ->
                            runCatching { qwenManager.startDownload(model, allow); refreshAll() }
                                .onFailure { status.visibility = View.VISIBLE; status.text = it.message ?: "Download failed." }
                        }
                    }
                }
            }
        }
        rows.add(row)
        row.refresh()
    }

    private fun runQwenModelTest(model: QwenModelManager.Model, status: TextView, trigger: Button, other: Button, isUpdate: Boolean = false) {
        if (WakeWordAssistantService.isRunning || OfflineAiChatActivity.isOpen) {
            Toast.makeText(this, "Close JARVIS and Offline AI Chat before testing or replacing this local model.", Toast.LENGTH_LONG).show()
            return
        }
        trigger.isEnabled = false
        other.isEnabled = false
        status.visibility = View.VISIBLE
        status.text = "Loading model and running a local inference smoke test…"
        ttsExecutor.execute {
            val engine = OfflineAiEngine()
            val result = runCatching {
                val candidateFile = if (isUpdate) qwenManager.updateFile(model) else qwenManager.file(model)
                val memoryInfo = ActivityManager.MemoryInfo()
                (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
                check(qwenManager.isSupported(model, memoryInfo.availMem)) {
                    "${model.title} needs at least ${formatModelSize(qwenManager.requiredAvailableRam(model))} of currently available RAM. Close other apps and retry; the model has not been selected."
                }
                if (isUpdate) check(qwenManager.verifiedUpdateFile(model)) { "The downloaded update failed SHA-256 or GGUF verification." }
                if (!isUpdate) check(qwenManager.verifyChecksum(candidateFile, model)) { "The downloaded model failed its pinned SHA-256 checksum." }
                check(engine.loadModel(candidateFile, this)) { "Native engine could not load this model." }
                engine.generate("Reply with a short greeting and confirm that the offline model is working.")
            }
            runCatching { engine.unload() }
            if (result.isSuccess && !result.getOrNull().isNullOrBlank()) {
                if (isUpdate) qwenManager.markUpdateTested(model, true) else qwenManager.markTested(model, true, "✓ Test passed successfully · Model loaded and generated a response on this phone.")
                runOnUiThread {
                    status.text = if (isUpdate) "Update passed · checksum, GGUF and local inference verified. Tap Install Update." else "✓ Test passed successfully · Model loaded and generated a response on this phone."
                    refreshAll()
                }
            } else {
                val failureMessage = (result.exceptionOrNull()?.message ?: "The model returned an empty response.").replace(Regex("\\s+"), " ").take(260)
                val thermalDeferred = failureMessage.contains("severe thermal pressure", ignoreCase = true)
                if (isUpdate) qwenManager.markUpdateTested(model, false)
                else if (thermalDeferred) qwenManager.markTestDeferred(model, failureMessage)
                else qwenManager.markTested(model, false, failureMessage)
                runOnUiThread {
                    status.text = if (thermalDeferred) "Test paused · $failureMessage" else "Test failed · $failureMessage"
                    status.setTextColor(if (thermalDeferred) android.graphics.Color.rgb(205, 145, 35) else android.graphics.Color.rgb(190, 45, 45))
                    trigger.isEnabled = true
                    other.isEnabled = true
                    refreshAll()
                }
            }
        }
    }

    private fun addSpeechPack(parent: LinearLayout, title: String, subtitle: String, pack: SpeechModelCatalog.Pack) {
        val modelCard = card(parent, title, subtitle)
        val status = label("", 12, secondary, false).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        val action = JarvisUiStyle.styleButton(this, Button(this).apply { minHeight = dp(48) })
        val isTts = pack.id.startsWith("indic-tiny-tts-")
        val isSherpaVits = pack.id.startsWith("itantra-vits-")
        val isSupertonic = pack.id == "supertonic-v3"
        val isMithi = pack.id == "mithi-v1-edge"
        val isShruti = pack.id.startsWith("shruti-")
        val displaySize = when { pack.id == "mithi-v1-edge" -> "~38 MB"; pack.id.startsWith("shruti-") -> "~54 MB"; pack.id == "supertonic-v3" -> "~402 MB"; else -> formatModelSize(pack.totalBytes) }
        val isWakeWord = pack.id in WakeWordEngineFactory.supportedModelIds()
        val test = JarvisUiStyle.styleButton(this, Button(this).apply { visibility = View.GONE })
        val wakeActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val editWakePhrase = JarvisUiStyle.styleButton(this, Button(this).apply { text = "Edit Voice Command"; visibility = View.GONE })
        val deleteWakePhrase = JarvisUiStyle.styleButton(this, Button(this).apply { text = "Delete"; visibility = View.GONE })
        modelCard.addView(status)
        modelCard.addView(progress)
        modelCard.addView(action)
        modelCard.addView(test)
        if (isWakeWord) { wakeActions.addView(editWakePhrase, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(5) }); wakeActions.addView(deleteWakePhrase, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(5) }); modelCard.addView(wakeActions) }
        test.setOnClickListener {
            when {
                isShruti -> startActivity(Intent(this, VoiceToTextActivity::class.java))
                isSupertonic -> startActivity(Intent(this, TextToVoiceActivity::class.java))
                isMithi -> showMithiTest(pack)
                isSherpaVits -> showSherpaVitsTest(pack)
                isWakeWord -> showWakeWordTest(pack)
                else -> showTtsTest(pack)
            }
        }
        editWakePhrase.setOnClickListener { showWakePhraseEditor() }
        deleteWakePhrase.setOnClickListener { action.performClick() }
        val row = DownloadRow(status, progress, action) {
            val snapshot = runCatching { speechManager.snapshot(pack) }.getOrNull() ?: return@DownloadRow
            val supportedReason = speechPackSupportReason(pack)
            val installed = snapshot.state == SpeechPackDownloadManager.State.COMPLETE
            progress.progress = snapshot.percent
            progress.visibility = if (snapshot.state == SpeechPackDownloadManager.State.RUNNING) View.VISIBLE else View.GONE
            test.visibility = if (installed && isMithi) View.VISIBLE else View.GONE
            editWakePhrase.visibility = if (isWakeWord && installed) View.VISIBLE else View.GONE
            deleteWakePhrase.visibility = if (isWakeWord && installed) View.VISIBLE else View.GONE
            if (isWakeWord) {
                (modelCard.getChildAt(0) as? TextView)?.text = "${JarvisSettingsStore.read(this).wakeWordPhrase} · Vosk English Wake Word"
            }
            if (installed) {
                status.visibility = View.GONE
                action.visibility = if (isWakeWord) View.GONE else View.VISIBLE
                action.text = "Delete"
                action.isEnabled = true
                action.setOnClickListener {
                    if (isWakeWord) {
                        val selectedId = JarvisSettingsStore.read(this).wakeWordModel
                        if (selectedId == pack.id) {
                            Toast.makeText(this, "Select the other wake-word engine before deleting this model.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        if (!WakeWordEngineFactory.isReady(this, selectedId)) {
                            Toast.makeText(this, "Download the selected replacement engine before deleting the old model. Testing is optional.", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                    }
                    if (WakeWordAssistantService.isRunning || getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE).getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)) {
                        Toast.makeText(this, "Stop Hey ChatWork before deleting a speech model.", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    AlertDialog.Builder(this).setTitle("Delete ${pack.title}?")
                        .setMessage("This removes the downloaded model files from this phone.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            speechManager.delete(pack)
                            if (pack.id == WakeWordEngineFactory.DEFAULT_MODEL_ID) File(speechManager.modelDirectory(pack), "model").deleteRecursively()
                            ModelUsageTracker.clear(this, pack.id)
                            refreshAll()
                        }
                        .show()
                }
            } else {
                action.visibility = View.VISIBLE
                status.text = when {
                    supportedReason != null -> supportedReason
                    snapshot.state == SpeechPackDownloadManager.State.RUNNING -> "Downloading · ${snapshot.percent}%"
                    snapshot.state == SpeechPackDownloadManager.State.PENDING -> "Waiting for network"
                    snapshot.state == SpeechPackDownloadManager.State.PAUSED -> "Paused · waiting for network"
                    snapshot.state == SpeechPackDownloadManager.State.FAILED -> "Download failed · check internet and retry."
                    else -> ""
                }
                status.visibility = if (supportedReason != null ||
                    snapshot.state == SpeechPackDownloadManager.State.RUNNING ||
                    snapshot.state == SpeechPackDownloadManager.State.PENDING ||
                    snapshot.state == SpeechPackDownloadManager.State.PAUSED ||
                    snapshot.state == SpeechPackDownloadManager.State.FAILED) View.VISIBLE else View.GONE
                action.text = when {
                    supportedReason != null -> "Unlock Model"
                    snapshot.state == SpeechPackDownloadManager.State.RUNNING -> "Downloading · ${snapshot.percent}%"
                    snapshot.state == SpeechPackDownloadManager.State.PENDING -> "Waiting…"
                    snapshot.state == SpeechPackDownloadManager.State.PAUSED -> "Paused"
                    snapshot.state == SpeechPackDownloadManager.State.FAILED -> "Retry · $displaySize"
                    else -> "Download · $displaySize"
                }
                action.isEnabled = snapshot.state != SpeechPackDownloadManager.State.RUNNING &&
                    snapshot.state != SpeechPackDownloadManager.State.PENDING &&
                    snapshot.state != SpeechPackDownloadManager.State.PAUSED
                action.setOnClickListener {
                    if (supportedReason != null) {
                        AlertDialog.Builder(this).setTitle("Unlock $title")
                            .setMessage(supportedReason)
                            .setPositiveButton("OK", null).show()
                        return@setOnClickListener
                    }
                    withNetworkChoice { allow ->
                        runCatching { speechManager.start(pack, allow); refreshAll() }
                            .onFailure { status.visibility = View.VISIBLE; status.text = it.message ?: "Download could not start." }
                    }
                }
            }
        }
        rows.add(row)
        row.refresh()
    }

    private fun showMithiTest(pack: SpeechModelCatalog.Pack) {
        val languages = listOf(
            TtsLanguageChoice("Hindi", "hi", "नमस्ते! यह Mithi हिंदी आवाज़ का परीक्षण है।"),
            TtsLanguageChoice("Gujarati", "gu", "નમસ્તે! આ Mithi ગુજરાતી અવાજની કસોટી છે."),
            TtsLanguageChoice("English", "en", "Hello! This is the Mithi English voice test.")
        )
        val voices = listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant", "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi")
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4)) }
        layout.addView(label("LANGUAGE", 12, secondary, true))
        val languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@SpeechDownloadsActivity, android.R.layout.simple_spinner_dropdown_item, languages.map { it.label })
        }
        layout.addView(languageSpinner)
        layout.addView(label("VOICE · 10 OPTIONS", 12, secondary, true))
        val voiceSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@SpeechDownloadsActivity, android.R.layout.simple_spinner_dropdown_item, voices)
        }
        layout.addView(voiceSpinner)
        layout.addView(label("TEST TEXT", 12, secondary, true))
        val input = EditText(this).apply { minLines = 3; maxLines = 6; setPadding(dp(12), dp(10), dp(12), dp(10)); setText(languages.first().sample) }
        layout.addView(input)
        languageSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (input.text.isNullOrBlank() || languages.any { it.sample == input.text.toString() }) input.setText(languages[position].sample)
            }
        }
        AlertDialog.Builder(this).setTitle("Test Mithi v1 Edge")
            .setMessage("Test any of the 10 voices in Hindi, Gujarati or English. Synthesis runs offline on this phone.")
            .setView(layout).setNegativeButton("Cancel", null)
            .setPositiveButton("Generate & Play") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isBlank()) { Toast.makeText(this, "Enter text to test.", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val language = languages[languageSpinner.selectedItemPosition.coerceIn(languages.indices)]
                val voice = voices[voiceSpinner.selectedItemPosition.coerceIn(voices.indices)].lowercase(Locale.ROOT)
                statusToast("Loading Mithi ONNX engine · " + language.label + " · " + voice + "…")
                ttsExecutor.execute {
                    val startedAt = SystemClock.elapsedRealtime()
                    var leased = false
                    try {
                        check(JarvisRuntimeArbiter.acquireSpeech(this)) { "Mithi test is paused by the shared RAM/thermal budget. Close other local models and retry." }
                        leased = true
                        val output = File(cacheDir, "mithi_test_" + System.currentTimeMillis() + ".wav")
                        MithiTtsEngine.create(this).use { engine ->
                            engine.synthesizeToWav(text, "mithi:" + language.code + ":" + voice, output)
                        }
                        check(output.isFile && output.length() > 44L) { "Mithi did not generate a valid WAV file." }
                        ModelUsageTracker.record(this, pack.id, pack.title, "tts", "Model test", startedAt, text.length)
                        runOnUiThread {
                            runCatching { activeMossPlayer?.release() }
                            activeMossPlayer = MediaPlayer().apply {
                                setDataSource(output.absolutePath)
                                setOnCompletionListener { it.release(); if (activeMossPlayer === it) activeMossPlayer = null }
                                setOnPreparedListener { it.start() }
                                prepareAsync()
                            }
                            Toast.makeText(this, "Mithi voice generated · " + language.label + " · " + voice.replaceFirstChar { it.uppercase() }, Toast.LENGTH_LONG).show()
                        }
                    } catch (error: Throwable) {
                        SpeechPackDownloadManager(this).markModelTested(pack, false)
                        runOnUiThread { AlertDialog.Builder(this).setTitle("Mithi voice test failed").setMessage(error.message ?: error.javaClass.simpleName).setPositiveButton("OK", null).show() }
                    } finally {
                        if (leased) JarvisRuntimeArbiter.releaseSpeech()
                    }
                }
            }
            .setNeutralButton("Test All 30 Voices") { _, _ -> runMithiMatrixTest(pack) }
            .show()
    }

    /**
     * Full offline acceptance pass: one initialized CPU engine, all 10 speakers in
     * Hindi, Gujarati and English. A pack is marked tested only when all 30 WAVs
     * are non-empty, valid RIFF/WAVE files at the model's 24 kHz sample rate.
     */
    private fun runMithiMatrixTest(pack: SpeechModelCatalog.Pack) {
        val cases = listOf(
            Triple("Hindi", "hi", "नमस्ते! यह Mithi हिंदी आवाज़ का परीक्षण है।"),
            Triple("Gujarati", "gu", "નમસ્તે! આ Mithi ગુજરાતી અવાજની કસોટી છે."),
            Triple("English", "en", "Hello! This is the Mithi English voice test.")
        )
        val voices = listOf("satvik", "anirban", "nakul", "vasant", "siddhant", "charvi", "ahana", "vaidehi", "malini", "jahnavi")
        statusToast("Mithi full offline test · 30 voice/language combinations…")
        ttsExecutor.execute {
            var leased = false
            var completed = 0
            var failedCase = ""
            val started = SystemClock.elapsedRealtime()
            try {
                check(JarvisRuntimeArbiter.acquireSpeech(this)) {
                    "Mithi test is paused by the shared RAM/thermal budget. Close other local models and retry."
                }
                leased = true
                MithiTtsEngine.create(this).use { engine ->
                    for ((languageName, languageCode, sample) in cases) {
                        for (voice in voices) {
                            check(!Thread.currentThread().isInterrupted) { "Mithi full test was cancelled." }
                            failedCase = "$languageName · $voice"
                            val output = File(cacheDir, "mithi_matrix_${languageCode}_${voice}.wav")
                            try {
                                engine.synthesizeToWav(sample, "mithi:${languageCode}:${voice}", output)
                                check(output.isFile && output.length() > 44L) { "Empty WAV output for $failedCase." }
                                java.io.RandomAccessFile(output, "r").use { wav ->
                                    val riff = ByteArray(4).also { wav.readFully(it) }.toString(Charsets.US_ASCII)
                                    wav.seek(8L)
                                    val wave = ByteArray(4).also { wav.readFully(it) }.toString(Charsets.US_ASCII)
                                    wav.seek(24L)
                                    val rate = Integer.reverseBytes(wav.readInt())
                                    check(riff == "RIFF" && wave == "WAVE" && rate == 24_000) {
                                        "Invalid WAV header/sample rate for $failedCase."
                                    }
                                    check(wav.length() > 2_092L) { "WAV payload is too short for $failedCase." }
                                    wav.seek(44L)
                                    val pcm = ByteArray(minOf(4_096L, wav.length() - 44L).toInt())
                                    wav.readFully(pcm)
                                    check(pcm.any { it.toInt() != 0 }) { "Silent audio output for $failedCase." }
                                }
                                completed++
                                if (completed % 5 == 0) runOnUiThread {
                                    statusToast("Mithi full test · $completed/30 combinations passed")
                                }
                            } finally {
                                output.delete()
                            }
                        }
                    }
                }
                check(completed == 30) { "Only $completed of 30 Mithi voice tests passed." }
                SpeechPackDownloadManager(this).markModelTested(pack, true)
                val elapsedSeconds = (SystemClock.elapsedRealtime() - started) / 1000L
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Mithi · 30/30 tests passed")
                        .setMessage("All 10 voices passed in Hindi, Gujarati and English using offline CPU inference. Sample rate: 24 kHz mono. Test time: ${elapsedSeconds}s.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            } catch (error: Throwable) {
                SpeechPackDownloadManager(this).markModelTested(pack, false)
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Mithi full test failed · $completed/30")
                        .setMessage("Failed at $failedCase.\n\n${error.message ?: error.javaClass.simpleName}")
                        .setPositiveButton("OK", null)
                        .show()
                }
            } finally {
                if (leased) JarvisRuntimeArbiter.releaseSpeech()
            }
        }
    }

    private fun availableStorageBytes(): Long =
        runCatching { android.os.StatFs((getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir).absolutePath).availableBytes }.getOrDefault(0L)

    private fun speechPackSupportReason(pack: SpeechModelCatalog.Pack): String? {
        val requiredStorage = pack.totalBytes + maxOf(256L * 1024L * 1024L, pack.totalBytes / 10L)
        val freeStorage = availableStorageBytes()
        if (freeStorage < requiredStorage) {
            return "Not supported on this phone · Requires ${formatModelSize(requiredStorage)} free storage; available ${formatModelSize(freeStorage)}."
        }
        val requiredRam = when {
            pack.id.startsWith("indicconformer-") -> 512L * 1024L * 1024L
            pack.id.startsWith("indic-tiny-tts-") -> 512L * 1024L * 1024L
            pack.id.startsWith("itantra-vits-") -> 512L * 1024L * 1024L
            pack.id.startsWith("shruti-") -> 512L * 1024L * 1024L
            pack.id == "supertonic-v3" -> 768L * 1024L * 1024L
            pack.id == "mithi-v1-edge" -> 1_000L * 1024L * 1024L
            else -> 1_000L * 1024L * 1024L
        }
        if (availableRam < requiredRam) {
            return "Not supported on this phone · Requires ${formatModelSize(requiredRam)} free RAM; available ${formatModelSize(availableRam)}."
        }
        return null
    }

    private fun formatModelSize(bytes: Long): String = if (bytes >= 1_000_000_000L) {
        "%.1f GB".format(Locale.US, bytes / 1_000_000_000.0)
    } else {
        "%.0f MB".format(Locale.US, bytes / 1_000_000.0)
    }

    private fun showWakePhraseEditor() {
        if (WakeWordAssistantService.isRunning || getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE).getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)) {
            Toast.makeText(this, "Stop JARVIS before editing its wake phrase.", Toast.LENGTH_LONG).show()
            return
        }
        val current = JarvisSettingsStore.read(this).wakeWordPhrase
        val input = EditText(this).apply {
            setSingleLine(true)
            setText(current)
            hint = "Example: JARVIS"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        AlertDialog.Builder(this).setTitle("Edit Voice Command / Wake Word")
            .setMessage("Set an English phrase of up to 4 words. Examples: JARVIS, Hello JARVIS, Wake Up JARVIS.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                runCatching { JarvisSettingsStore.setWakeWordPhrase(this, input.text.toString()) }
                    .onSuccess { Toast.makeText(this, "Wake phrase saved: ${JarvisSettingsStore.read(this).wakeWordPhrase}", Toast.LENGTH_LONG).show(); refreshAll() }
                    .onFailure { Toast.makeText(this, it.message ?: "Could not save wake phrase.", Toast.LENGTH_LONG).show() }
            }.show()
    }

    private fun showWakeWordTest(pack: SpeechModelCatalog.Pack) {
        if (WakeWordAssistantService.isRunning || getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE).getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)) {
            Toast.makeText(this, "Stop JARVIS before testing another wake-word engine. Only one engine can use the microphone.", Toast.LENGTH_LONG).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingWakeWordTest = true
            pendingWakeWordPack = pack
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 8421)
            return
        }
        if (!WakeWordEngineFactory.isReady(this, pack.id)) {
            Toast.makeText(this, "Download ${pack.title} before testing.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Live Wake Word Test · ${WakeWordEngineFactory.modelDisplayName(pack.id)}")
            .setMessage("Microphone test will run for up to 20 seconds using only this engine. Speak clearly: “${JarvisSettingsStore.read(this).wakeWordPhrase}”.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start microphone test") { _, _ -> runWakeWordMicrophoneTest(pack) }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8421) {
            pendingWakeWordTest = false
            val requestedPack = pendingWakeWordPack
            pendingWakeWordPack = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && requestedPack != null) {
                runWakeWordMicrophoneTest(requestedPack)
            } else {
                Toast.makeText(this, "Microphone permission is required for the live wake-word test.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun runWakeWordMicrophoneTest(pack: SpeechModelCatalog.Pack) {
        val wakePhrase = JarvisSettingsStore.read(this).wakeWordPhrase
        Toast.makeText(this, "Listening… say $wakePhrase, then speak a short command", Toast.LENGTH_LONG).show()
        ttsExecutor.execute {
            var audio: AudioRecord? = null
            val finalResult = runCatching {
                val cfg = JarvisSettingsStore.read(this)
                val session = WakeWordEngineFactory.open(this, pack.id, cfg.wakeWordPhrase)
                try {
                    val minBuffer = AudioRecord.getMinBufferSize(WakeWordEngineFactory.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    check(minBuffer > 0) { "This phone cannot open 16 kHz microphone input (AudioRecord=$minBuffer)." }
                    audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, WakeWordEngineFactory.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer * 2, 6400))
                    check(audio?.state == AudioRecord.STATE_INITIALIZED) { "Android could not initialize the microphone." }
                    audio?.startRecording()
                    check(audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Android did not start microphone recording." }
                    val buffer = ShortArray(1600)
                    val wakeDeadline = SystemClock.elapsedRealtime() + 20_000L
                    var detected = ""
                    while (SystemClock.elapsedRealtime() < wakeDeadline && detected.isBlank()) {
                        val count = audio?.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING) ?: -1
                        check(count > 0) { "Microphone read failed ($count)." }
                        detected = session.accept(buffer, count).orEmpty()
                    }
                    check(detected.isNotBlank()) { "No wake phrase was detected in 20 seconds. Check microphone permission, distance and background noise, then try again." }
                    session.reset()
                    val command = if (cfg.sttEngine == "mobile") {
                        runCatching { audio?.stop() }; runCatching { audio?.release() }; audio = null
                        MobileSpeechBridge.recognize(this, cfg.sttLanguage)
                    } else {
                        val commandSamples = ArrayList<Float>(WakeWordEngineFactory.SAMPLE_RATE * 5)
                        val commandStarted = SystemClock.elapsedRealtime()
                        var voiceStarted = false
                        var lastVoiceAt = commandStarted
                        while (SystemClock.elapsedRealtime() - commandStarted < 10_000L) {
                            val count = audio?.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING) ?: -1
                            check(count > 0) { "Microphone stopped while waiting for your command ($count)." }
                            var energy = 0.0
                            for (i in 0 until count) { val sample = buffer[i] / 32768.0; energy += sample * sample }
                            val now = SystemClock.elapsedRealtime()
                            if (sqrt(energy / count) >= 0.012) { voiceStarted = true; lastVoiceAt = now }
                            if (voiceStarted) {
                                for (i in 0 until count) commandSamples.add(buffer[i] / 32768.0f)
                                if (now - lastVoiceAt >= 1_000L) break
                            }
                        }
                        check(commandSamples.isNotEmpty()) { "Wake word was detected, but no command was heard. Speak your command immediately after the wake phrase and retry." }
                        val recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, cfg.sttLanguage)
                        try { recognizer.transcribe(commandSamples.toFloatArray()) } finally { recognizer.close() }
                    }
                    check(command.isNotBlank()) { "Wake word was detected, but the selected Voice-to-Text engine did not recognize the command." }
                    "Wake-word engine: ${WakeWordEngineFactory.modelDisplayName(pack.id)}\nWake word: $detected\nRecognized command: $command\nVoice-to-Text engine: ${if (cfg.sttEngine == "mobile") "Mobile Google Mic" else "AI4Bharat IndicConformer"}"
                } finally {
                    runCatching { audio?.stop() }; runCatching { audio?.release() }; audio = null
                    session.close()
                }
            }
            SpeechPackDownloadManager(this).markModelTested(pack, finalResult.isSuccess)
            runOnUiThread {
                if (finalResult.isSuccess) {
                    AlertDialog.Builder(this).setTitle("Wake Word + Voice Command Test Passed")
                        .setMessage("Microphone input, wake-word detection and the selected Voice-to-Text engine all worked.\n\n${finalResult.getOrThrow()}\n\nBackground-service stability must still be tested separately on this phone.")
                        .setPositiveButton("OK", null).show()
                } else {
                    AlertDialog.Builder(this).setTitle("Wake Word / Voice Test Failed")
                        .setMessage(finalResult.exceptionOrNull()?.message ?: "Microphone, wake-word detection or command recognition failed.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }
    }

    private fun showSherpaVitsTest(pack: SpeechModelCatalog.Pack) {
        val language = pack.languageCode
        val sample = when (language) {
            "gu" -> "નમસ્તે! આ iTantra ગુજરાતી અવાજની કસોટી છે."
            "hi" -> "नमस्ते! यह iTantra हिंदी आवाज़ का परीक्षण है।"
            else -> "Hello! This is the iTantra English voice test."
        }
        val input = EditText(this).apply {
            setText(sample)
            minLines = 3
            maxLines = 6
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        AlertDialog.Builder(this)
            .setTitle("Test ${pack.title}")
            .setMessage("Generate a short sample locally with the downloaded VITS voice.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Generate & Play") { _, _ ->
                val textToSpeak = input.text.toString().trim()
                if (textToSpeak.isBlank()) {
                    Toast.makeText(this, "Enter test text.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                ttsExecutor.execute {
                    val startedAt = SystemClock.elapsedRealtime()
                    val output = File(cacheDir, "itantra_vits_test_${System.currentTimeMillis()}.wav")
                    try {
                        SherpaVitsTtsEngine.create(this, pack).use { it.synthesizeToWav(textToSpeak, output) }
                        ModelUsageTracker.record(this, pack.id, pack.title, "tts", "Model test", startedAt, textToSpeak.length, output.length())
                        runOnUiThread {
                            if (isFinishing || !output.isFile) return@runOnUiThread
                            activeMossPlayer?.release()
                            activeMossPlayer = MediaPlayer().apply {
                                setDataSource(output.absolutePath)
                                setOnCompletionListener { it.release(); activeMossPlayer = null }
                                setOnPreparedListener { it.start() }
                                prepareAsync()
                            }
                        }
                    } catch (error: Throwable) {
                        runOnUiThread {
                            Toast.makeText(this, error.message ?: "VITS test failed.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun showTtsTest(pack: SpeechModelCatalog.Pack) {
        val language = pack.languageCode
        val sample = when (language) {
            "hi" -> "नमस्ते! यह हिंदी टेक्स्ट टू स्पीच मॉडल का परीक्षण है।"
            "gu" -> "નમસ્તે! આ ગુજરાતી ટેક્સ્ટ ટુ સ્પીચ મોડેલની કસોટી છે."
            else -> "Hello! This is an offline text to speech model test."
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        layout.addView(label("LANGUAGE", 12, secondary, true))
        layout.addView(label(when (language) { "hi" -> "Hindi"; "gu" -> "Gujarati"; else -> "English" }, 15, primary, true))
        layout.addView(label("VOICE", 12, secondary, true))
        val voiceSpinner = Spinner(this)
        voiceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, listOf("Female voice")).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        layout.addView(voiceSpinner)
        layout.addView(label("TEST TEXT", 12, secondary, true))
        val input=EditText(this).apply { setText(sample); minLines=3; maxLines=6; setPadding(dp(12),dp(10),dp(12),dp(10)) }
        layout.addView(input)
        AlertDialog.Builder(this).setTitle("Test ${pack.title}")
            .setMessage("Select a voice and enter your own text in this language.")
            .setView(layout)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Generate & Play") { _,_ ->
                val text=input.text.toString().trim()
                val voice = "female"
                if(text.isBlank()) { Toast.makeText(this,"Enter text to test.",Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                statusToast("Generating " + voice + " voice offline…")
                ttsExecutor.execute {
                    val startedAt = SystemClock.elapsedRealtime()
                    try {
                        IndicTinyTtsEngine.create(this,language).use { it.speak(text, voice = voice) }
                        ModelUsageTracker.record(this, pack.id, pack.title, "tts", "Model test", startedAt, text.length)
                        runOnUiThread { Toast.makeText(this,"Voice test finished.",Toast.LENGTH_SHORT).show() }
                    } catch(error:Throwable) {
                        runOnUiThread { AlertDialog.Builder(this).setTitle("Voice test failed").setMessage(error.message ?: "Could not generate speech.").setPositiveButton("OK",null).show() }
                    }
                }
            }.show()
    }




    private data class TtsLanguageChoice(val label: String, val code: String, val sample: String)

    private fun showQvacTest(pack: SpeechModelCatalog.Pack, kind: Int) {
        val isChatterbox = kind == QvacTtsEngine.CHATTERBOX
        val title = if (isChatterbox) "Test Chatterbox Multilingual" else "Test CosyVoice 3"
        val languages = if (isChatterbox) listOf(
            TtsLanguageChoice("Arabic", "ar", "مرحباً، هذا اختبار صوتي."),
            TtsLanguageChoice("Danish", "da", "Hej, dette er en stemmetest."),
            TtsLanguageChoice("German", "de", "Hallo, dies ist ein Sprachtest."),
            TtsLanguageChoice("Greek", "el", "Γεια σας, αυτή είναι μια δοκιμή φωνής."),
            TtsLanguageChoice("English", "en", "Hello! This is a Chatterbox multilingual voice test."),
            TtsLanguageChoice("Spanish", "es", "Hola, esta es una prueba de voz."),
            TtsLanguageChoice("Finnish", "fi", "Hei, tämä on äänitesti."),
            TtsLanguageChoice("French", "fr", "Bonjour, ceci est un test vocal."),
            TtsLanguageChoice("Hebrew", "he", "שלום, זוהי בדיקת קול."),
            TtsLanguageChoice("Hindi", "hi", "नमस्ते! यह हिंदी आवाज़ का परीक्षण है।"),
            TtsLanguageChoice("Italian", "it", "Ciao, questo è un test vocale."),
            TtsLanguageChoice("Japanese", "ja", "こんにちは、これは音声テストです。"),
            TtsLanguageChoice("Korean", "ko", "안녕하세요, 음성 테스트입니다."),
            TtsLanguageChoice("Malay", "ms", "Hai, ini ujian suara."),
            TtsLanguageChoice("Dutch", "nl", "Hallo, dit is een stemtest."),
            TtsLanguageChoice("Norwegian", "no", "Hei, dette er en stemmetest."),
            TtsLanguageChoice("Polish", "pl", "Cześć, to jest test głosu."),
            TtsLanguageChoice("Portuguese", "pt", "Olá, este é um teste de voz."),
            TtsLanguageChoice("Russian", "ru", "Здравствуйте, это проверка голоса."),
            TtsLanguageChoice("Swedish", "sv", "Hej, det här är ett rösttest."),
            TtsLanguageChoice("Swahili", "sw", "Habari, huu ni mtihani wa sauti."),
            TtsLanguageChoice("Turkish", "tr", "Merhaba, bu bir ses testidir."),
            TtsLanguageChoice("Chinese", "zh", "你好，这是语音测试。")
        ) else listOf(
            TtsLanguageChoice("Chinese", "zh", "你好，这是 CosyVoice 离线语音测试。"),
            TtsLanguageChoice("English", "en", "Hello! This is a CosyVoice offline voice test."),
            TtsLanguageChoice("Japanese", "ja", "こんにちは、これは CosyVoice の音声テストです。"),
            TtsLanguageChoice("Korean", "ko", "안녕하세요, CosyVoice 음성 테스트입니다."),
            TtsLanguageChoice("German", "de", "Hallo, dies ist ein CosyVoice Sprachtest."),
            TtsLanguageChoice("French", "fr", "Bonjour, ceci est un test vocal CosyVoice."),
            TtsLanguageChoice("Russian", "ru", "Здравствуйте, это тест голоса CosyVoice."),
            TtsLanguageChoice("Spanish", "es", "Hola, esta es una prueba de voz de CosyVoice."),
            TtsLanguageChoice("Italian", "it", "Ciao, questo è un test vocale CosyVoice.")
        )
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        layout.addView(label("LANGUAGE", 12, secondary, true))
        val languageSpinner = Spinner(this)
        languageSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, languages.map { it.label }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        layout.addView(languageSpinner)
        layout.addView(label(if (isChatterbox) "BUILT-IN VOICE" else "REFERENCE VOICE", 12, secondary, true))
        layout.addView(label(if (isChatterbox) "Model voice conditioning" else "Bundled reference voice · zero_shot_prompt.wav", 14, primary, false))
        layout.addView(label("TEST TEXT", 12, secondary, true))
        val input = EditText(this).apply {
            minLines = 3
            maxLines = 6
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        layout.addView(input)
        input.setText(languages.first().sample)
        languageSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                input.setText(languages[position].sample)
            }
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Select a supported language. Speech generation runs locally; voice identity comes from the model or bundled reference audio.")
            .setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Generate & Play") { _, _ ->
                val selectedLanguage = languages[languageSpinner.selectedItemPosition]
                val text = input.text.toString().trim()
                if (text.isBlank()) {
                    Toast.makeText(this, "Enter text to test.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                statusToast("Loading native model · " + selectedLanguage.label + "…")
                ttsExecutor.execute {
                    try {
                        val directory = speechManager.modelDirectory(pack)
                        val output = java.io.File(cacheDir, if (isChatterbox) "chatterbox_native_test.wav" else "cosyvoice3_native_test.wav")
                        val sampleRate = if (isChatterbox) {
                            QvacTtsEngine.create(
                                kind = QvacTtsEngine.CHATTERBOX,
                                modelDirectory = directory,
                                modelA = java.io.File(directory, "chatterbox-t3-q4_k.gguf"),
                                modelB = java.io.File(directory, "chatterbox-s3gen-q4_k.gguf"),
                                language = selectedLanguage.code,
                                threads = 2
                            ).use { it.synthesizeToWav(text, output) }
                        } else {
                            QvacTtsEngine.create(
                                kind = QvacTtsEngine.COSYVOICE3,
                                modelDirectory = directory,
                                modelA = java.io.File(directory, "vocab.json"),
                                modelB = java.io.File(directory, "merges.txt"),
                                referenceAudio = java.io.File(directory, "zero_shot_prompt.wav"),
                                referenceText = "",
                                language = selectedLanguage.code,
                                threads = 2
                            ).use { it.synthesizeToWav(text, output) }
                        }
                        runOnUiThread {
                            try {
                                activeMossPlayer?.release()
                                activeMossPlayer = MediaPlayer().apply {
                                    setDataSource(output.absolutePath)
                                    setOnCompletionListener { player ->
                                        player.release()
                                        if (activeMossPlayer === player) activeMossPlayer = null
                                    }
                                    setOnErrorListener { player, _, _ ->
                                        player.release()
                                        if (activeMossPlayer === player) activeMossPlayer = null
                                        Toast.makeText(this@SpeechDownloadsActivity, "Native TTS audio playback failed.", Toast.LENGTH_LONG).show()
                                        true
                                    }
                                    setOnPreparedListener { it.start() }
                                    prepareAsync()
                                }
                                Toast.makeText(this, "Playing " + selectedLanguage.label + " · " + sampleRate + " Hz", Toast.LENGTH_LONG).show()
                            } catch (error: Throwable) {
                                Toast.makeText(this, error.message ?: "Could not play generated audio.", Toast.LENGTH_LONG).show()
                            }
                        }
                    } catch (error: Throwable) {
                        runOnUiThread {
                            AlertDialog.Builder(this)
                                .setTitle("Native TTS test failed")
                                .setMessage(error.message ?: "Could not load or run this on-device speech model.")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                }
            }
            .show()
    }


    private fun showMossTest(pack: SpeechModelCatalog.Pack) {
        val languages = listOf(
            TtsLanguageChoice("English", "en", "Hello! This is MOSS text to speech running offline on Android."),
            TtsLanguageChoice("Chinese (Mandarin)", "zh", "你好！这是 MOSS 离线语音测试。")
        )
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        layout.addView(label("LANGUAGE", 12, secondary, true))
        val languageSpinner = Spinner(this)
        languageSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, languages.map { it.label }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        layout.addView(languageSpinner)
        layout.addView(label("VOICE", 12, secondary, true))
        layout.addView(label("Junhao · built-in model voice", 14, primary, false))
        layout.addView(label("TEST TEXT", 12, secondary, true))
        val input = EditText(this).apply {
            setText(languages.first().sample)
            minLines = 3
            maxLines = 6
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        layout.addView(input)
        languageSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                input.setText(languages[position].sample)
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Test MOSS-TTS-Nano")
            .setMessage("Select English or Chinese and enter your own text. This pack exposes one built-in voice preset.")
            .setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Generate & Play") { _, _ ->
                val selectedLanguage = languages[languageSpinner.selectedItemPosition]
                val text = input.text.toString().trim()
                if (text.isBlank()) {
                    Toast.makeText(this, "Enter text to test.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                statusToast("Generating " + selectedLanguage.label + " speech on this phone…")
                ttsExecutor.execute {
                    try {
                        val result = MossTtsOnnxEngine(
                            modelRoot = speechManager.modelDirectory(pack),
                            outputDir = cacheDir,
                            cpuThreads = 2
                        ).use { engine ->
                            engine.synthesize(
                                text = text,
                                outputFile = java.io.File(cacheDir, "moss_tts_nano_test.wav"),
                                voice = "Junhao",
                                maxFrames = 160,
                                seed = 1234L
                            )
                        }
                        runOnUiThread {
                            try {
                                activeMossPlayer?.release()
                                activeMossPlayer = MediaPlayer().apply {
                                    setDataSource(result.outputFile.absolutePath)
                                    setOnCompletionListener { player ->
                                        player.release()
                                        if (activeMossPlayer === player) activeMossPlayer = null
                                    }
                                    setOnErrorListener { player, _, _ ->
                                        player.release()
                                        if (activeMossPlayer === player) activeMossPlayer = null
                                        Toast.makeText(this@SpeechDownloadsActivity, "MOSS audio playback failed.", Toast.LENGTH_LONG).show()
                                        true
                                    }
                                    setOnPreparedListener { it.start() }
                                    prepareAsync()
                                }
                                Toast.makeText(this, "MOSS speech generated · " + selectedLanguage.label + " · " + result.durationMs + " ms", Toast.LENGTH_LONG).show()
                            } catch (error: Throwable) {
                                Toast.makeText(this, error.message ?: "Could not play generated audio.", Toast.LENGTH_LONG).show()
                            }
                        }
                    } catch (error: Throwable) {
                        runOnUiThread {
                            AlertDialog.Builder(this)
                                .setTitle("MOSS voice test failed")
                                .setMessage(error.message ?: "Could not tokenize text or run the local ONNX model.")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                }
            }
            .show()
    }

    private data class InlineAvatar(val id: String, val name: String, val sizeMb: Int, val url: String)
    private val inlineAvatars = listOf(
        InlineAvatar("yiyao","Yi Yao",271,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194263441/yiyao_20240418.zip"),
        InlineAvatar("sophie","Sophie",45,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193425133/sufei_20240409.zip"),
        InlineAvatar("murongxiao","Mu Rong Xiao",397,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193516102/murongxiao_20240410.zip"),
        InlineAvatar("coldflame","Cold Flame",149,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193451931/lengyan_20240407.zip"),
        InlineAvatar("amelia","Amelia",408,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719193625986/amelia_20240411.zip"),
        InlineAvatar("zhaoya","Zhao Ya",111,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194234727/zhaoya_20240411.zip"),
        InlineAvatar("xinyan","Xin Yan",401,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194373660/xinyan_20240411.zip"),
        InlineAvatar("xiaoxuan","Xiao Xuan",356,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194313414/xiaoxuan_20240418.zip"),
        InlineAvatar("siyao","Si Yao",410,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194450521/siyao_20240418.zip"),
        InlineAvatar("shiya","Shi Ya",61,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194516880/shiya_20240409.zip"),
        InlineAvatar("dearsister","Dear Sister",58,"https://digital-public.obs.cn-east-3.myhuaweicloud.com/duix/digital/model/1719194007931/bendi1_0329.zip")
    )
    private val avatarPrefs by lazy { getSharedPreferences("chatwork_avatar_models", MODE_PRIVATE) }
    private val avatarStates = linkedMapOf<String, TextView>()
    private val avatarActions = linkedMapOf<String, Button>()
    private fun avatarFile(id: String) = File(getExternalFilesDir("avatar_models"), "$id.zip")

    private fun addInlineAvatarCatalog(parent: LinearLayout) {
        inlineAvatars.forEachIndexed { index, avatar ->
            val item = card(parent, "", "")
            val infoRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val portrait = ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (dark) 0xFF29384D.toInt() else 0xFFE7ECF3.toInt())
                }
                clipToOutline = true
                contentDescription = "${avatar.name} avatar preview"
            }
            infoRow.addView(portrait, LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(14) })
            Thread {
                val bitmap = runCatching {
                    URL("https://raw.githubusercontent.com/SolvAI/PocketCompanion/main/app/src/main/assets/avatars/${avatar.id}.jpg")
                        .openConnection().apply { connectTimeout = 4500; readTimeout = 4500 }.getInputStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
                if (bitmap != null) runOnUiThread {
                    if (!isFinishing && !isDestroyed && portrait.isAttachedToWindow) portrait.setImageBitmap(bitmap)
                }
            }.start()
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(label(avatar.name, 16, primary, true))
            details.addView(label("${avatar.sizeMb} MB · Offline avatar", 13, secondary, false))
            infoRow.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(infoRow)
            val state = label("",12,secondary,false)
            val action = JarvisUiStyle.styleButton(this, Button(this).apply { isAllCaps = false; minHeight = dp(46) })
            avatarStates[avatar.id] = state
            avatarActions[avatar.id] = action
            item.addView(state)
            item.addView(action,LinearLayout.LayoutParams(-1,dp(46)))
            action.setOnClickListener { onInlineAvatarAction(avatar) }
        }
        refreshInlineAvatarCards()
    }

    private inner class AvatarMarkView(context: android.content.Context, private val variant: Int) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val colors = intArrayOf(0xFF5479B8.toInt(),0xFF9B6BB0.toInt(),0xFFB77961.toInt(),0xFF4F9A91.toInt(),0xFFB47C9A.toInt(),0xFF7189A8.toInt())
            val color = colors[variant % colors.size]
            val radius = minOf(w, h) * 0.48f
            paint.shader = android.graphics.LinearGradient(0f, 0f, w, h, color, (color and 0x00FFFFFF) or 0xFF263B58.toInt(), android.graphics.Shader.TileMode.CLAMP)
            canvas.drawCircle(w / 2f, h / 2f, radius, paint)
            paint.shader = null
            val cx = w / 2f
            val skin = intArrayOf(0xFFF0C7A7.toInt(),0xFFE5B995.toInt(),0xFFD6A47F.toInt(),0xFFF2D0B4.toInt(),0xFFC98F70.toInt(),0xFFE8BFA0.toInt())[variant % 6]
            val hair = intArrayOf(0xFF29232A.toInt(),0xFF3B2924.toInt(),0xFF171A22.toInt(),0xFF4B3027.toInt(),0xFF30252D.toInt(),0xFF5A4034.toInt())[variant % 6]
            val face = android.graphics.RectF(cx - radius * 0.34f, h * 0.19f, cx + radius * 0.34f, h * 0.69f)
            paint.color = hair
            canvas.drawOval(android.graphics.RectF(face.left - radius * 0.10f, face.top - radius * 0.12f, face.right + radius * 0.10f, face.bottom + radius * 0.10f), paint)
            paint.color = skin
            canvas.drawOval(face, paint)
            paint.color = hair
            val fringe = android.graphics.Path().apply {
                moveTo(face.left, face.top + radius * 0.28f)
                quadTo(cx, face.top - radius * 0.22f, face.right, face.top + radius * 0.25f)
                lineTo(face.right, face.top + radius * 0.04f)
                quadTo(cx, face.top - radius * 0.02f, face.left, face.top + radius * 0.16f)
                close()
            }
            canvas.drawPath(fringe, paint)
            paint.color = 0xFF453B3A.toInt()
            canvas.drawCircle(cx - radius * 0.12f, h * 0.43f, (1.2f * resources.displayMetrics.density), paint)
            canvas.drawCircle(cx + radius * 0.12f, h * 0.43f, (1.2f * resources.displayMetrics.density), paint)
            paint.color = 0xFF9B5D59.toInt()
            paint.strokeWidth = (1.4f * resources.displayMetrics.density)
            paint.style = android.graphics.Paint.Style.STROKE
            canvas.drawArc(android.graphics.RectF(cx - radius * 0.10f, h * 0.47f, cx + radius * 0.10f, h * 0.57f), 15f, 150f, false, paint)
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = intArrayOf(0xFF31547D.toInt(),0xFF75466F.toInt(),0xFF315E59.toInt(),0xFF6E493F.toInt())[variant % 4]
            val shoulders = android.graphics.RectF(w * 0.12f, h * 0.70f, w * 0.88f, h * 1.08f)
            canvas.drawRoundRect(shoulders, radius * 0.42f, radius * 0.42f, paint)
        }
    }

    private fun avatarPendingEntries(): Set<String> =
        avatarPrefs.getStringSet("pending_downloads", emptySet())?.toSet() ?: emptySet()

    private fun saveAvatarPending(entries: Set<String>) {
        avatarPrefs.edit().putStringSet("pending_downloads", entries).apply()
    }

    private fun onInlineAvatarAction(avatar: InlineAvatar) {
        val file = avatarFile(avatar.id)
        val active = avatarPrefs.getString("active_id","").orEmpty()
        if (file.isFile && file.length() > 10_000L) {
            confirmDeleteInlineAvatar(avatar)
            return
        }
        if (avatarPendingEntries().any { it.substringAfter("|","") == avatar.id }) {
            Toast.makeText(this, "${avatar.name} is already downloading.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Download ${avatar.name}?")
            .setMessage("Download ${avatar.name} (${avatar.sizeMb} MB)? You can keep other downloads and choose a downloaded avatar from JARVIS Setup.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Download") { _,_ ->
                val manager = getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager
                val request = android.app.DownloadManager.Request(Uri.parse(avatar.url)).apply {
                    setTitle("ChatWork Avatar · ${avatar.name}")
                    setDescription("Downloading avatar model")
                    setAllowedOverMetered(true); setAllowedOverRoaming(false)
                    setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE)
                    setDestinationInExternalFilesDir(this@SpeechDownloadsActivity,"avatar_models","${avatar.id}.zip")
                }
                val id = manager.enqueue(request)
                saveAvatarPending(avatarPendingEntries() + ("$id|${avatar.id}"))
                refreshInlineAvatarCards()
                handler.removeCallbacks(poll); handler.post(poll)
            }.show()
    }

    private fun refreshInlineAvatarCards() {
        if (avatarStates.isEmpty()) return
        val manager = getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager
        val pendingEntries = avatarPendingEntries()
        pendingEntries.forEach { entry ->
            val id = entry.substringBefore("|").toLongOrNull() ?: -1L
            val avatarId = entry.substringAfter("|","")
            val status = if (id > 0L) runCatching {
                manager.query(android.app.DownloadManager.Query().setFilterById(id)).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)) else -1
                }
            }.getOrDefault(-1) else -1
            if (status == android.app.DownloadManager.STATUS_SUCCESSFUL || status == android.app.DownloadManager.STATUS_FAILED) {
                val avatar = inlineAvatars.firstOrNull { it.id == avatarId }
                if (status == android.app.DownloadManager.STATUS_SUCCESSFUL && avatarFile(avatarId).isFile && avatarFile(avatarId).length() > 10_000L) {
                    Toast.makeText(this, "${avatar?.name ?: "Avatar"} downloaded. Open JARVIS Setup to choose it.", Toast.LENGTH_LONG).show()
                } else if (status == android.app.DownloadManager.STATUS_FAILED) {
                    Toast.makeText(this, "${avatar?.name ?: "Avatar"} download failed. Please retry.", Toast.LENGTH_LONG).show()
                }
                saveAvatarPending(avatarPendingEntries() - entry)
            }
        }
        val currentPending = avatarPendingEntries()
        inlineAvatars.forEach { avatar ->
            val fileReady = avatarFile(avatar.id).isFile && avatarFile(avatar.id).length() > 10_000L
            val state = avatarStates[avatar.id] ?: return@forEach
            val button = avatarActions[avatar.id] ?: return@forEach
            val entry = currentPending.firstOrNull { it.substringAfter("|","") == avatar.id }
            val downloadId = entry?.substringBefore("|")?.toLongOrNull() ?: -1L
            val downloadStatus = if (downloadId > 0L) runCatching {
                manager.query(android.app.DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)) else -1
                }
            }.getOrDefault(-1) else -1
            val running = downloadStatus == android.app.DownloadManager.STATUS_RUNNING || downloadStatus == android.app.DownloadManager.STATUS_PENDING
            val percent = if (running) runCatching {
                manager.query(android.app.DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val total = cursor.getLong(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val got = cursor.getLong(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        if (total > 0L) (got * 100L / total).toInt() else 0
                    } else 0
                }
            }.getOrDefault(0) else 0
            state.text = when {
                running -> if (downloadStatus == android.app.DownloadManager.STATUS_PENDING) "Waiting to download" else "Downloading · $percent%"
                fileReady -> "Downloaded · Available in JARVIS Setup"
                entry != null -> "Download queued"
                else -> "Not downloaded"
            }
            button.text = when {
                running -> "Downloading · $percent%"
                entry != null -> "Queued…"
                fileReady -> "Delete"
                else -> "Download · ${avatar.sizeMb} MB"
            }
            button.isEnabled = entry == null
            button.setOnClickListener {
                if (fileReady) confirmDeleteInlineAvatar(avatar) else onInlineAvatarAction(avatar)
            }
        }
    }

    private fun confirmDeleteInlineAvatar(avatar: InlineAvatar) {
        AlertDialog.Builder(this).setTitle("Delete ${avatar.name}?")
            .setMessage("This removes only the downloaded avatar model from this phone. Other downloaded models remain safe.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (avatarPrefs.getString("active_id", "") == avatar.id) avatarPrefs.edit().putString("active_id", "").apply()
                avatarFile(avatar.id).delete()
                File(filesDir, "avatar_models/${avatar.id}").deleteRecursively()
                refreshInlineAvatarCards()
                Toast.makeText(this, "${avatar.name} deleted.", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun statusToast(message:String) { Toast.makeText(this,message,Toast.LENGTH_SHORT).show() }

    private fun withNetworkChoice(action:(Boolean)->Unit) {
        // User explicitly wants local AI models to download using mobile data only.
        // Android DownloadManager is allowed on metered networks; roaming remains disabled.
        getSharedPreferences("workly_model_download_preferences", MODE_PRIVATE)
            .edit().putBoolean("allow_mobile_data", true).apply()
        action(true)
    }
    private fun refreshAll() { rows.forEach { it.refresh() }; refreshInlineAvatarCards(); refreshLinuxRuntimeCard(); handler.removeCallbacks(poll); handler.postDelayed(poll,1000L) }

    private fun refreshLinuxRuntimeCard() {
        val status = linuxRuntimeStatus ?: return
        val progress = linuxRuntimeProgress ?: return
        val action = linuxRuntimeAction ?: return
        val installed = runCatching { linuxRunner.isDebianInstalled() }.getOrDefault(false)
        when {
            linuxRuntimeInstalling -> {
                status.visibility = View.VISIBLE
                status.text = "Installing Debian ARM64 inside ChatWork…"
                progress.visibility = View.VISIBLE
                progress.isIndeterminate = true
                action.text = "Installing…"
                action.isEnabled = false
            }
            installed -> {
                status.visibility = View.GONE
                progress.visibility = View.GONE
                action.text = "Delete"
                action.isEnabled = true
                action.setOnClickListener { confirmDeleteLinuxRuntime() }
            }
            android.os.Build.VERSION.SDK_INT < 28 -> {
                status.visibility = View.VISIBLE
                status.text = "Requires Android 9 or later."
                progress.visibility = View.GONE
                action.text = "Not supported on this Android version"
                action.isEnabled = false
            }
            else -> {
                status.visibility = View.GONE
                progress.visibility = View.GONE
                action.text = "Download Model · size varies"
                action.isEnabled = true
                action.setOnClickListener { confirmLinuxDownload() }
            }
        }
    }

    private fun confirmDeleteLinuxRuntime() {
        if (linuxRuntimeInstalling) return
        AlertDialog.Builder(this)
            .setTitle("Delete Debian ARM64?")
            .setMessage("This removes the Debian environment and its Linux coding workspace. Other downloaded models and ChatWork settings stay untouched.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                ttsExecutor.execute {
                    val result = runCatching { linuxRunner.deleteDebian() }
                    runOnUiThread {
                        result.onSuccess {
                            linuxRuntimeProgress?.progress = 0
                            refreshLinuxRuntimeCard()
                            Toast.makeText(this, "Debian ARM64 deleted.", Toast.LENGTH_LONG).show()
                        }.onFailure {
                            Toast.makeText(this, it.message ?: "Could not delete Debian ARM64.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun confirmLinuxDownload() {
        if (linuxRuntimeInstalling) return
        if (runCatching { linuxRunner.isDebianInstalled() }.getOrDefault(false)) {
            refreshLinuxRuntimeCard()
            return
        }
        if (android.os.Build.VERSION.SDK_INT < 28) {
            Toast.makeText(this, "Embedded Linux requires Android 9 or later.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Download Debian ARM64?")
            .setMessage("ChatWork will install the Linux runtime into its private app storage. Internet and additional free storage are required. Mobile data charges may apply.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ -> installLinuxRuntime() }
            .show()
    }

    private fun installLinuxRuntime() {
        if (linuxRuntimeInstalling) return
        linuxRuntimeInstalling = true
        refreshLinuxRuntimeCard()
        statusToast("Debian download and installation started.")
        handler.removeCallbacks(poll)
        handler.post(poll)
        ttsExecutor.execute {
            val result = runCatching {
                linuxRunner.installDebian({ line ->
                    runOnUiThread {
                        val percent = Regex("\\b(\\d{1,3})%").find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        linuxRuntimeProgress?.let { bar ->
                            if (percent != null) {
                                bar.isIndeterminate = false
                                bar.progress = percent.coerceIn(0, 100)
                            }
                        }
                        linuxRuntimeStatus?.text = line.trim().takeLast(240).ifBlank { "Installing Debian ARM64…" }
                    }
                })
            }
            runOnUiThread {
                linuxRuntimeInstalling = false
                result.onSuccess {
                    linuxRuntimeStatus?.text = "Installed · Debian ARM64 verified. Go to AI Chat and describe your app, website or software."
                    Toast.makeText(this, "Linux environment installed.", Toast.LENGTH_LONG).show()
                }.onFailure {
                    linuxRuntimeStatus?.text = "Installation failed: ${it.message ?: it.javaClass.simpleName}"
                    linuxRuntimeProgress?.visibility = View.GONE
                    Toast.makeText(this, "Linux installation failed. You can retry.", Toast.LENGTH_LONG).show()
                }
                refreshLinuxRuntimeCard()
                handler.removeCallbacks(poll)
                handler.postDelayed(poll, 1000L)
            }
        }
    }
    private fun card(parent:LinearLayout,title:String,subtitle:String):LinearLayout {
        val stroke = if (dark) 0xFF34465F.toInt() else 0xFFDCE5F0.toInt()
        val c=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(16),dp(15),dp(16),dp(15))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), stroke)
            }
            elevation=dp(2).toFloat()
        }
        c.addView(label(title,16,primary,true))
        if (subtitle.isNotBlank()) {
            c.addView(label(subtitle,14,secondary,false).apply { setPadding(0,dp(5),0,dp(9)) })
        }
        parent.addView(c,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(12) })
        return c
    }
    private fun label(value:String,size:Int,color:Int,bold:Boolean)=TextView(this).apply { text=value;textSize=size.toFloat();setTextColor(color);if(bold)setTypeface(typeface,android.graphics.Typeface.BOLD);setPadding(0,dp(5),0,dp(5)) }
    override fun onResume() {
        super.onResume()
        val info = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        availableRam = info.availMem
        runCatching { qwenManager.removeLegacyModels() }
        refreshAll()
    }
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);ttsExecutor.shutdownNow();activeMossPlayer?.release();activeMossPlayer=null;super.onDestroy()}
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
}