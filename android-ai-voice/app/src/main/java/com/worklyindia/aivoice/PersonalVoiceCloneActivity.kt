package com.worklyindia.aivoice

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit-consent enrollment and management for the user's Maya multilingual clone. */
class PersonalVoiceCloneActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val sampleRate = 16000
    private val recording = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var recordingThread: Thread? = null
    private var sampleFile: File? = null
    private var player: MediaPlayer? = null
    private lateinit var voiceIdInput: EditText
    private lateinit var transcriptInput: EditText
    private lateinit var languageSpinner: Spinner
    private lateinit var savedVoiceSpinner: Spinner
    private lateinit var consent: CheckBox
    private lateinit var status: TextView
    private lateinit var recordButton: Button
    private lateinit var stopButton: Button
    private lateinit var importButton: Button
    private lateinit var previewButton: Button
    private lateinit var enrollButton: Button
    private lateinit var deleteButton: Button
    private var savedVoices: List<JarvisMediaResourceCatalog.Resource> = emptyList()
    private val dark get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val ink get() = if (dark) 0xFFE8EEF7.toInt() else 0xFF142033.toInt()
    private val muted get() = if (dark) 0xFFB5C1D1.toInt() else 0xFF65748B.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshVoices()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setBackgroundColor(bg)
        }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(ink)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(TextView(this).apply {
            text = "Personal Voice Clone"
            textSize = 18f
            setTextColor(ink)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(32))
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        content.addView(label("One saved voice · Hindi · English · Gujarati", 15, ink, true))
        content.addView(label("Your voice sample is registered once. The same saved voice profile can then speak in all three languages.", 13, muted, false))
        content.addView(actionButton("Open API Manager · Connect Maya Server") {
            startActivity(Intent(this, JarvisApiManagerActivity::class.java))
        }, matchButton())
        content.addView(label("VOICE PROFILE ID", 12, muted, true))
        voiceIdInput = EditText(this).apply {
            setSingleLine(true)
            setText("personal_voice")
            setTextColor(ink)
            setHintTextColor(muted)
            background = fieldBackground()
        }
        content.addView(voiceIdInput, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(10) })

        content.addView(label("RECORDING LANGUAGE", 12, muted, true))
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@PersonalVoiceCloneActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Hindi · hi", "English · en", "Gujarati · gu"))
        }
        content.addView(languageSpinner, LinearLayout.LayoutParams(-1, dp(50)))

        content.addView(label("EXACT TRANSCRIPT OF YOUR RECORDING", 12, muted, true))
        transcriptInput = EditText(this).apply {
            hint = "Type exactly what you will say in the recording"
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = fieldBackground()
        }
        content.addView(transcriptInput, LinearLayout.LayoutParams(-1, dp(112)).apply { bottomMargin = dp(10) })

        recordButton = actionButton("Start Recording") { startRecording() }
        stopButton = actionButton("Stop Recording") { stopRecording() }.apply { isEnabled = false }
        importButton = actionButton("Import WAV / FLAC") { chooseAudio() }
        previewButton = actionButton("Preview Recording") { previewSample() }.apply { isEnabled = false }
        content.addView(recordButton, matchButton())
        content.addView(stopButton, matchButton())
        content.addView(importButton, matchButton())
        content.addView(previewButton, matchButton())

        consent = CheckBox(this).apply {
            text = "I own this voice or have explicit permission to clone it. I understand the recording is uploaded and kept on the configured server until I delete this profile."
            textSize = 13f
            setTextColor(ink)
            buttonTintList = android.content.res.ColorStateList.valueOf(if (dark) 0xFF8AB4F8.toInt() else 0xFF2459A6.toInt())
        }
        content.addView(consent, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
        enrollButton = actionButton("Save Personal Voice") { enroll() }
        content.addView(enrollButton, matchButton())

        content.addView(label("SAVED PERSONAL VOICES", 12, muted, true))
        savedVoiceSpinner = Spinner(this)
        content.addView(savedVoiceSpinner, LinearLayout.LayoutParams(-1, dp(50)))
        deleteButton = actionButton("Delete Selected Voice") { deleteSelectedVoice() }
        content.addView(deleteButton, matchButton())
        status = label("Connect Maya 2 Native in API Manager before enrolling.", 12, muted, false)
        content.addView(status)
        setContentView(page)
    }

    private fun refreshVoices() {
        val entry = mayaEntry()
        if (entry == null) {
            status.text = "Maya 2 Native is not configured. Open API Manager, add Maya 2 Native · Personal Voice Clone, enter your HTTPS server URL and gateway key, then return here."
            enrollButton.isEnabled = false
            deleteButton.isEnabled = false
            return
        }
        status.text = "Checking saved voice profiles…"
        enrollButton.isEnabled = false
        executor.execute {
            runCatching {
                val fetched = JarvisMediaResourceCatalog.fetch(this, entry, true)
                JarvisMediaResourceCatalog.mergeFetched(this, entry.provider.id, JarvisMediaApiStore.Category.TTS, fetched)
                fetched
            }.onSuccess { fetched ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    JarvisMediaApiStore.select(this, JarvisMediaApiStore.Category.TTS, entry.id)
                    if (fetched.isNotEmpty() && JarvisMediaResourceCatalog.default(this, entry.provider.id, JarvisMediaApiStore.Category.TTS) == null) {
                        JarvisMediaResourceCatalog.selectDefault(this, entry.provider.id, JarvisMediaApiStore.Category.TTS, fetched.first().id)
                    }
                    savedVoices = fetched
                    savedVoiceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
                        fetched.map { it.name + " · " + it.id }.ifEmpty { listOf("No personal voice saved yet") })
                    deleteButton.isEnabled = fetched.isNotEmpty()
                    enrollButton.isEnabled = true
                    status.text = if (fetched.isEmpty()) "No saved personal clone yet. Record or import a 3–10 second sample to create one."
                        else "Found " + fetched.size + " saved personal voice profile(s)."
                }
            }.onFailure { error ->
                runOnUiThread {
                    if (!isFinishing) {
                        status.text = "Could not fetch Maya profiles: " + (error.message ?: "connection error")
                        enrollButton.isEnabled = true
                        deleteButton.isEnabled = false
                    }
                }
            }
        }
    }

    private fun mayaEntry(): JarvisMediaApiStore.Entry? =
        JarvisMediaApiStore.entries(this, JarvisMediaApiStore.Category.TTS).firstOrNull { it.provider.id == "maya-clone" }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) {
            status.text = "This phone could not initialize 16 kHz microphone recording."
            return
        }
        val audio = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, 4096))
        }.getOrElse {
            status.text = "Microphone could not start: " + (it.message ?: "recording error")
            return
        }
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            status.text = "Microphone initialization failed."
            return
        }
        recorder = audio
        recording.set(true)
        recordButton.isEnabled = false
        stopButton.isEnabled = true
        status.text = "Recording… Speak clearly for 3–10 seconds. Recording stops automatically at 10 seconds."
        audio.startRecording()
        recordingThread = Thread {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            val maxBytes = sampleRate * 2 * 10
            try {
                while (recording.get() && bytes.size() < maxBytes) {
                    val count = audio.read(buffer, 0, minOf(buffer.size, maxBytes - bytes.size()))
                    if (count > 0) bytes.write(buffer, 0, count)
                    else if (count < 0) break
                }
            } finally {
                recording.set(false)
                runCatching { if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
                audio.release()
                if (recorder === audio) recorder = null
            }
            val pcm = bytes.toByteArray()
            val seconds = pcm.size / (sampleRate * 2.0)
            val result = if (seconds in 3.0..10.0) runCatching {
                File(cacheDir, "maya_voice_sample_${System.currentTimeMillis()}.wav").also { it.writeBytes(wav(pcm, sampleRate)) }
            }.getOrNull() else null
            runOnUiThread {
                recordButton.isEnabled = true
                stopButton.isEnabled = false
                if (result != null) {
                    sampleFile = result
                    previewButton.isEnabled = true
                    status.text = "Recording ready · ${"%.1f".format(java.util.Locale.US, seconds)} seconds · Add the exact transcript before saving."
                } else {
                    status.text = "Recording must be 3–10 seconds. Please record again."
                }
            }
        }.apply { name = "MayaVoiceRecorder"; start() }
    }

    private fun stopRecording() {
        recording.set(false)
        runCatching { recorder?.let { if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop() } }
        stopButton.isEnabled = false
        status.text = "Finishing recording…"
    }

    private fun chooseAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/wav", "audio/x-wav", "audio/flac", "audio/x-flac"))
        }
        startActivityForResult(intent, REQUEST_AUDIO)
    }

    @Deprecated("Use Activity Result API in a future cleanup")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_AUDIO && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            executor.execute {
                runCatching {
                    val name = queryName(uri).lowercase()
                    require(name.endsWith(".wav") || name.endsWith(".flac")) { "Choose a WAV or FLAC file." }
                    val target = File(cacheDir, "maya_import_${System.currentTimeMillis()}" + if (name.endsWith(".flac")) ".flac" else ".wav")
                    contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                        ?: error("Could not read the selected audio file.")
                    require(target.length() in 1024..(12L * 1024L * 1024L)) { "Audio file must be between 1 KB and 12 MB." }
                    target
                }.onSuccess { file ->
                    runOnUiThread {
                        sampleFile = file
                        previewButton.isEnabled = true
                        status.text = "Imported ${file.name}. The server will validate mono audio and the 3–10 second duration."
                    }
                }.onFailure { error ->
                    runOnUiThread { status.text = error.message ?: "Could not import audio." }
                }
            }
        }
    }

    private fun queryName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0).orEmpty()
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun previewSample() {
        val file = sampleFile ?: return
        runCatching {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { it.release(); if (player === it) player = null }
                prepareAsync()
            }
        }.onFailure { status.text = "Preview failed: " + (it.message ?: "audio error") }
    }

    private fun enroll() {
        val entry = mayaEntry() ?: run {
            status.text = "Add Maya 2 Native in API Manager first."
            return
        }
        val file = sampleFile ?: run {
            status.text = "Record or import your voice sample first."
            return
        }
        val transcript = transcriptInput.text.toString().trim()
        if (transcript.isBlank()) { transcriptInput.error = "Enter the exact spoken transcript."; return }
        if (!consent.isChecked) {
            status.text = "Confirm voice ownership/permission and server upload before enrolling."
            return
        }
        val voiceId = voiceIdInput.text.toString().trim().ifBlank { "personal_voice" }
        if (!Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$").matches(voiceId)) {
            voiceIdInput.error = "Use letters, numbers, dot, dash or underscore (max 64 characters)."
            return
        }
        val language = listOf("hi", "en", "gu")[languageSpinner.selectedItemPosition]
        enrollButton.isEnabled = false
        status.text = "Uploading your sample and registering the multilingual voice…"
        executor.execute {
            runCatching {
                uploadVoice(entry, voiceId, transcript, language, file)
                val fetched = JarvisMediaResourceCatalog.fetch(this, entry, true)
                JarvisMediaResourceCatalog.mergeFetched(this, entry.provider.id, JarvisMediaApiStore.Category.TTS, fetched)
                check(fetched.any { it.id == voiceId }) { "The server did not return the newly enrolled voice profile." }
                JarvisMediaResourceCatalog.selectDefault(this, entry.provider.id, JarvisMediaApiStore.Category.TTS, voiceId)
                JarvisMediaApiStore.select(this, JarvisMediaApiStore.Category.TTS, entry.id)
                val config = JarvisSettingsStore.read(this)
                JarvisSettingsStore.save(
                    this, config.provider, config.apiKey, config.sttLanguages, listOf("hi", "gu", "en"),
                    config.ttsModel, config.sttEngine, config.ttsEngine, config.wakeWordModel,
                    config.primaryLanguage, config.typingLanguage, config.voiceGender
                )
            }.onSuccess {
                runOnUiThread {
                    if (!isFinishing) {
                        enrollButton.isEnabled = true
                        refreshVoices()
                        status.text = "Personal voice saved. Select Maya 2 Native in Text To Voice; the same voice ID supports Hindi, English and Gujarati."
                    }
                }
            }.onFailure { error ->
                runOnUiThread {
                    if (!isFinishing) {
                        enrollButton.isEnabled = true
                        status.text = "Enrollment failed: " + (error.message ?: "server error")
                    }
                }
            }
        }
    }

    private fun uploadVoice(entry: JarvisMediaApiStore.Entry, id: String, transcript: String, language: String, file: File) {
        val base = entry.endpoint.trimEnd('/')
        require(base.startsWith("https://")) { "Maya server URL must use HTTPS." }
        val boundary = "ChatWorkMaya" + System.nanoTime()
        val connection = (URL("$base/v1/voices").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 180000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${entry.apiKey.trim()}")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.write("\r\n".toByteArray())
                }
                field("voice_id", id)
                field("ref_text", transcript)
                field("lang", language)
                field("consent", "true")
                out.write("--$boundary\r\n".toByteArray())
                out.write("Content-Disposition: form-data; name=\"ref_audio\"; filename=\"${file.name}\"\r\n".toByteArray())
                out.write("Content-Type: ${if (file.extension.equals("flac", true)) "audio/flac" else "audio/wav"}\r\n\r\n".toByteArray())
                file.inputStream().use { it.copyTo(out) }
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val code = connection.responseCode
            val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("detail").ifBlank { JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty() } }.getOrNull()
                "Maya enrollment HTTP $code · " + (detail?.takeIf { it.isNotBlank() } ?: raw.take(240))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun deleteSelectedVoice() {
        val entry = mayaEntry() ?: return
        val selected = savedVoices.getOrNull(savedVoiceSpinner.selectedItemPosition) ?: return
        if (selected.id.isBlank()) return
        deleteButton.isEnabled = false
        status.text = "Deleting saved voice profile…"
        executor.execute {
            runCatching {
                val connection = (URL(entry.endpoint.trimEnd('/') + "/v1/voices/" + java.net.URLEncoder.encode(selected.id, "UTF-8")).openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    connectTimeout = 12000
                    readTimeout = 60000
                    setRequestProperty("Authorization", "Bearer ${entry.apiKey.trim()}")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val code = connection.responseCode
                    val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    check(code in 200..299) { "Remote voice deletion failed · HTTP $code · " + raw.take(180) }
                } finally { connection.disconnect() }
                JarvisMediaResourceCatalog.remove(this, entry.provider.id, JarvisMediaApiStore.Category.TTS, selected.id)
            }.onSuccess {
                runOnUiThread {
                    if (!isFinishing) {
                        deleteButton.isEnabled = true
                        refreshVoices()
                        status.text = "Personal voice deleted from the server and removed from this device's saved voice list."
                    }
                }
            }.onFailure { error ->
                runOnUiThread {
                    if (!isFinishing) {
                        deleteButton.isEnabled = true
                        status.text = "Delete failed; the profile was not removed locally. " + (error.message ?: "")
                    }
                }
            }
        }
    }

    private fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun ascii(value: String) { out.write(value.toByteArray(Charsets.US_ASCII)) }
        fun le(value: Int, bytes: Int) { repeat(bytes) { out.write((value ushr (it * 8)) and 255) } }
        ascii("RIFF"); le(36 + pcm.size, 4); ascii("WAVE"); ascii("fmt "); le(16, 4)
        le(1, 2); le(1, 2); le(rate, 4); le(rate * 2, 4); le(2, 2); le(16, 2)
        ascii("data"); le(pcm.size, 4); out.write(pcm)
        return out.toByteArray()
    }

    private fun fieldBackground() = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(if (dark) 0xFF151B23.toInt() else 0xFFFFFFFF.toInt())
        setStroke(dp(1), if (dark) 0xFF39475A.toInt() else 0xFFD6DDE7.toInt())
    }

    private fun label(text: String, size: Int, color: Int, strong: Boolean) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (strong) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(5))
    }

    private fun actionButton(textValue: String, action: () -> Unit) = Button(this).apply {
        text = textValue
        isAllCaps = false
        setOnClickListener { action() }
        JarvisUiStyle.styleButton(this@PersonalVoiceCloneActivity, this)
    }

    private fun matchButton() = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startRecording()
        else if (requestCode == REQUEST_MIC) status.text = "Microphone permission is required to record your voice."
    }

    override fun onDestroy() {
        recording.set(false)
        runCatching { recorder?.stop() }
        runCatching { player?.release() }
        player = null
        executor.shutdownNow()
        sampleFile?.delete()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_MIC = 7311
        private const val REQUEST_AUDIO = 7312
    }
}
