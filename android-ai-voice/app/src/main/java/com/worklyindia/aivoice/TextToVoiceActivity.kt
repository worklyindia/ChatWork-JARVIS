package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Bundle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import android.content.res.Configuration
import android.media.MediaPlayer
import android.net.Uri

import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/** Simple offline text-to-speech workspace. Models are downloaded on demand. */
class TextToVoiceActivity : Activity() {
    private data class Language(val name: String, val code: String, val sample: String)
    private data class ModelChoice(val name: String, val id: String)

    private val manager by lazy { SpeechPackDownloadManager(this) }
    private val executor = Executors.newSingleThreadExecutor()
    private var dark = false
    private var currentOutput: File? = null
    private var player: MediaPlayer? = null
    @Volatile private var activeStreamTrack: android.media.AudioTrack? = null
    @Volatile private var activeStreamGate: CountDownLatch? = null
    @Volatile private var streamPlaybackStarted = false
    @Volatile private var streamPlaybackStopped = false
    private var resumeAfterGeneration = false
    private var previewPlaybackPositionMs = 0
    // Reuse the loaded Indic Tiny ONNX sessions for repeat conversions in this screen.
    private var cachedTinyEngine: IndicTinyTtsEngine? = null
    private var cachedTinyLanguage: String? = null
    private var cachedVitsEngine: SherpaVitsTtsEngine? = null
    private var cachedVitsPackId: String? = null
    private var cachedMithiEngine: MithiTtsEngine? = null
    @Volatile private var conversionRunning = false
    @Volatile private var playbackExplicitlyStopped = false
    @Volatile private var activityStopped = false
    private var speechLeaseHeld = false
    @Volatile private var apiVoiceFetchInFlight = false

    @Synchronized
    private fun ensureSpeechLease(modelId: String) {
        // Mithi must not compete with cached Tiny/VITS sessions from an earlier selection.
        if (modelId == "mithi") {
            releaseCachedEnginesOnly()
            // ONNX/eSpeak native allocations are released by close(); ask ART to reclaim
            // their Java-side wrappers before measuring the available device budget.
            System.runFinalization()
            System.gc()
            try { Thread.sleep(150L) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("Mithi loading was interrupted.")
            }
        }
        if (speechLeaseHeld) return
        val admitted = if (modelId == "mithi") JarvisRuntimeArbiter.acquireMithiSpeech(this)
            else JarvisRuntimeArbiter.acquireSpeech(this)
        if (!admitted && modelId == "mithi") {
            val p = JarvisRuntimeArbiter.profile(this)
            val reason = when {
                p.lowMemory -> "Android is reporting low memory."
                p.localLlmActive -> "Close the active local AI model first."
                p.embeddingSessionActive -> "Close the active semantic-memory model first."
                p.speechModelActive -> "Another speech model is still active. Close it and retry."
                p.ocrActive -> "Wait for screen OCR to finish."
                p.availableRamBytes < 384L * 1024L * 1024L -> "Only ${p.availableRamMb} MB RAM is currently free; Mithi needs 384 MB."
                else -> "Another local inference task is holding the shared model slot."
            }
            throw IllegalStateException("Mithi cannot start: $reason")
        }
        check(admitted) {
            "Local text-to-voice is paused by the available-memory budget. Close other local models and retry."
        }
        speechLeaseHeld = true
    }

    @Synchronized
    private fun releaseCachedEnginesOnly() {
        runCatching { cachedTinyEngine?.close() }
        cachedTinyEngine = null
        cachedTinyLanguage = null
        runCatching { cachedVitsEngine?.close() }
        cachedVitsEngine = null
        cachedVitsPackId = null
        runCatching { cachedMithiEngine?.close() }
        cachedMithiEngine = null
    }

    @Synchronized
    private fun releaseSpeechLeaseOnly() {
        if (speechLeaseHeld) {
            JarvisRuntimeArbiter.releaseSpeech()
            speechLeaseHeld = false
        }
    }

    @Synchronized
    private fun releaseCachedSpeechEngines() {
        releaseCachedEnginesOnly()
        releaseSpeechLeaseOnly()
    }
    private lateinit var modelSpinner: Spinner
    private lateinit var languageSpinner: Spinner
    private lateinit var voiceSpinner: Spinner
    private lateinit var modelStatus: TextView
    private lateinit var convertButton: Button
    private lateinit var conversionProgress: ProgressBar
    private lateinit var progressDetail: TextView
    private lateinit var progressPercent: TextView
    private lateinit var playButton: Button
    private lateinit var saveButton: Button
    private lateinit var stopButton: Button
    private lateinit var clearButton: Button
    private lateinit var textInput: EditText
    private val allModels = listOf(
        ModelChoice("Indic Tiny TTS", "indic"),
        ModelChoice("iTantra VITS · Sherpa-ONNX", "itantra"),
        ModelChoice("Supertonic V3 · 10 voices", "supertonic"),
        ModelChoice("Mithi v1 Edge · 10 voices · Offline CPU", "mithi"),
        ModelChoice("Mobile TTS · Phone voice", "mobiletts")
    )
    private var models: List<ModelChoice> = emptyList()
    private val languages = mapOf(
        "indic" to listOf(
            Language("Gujarati", "gu", "નમસ્તે! આ ગુજરાતી ટેક્સ્ટ ટુ વૉઇસ પરીક્ષણ છે."),
            Language("Hindi", "hi", "नमस्ते! यह इंडिक टाइनी हिंदी आवाज़ का परीक्षण है।"),
            Language("English", "en", "Hello! This is an Indic Tiny English voice test.")
        ),
        "supertonic" to listOf(
            Language("Hindi", "hi", "नमस्ते! यह Supertonic V3 हिंदी आवाज़ का परीक्षण है।"),
            Language("English", "en", "Hello! This is a Supertonic V3 English voice test.")
        ),
        "itantra" to listOf(
            Language("Gujarati", "gu", "નમસ્તે! આ iTantra ગુજરાતી અવાજની કસોટી છે."),
            Language("Hindi", "hi", "नमस्ते! यह iTantra हिंदी आवाज़ का परीक्षण है।"),
            Language("English", "en", "Hello! This is the iTantra English voice test.")
        ),
        "mobiletts" to listOf(
            Language("Hindi", "hi", "नमस्ते! यह आपके फोन की हिंदी आवाज़ का परीक्षण है।"),
            Language("Gujarati", "gu", "નમસ્તે! આ તમારા ફોનના ગુજરાતી અવાજની કસોટી છે."),
            Language("English", "en", "Hello! This is your phone built-in voice test.")
        ),
        "mithi" to listOf(
            Language("Hindi", "hi", "नमस्ते! यह Mithi v1 Edge हिंदी वॉइस चयन परीक्षण है।"),
            Language("Gujarati", "gu", "નમસ્તે! આ Mithi v1 Edge ગુજરાતી વૉઇસ પસંદગી પરીક્ષણ છે."),
            Language("English", "en", "Hello! This is the Mithi v1 Edge English voice selection test.")
        )
    )
    private val background get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = background
    private val primary get() = if (dark) 0xFFE8EEF7.toInt() else 0xFF142033.toInt()
    private val secondary get() = if (dark) 0xFFB5C1D1.toInt() else 0xFF65748B.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        // Use the same stable, always-visible system bars as the Workly India app.
        // The page and its ScrollView are laid out below the status bar, never behind it.
        ChatWorkTheme.applyWindow(this)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = background
        window.navigationBarColor = background
        models = downloadedModels()
        buildUi()
        updateModel()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(this@TextToVoiceActivity.background)
            // Insets are applied once by the decor view below.
        }
        // Compact single-row toolbar: back arrow and page title share one baseline.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(this@TextToVoiceActivity.background)
        }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(primary)
            contentDescription = "Back"
            background = null
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(10) })
        header.addView(TextView(this).apply {
            text = "Text To Voice"
            textSize = 18f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        page.addView(View(this).apply { setBackgroundColor(if (dark) 0xFF29384D.toInt() else 0x2234475E) }, LinearLayout.LayoutParams(-1, dp(1)))
        val scroll=ScrollView(this).apply { isFillViewport = true; clipToPadding = false; isVerticalScrollBarEnabled = false }
        val content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(18),dp(18),dp(36)) }
        scroll.addView(content)
        page.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        modelSpinner = Spinner(this).apply { adapter = modelAdapter(models.map { it.name }) }
        val selectedCloudId = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.TTS)?.id
        val cfgModel = JarvisSettingsStore.read(this).let { if (it.ttsEngine == "mobile") "mobiletts" else it.ttsModel }
        val selectedModelKey = selectedCloudId?.let { "api:" + it } ?: cfgModel
        val selectedModelIndex = models.indexOfFirst { it.id == selectedModelKey }
        if (selectedModelIndex >= 0) modelSpinner.setSelection(selectedModelIndex, false)
        languageSpinner = Spinner(this)
        voiceSpinner = Spinner(this)
        modelSpinner.onItemSelectedListener = selectionListener { updateModel() }
        languageSpinner.onItemSelectedListener = selectionListener { updateLanguage() }
        content.addView(label("MODEL SELECT",12,secondary,true))
        content.addView(modelSpinner, LinearLayout.LayoutParams(-1, dp(52)))
        content.addView(label("LANGUAGE SELECT",12,secondary,true))
        content.addView(languageSpinner, LinearLayout.LayoutParams(-1, dp(52)))
        content.addView(label("VOICE SELECT",12,secondary,true))
        content.addView(voiceSpinner, LinearLayout.LayoutParams(-1, dp(52)))
        modelStatus = label("Checking downloaded models…", 12, secondary, false)
        modelStatus.isClickable = true
        modelStatus.setOnClickListener { startActivity(Intent(this, SpeechDownloadsActivity::class.java)) }
        content.addView(modelStatus)
        content.addView(label("TEXT",12,secondary,true))
        textInput=EditText(this).apply {
            minLines=5; maxLines=10; gravity=Gravity.TOP; textSize=16f; hint="Type or paste text here"
            setPadding(dp(14),dp(14),dp(14),dp(14)); setTextColor(primary); setHintTextColor(secondary)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(surface)
                setStroke(dp(1), if (dark) 0xFF39475A.toInt() else 0xFFD6DDE7.toInt())
            }
            isVerticalScrollBarEnabled = true
            setOnFocusChangeListener { view, focused -> if (focused) scroll.postDelayed({ scrollFocusedEditor(scroll, view) }, 250L) }
        }
        content.addView(textInput,LinearLayout.LayoutParams(-1,dp(160)).apply { bottomMargin = dp(12) })
        attachImeAwareScroll(scroll, textInput)
        convertButton=Button(this).apply { text="Convert To Voice"; isAllCaps=false; setOnClickListener { convert() } }
        content.addView(JarvisUiStyle.styleButton(this, convertButton),LinearLayout.LayoutParams(-1,dp(52)).apply { bottomMargin = dp(8) })
        conversionProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            isIndeterminate = true
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (dark) 0xFF354255.toInt() else 0xFFDCE3EB.toInt())
            }
            progressDrawable = android.graphics.drawable.ClipDrawable(
                android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(if (dark) 0xFF8AB4F8.toInt() else 0xFF315F9D.toInt())
                },
                Gravity.START,
                android.graphics.drawable.ClipDrawable.HORIZONTAL
            )
            isIndeterminate = false
            minimumHeight = dp(10)
        }
        content.addView(LinearLayout(this).apply {
            // Inline progress uses the page's existing surface and spacing; no extra card.
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            tag = "tts-progress-panel"
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (dark) 0xFF171C24.toInt() else 0xFFF8FAFC.toInt())
                setStroke(dp(1), if (dark) 0xFF39475A.toInt() else 0xFFD6DDE7.toInt())
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(LinearLayout(this@TextToVoiceActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@TextToVoiceActivity).apply {
                    text = "PROCESSING"
                    textSize = 10f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(secondary)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                progressPercent = TextView(this@TextToVoiceActivity).apply {
                    text = "Working…"
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(primary)
                }
                addView(progressPercent)
            })
            progressDetail = TextView(this@TextToVoiceActivity).apply {
                text = "Preparing audio…"
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp(5), 0, dp(7))
            }
            addView(progressDetail)
            addView(conversionProgress, LinearLayout.LayoutParams(-1, dp(10)))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        val actions=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER; visibility=View.GONE }
        playButton=Button(this).apply { text="▶ Play"; isAllCaps=false; setOnClickListener { toggleOutputPlayback() } }
        stopButton=Button(this).apply { text="■ Stop"; isAllCaps=false; setOnClickListener { stopOutput() } }
        saveButton=Button(this).apply { text="Download"; isAllCaps=false; setOnClickListener { saveOutput() } }
        clearButton=Button(this).apply { text="Clear"; isAllCaps=false; setOnClickListener { clearOutput() } }
        actions.addView(playButton,LinearLayout.LayoutParams(0,dp(50),1f).apply { marginEnd = dp(4) })
        stopButton.visibility = View.GONE
        actions.addView(saveButton,LinearLayout.LayoutParams(0,dp(50),1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        actions.addView(clearButton,LinearLayout.LayoutParams(0,dp(50),1f).apply { marginStart = dp(4) })
        // Keep the playback/download row visually separated from the conversion controls.
        content.addView(actions, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(14)
            // Keep the normal spacing below the row; the extra gap belongs between the two buttons.
            bottomMargin = dp(16)
        })
        resultActions=actions
        saveButton.visibility = View.GONE
        clearButton.visibility = View.GONE
        modelSpinner.onItemSelectedListener=selectionListener { updateModel() }
        languageSpinner.onItemSelectedListener=selectionListener { updateLanguage() }
        setContentView(page)
    }

    override fun onResume() {
        super.onResume()
        if (::modelSpinner.isInitialized) refreshDownloadedModels()
    }

    private lateinit var resultActions: LinearLayout

    private fun packFor(model: String, language: String): SpeechModelCatalog.Pack = when (model) {
        "indic" -> SpeechModelCatalog.indicTinyTts(language)
        "itantra" -> SpeechModelCatalog.itantraVits(language)
        "supertonic" -> SpeechModelCatalog.supertonic3()
        "mithi" -> SpeechModelCatalog.mithiV1Edge()
        else -> error("Unknown text-to-voice model.")
    }

    private fun isPackReady(pack: SpeechModelCatalog.Pack): Boolean = runCatching {
        manager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE &&
            pack.files.all { file -> File(manager.modelDirectory(pack), file.relativePath).let { it.isFile && it.length() > 0L } }
    }.getOrDefault(false)

    private fun downloadedModels(): List<ModelChoice> {
        val cfg = JarvisSettingsStore.read(this)
        // Show every configured TTS API, even before its voice catalogue has been
        // fetched. Previously an API with zero saved voices was filtered out here,
        // so updateModel() could never run its automatic voice discovery.
        val configuredTtsApis = JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.TTS)
        configuredTtsApis.forEach { JarvisMediaResourceCatalog.ensureLegacyEntryResource(this, it) }
        val cloudModels = configuredTtsApis
            .filter { it.apiKey.isNotBlank() }
            .map { ModelChoice(it.provider.label + " · API", "api:" + it.id) }
        val localModels = allModels.filter { model ->
            // Keep Mithi discoverable before download; synthesis remains disabled until its pack is verified.
            model.id == "mobiletts" || model.id == "mithi" ||
                (languages[model.id] ?: emptyList()).any { language -> isPackReady(packFor(model.id, language.code)) }
        }
        return cloudModels + localModels
    }

    private fun refreshDownloadedModels() {
        if (!::modelSpinner.isInitialized || isFinishing) return
        val previous = models.getOrNull(modelSpinner.selectedItemPosition)?.id
        val available = downloadedModels()
        if (available.map { it.id } != models.map { it.id }) {
            models = available
            modelSpinner.adapter = modelAdapter(models.map { it.name })
            val index = models.indexOfFirst { it.id == previous }
            if (models.isNotEmpty()) modelSpinner.setSelection(if (index >= 0) index else 0)
            else {
                languageSpinner.adapter = adapter(emptyList<String>())
                voiceSpinner.adapter = adapter(emptyList<String>())
                modelStatus.text = "No downloaded text-to-voice model. Tap here to open Download Models."
                convertButton.isEnabled = false
            }
        }
        if (models.isNotEmpty()) updateModel()
    }

    private fun updateModel() {
        if (models.isEmpty()) return
        val key = models[modelSpinner.selectedItemPosition.coerceIn(models.indices)].id
        val cfg = JarvisSettingsStore.read(this)
        if (key == "mithi") {
            val choices = languages.getValue("mithi")
            languageSpinner.adapter = adapter(choices.map { it.name })
            val selectedLanguage = choices.indexOfFirst { it.code == cfg.primaryLanguage }
            if (selectedLanguage >= 0) languageSpinner.setSelection(selectedLanguage, false)
            voiceSpinner.adapter = adapter(listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant", "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi"))
            voiceSpinner.isEnabled = true
            val pack = SpeechModelCatalog.mithiV1Edge()
            val ready = isPackReady(pack)
            val tested = ready && manager.isModelTested(pack)
            modelStatus.text = when {
                !ready -> "Download the complete Mithi v1 Edge pack to enable offline synthesis."
                tested -> "Mithi v1 Edge tested · offline CPU · 24 kHz"
                else -> "Mithi pack downloaded · Generate & Play to verify native synthesis."
            }
            modelStatus.visibility = View.VISIBLE
            convertButton.isEnabled = ready
            JarvisUiStyle.styleButton(this, convertButton)
            return
        }
        if (key.startsWith("api:")) {
            val entry = JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.TTS).firstOrNull { it.id == key.removePrefix("api:") }
            JarvisMediaApiStore.select(this, JarvisMediaApiStore.Category.TTS, entry?.id)
            val languageChoices = languages.getValue("mobiletts")
            languageSpinner.adapter = adapter(languageChoices.map { it.name })
            val languageIndex = languageChoices.indexOfFirst { it.code == cfg.primaryLanguage }
            if (languageIndex >= 0) languageSpinner.setSelection(languageIndex)
            var voices = entry?.let { JarvisMediaResourceCatalog.selected(this, it.provider.id, JarvisMediaApiStore.Category.TTS) }.orEmpty()
            // API-backed models use the app's supported language list; do not let the
            // generic local-model language listener replace it with "Language unavailable".
            voiceSpinner.onItemSelectedListener = null
            voiceSpinner.adapter = adapter(if (voices.isEmpty()) listOf("No saved voices · Open API Manager") else voices.map { it.name + " · " + it.id })
            val savedDefault = entry?.let { JarvisMediaResourceCatalog.default(this, it.provider.id, JarvisMediaApiStore.Category.TTS)?.id }
            val defaultIndex = voices.indexOfFirst { it.id == savedDefault }.let { if (it >= 0) it else 0 }
            if (voices.isNotEmpty()) {
                voiceSpinner.setSelection(defaultIndex, false)
                if (savedDefault == null) JarvisMediaResourceCatalog.selectDefault(this, entry!!.provider.id, JarvisMediaApiStore.Category.TTS, voices.first().id)
                voiceSpinner.onItemSelectedListener = selectionListener {
                    val selectedVoice = voices.getOrNull(voiceSpinner.selectedItemPosition)
                    if (selectedVoice != null) JarvisMediaResourceCatalog.selectDefault(this, entry.provider.id, JarvisMediaApiStore.Category.TTS, selectedVoice.id)
                    convertButton.isEnabled = selectedVoice != null
                }
            } else {
                voiceSpinner.isEnabled = false
                modelStatus.text = "No saved voice IDs. Add or fetch voices in API Manager."
                modelStatus.visibility = View.VISIBLE
            }
            val canAutoFetch = entry != null && JarvisMediaResourceCatalog.supportsAutomatic(entry.provider.id)
            modelStatus.text = when {
                voices.isNotEmpty() -> ""
                canAutoFetch -> "Fetching ${entry!!.provider.label} voices/models…"
                else -> "No saved voices. Open API Manager and use Manual Add for this provider."
            }
            modelStatus.visibility = if (voices.isEmpty()) View.VISIBLE else View.GONE
            modelSpinner.isEnabled = true; languageSpinner.isEnabled = true; voiceSpinner.isEnabled = voices.isNotEmpty()
            convertButton.isEnabled = entry != null && voices.isNotEmpty()
            JarvisUiStyle.styleButton(this, convertButton)
            // Fetch every provider whose API Manager card advertises Automatic Fetch,
            // not just ElevenLabs. Manual-only providers remain available after Manual Add.
            if (canAutoFetch && voices.isEmpty() && !apiVoiceFetchInFlight) {
                apiVoiceFetchInFlight = true
                executor.execute {
                    val result = runCatching {
                        JarvisMediaResourceCatalog.fetch(this, entry!!, forceRefresh = false).also {
                            JarvisMediaResourceCatalog.mergeFetched(this, entry!!.provider.id, JarvisMediaApiStore.Category.TTS, it)
                        }
                    }
                    runOnUiThread {
                        apiVoiceFetchInFlight = false
                        if (!isFinishing && !isDestroyed) {
                            if (result.isSuccess) updateModel()
                            else {
                                modelStatus.text = "${entry!!.provider.label} voice fetch failed · ${result.exceptionOrNull()?.message ?: "Check API key"}"
                                modelStatus.visibility = View.VISIBLE
                                voiceSpinner.isEnabled = false
                                convertButton.isEnabled = false
                            }
                        }
                    }
                }
            }
            return
        }
        JarvisMediaApiStore.select(this, JarvisMediaApiStore.Category.TTS, null)
        val availableLanguages = if (key == "mobiletts") languages.getValue("mobiletts") else
            (languages[key] ?: emptyList()).filter { isPackReady(packFor(key, it.code)) }
        val list = availableLanguages.ifEmpty { languages[key] ?: emptyList() }
        languageSpinner.adapter = adapter(list.map { it.name })
        val configuredLanguage = list.indexOfFirst { it.code == cfg.primaryLanguage }
        if (configuredLanguage >= 0) languageSpinner.setSelection(configuredLanguage)
        modelSpinner.isEnabled = true
        languageSpinner.isEnabled = true
        voiceSpinner.isEnabled = true
        val configuredVoice = if (cfg.voiceGender == "male") 0 else 5
        if (key == "supertonic" && (voiceSpinner.adapter?.count ?: 0) > configuredVoice) voiceSpinner.setSelection(configuredVoice)
        if (key == "indic" && (voiceSpinner.adapter?.count ?: 0) > 1) voiceSpinner.setSelection(if (cfg.voiceGender == "male") 1 else 0)
        if (list.isEmpty()) {
            languageSpinner.adapter = adapter(listOf("Language unavailable"))
            voiceSpinner.adapter = adapter(listOf("Voice unavailable"))
            modelStatus.text = "No language is configured for this model."
            convertButton.isEnabled = false
            JarvisUiStyle.styleButton(this, convertButton)
            return
        }
        updateLanguage()
        currentOutput = null
        resumeAfterGeneration = false
        previewPlaybackPositionMs = 0
        resultActions.visibility = View.GONE
    }

    private fun updateLanguage() {
        if (models.isEmpty()) return
        val key = models[modelSpinner.selectedItemPosition.coerceIn(models.indices)].id
        if (key.startsWith("api:")) {
            val entry = JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.TTS)
                .firstOrNull { it.id == key.removePrefix("api:") }
            entry?.let { JarvisMediaResourceCatalog.ensureLegacyEntryResource(this, it) }
            val languageChoices = languages.getValue("mobiletts")
            val language = languageChoices.getOrNull(languageSpinner.selectedItemPosition)
                ?: languageChoices.first()
            val voices = entry?.let { JarvisMediaResourceCatalog.selected(this, it.provider.id, JarvisMediaApiStore.Category.TTS) }.orEmpty()
            // Do not replace the cloud provider's voice catalogue with the local
            // model voice list when the language spinner changes.
            voiceSpinner.adapter = adapter(if (voices.isEmpty()) listOf("No saved voices · Open API Manager") else voices.map { it.name + " · " + it.id })
            voiceSpinner.isEnabled = voices.isNotEmpty()
            convertButton.isEnabled = entry != null && voices.isNotEmpty()
            if (textInput.text.isNullOrBlank() || currentOutput == null) textInput.setText(language.sample)
            currentOutput = null
            if (::resultActions.isInitialized) resultActions.visibility = View.GONE
            modelStatus.text = if (voices.isEmpty()) "No saved voices. Fetch or add voices in API Manager." else ""
            modelStatus.visibility = if (voices.isEmpty()) View.VISIBLE else View.GONE
            JarvisUiStyle.styleButton(this, convertButton)
            return
        }
        val langs = if (key == "mobiletts") languages.getValue("mobiletts") else
            (languages[key] ?: emptyList()).filter { isPackReady(packFor(key, it.code)) }
                .ifEmpty { languages[key] ?: emptyList() }
        if (langs.isEmpty()) {
            languageSpinner.adapter = adapter(listOf("Language unavailable"))
            voiceSpinner.adapter = adapter(listOf("Voice unavailable"))
            return
        }
        val language = langs[languageSpinner.selectedItemPosition.coerceIn(langs.indices)]
        val voices = when (key) {
            "mithi" -> listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant", "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi")
            "indic" -> listOf("Female", "Male")
            "itantra" -> listOf("Default voice")
            "supertonic" -> listOf("M1 · Male", "M2 · Male", "M3 · Male", "M4 · Male", "M5 · Male", "F1 · Female", "F2 · Female", "F3 · Female", "F4 · Female", "F5 · Female")
            "mobiletts" -> listOf("Default phone voice")
            else -> emptyList()
        }
        voiceSpinner.adapter = adapter(voices)
        val savedVoice = getSharedPreferences("jarvis_voice_selection", MODE_PRIVATE).getString("tts_voice", null)
        val savedVoiceIndex = voices.indexOfFirst { it == savedVoice }
        if (savedVoiceIndex >= 0) voiceSpinner.setSelection(savedVoiceIndex)
        if (textInput.text.isNullOrBlank() || currentOutput == null) textInput.setText(language.sample)
        currentOutput = null
        if (::resultActions.isInitialized) resultActions.visibility = View.GONE
        updateStatusOnly()
    }

    private fun selectedPack(): SpeechModelCatalog.Pack {
        check(models.isNotEmpty()) { "No downloaded text-to-voice model is available." }
        val key = models[modelSpinner.selectedItemPosition.coerceIn(models.indices)].id
        val langs = (languages[key] ?: emptyList()).filter { isPackReady(packFor(key, it.code)) }
        check(langs.isNotEmpty()) { "No downloaded language is available for this model." }
        val language = langs[languageSpinner.selectedItemPosition.coerceIn(langs.indices)]
        return packFor(key, language.code)
    }

    private fun updateStatusOnly() {
        if (!::modelStatus.isInitialized) return
        val selectedModel = models.getOrNull(modelSpinner.selectedItemPosition)?.id
        if (selectedModel?.startsWith("api:") == true) {
            val entry = JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.TTS)
                .firstOrNull { it.id == selectedModel.removePrefix("api:") }
            entry?.let { JarvisMediaResourceCatalog.ensureLegacyEntryResource(this, it) }
            val voices = entry?.let { JarvisMediaResourceCatalog.selected(this, it.provider.id, JarvisMediaApiStore.Category.TTS) }.orEmpty()
            val ready = entry != null && voices.isNotEmpty()
            modelStatus.text = if (ready) "" else "No saved voices. Fetch or add voices in API Manager."
            modelStatus.visibility = if (ready) View.GONE else View.VISIBLE
            modelStatus.isClickable = !ready
            convertButton.isEnabled = ready
            JarvisUiStyle.styleButton(this, convertButton)
            return
        }
        val ready = selectedModel == "mobiletts" || runCatching { isPackReady(selectedPack()) }.getOrDefault(false)
        val showStatus = !ready
        modelStatus.text = if (showStatus) "No downloaded model selected. Tap here to manage speech models." else ""
        modelStatus.visibility = if (showStatus) View.VISIBLE else View.GONE
        modelStatus.isClickable = showStatus
        convertButton.isEnabled = ready
        JarvisUiStyle.styleButton(this, convertButton)
    }

    private fun startSpeechInput() {
        if (models.isEmpty()) { startActivity(Intent(this, SpeechDownloadsActivity::class.java)); return }
        val modelId = models[modelSpinner.selectedItemPosition].id
        val language = (if (modelId == "mobiletts") languages.getValue("mobiletts") else
            (languages[modelId] ?: emptyList()).filter { isPackReady(packFor(modelId, it.code)) })
            .getOrNull(languageSpinner.selectedItemPosition)?.code ?: "en"
        val locale = when (language) {
            "hi" -> "hi-IN"
            "gu" -> "gu-IN"
            "en", "en-US" -> "en-US"
            else -> language
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak the text you want to convert to voice")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            startActivityForResult(intent, REQUEST_SPEECH_INPUT)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Speech input service is not available on this phone.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Use Activity Result API in a future cleanup")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SPEECH_INPUT && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                val existing = textInput.text.toString().trim()
                textInput.setText(if (existing.isBlank()) spoken else "$existing $spoken")
                textInput.setSelection(textInput.text.length)
            } else {
                Toast.makeText(this, "No speech was recognized. Please try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showTtsProgress(detail: String, percent: Int? = null) {
        val panel = (conversionProgress.parent as? LinearLayout)
        panel?.visibility = View.VISIBLE
        setSelectionLocked(true)
        conversionProgress.visibility = View.VISIBLE
        progressDetail.text = detail
        progressPercent.text = percent?.coerceIn(0, 100)?.let { "$it%" } ?: "Working…"
        conversionProgress.isIndeterminate = percent == null
        conversionProgress.progress = if (percent == null) 0 else maxOf(1, percent.coerceIn(0, 100))
        if (percent == null) progressPercent.text = "Preparing…"
        else if (percent == 0) progressPercent.text = "Starting…"
        modelStatus.visibility = View.GONE
    }

    private fun hideTtsProgress() {
        (conversionProgress.parent as? LinearLayout)?.visibility = View.GONE
        setSelectionLocked(false)
        conversionProgress.progress = 0
        conversionProgress.isIndeterminate = false
    }

    private fun showAudioPreview(file: File) {
        val ready = file.isFile && file.length() > 44L
        if (!ready) return
        currentOutput = file
        playButton.isEnabled = true
        saveButton.isEnabled = false
        saveButton.visibility = View.GONE
        clearButton.visibility = View.GONE
        stopButton.visibility = View.GONE
        stopButton.isEnabled = false
        playButton.visibility = View.VISIBLE
        if (player?.isPlaying != true) playButton.text = "▶ Play"
        resultActions.visibility = View.VISIBLE
    }

    private fun showAudioReady(file: File) {
        streamPlaybackStopped = false
        streamPlaybackStarted = false
        val ready = file.isFile && file.length() > 44L
        if (ready) currentOutput = file
        playButton.isEnabled = ready
        saveButton.isEnabled = ready
        saveButton.visibility = if (ready) View.VISIBLE else View.GONE
        clearButton.visibility = if (ready) View.VISIBLE else View.GONE
        clearButton.isEnabled = ready
        playButton.isEnabled = ready
        stopButton.visibility = View.GONE
        stopButton.isEnabled = false
        playButton.visibility = if (ready) View.VISIBLE else View.GONE
        resultActions.visibility = if (ready) View.VISIBLE else View.GONE
        playButton.text = "▶ Play"
        playButton.textSize = 12f
        saveButton.textSize = 12f
        clearButton.textSize = 12f
    }

    private fun convert() {
        val text=textInput.text.toString().trim()
        if(text.isBlank()) { textInput.error="Enter text to convert"; return }
        // Never leave a previous audio/Play action available while a new conversion runs.
        currentOutput = null
        conversionRunning = true
        playbackExplicitlyStopped = false
        resumeAfterGeneration = false
        previewPlaybackPositionMs = 0
        resultActions.visibility = View.GONE
        playButton.isEnabled = false
        playButton.textSize = 14f
        saveButton.textSize = 14f
        clearButton.textSize = 14f
        stopButton.visibility = View.VISIBLE
        stopButton.isEnabled = false
        saveButton.isEnabled = false
        saveButton.visibility = View.GONE
        clearButton.visibility = View.GONE
        hideTtsProgress()
        modelStatus.visibility = View.GONE
        val selectedModelKey = models.getOrNull(modelSpinner.selectedItemPosition)?.id.orEmpty()
        val selectedApiId = selectedModelKey.removePrefix("api:").takeIf { selectedModelKey.startsWith("api:") }
        val selectedApi = selectedApiId?.let { id -> JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.TTS).firstOrNull { it.id == id } }
        val selectedVoice = selectedApi?.let { entry ->
            JarvisMediaResourceCatalog.selected(this, entry.provider.id, JarvisMediaApiStore.Category.TTS)
                .getOrNull(voiceSpinner.selectedItemPosition)
        }
        val cloudEntry = selectedApi?.let { entry -> selectedVoice?.let { entry.copy(resourceId = it.id, resourceName = it.name) } }
        if (cloudEntry != null) {
            conversionRunning = true
            val selectedModel = models.getOrNull(modelSpinner.selectedItemPosition)?.id
            val language = if (selectedModel == null || selectedModel.startsWith("api:") || selectedModel == "mobiletts") {
                languages.getValue("mobiletts").getOrNull(languageSpinner.selectedItemPosition)?.code
            } else {
                selectedModel?.let { key -> (languages[key] ?: emptyList()).filter { isPackReady(packFor(key, it.code)) }
                    .getOrNull(languageSpinner.selectedItemPosition)?.code }
            } ?: JarvisSettingsStore.read(this).primaryLanguage
            convertButton.isEnabled = false
            convertButton.text = "Generating…"
            showTtsProgress("Connecting to ${cloudEntry.provider.label} · preparing speech chunks")
            executor.execute {
                try {
                    val requested = File(cacheDir, "cloud_voice_${System.currentTimeMillis()}.wav")
                    val generated = JarvisCloudSpeechClient.synthesize(
                        this, cloudEntry, text, language, requested,
                        onProgress = { done, total ->
                            runOnUiThread { if (!isFinishing && !isDestroyed) showTtsProgress("Cloud synthesis · $done of $total text sections completed", (done * 100 / total).coerceIn(0, 100)) }
                        },
                        onFirstAudioReady = { preview ->
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    showAudioPreview(preview)
                                }
                            }
                        }
                    )
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            currentOutput = generated
                            showAudioReady(generated)
                            resumePlaybackOnFinalOutput()
                            conversionRunning = false
                            hideTtsProgress()
                            modelStatus.visibility = View.GONE
                            convertButton.text = "Convert To Voice"
                            convertButton.isEnabled = true
                        }
                    }
                } catch (error: Throwable) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            conversionRunning = false
                            resumeAfterGeneration = false
                            hideTtsProgress()
                            modelStatus.text = "Failed · ${error.message ?: error.javaClass.simpleName}"
                            convertButton.text = "Convert To Voice"
                            convertButton.isEnabled = true
                        }
                    }
                }
            }
            return
        }
        val model = models.getOrNull(modelSpinner.selectedItemPosition)?.id ?: run { modelStatus.text = "Select a text-to-voice model."; return }
        if (model == "mobiletts") {
            conversionRunning = true
            val mobileLanguages = languages.getValue("mobiletts")
            val language = mobileLanguages[languageSpinner.selectedItemPosition.coerceIn(0, mobileLanguages.lastIndex)]
            convertButton.isEnabled = false
            convertButton.text = "Converting…"
            showTtsProgress("Phone voice · preparing text for synthesis")
            executor.execute {
                try {
                    val output = File(cacheDir, "text_to_voice_" + System.currentTimeMillis() + ".wav")
                    synthesizeWithSystemVoice(text, language.code, output) { percent ->
                        runOnUiThread { if (!isFinishing && !isDestroyed) showTtsProgress("Generating audio · $percent%", percent) }
                    }
                    runOnUiThread {
                        if (!isFinishing) {
                            currentOutput = output
                            showAudioReady(output)
                            resumePlaybackOnFinalOutput()
                            conversionRunning = false
                            hideTtsProgress()
                            modelStatus.visibility = View.GONE
                            convertButton.text = "Convert To Voice"
                            convertButton.isEnabled = true
                        }
                    }
                } catch (error: Throwable) {
                    runOnUiThread {
                        if (!isFinishing) {
                            conversionRunning = false
                            resumeAfterGeneration = false
                            hideTtsProgress()
                            modelStatus.text = "Failed · " + (error.message ?: error.javaClass.simpleName)
                            convertButton.text = "Convert To Voice"
                            convertButton.isEnabled = true
                        }
                    }
                }
            }
            return
        }
        val pack = runCatching { selectedPack() }.getOrElse { modelStatus.text = it.message; return }
        if(!isPackReady(pack)) { updateStatusOnly(); return }
        val language=(languages[model] ?: emptyList()).filter { isPackReady(packFor(model, it.code)) }[languageSpinner.selectedItemPosition]
        val voice=voiceSpinner.selectedItem?.toString().orEmpty()
        convertButton.isEnabled=false
        convertButton.text="Converting…"
        showTtsProgress("Preparing ${models.getOrNull(modelSpinner.selectedItemPosition)?.name ?: "offline voice"} · loading speech model")
        executor.execute {
            conversionRunning = true
            try {
                ensureSpeechLease(model)
                val conversionStartedAt = SystemClock.elapsedRealtime()
                val output=File(cacheDir,"text_to_voice_${System.currentTimeMillis()}.wav")
                when(model) {
                    "indic" -> {
                        runCatching { cachedMithiEngine?.close() }
                        cachedMithiEngine = null
                        runCatching { cachedVitsEngine?.close() }
                        cachedVitsEngine = null
                        cachedVitsPackId = null
                        try {
                            val engine = if (cachedTinyLanguage == language.code && cachedTinyEngine != null) {
                                cachedTinyEngine!!
                            } else {
                                cachedTinyEngine?.close()
                                cachedTinyEngine = null
                                cachedTinyLanguage = null
                                IndicTinyTtsEngine.create(this, language.code).also {
                                    cachedTinyEngine = it
                                    cachedTinyLanguage = language.code
                                }
                            }
                            engine.synthesizeToWav(text, output, if (voice.startsWith("Male")) "male" else "female", onProgress = { done, total ->
                                runOnUiThread { if (!isFinishing) { showTtsProgress("Generating audio · $done of $total parts completed", (done * 100 / total).coerceIn(0, 100)) } }
                            })
                        } catch (error: Throwable) {
                            throw IllegalStateException("Selected Indic Tiny TTS failed; no alternate voice will be used: " +
                                (error.message ?: error.javaClass.simpleName), error)
                        }
                    }
                    "itantra" -> {
                        runCatching { cachedMithiEngine?.close() }
                        cachedMithiEngine = null
                        runCatching { cachedTinyEngine?.close() }
                        cachedTinyEngine = null
                        cachedTinyLanguage = null
                        val packId = pack.id
                        val engine = if (cachedVitsPackId == packId && cachedVitsEngine != null) {
                            cachedVitsEngine!!
                        } else {
                            cachedVitsEngine?.close()
                            SherpaVitsTtsEngine.create(this, pack).also {
                                cachedVitsEngine = it
                                cachedVitsPackId = packId
                            }
                        }
                        engine.synthesizeToWav(text, output) { done, total ->
                            runOnUiThread { if (!isFinishing && !isDestroyed) { val percent = (done * 100 / total).coerceIn(0, 100); showTtsProgress("Generating audio · $done of $total parts completed", percent) } }
                        }
                    }

                    "mithi" -> {
                        runCatching { cachedTinyEngine?.close() }
                        cachedTinyEngine = null
                        cachedTinyLanguage = null
                        runCatching { cachedVitsEngine?.close() }
                        cachedVitsEngine = null
                        cachedVitsPackId = null
                        val speaker = voice.lowercase(Locale.ROOT).substringBefore(" ·")
                        val voiceId = "mithi:" + language.code + ":" + speaker
                        val engine = cachedMithiEngine ?: MithiTtsEngine.create(this).also { cachedMithiEngine = it }
                        val minBuffer = android.media.AudioTrack.getMinBufferSize(
                            24000,
                            android.media.AudioFormat.CHANNEL_OUT_MONO,
                            android.media.AudioFormat.ENCODING_PCM_16BIT
                        ).coerceAtLeast(4096)
                        val streamPlayer = android.media.AudioTrack.Builder()
                            .setAudioAttributes(
                                android.media.AudioAttributes.Builder()
                                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            .setAudioFormat(
                                android.media.AudioFormat.Builder()
                                    .setSampleRate(24000)
                                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                                    .build()
                            )
                            .setBufferSizeInBytes(minBuffer * 2)
                            .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                            .build()
                        activeStreamTrack = streamPlayer
                        activeStreamGate = null
                        streamPlaybackStarted = false
                        streamPlaybackStopped = false
                        var firstAudioChunk = true
                        var totalFrames = 0L
                        try {
                            engine.synthesizeToWav(text, voiceId, output, onAudioChunk = { samples ->
                                if (firstAudioChunk) {
                                    firstAudioChunk = false
                                    val gate = CountDownLatch(1)
                                    activeStreamGate = gate
                                    runOnUiThread {
                                        if (!isFinishing && !isDestroyed) {
                                            showAudioPreview(output)
                                            modelStatus.text = "Audio part ready · tap Play to listen."
                                        }
                                    }
                                    while (!isFinishing && !streamPlaybackStarted && !streamPlaybackStopped) {
                                        gate.await(250L, TimeUnit.MILLISECONDS)
                                    }
                                    if (!streamPlaybackStarted || streamPlaybackStopped) return@synthesizeToWav
                                }
                                if (streamPlaybackStarted && !streamPlaybackStopped) {
                                    if (streamPlayer.playState != android.media.AudioTrack.PLAYSTATE_PLAYING) streamPlayer.play()
                                    val pcm = ShortArray(samples.size) { index ->
                                        (samples[index].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                    }
                                    var offset = 0
                                    while (offset < pcm.size && !streamPlaybackStopped) {
                                        val written = streamPlayer.write(pcm, offset, pcm.size - offset, android.media.AudioTrack.WRITE_BLOCKING)
                                        check(written > 0 || streamPlaybackStopped) { "Live audio playback stopped unexpectedly." }
                                        if (written > 0) offset += written
                                    }
                                    totalFrames += samples.size
                                }
                            })
                            if (streamPlaybackStarted && !streamPlaybackStopped) {
                                while (streamPlayer.playState == android.media.AudioTrack.PLAYSTATE_PLAYING &&
                                    streamPlayer.playbackHeadPosition.toLong() < totalFrames && !streamPlaybackStopped) Thread.sleep(25L)
                            }
                        } finally {
                            activeStreamGate?.countDown()
                            activeStreamGate = null
                            if (activeStreamTrack === streamPlayer) activeStreamTrack = null
                            runCatching { if (streamPlayer.playState != android.media.AudioTrack.PLAYSTATE_STOPPED) streamPlayer.stop() }
                            streamPlayer.release()
                        }
                        // A real user-requested offline synthesis is the readiness check; no separate Download Models test button.
                        SpeechPackDownloadManager(this).markModelTested(pack, true)
                    }
                    "supertonic" -> {
                        runCatching { cachedMithiEngine?.close() }
                        cachedMithiEngine = null
                        releaseCachedEnginesOnly()
                        if (language.code == "gu") {
                            val engine = SherpaVitsTtsEngine.create(this, pack)
                            try {
                                engine.synthesizeToWav(text, output) { done, total ->
                                    runOnUiThread { if (!isFinishing && !isDestroyed) { val percent = (done * 100 / total).coerceIn(0, 100); showTtsProgress("Generating audio · $done of $total parts completed", percent) } }
                                }
                            } finally { engine.close() }
                        } else {
                            val voiceId = voice.substringBefore(" ·")
                            val modelDirectory = manager.modelDirectory(pack)
                            SupertonicTtsEngine(modelDirectory, File(modelDirectory, "voice_styles/$voiceId.json")).use { engine ->
                                engine.synthesizeToWav(
                                    text, language.code, voiceId, output,
                                    onProgress = { done, total ->
                                        runOnUiThread {
                                            if (!isFinishing && !isDestroyed) {
                                                showTtsProgress("Generating audio · $done of $total parts completed", (done * 100 / total).coerceIn(0, 100))
                                            }
                                        }
                                    },
                                    onFirstAudioReady = { preview ->
                                        runOnUiThread {
                                            if (!isFinishing && !isDestroyed) {
                                                showAudioPreview(preview)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                if (model == "supertonic") releaseSpeechLeaseOnly()
                check(output.isFile && output.length()>44L) { "Audio file was not generated." }
                ModelUsageTracker.record(
                    this,
                    pack.id,
                    pack.title,
                    "tts",
                    "App",
                    conversionStartedAt,
                    text.length,
                    output.length()
                )
                runOnUiThread {
                    currentOutput=output
                    hideTtsProgress()
                    convertButton.isEnabled=true
                    convertButton.text="Convert To Voice"
                    modelStatus.visibility = View.GONE
                    showAudioReady(output)
                }
            } catch(error:Throwable) {
                resumeAfterGeneration = false
                releaseCachedSpeechEngines()
                android.util.Log.e("ChatWorkTTS", "Voice conversion failed for model=$model language=${language.code}", error)
                val details = generateSequence(error as Throwable?) { it.cause }
                    .map { "${it.javaClass.simpleName}: ${it.message ?: "No error message"}" }
                    .take(5)
                    .joinToString("\nCaused by: ")
                runOnUiThread {
                    hideTtsProgress()
                    convertButton.isEnabled=true
                    convertButton.text="Convert To Voice"
                    modelStatus.text="Conversion failed · see error details"
                    AlertDialog.Builder(this)
                        .setTitle("Audio generation failed")
                        .setMessage(details)
                        .setPositiveButton("OK", null)
                        .show()
                }
            } finally {
                conversionRunning = false
                if (activityStopped) releaseCachedSpeechEngines()
            }
        }
    }

    /**
     * Safe fallback when the shared memory arbiter blocks an ONNX TTS load.
     * This uses Android's installed speech engine and never bypasses the model budget.
     */
    private fun synthesizeWithSystemVoice(text: String, language: String, output: File, onProgress: (Int) -> Unit = {}) {
        val initialized = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val initStatus = AtomicInteger(Int.MIN_VALUE)
        val failure = AtomicReference<String?>(null)
        val utteranceId = "chatwork-tts-${SystemClock.elapsedRealtime()}"
        var tts: TextToSpeech? = null
        try {
            tts = TextToSpeech(applicationContext) { status ->
                initStatus.set(status)
                initialized.countDown()
            }
            check(initialized.await(15, TimeUnit.SECONDS)) { "Android phone voice initialization timed out." }
            check(initStatus.get() == TextToSpeech.SUCCESS) { "Android phone voice is unavailable." }
            val locale = when (language) {
                "hi" -> Locale.forLanguageTag("hi-IN")
                "gu" -> Locale.forLanguageTag("gu-IN")
                else -> Locale.forLanguageTag("en-IN")
            }
            val availability = tts.setLanguage(locale)
            check(availability >= TextToSpeech.LANG_AVAILABLE) {
                "This phone does not have a downloaded voice for ${locale.displayName}. Install its voice in Android Text-to-Speech settings."
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                    if (id == utteranceId && text.isNotEmpty()) onProgress((end * 100 / text.length).coerceIn(1, 99))
                }
                override fun onDone(id: String?) { if (id == utteranceId) { onProgress(100); finished.countDown() } }
                @Deprecated("Deprecated in Android")
                override fun onError(id: String?) {
                    if (id == utteranceId) {
                        failure.set("Android phone voice could not generate the audio.")
                        finished.countDown()
                    }
                }
                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId) {
                        failure.set("Android phone voice failed (code $errorCode).")
                        finished.countDown()
                    }
                }
            })
            output.delete()
            val result = tts.synthesizeToFile(text, Bundle(), output, utteranceId)
            check(result == TextToSpeech.SUCCESS) { "Android phone voice rejected the audio request." }
            check(finished.await(60, TimeUnit.SECONDS)) { "Android phone voice generation timed out." }
            failure.get()?.let { throw IllegalStateException(it) }
            check(output.isFile && output.length() > 44L) { "Android phone voice did not create an audio file." }
        } finally {
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
        }
    }

    private fun toggleOutputPlayback() {
        val streamingNow = activeStreamTrack?.playState == android.media.AudioTrack.PLAYSTATE_PLAYING
        if (player?.isPlaying == true || streamingNow) {
            // Stop playback only; the background conversion continues uninterrupted.
            playbackExplicitlyStopped = true
            resumeAfterGeneration = false
            stopOutput()
        } else {
            playbackExplicitlyStopped = false
            playOutput()
        }
    }

    private fun playOutput(startAtMs: Int = 0) {
        val streaming = activeStreamTrack
        if (streaming != null && conversionRunning) {
            if (streamPlaybackStopped) return
            streamPlaybackStarted = true
            if (streaming.playState != android.media.AudioTrack.PLAYSTATE_PLAYING) streaming.play()
            playButton.text = "Ⅱ Stop"
            activeStreamGate?.countDown()
            return
        }
        val file = currentOutput?.takeIf { it.isFile && it.length() > 44L } ?: return
        runCatching {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { completed ->
                    val endedAt = completed.duration.coerceAtLeast(0)
                    completed.release()
                    player = null
                    if (conversionRunning) {
                        previewPlaybackPositionMs = endedAt
                        resumeAfterGeneration = true
                    } else playButton.text = "▶ Play"
                }
                setOnPreparedListener { prepared ->
                    if (startAtMs > 0) prepared.seekTo(startAtMs.coerceAtMost(prepared.duration))
                    prepared.start()
                    playButton.text = "Ⅱ Stop"
                }
                prepareAsync()
            }
        }.onFailure {
            player = null
            playButton.text = "▶ Play"
            Toast.makeText(this, it.message ?: "Audio playback failed.", Toast.LENGTH_LONG).show()
        }
    }

    private fun resumePlaybackOnFinalOutput() {
        val activePreview = player?.takeIf { runCatching { it.isPlaying }.getOrDefault(false) }
        val shouldContinue = activePreview != null || resumeAfterGeneration
        if (!shouldContinue) return
        val position = if (activePreview != null) runCatching { activePreview.currentPosition }.getOrDefault(0)
            else previewPlaybackPositionMs
        resumeAfterGeneration = false
        previewPlaybackPositionMs = 0
        stopOutput()
        playOutput(position)
    }

    private fun stopOutput() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        activeStreamTrack?.let { track ->
            streamPlaybackStopped = true
            activeStreamGate?.countDown()
            runCatching { if (track.playState != android.media.AudioTrack.PLAYSTATE_STOPPED) track.stop() }
            if (conversionRunning) playButton.isEnabled = false
        }
        playButton.text = "▶ Play"
    }

    private fun clearOutput() {
        stopOutput()
        currentOutput?.let { runCatching { it.delete() } }
        currentOutput = null
        resultActions.visibility = View.GONE
        playButton.isEnabled = false
        saveButton.isEnabled = false
        clearButton.isEnabled = false
    }

    private fun setSelectionLocked(locked: Boolean) {
        if (::modelSpinner.isInitialized) modelSpinner.isEnabled = !locked
        if (::languageSpinner.isInitialized) languageSpinner.isEnabled = !locked
        if (::voiceSpinner.isInitialized) voiceSpinner.isEnabled = !locked
    }

    private fun saveOutput() {
        val file = currentOutput?.takeIf { it.isFile && it.length() > 44L } ?: return
        try {
            val values=ContentValues().apply {
                val extension = file.extension.ifBlank { "wav" }
                put(MediaStore.MediaColumns.DISPLAY_NAME,"ChatWork_TTS_${System.currentTimeMillis()}.$extension")
                put(MediaStore.MediaColumns.MIME_TYPE, if (extension.equals("mp3", true)) "audio/mpeg" else "audio/wav")
                if(android.os.Build.VERSION.SDK_INT>=29) put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/ChatWork")
            }
            val resolver=contentResolver
            val collection=if(android.os.Build.VERSION.SDK_INT>=29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val uri=resolver.insert(collection,values) ?: throw IllegalStateException("Could not create a file in Downloads.")
            resolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } } ?: throw IllegalStateException("Could not write audio file.")
            Toast.makeText(this,"Audio saved to Downloads/ChatWork.",Toast.LENGTH_LONG).show()
        } catch(error:Throwable) {
            Toast.makeText(this,error.message ?: "Audio download failed.",Toast.LENGTH_LONG).show()
        }
    }

    private fun modelAdapter(items: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val selected = super.getView(position, convertView, parent) as TextView
                selected.text = ""
                selected.contentDescription = items.getOrNull(position)?.let { "Selected model: " + it }.orEmpty()
                return selected
            }
            override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup?): View =
                super.getDropDownView(position, convertView, parent)
        }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

    private fun <T> adapter(items: List<T>): ArrayAdapter<T> = ArrayAdapter(this,android.R.layout.simple_spinner_item,items).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    private fun label(value:String,size:Int,color:Int,bold:Boolean)=TextView(this).apply { text=value; textSize=size.toFloat(); setTextColor(color); if(bold) setTypeface(typeface,android.graphics.Typeface.BOLD); setPadding(0,dp(12),0,dp(5)) }
    /** Keep the focused editor above the IME while allowing the page to scroll. */
    private fun scrollFocusedEditor(scroll: ScrollView, editor: View) {
        if (!editor.isShown || !editor.hasFocus()) return
        val frame = android.graphics.Rect()
        window.decorView.getWindowVisibleDisplayFrame(frame)
        val rect = android.graphics.Rect()
        editor.getGlobalVisibleRect(rect)
        val bottom = frame.bottom - dp(18)
        if (rect.bottom > bottom) scroll.smoothScrollBy(0, rect.bottom - bottom)
    }

    private fun attachImeAwareScroll(scroll: ScrollView, editor: View) {
        scroll.clipToPadding = false
        scroll.viewTreeObserver.addOnGlobalLayoutListener {
            if (!editor.hasFocus() || isFinishing || isDestroyed) return@addOnGlobalLayoutListener
            val frame = android.graphics.Rect()
            window.decorView.getWindowVisibleDisplayFrame(frame)
            val imeHeight = (resources.displayMetrics.heightPixels - frame.bottom).coerceAtLeast(0)
            val extra = if (imeHeight > dp(120)) imeHeight + dp(24) else dp(24)
            if (scroll.paddingBottom != extra) scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, extra)
            scroll.post { if (editor.hasFocus()) scrollFocusedEditor(scroll, editor) }
        }
    }

    private fun fieldParams() = LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) }

    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()

    companion object { private const val REQUEST_SPEECH_INPUT = 1401 }
    private fun selectionListener(action:()->Unit)=object: android.widget.AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent:android.widget.AdapterView<*>?)=Unit
        override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long) { action() }
    }
    override fun onStart() { super.onStart(); activityStopped = false }
    override fun onStop() {
        activityStopped = true
        if (!conversionRunning) releaseCachedSpeechEngines()
        super.onStop()
    }
    override fun onDestroy() {
        activityStopped = true
        activeStreamGate?.countDown()
        activeStreamTrack?.let { track ->
            runCatching { if (track.playState != android.media.AudioTrack.PLAYSTATE_STOPPED) track.stop() }
        }
        activeStreamGate?.countDown()
        activeStreamTrack = null
        player?.release()
        player = null
        executor.shutdownNow()
        if (!conversionRunning) releaseCachedSpeechEngines()
        super.onDestroy()
    }
}
