package com.worklyindia.aivoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** ElevenLabs voice-clone manager. Requires a user-owned or explicitly authorized voice sample. */
class VoiceCloneActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var ttsText: EditText
    private lateinit var recordButton: Button
    private var sample: File? = null
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var player: MediaPlayer? = null
    private val api get() = JarvisMediaApiStore.selected(this, JarvisMediaApiStore.Category.TTS)
        ?.takeIf { it.provider.id == "elevenlabs" }
    private val prefs get() = getSharedPreferences("chatwork_voice_clones", MODE_PRIVATE)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        val root = LinearLayout(this).apply {
            orientation = 1
            setPadding(dp(16), dp(10), dp(16), dp(16))
            setBackgroundColor(ChatWorkTheme.color(this@VoiceCloneActivity, 0xFFF2F2EF.toInt()))
        }
        root.addView(TextView(this).apply {
            text = "Voice Cloning"
            textSize = 21f
            setTextColor(ChatWorkTheme.color(this@VoiceCloneActivity, 0xFF171816.toInt()))
            setPadding(0, dp(8), 0, dp(12))
        })
        status = TextView(this).apply {
            text = "Create a clone once. It stays saved in your ElevenLabs account until you delete it. Use only your own voice or a voice you have permission to clone."
            textSize = 13f
            setPadding(0, dp(4), 0, dp(12))
        }
        root.addView(status)
        recordButton = Button(this).apply {
            text = "Start Voice Recording"
            setOnClickListener { if (recorder == null) beginRecording() else stopRecording() }
        }
        root.addView(recordButton)
        root.addView(Button(this).apply {
            text = "Upload Voice Sample"
            setOnClickListener { pickSample() }
        })
        root.addView(Button(this).apply {
            text = "Create Voice Clone"
            setOnClickListener { createClone() }
        })
        root.addView(Button(this).apply {
            text = "Refresh Saved Voices"
            setOnClickListener { refresh() }
        })
        ttsText = EditText(this).apply {
            hint = "Enter text to speak with selected clone"
            minLines = 2
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        root.addView(ttsText, LinearLayout.LayoutParams(-1, -2))
        root.addView(Button(this).apply {
            text = "Generate & Play Cloned Voice"
            setOnClickListener { generateAndPlay() }
        })
        root.addView(Button(this).apply {
            text = "Use Selected Clone in JARVIS"
            setOnClickListener {
                val id = prefs.getString("selected_id", null)
                if (id.isNullOrBlank()) toast("Select a cloned voice first.")
                else {
                    prefs.edit().putBoolean("jarvis_enabled", true).apply()
                    toast("Saved clone enabled for JARVIS.")
                }
            }
        })
        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = 1 }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refresh()
    }

    private fun beginRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4103)
            return
        }
        startRecordingNow()
    }

    private fun startRecordingNow() {
        try {
            val output = File(cacheDir, "voice_clone_recording_${System.currentTimeMillis()}.m4a")
            val activeRecorder = MediaRecorder()
            activeRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            activeRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            activeRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            activeRecorder.setAudioSamplingRate(44100)
            activeRecorder.setAudioEncodingBitRate(128000)
            activeRecorder.setOutputFile(output.absolutePath)
            activeRecorder.prepare()
            activeRecorder.start()
            recorder = activeRecorder
            recordingFile = output
            recordButton.text = "Stop Recording"
            status.text = "Recording voice sample… Speak naturally in a quiet place, then tap Stop Recording."
        } catch (e: Throwable) {
            runCatching { recorder?.release() }
            recorder = null
            recordingFile?.delete()
            recordingFile = null
            recordButton.text = "Start Voice Recording"
            toast(e.message ?: "Could not start voice recording.")
        }
    }

    private fun stopRecording() {
        val activeRecorder = recorder ?: return
        val output = recordingFile
        try {
            activeRecorder.stop()
            sample = output?.takeIf { it.isFile && it.length() > 1024 }
            status.text = if (sample != null) "Recording ready · ${sample!!.length() / 1024} KB. Create your clone when ready."
                else "Recording was too short. Please record again."
        } catch (e: Throwable) {
            output?.delete()
            sample = null
            toast("Recording was not usable. Please try again.")
        } finally {
            runCatching { activeRecorder.reset() }
            runCatching { activeRecorder.release() }
            recorder = null
            recordingFile = null
            recordButton.text = "Start Voice Recording"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4103) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startRecordingNow()
            else toast("Microphone permission is needed to record a voice sample.")
        }
    }

    private fun pickSample() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).setType("audio/*")
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(intent, "Upload your voice sample"), 4102)
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 4102 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        worker.execute {
            try {
                val mime = contentResolver.getType(uri)?.lowercase().orEmpty()
                val extension = when (mime) {
                    "audio/mpeg", "audio/mp3" -> "mp3"
                    "audio/wav", "audio/x-wav" -> "wav"
                    "audio/mp4", "audio/x-m4a" -> "m4a"
                    "audio/aac" -> "aac"
                    "audio/ogg" -> "ogg"
                    else -> "audio"
                }
                val file = File(cacheDir, "voice_clone_upload_${System.currentTimeMillis()}.$extension")
                contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Could not read selected audio.")
                runOnUiThread {
                    sample?.takeIf { it != file }?.delete()
                    sample = file
                    status.text = "Uploaded sample ready · ${file.length() / 1024} KB"
                }
            } catch (e: Throwable) {
                runOnUiThread { toast(e.message ?: "Sample upload failed.") }
            }
        }
    }

    private fun createClone() {
        val entry = api
        val file = sample
        if (entry == null) {
            toast("Select and test ElevenLabs in API Manager → TTS first.")
            return
        }
        if (file == null || !file.isFile || file.length() < 1024) {
            toast("Record a voice sample or upload an audio file first.")
            return
        }
        val nameInput = EditText(this).apply { hint = "Voice name"; setText("My Voice") }
        AlertDialog.Builder(this)
            .setTitle("Create Voice Clone")
            .setMessage("Use only your own voice or a voice with explicit permission. The saved clone stays in your ElevenLabs account until you delete it.")
            .setView(nameInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val voiceName = nameInput.text.toString().trim().ifBlank { "My Voice" }
                runRequest("Creating voice clone…") {
                    val boundary = "ChatWorkVoice" + System.nanoTime()
                    val connection = (URL(entry.endpoint.trimEnd('/') + "/v1/voices/add").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 20000
                        readTimeout = 90000
                        doOutput = true
                        setRequestProperty("xi-api-key", entry.apiKey)
                        setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    }
                    try {
                        connection.outputStream.use { out ->
                            fun field(key: String, value: String) {
                                out.write("--$boundary\r\n".toByteArray())
                                out.write("Content-Disposition: form-data; name=\"$key\"\r\n\r\n".toByteArray())
                                out.write(value.toByteArray(Charsets.UTF_8))
                                out.write("\r\n".toByteArray())
                            }
                            field("name", voiceName)
                            field("description", "Voice clone created in ChatWork")
                            out.write("--$boundary\r\n".toByteArray())
                            val extension = file.extension.lowercase()
                            val sampleMime = when (extension) {
                                "mp3" -> "audio/mpeg"
                                "wav" -> "audio/wav"
                                "m4a" -> "audio/mp4"
                                "aac" -> "audio/aac"
                                "ogg" -> "audio/ogg"
                                else -> "application/octet-stream"
                            }
                            out.write("Content-Disposition: form-data; name=\"files\"; filename=\"${file.name}\"\r\n".toByteArray())
                            out.write("Content-Type: $sampleMime\r\n\r\n".toByteArray())
                            file.inputStream().use { it.copyTo(out) }
                            out.write("\r\n--$boundary--\r\n".toByteArray())
                        }
                        val code = connection.responseCode
                        val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                            ?.bufferedReader()?.use { it.readText() }.orEmpty()
                        check(code in 200..299) { "ElevenLabs clone failed · HTTP $code · " + response.take(240) }
                        val voiceId = JSONObject(response).optString("voice_id")
                        check(voiceId.isNotBlank()) { "Provider did not return a voice ID." }
                        prefs.edit()
                            .putString("selected_id", voiceId)
                            .putString("selected_name", voiceName)
                            .putBoolean("jarvis_enabled", false)
                            .apply()
                        file.delete()
                        sample = null
                        runOnUiThread {
                            status.text = "Clone saved to your ElevenLabs account. It remains available until you delete it. Original sample removed from device cache."
                            refresh()
                        }
                        "Voice clone saved: $voiceName"
                    } finally {
                        connection.disconnect()
                    }
                }
            }
            .show()
    }

    private fun generateAndPlay() {
        val entry = api
        val voiceId = prefs.getString("selected_id", null)
        val text = ttsText.text.toString().trim()
        if (entry == null) { toast("Select and test ElevenLabs TTS in API Manager first."); return }
        if (voiceId.isNullOrBlank()) { toast("Create or select a saved clone first."); return }
        if (text.isBlank()) { toast("Enter text to speak."); return }
        runRequest("Generating cloned speech…") {
            val body = JSONObject()
                .put("text", text)
                .put("model_id", "eleven_multilingual_v2")
                .put("voice_settings", JSONObject().put("stability", 0.5).put("similarity_boost", 0.75))
                .toString()
            val connection = (URL(entry.endpoint.trimEnd('/') + "/v1/text-to-speech/" + voiceId + "?output_format=mp3_44100_128").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 90000
                doOutput = true
                setRequestProperty("xi-api-key", entry.apiKey)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "audio/mpeg")
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val bytes = if (code in 200..299) connection.inputStream.use { it.readBytes() }
                    else connection.errorStream?.bufferedReader()?.use { it.readText() }?.toByteArray() ?: ByteArray(0)
                check(code in 200..299) { "Clone speech failed · HTTP $code · " + bytes.toString(Charsets.UTF_8).take(220) }
                check(bytes.size > 128) { "Provider returned empty audio." }
                val output = File(cacheDir, "voice_clone_preview.mp3")
                output.writeBytes(bytes)
                runOnUiThread {
                    runCatching {
                        player?.release()
                        player = MediaPlayer().apply {
                            setDataSource(output.absolutePath)
                            setOnPreparedListener { it.start() }
                            setOnCompletionListener { it.release(); if (player === it) player = null }
                            prepareAsync()
                        }
                    }.onFailure { toast(it.message ?: "Playback failed.") }
                }
                "Cloned voice audio generated."
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun refresh() {
        val entry = api
        if (entry == null) {
            status.text = "Add and test ElevenLabs TTS in API Manager to manage your saved clones."
            return
        }
        runRequest("Loading saved voices…") {
            val connection = (URL(entry.endpoint.trimEnd('/') + "/v1/voices").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("xi-api-key", entry.apiKey)
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = connection.responseCode
                val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                check(code in 200..299) { "Voice list failed · HTTP $code · " + response.take(200) }
                val voices = JSONObject(response).optJSONArray("voices") ?: org.json.JSONArray()
                val rows = (0 until voices.length()).mapNotNull { index ->
                    voices.optJSONObject(index)?.let { it.optString("voice_id") to it.optString("name") }
                }
                runOnUiThread {
                    list.removeAllViews()
                    rows.forEach { (id, name) -> addVoiceRow(name, id) }
                    status.text = "${rows.size} voices in your ElevenLabs account. Your saved clone remains there until you delete it."
                }
                "Saved voice list refreshed."
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun addVoiceRow(name: String, id: String) {
        val selected = prefs.getString("selected_id", null) == id
        val row = LinearLayout(this).apply {
            orientation = 1
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        row.addView(TextView(this).apply {
            text = (if (selected) "✓ " else "") + name + "\n" + id
            textSize = 14f
        })
        row.addView(Button(this).apply {
            text = if (selected) "Selected" else "Select"
            setOnClickListener {
                prefs.edit().putString("selected_id", id).putString("selected_name", name)
                    .putBoolean("jarvis_enabled", false).apply()
                toast("$name selected.")
                refresh()
            }
        })
        row.addView(Button(this).apply {
            text = "Delete"
            setOnClickListener {
                AlertDialog.Builder(this@VoiceCloneActivity)
                    .setMessage("Permanently delete $name from your ElevenLabs account?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ -> deleteVoice(id) }
                    .show()
            }
        })
        list.addView(row)
    }

    private fun deleteVoice(voiceId: String) {
        val entry = api ?: return
        runRequest("Deleting clone…") {
            val connection = (URL(entry.endpoint.trimEnd('/') + "/v1/voices/" + voiceId).openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("xi-api-key", entry.apiKey)
            }
            try {
                val code = connection.responseCode
                val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                check(code in 200..299) { "Delete failed · HTTP $code · " + response.take(180) }
                if (prefs.getString("selected_id", null) == voiceId) {
                    prefs.edit().remove("selected_id").remove("selected_name").putBoolean("jarvis_enabled", false).apply()
                }
                refresh()
                "Voice clone deleted."
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun runRequest(message: String, work: () -> String) {
        runOnUiThread { status.text = message }
        worker.execute {
            try {
                val result = work()
                runOnUiThread { toast(result) }
            } catch (e: Throwable) {
                runOnUiThread { toast(e.message ?: "Voice clone request failed.") }
            }
        }
    }

    private fun toast(value: String) {
        Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        if (recorder != null) stopRecording()
        player?.release()
        player = null
        worker.shutdownNow()
        super.onDestroy()
    }
}