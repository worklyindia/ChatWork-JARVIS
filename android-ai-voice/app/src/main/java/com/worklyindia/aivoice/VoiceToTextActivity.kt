package com.worklyindia.aivoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.MediaPlayer
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/** On-device audio-file transcription using the same downloaded IndicConformer packs as Download Models. */
class VoiceToTextActivity : Activity() {
    private data class Choice(val label: String, val value: String) { override fun toString() = label }
    private val worker = Executors.newSingleThreadExecutor()
    private val speechManager by lazy { SpeechPackDownloadManager(this) }
    private var dark = false
    private var selectedAudio: Uri? = null
    private lateinit var modelSpinner: Spinner
    private lateinit var languageSpinner: Spinner
    private lateinit var fileName: TextView
    private var audioPlayer: MediaPlayer? = null
    private lateinit var audioControls: LinearLayout
    private lateinit var status: TextView
    private lateinit var conversionProgress: ProgressBar
    private lateinit var progressDetail: TextView
    private lateinit var progressPercent: TextView
    private lateinit var convertButton: Button
    private lateinit var resultText: android.widget.EditText
    @Volatile private var conversionInProgress = false
    private lateinit var copyButton: Button
    @Volatile private var recording = false
    @Volatile private var activeRecorder: AudioRecord? = null
    private val allModels = listOf(Choice("AI4Bharat IndicConformer INT8", "indicconformer"), Choice("Shruti · Offline", "shruti"))
    private var models: List<Choice> = emptyList()
    private val supportedLanguages = listOf(
        "gu" to "Gujarati",
        "hi" to "Hindi",
        "en" to "English"
    ).map { Choice(it.second, it.first) }
    private var languages: List<Choice> = supportedLanguages
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = bg
    private val ink get() = if (dark) 0xFFE8EEF7.toInt() else 0xFF142033.toInt()
    private val muted get() = if (dark) 0xFFB5C1D1.toInt() else 0xFF65748B.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        ChatWorkTheme.applyWindow(this)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        models = downloadedModels()
        languages = downloadedLanguages()
        buildUi()
        modelSpinner.isEnabled = true
        languageSpinner.isEnabled = true
        refreshModelStatus()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 34f; gravity = Gravity.CENTER
            setTextColor(ink); contentDescription = "Back"
            background = null
            isClickable = true; isFocusable = true
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(10) })
        header.addView(TextView(this).apply {
            text = "Voice To Text"; textSize = 18f; gravity = Gravity.CENTER_VERTICAL
            setTextColor(ink); setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        page.addView(View(this).apply { setBackgroundColor(if (dark) 0xFF29384D.toInt() else 0x2234475E) }, LinearLayout.LayoutParams(-1, dp(1)))
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; isVerticalScrollBarEnabled = false }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(36)) }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        modelSpinner = Spinner(this); modelSpinner.adapter = adapter(models)
        val selectedCloudId = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT)?.id
        val configuredLocalModel = when (JarvisSettingsStore.read(this).sttEngine) { "shruti" -> "shruti"; "offline" -> "indicconformer"; else -> "" }
        val selectedModelKey = selectedCloudId?.let { "api:" + it } ?: configuredLocalModel
        val selectedModelIndex = models.indexOfFirst { it.value == selectedModelKey }
        if (selectedModelIndex >= 0) modelSpinner.setSelection(selectedModelIndex, false)
        languageSpinner = Spinner(this); languageSpinner.adapter = adapter(languages)
        modelSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = models.getOrNull(position)
                if (selected?.value?.startsWith("api:") == true) {
                    JarvisMediaApiStore.select(this@VoiceToTextActivity, JarvisMediaApiStore.Category.STT, selected.value.removePrefix("api:"))
                } else {
                    JarvisMediaApiStore.select(this@VoiceToTextActivity, JarvisMediaApiStore.Category.STT, null)
                }
                refreshDownloadedLanguages()
                refreshModelStatus()
            }
        }
        languageSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { refreshModelStatus() }
        }
        content.addView(label("MODEL SELECT"))
        content.addView(modelSpinner, fieldParams())
        content.addView(label("LANGUAGE SELECT"))
        content.addView(languageSpinner, fieldParams())
        content.addView(label("AUDIO FILE · NO FIXED DURATION"))
        convertButton = Button(this).apply {
            text = if (selectedAudio == null) "Choose Audio File" else "Converter Text"
            isAllCaps = false
            setOnClickListener { if (selectedAudio == null) chooseAudio() else convertAudio() }
        }
        content.addView(JarvisUiStyle.styleButton(this, convertButton), LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) })
        audioControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        fileName = TextView(this).apply { text = "No audio selected"; textSize = 13f; setTextColor(muted); maxLines = 2 }
        audioControls.addView(fileName, LinearLayout.LayoutParams(0, -2, 1f))
        val playAudio = Button(this).apply { tag = "audio-play"; text = "▶"; isAllCaps = false; contentDescription = "Play selected audio"; setOnClickListener { toggleSelectedAudio(this) } }
        val removeAudio = Button(this).apply { text = "✕"; isAllCaps = false; contentDescription = "Remove selected audio"; setOnClickListener { clearSelectedAudio() } }
        audioControls.addView(JarvisUiStyle.styleButton(this, playAudio), LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
        audioControls.addView(JarvisUiStyle.styleButton(this, removeAudio), LinearLayout.LayoutParams(dp(44), dp(44)))
        content.addView(audioControls, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        status = TextView(this).apply { text = if (models.isEmpty()) "No downloaded speech model. Tap here to open Download Models." else "Choose an audio file to convert it to text."; textSize = 13f; setTextColor(muted); setPadding(0, dp(12), 0, dp(14)); setTextIsSelectable(true); isClickable = true; setOnClickListener { if (models.isEmpty()) startActivity(Intent(this@VoiceToTextActivity, SpeechDownloadsActivity::class.java)) } }
        content.addView(status)
        conversionProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            isIndeterminate = false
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
            tag = "stt-progress-panel"
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (dark) 0xFF171C24.toInt() else 0xFFF8FAFC.toInt())
                setStroke(dp(1), if (dark) 0xFF39475A.toInt() else 0xFFD6DDE7.toInt())
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(LinearLayout(this@VoiceToTextActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@VoiceToTextActivity).apply {
                    text = "PROCESSING"
                    textSize = 10f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(muted)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                progressPercent = TextView(this@VoiceToTextActivity).apply {
                    text = "Working…"
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ink)
                }
                addView(progressPercent)
            })
            progressDetail = TextView(this@VoiceToTextActivity).apply {
                text = "Preparing audio…"
                textSize = 12f
                setTextColor(muted)
                setPadding(0, dp(5), 0, dp(7))
            }
            addView(progressDetail)
            addView(conversionProgress, LinearLayout.LayoutParams(-1, dp(10)))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        content.addView(label("CONVERTED TEXT"))
        resultText = android.widget.EditText(this).apply {
            minLines = 7; maxLines = 18; gravity = Gravity.TOP; textSize = 16f
            hint = "Your converted text will appear here…"; setPadding(dp(14), dp(14), dp(14), dp(14))
            setTextColor(ink); setHintTextColor(muted)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(surface)
                setStroke(dp(1), if (dark) 0xFF39475A.toInt() else 0xFFD6DDE7.toInt())
            }
            isVerticalScrollBarEnabled = true
            setOnFocusChangeListener { view, focused -> if (focused) scroll.postDelayed({ scrollFocusedEditor(scroll, view) }, 250L) }
        }
        content.addView(resultText, LinearLayout.LayoutParams(-1, dp(220)).apply { bottomMargin = dp(12) })
        attachImeAwareScroll(scroll, resultText)
        copyButton = Button(this).apply { text = "Copy Text"; isAllCaps = false; isEnabled = false; setOnClickListener { copyResult() } }
        content.addView(JarvisUiStyle.styleButton(this, copyButton), LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(2) })
        setContentView(page)
    }

    private fun startLiveMic() {
        if (recording) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        val cloudEntry = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT)
        if (cloudEntry != null) {
            if (cloudEntry.provider.id != "sarvam-stt") {
                status.text = "Live WebSocket captions are available for Sarvam Saaras. " +
                    cloudEntry.provider.label + " remains selected for audio-file transcription; no other API will be used."
                return
            }
            recording = true
            modelSpinner.isEnabled = false
            languageSpinner.isEnabled = false
            convertButton.isEnabled = false
            resultText.setText("")
            copyButton.isEnabled = false
            status.text = "Connecting to selected Sarvam API · live captions…"
            val language = selectedLanguage()?.value ?: JarvisSettingsStore.read(this).sttLanguage
            worker.execute {
                try {
                    val finalText = JarvisRealtimeSttClient.transcribe(
                        this, cloudEntry, language,
                        shouldContinue = { recording },
                        onRecorderReady = { activeRecorder = it },
                        onPartial = { partial ->
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) {
                                    resultText.setText(partial)
                                    resultText.setSelection(resultText.text.length)
                                    status.text = "Live caption · " + partial.length + " characters"
                                }
                            }
                        }
                    )
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            resultText.setText(finalText)
                            resultText.setSelection(resultText.text.length)
                            copyButton.isEnabled = finalText.isNotBlank()
                            status.text = "Sarvam live transcription complete · " + finalText.length + " characters"
                        }
                    }
                } catch (error: Throwable) {
                    if (recording) runOnUiThread {
                        if (!isFinishing && !isDestroyed) status.text = "Live cloud STT failed · " + (error.message ?: error.javaClass.simpleName)
                    }
                } finally {
                    recording = false
                    activeRecorder = null
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            modelSpinner.isEnabled = true
                            languageSpinner.isEnabled = true
                            convertButton.isEnabled = selectedAudio != null
                            if (resultText.text.isNotBlank()) copyButton.isEnabled = true
                        }
                    }
                }
            }
            return
        }
        val setupConfig = JarvisSettingsStore.read(this)
        if (setupConfig.sttEngine == "mobile") {
            recording = true
            resultText.setText("")
            copyButton.isEnabled = false
            status.text = "Opening Android Google speech recognition…"
            worker.execute {
                try {
                    val recognized = MobileSpeechBridge.recognize(this, setupConfig.sttLanguage)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            resultText.setText(recognized)
                            copyButton.isEnabled = recognized.isNotBlank()
                            status.text = if (recognized.isBlank()) "No speech recognized." else "Mobile transcription complete."
                        }
                    }
                } catch (error: Throwable) {
                    runOnUiThread { if (!isFinishing && !isDestroyed) status.text = "Mobile STT failed · " + (error.message ?: error.javaClass.simpleName) }
                } finally { recording = false }
            }
            return
        }
        val choice = selectedLanguage()
        if (choice == null || models.isEmpty()) { status.text = "Choose a downloaded model in JARVIS Setup first."; return }
        val isShruti = models.getOrNull(modelSpinner.selectedItemPosition)?.value == "shruti"
        val pack = if (isShruti) SpeechModelCatalog.shruti(choice.value) else SpeechModelCatalog.indicConformer(choice.value)
        val ready = if (isShruti) speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE &&
            pack.files.all { File(speechManager.modelDirectory(pack), it.relativePath).let { file -> file.isFile && file.length() > 0L } }
        else OfflineSpeechEngineFactory.isReady(this, pack)
        if (!ready) { status.text = "Download the selected offline model before using the microphone."; return }
        recording = true
        modelSpinner.isEnabled = false
        languageSpinner.isEnabled = false
        convertButton.isEnabled = false
        resultText.setText("")
        copyButton.isEnabled = false
        status.text = "Listening · text updates after each short audio section…"
        worker.execute {
            var recorder: AudioRecord? = null
            var shruti: ShrutiEngine? = null
            var indic: OfflineSpeechRecognizer? = null
            var reserved = false
            try {
                if (isShruti) {
                    check(JarvisRuntimeArbiter.acquireSpeech(this)) { "Shruti is paused by the shared RAM/thermal budget." }
                    reserved = true
                    shruti = ShrutiEngine(speechManager.modelDirectory(pack), 2)
                } else {
                    indic = OfflineSpeechEngineFactory.openIndicConformer(this, choice.value)
                }
                val rate = ShrutiEngine.SAMPLE_RATE
                val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, rate * 2 * 5))
                recorder = mic
                check(mic.state == AudioRecord.STATE_INITIALIZED) { "Android could not open the microphone." }
                activeRecorder = mic
                // Decode short rolling windows so captions appear while the user is still speaking.
                // Keep a 500 ms overlap to protect words crossing chunk boundaries.
                val pcm = ShortArray(rate * 2)
                val overlapSamples = ShortArray(rate / 2)
                val transcript = StringBuilder()
                var previousChunkText = ""
                var hasPreviousChunk = false
                mic.startRecording()
                while (recording) {
                    var count = 0
                    while (count < pcm.size && recording) {
                        val read = mic.read(pcm, count, pcm.size - count)
                        if (read > 0) count += read
                        else if (read < 0) throw IllegalStateException("Microphone read failed ($read).")
                    }
                    if (count <= 0) continue
                    val samples = if (hasPreviousChunk) {
                        FloatArray(overlapSamples.size + count).also { combined ->
                            for (i in overlapSamples.indices) combined[i] = overlapSamples[i] / 32768f
                            for (i in 0 until count) combined[overlapSamples.size + i] = pcm[i] / 32768f
                        }
                    } else FloatArray(count) { pcm[it] / 32768f }
                    val decoded = if (isShruti) shruti!!.decode(samples) else indic!!.transcribe(samples)
                    samples.fill(0f)
                    val previousText = previousChunkText
                    val keep = minOf(overlapSamples.size, count)
                    for (i in 0 until keep) overlapSamples[i] = pcm[count - keep + i]
                    previousChunkText = decoded
                    hasPreviousChunk = true
                    // The rolling audio overlap may repeat leading words for either engine.
                    val text = removeTranscriptOverlap(previousText, decoded)
                    if (text.isNotBlank()) {
                        if (transcript.isNotEmpty()) transcript.append(" ")
                        transcript.append(text)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                resultText.setText(transcript.toString())
                                resultText.setSelection(resultText.text.length)
                                status.text = "Live transcription · ${transcript.length} characters · updates about every 2 seconds · tap Stop to finish"
                                copyButton.isEnabled = true
                            }
                        }
                    }
                    if (!recording && count < pcm.size) break
                }
            } catch (error: Throwable) {
                if (recording) runOnUiThread { if (!isFinishing && !isDestroyed) status.text = "Live transcription stopped: ${error.message ?: error.javaClass.simpleName}" }
            } finally {
                recording = false
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                activeRecorder = null
                runCatching { shruti?.close() }
                runCatching { indic?.close() }
                if (reserved) JarvisRuntimeArbiter.releaseSpeech()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        modelSpinner.isEnabled = true
                        languageSpinner.isEnabled = true
                        convertButton.isEnabled = selectedAudio != null
                        if (resultText.text.isNotBlank()) copyButton.isEnabled = true
                    }
                }
            }
        }
    }

    private fun removeTranscriptOverlap(previous: String, current: String): String {
        if (previous.isBlank() || current.isBlank()) return current
        val left = previous.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val right = current.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        for (count in minOf(8, left.size, right.size) downTo 1) {
            if ((0 until count).all { left[left.size - count + it].equals(right[it], ignoreCase = true) }) {
                return right.drop(count).joinToString(" ")
            }
        }
        return current
    }

    private fun stopLiveMic() {
        recording = false
        runCatching { activeRecorder?.stop() }
        if (::status.isInitialized) status.text = "Stopping microphone…"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startLiveMic()
        else if (requestCode == REQUEST_MIC) status.text = "Microphone permission is required for live transcription."
    }

    private fun chooseAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_AUDIO)
    }

    @Deprecated("Use Activity Result API in a future cleanup")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_AUDIO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        selectedAudio = uri
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        fileName.text = queryDisplayName(uri) ?: "Selected audio"
        audioControls.visibility = View.VISIBLE
        convertButton.text = "Converter Text"
        convertButton.isEnabled = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT) != null || (models.isNotEmpty() && selectedLanguage() != null)
        status.text = ""
        resultText.setText(""); copyButton.isEnabled = false
    }

    private fun toggleSelectedAudio(button: Button) {
        val uri = selectedAudio ?: return
        if (audioPlayer?.isPlaying == true) {
            audioPlayer?.pause(); button.text = "▶"; button.contentDescription = "Play selected audio"; return
        }
        runCatching {
            if (audioPlayer != null) { audioPlayer?.start(); button.text = "Ⅱ"; button.contentDescription = "Pause selected audio"; return }
            audioPlayer = MediaPlayer().apply {
                setDataSource(this@VoiceToTextActivity, uri)
                setOnPreparedListener { player -> player.start(); button.text = "Ⅱ"; button.contentDescription = "Pause selected audio" }
                setOnCompletionListener { player -> player.release(); audioPlayer = null; button.text = "▶"; button.contentDescription = "Play selected audio" }
                prepareAsync()
            }
        }.onFailure { error -> status.text = "Audio playback failed: " + (error.message ?: "unknown error"); button.text = "▶" }
    }

    private fun clearSelectedAudio() {
        audioPlayer?.release(); audioPlayer = null
        audioControls.findViewWithTag<Button>("audio-play")?.apply { text = "▶"; contentDescription = "Play selected audio" }
        selectedAudio = null
        audioControls.visibility = View.GONE
        fileName.text = "No audio selected"
        convertButton.text = "Choose Audio File"
        convertButton.isEnabled = true
        resultText.setText("")
        copyButton.isEnabled = false
        status.visibility = View.VISIBLE
        status.text = "Choose an audio file to convert it to text."
        resultText.setText(""); copyButton.isEnabled = false
        status.text = ""
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun isSpeechPackReady(pack: SpeechModelCatalog.Pack, shruti: Boolean): Boolean = runCatching {
        speechManager.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE &&
            if (shruti) pack.files.all { file -> File(speechManager.modelDirectory(pack), file.relativePath).let { it.isFile && it.length() > 0L } }
            else OfflineSpeechEngineFactory.isReady(this, pack)
    }.getOrDefault(false)

    private fun packFor(model: String, language: String) =
        if (model == "shruti") SpeechModelCatalog.shruti(language) else SpeechModelCatalog.indicConformer(language)

    private fun downloadedModels(): List<Choice> {
        val cfg = JarvisSettingsStore.read(this)
        val cloudModels = JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.STT)
            .filter { entry -> JarvisMediaResourceCatalog.selected(this, entry.provider.id, JarvisMediaApiStore.Category.STT).isNotEmpty() }
            .map { Choice(it.provider.label + " · API", "api:" + it.id) }
        val localModels = allModels.filter { model ->
            val candidateLanguages = if (model.value == "shruti") listOf("hi", "gu") else supportedLanguages.map { it.value }
            candidateLanguages.any { code -> isSpeechPackReady(packFor(model.value, code), model.value == "shruti") }
        }
        return cloudModels + localModels
    }

    private fun downloadedLanguages(): List<Choice> {
        val model = (if (::modelSpinner.isInitialized) models.getOrNull(modelSpinner.selectedItemPosition)?.value else models.firstOrNull()?.value) ?: return emptyList()
        val cfg = JarvisSettingsStore.read(this)
        val candidates = if (model == "shruti") listOf(Choice("Hindi · English · Hinglish", "hi"), Choice("Gujarati · English", "gu")) else supportedLanguages
        val filtered = candidates.filter { choice ->
            (cfg.sttLanguages.isEmpty() || choice.value in cfg.sttLanguages) &&
                (model.startsWith("api:") || isSpeechPackReady(packFor(model, choice.value), model == "shruti"))
        }
        return filtered.ifEmpty { if (model.startsWith("api:")) candidates else emptyList() }
    }

    private fun selectedLanguage(): Choice? = languages.getOrNull(languageSpinner.selectedItemPosition)

    private fun refreshDownloadedLanguages() {
        if (!::languageSpinner.isInitialized || isFinishing) return
        val previous = selectedLanguage()?.value
        val previousModel = models.getOrNull(modelSpinner.selectedItemPosition)?.value
        val availableModels = downloadedModels()
        if (availableModels.map { it.value } != models.map { it.value }) {
            models = availableModels
            modelSpinner.adapter = adapter(models)
            val selectedIndex = models.indexOfFirst { it.value == previousModel }
            if (models.isNotEmpty()) modelSpinner.setSelection(selectedIndex.coerceAtLeast(0))
        }
        val available = downloadedLanguages()
        languages = available
        languageSpinner.adapter = adapter(languages)
        val selectedIndex = languages.indexOfFirst { it.value == previous }
        if (languages.isNotEmpty()) {
            val setupLanguage = JarvisSettingsStore.read(this).sttLanguage
            val configuredIndex = languages.indexOfFirst { it.value == setupLanguage }
            languageSpinner.setSelection(if (selectedIndex >= 0) selectedIndex else configuredIndex.coerceAtLeast(0))
        }
        if (models.isEmpty() || languages.isEmpty()) {
            status.text = "No downloaded speech model or language is available. Tap here to open Download Models."
            convertButton.isEnabled = false
        } else {
        }
    }

    private fun refreshModelStatus() {
        if (!::status.isInitialized || !::convertButton.isInitialized || isFinishing) return
        val cloudEntry = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT)
        if (cloudEntry != null) {
            status.text = "Choose an audio file to convert it to text."
            convertButton.isEnabled = selectedAudio != null && !recording
            JarvisUiStyle.styleButton(this, convertButton)
            return
        }
        val choice = selectedLanguage()
        if (choice == null || models.isEmpty()) {
            status.text = "No downloaded speech model is available. Tap here to open Download Models."
            convertButton.isEnabled = false
            return
        }
        val language = choice.value
        val isShruti = models.getOrNull(modelSpinner.selectedItemPosition)?.value == "shruti"
        val pack = packFor(if (isShruti) "shruti" else "indicconformer", language)
        val snapshot = runCatching { speechManager.snapshot(pack) }.getOrNull()
        val ready = isSpeechPackReady(pack, isShruti)
        val state = snapshot?.state ?: SpeechPackDownloadManager.State.NOT_DOWNLOADED
        status.text = when {
            ready -> ""
            state == SpeechPackDownloadManager.State.RUNNING -> "Downloading ${choice.label} · ${snapshot?.percent}% · ${snapshot?.downloadedBytes?.div(1_000_000)} / ${snapshot?.totalBytes?.div(1_000_000)} MB"
            state == SpeechPackDownloadManager.State.PENDING -> "Download queued · ${choice.label}"
            state == SpeechPackDownloadManager.State.PAUSED -> "Download paused · waiting for network"
            state == SpeechPackDownloadManager.State.FAILED -> "Download failed · open Download Models and retry ${choice.label}."
            isShruti -> "Shruti ${choice.label} is not downloaded. Open Download Models and download the matching Shruti pack first (~54 MB)."
            else -> "Model not downloaded for ${choice.label}. Open Download Models and download AI4Bharat IndicConformer INT8 · ${choice.label} first (about ${pack.totalBytes / 1_000_000} MB)."
        }
        if (state == SpeechPackDownloadManager.State.RUNNING || state == SpeechPackDownloadManager.State.PENDING || state == SpeechPackDownloadManager.State.PAUSED) {
            status.postDelayed({ if (!isFinishing && !recording) refreshModelStatus() }, 1000L)
        }
        convertButton.isEnabled = ready && selectedAudio != null
        JarvisUiStyle.styleButton(this, convertButton)
    }

    private fun showSttProgress(detail: String, percent: Int? = null) {
        (conversionProgress.parent as? LinearLayout)?.visibility = View.VISIBLE
        conversionInProgress = true
        modelSpinner.isEnabled = false
        languageSpinner.isEnabled = false
        conversionProgress.visibility = View.VISIBLE
        progressDetail.text = detail
        progressPercent.text = percent?.coerceIn(0, 100)?.let { "$it%" } ?: "Working…"
        conversionProgress.isIndeterminate = false
        conversionProgress.progress = maxOf(2, percent?.coerceIn(0, 100) ?: 3)
        // Keep the detail only inside this panel; hide the duplicate status line.
        status.visibility = View.GONE
    }

    private fun hideSttProgress() {
        (conversionProgress.parent as? LinearLayout)?.visibility = View.GONE
        conversionInProgress = false
        modelSpinner.isEnabled = true
        languageSpinner.isEnabled = true
    }

    private fun convertAudio() {
        val uri = selectedAudio
        if (uri == null) { chooseAudio(); return }
        val cloudEntry = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.STT)
        if (cloudEntry != null) {
            val language = selectedLanguage()?.value ?: JarvisSettingsStore.read(this).sttLanguage
            convertButton.isEnabled = false
            convertButton.text = "Converting…"
            showSttProgress("Connecting to ${cloudEntry.provider.label} · preparing audio sections")
            resultText.setText("")
            copyButton.isEnabled = false
            status.text = "Transcribing audio…"
            worker.execute {
                try {
                    val transcript = JarvisCloudSpeechClient.transcribeStreaming(this, cloudEntry, uri, language) { partial ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && partial.isNotBlank()) {
                                resultText.setText(partial)
                                resultText.setSelection(resultText.text.length)
                                copyButton.isEnabled = true
                                showSttProgress("Transcribing · ${partial.length} characters received · text updates as sections finish")
                            }
                        }
                    }
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            resultText.setText(transcript)
                            resultText.setSelection(resultText.text.length)
                            copyButton.isEnabled = transcript.isNotBlank()
                            hideSttProgress()
                            status.visibility = View.GONE
                            convertButton.text = "Converter Text"
                            convertButton.isEnabled = true
                        }
                    }
                } catch (error: Throwable) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            hideSttProgress()
                            status.visibility = View.VISIBLE
                            status.text = "Cloud STT failed · ${error.message ?: error.javaClass.simpleName}"
                            convertButton.text = "Converter Text"
                            convertButton.isEnabled = true
                        }
                    }
                }
            }
            return
        }
        val choice = selectedLanguage()
        if (choice == null || models.isEmpty()) {
            status.text = "No downloaded speech model is available. Tap here to open Download Models."
            return
        }
        val language = choice.value
        val isShruti = models.getOrNull(modelSpinner.selectedItemPosition)?.value == "shruti"
        val pack = if (isShruti) SpeechModelCatalog.shruti(language) else SpeechModelCatalog.indicConformer(language)
        val ready = isSpeechPackReady(pack, isShruti)
        if (!ready) { status.text = "Download the ${choice.label} offline model first."; convertButton.isEnabled = false; return }
        convertButton.isEnabled = false
        convertButton.text = "Converting…"
        showSttProgress("Preparing offline speech model · decoding audio", 0)
        resultText.setText("")
        copyButton.isEnabled = false
        worker.execute {
            val modelStartedAt = SystemClock.elapsedRealtime()
            var stage = "offline speech model loading"
            var totalSamples = 0L
            var recognizer: OfflineSpeechRecognizer? = null
            var shrutiEngine: ShrutiEngine? = null
            var speechLease = false
            val combined = StringBuilder()
            var previousTail = FloatArray(0)
            var previousChunkText = ""
            var section = 0
            try {
                stage = "offline speech model loading"
                if (isShruti) {
                    check(JarvisRuntimeArbiter.acquireSpeech(this)) {
                        "Shruti is waiting for device resources. Close other local AI models and retry when at least 768 MB RAM is available and the phone is cool."
                    }
                    speechLease = true
                    shrutiEngine = ShrutiEngine(speechManager.modelDirectory(pack), threads = 2)
                } else {
                    recognizer = OfflineSpeechEngineFactory.openIndicConformer(this, language)
                }
                stage = "audio decoding and speech recognition"
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showSttProgress("Decoding audio · preparing first transcription section", 1)
                    }
                }
                totalSamples = AudioFileDecoder.decodeChunks(this, uri, onProgress = { percent ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            showSttProgress("Reading audio · $section sections transcribed", percent)
                        }
                    }
                }, onChunk = { chunk ->
                    if (chunk.none { it.isFinite() && kotlin.math.abs(it) > 0.0001f }) {
                        chunk.fill(0f)
                        return@decodeChunks
                    }
                    section++
                    // 29-second decoder chunks plus a 1-second carry-over keep recognizer input <=30s.
                    val input = FloatArray(previousTail.size + chunk.size)
                    previousTail.copyInto(input)
                    chunk.copyInto(input, previousTail.size)
                    val textPart = try {
                        if (isShruti) shrutiEngine!!.decode(input) else recognizer!!.transcribe(input)
                    } finally { input.fill(0f) }
                    val cleanPart = if (previousChunkText.isBlank()) textPart else removeTranscriptOverlap(previousChunkText, textPart)
                    if (cleanPart.isNotBlank()) {
                        if (combined.isNotEmpty()) combined.append(" ")
                        combined.append(cleanPart)
                        previousChunkText = textPart
                        val liveText = combined.toString()
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                resultText.setText(liveText)
                                resultText.setSelection(resultText.text.length)
                                copyButton.isEnabled = true
                                showSttProgress("Transcribing · $section sections complete · ${liveText.length} characters ready")
                            }
                        }
                    }
                    previousTail.fill(0f)
                    previousTail = chunk.takeLast(OfflineSpeechRecognizer.SAMPLE_RATE).toFloatArray()
                    chunk.fill(0f)
                })
                if (totalSamples == 0L) throw IllegalStateException("The selected audio contains no usable speech signal.")
                val transcript = combined.toString().trim()
                if (transcript.isBlank()) throw IllegalStateException("No speech was detected in this audio.")
                ModelUsageTracker.record(this, pack.id, pack.title, "stt", "App", modelStartedAt, transcript.length, transcript.toByteArray().size.toLong())
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    resultText.setText(transcript)
                    resultText.setSelection(resultText.text.length)
                    hideSttProgress()
                    copyButton.isEnabled = true
                    status.visibility = View.GONE
                    convertButton.isEnabled = true
                    convertButton.text = "Converter Text"
                }
            } catch (error: Throwable) {
                val detail = generateSequence(error) { it.cause }
                    .mapNotNull { it.message?.takeIf(String::isNotBlank) }
                    .firstOrNull() ?: error.javaClass.simpleName
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    hideSttProgress()
                    status.visibility = View.VISIBLE
                    status.text = "Failed during $stage: $detail"
                    convertButton.isEnabled = runCatching { isSpeechPackReady(pack, isShruti) }.getOrDefault(false) && selectedAudio != null
                    convertButton.text = "Try Convert Again"
                }
            } finally {
                previousTail.fill(0f)
                runCatching { recognizer?.close() }
                runCatching { shrutiEngine?.close() }
                if (speechLease) JarvisRuntimeArbiter.releaseSpeech()
            }
        }
    }

    private fun copyResult() {
        val text = resultText.text.toString().trim()
        if (text.isBlank()) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Voice transcription", text))
        Toast.makeText(this, "Text copied.", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        refreshDownloadedLanguages()
        refreshModelStatus()
    }
    private fun label(value: String) = TextView(this).apply {
        text = value; textSize = 12f; setTextColor(muted)
        setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(12), 0, dp(5))
    }
    private fun fieldParams() = LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) }
    private fun <T> adapter(items: List<T>) = ArrayAdapter(this, android.R.layout.simple_spinner_item, items).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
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

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { recording = false; runCatching { activeRecorder?.stop() }; runCatching { activeRecorder?.release() }; activeRecorder = null; audioPlayer?.release(); audioPlayer = null; worker.shutdownNow(); super.onDestroy() }

    companion object { private const val REQUEST_AUDIO = 2401; private const val REQUEST_MIC = 2402 }
}
