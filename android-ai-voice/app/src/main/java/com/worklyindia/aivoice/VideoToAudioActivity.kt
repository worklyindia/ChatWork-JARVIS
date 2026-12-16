package com.worklyindia.aivoice

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.res.Configuration
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** Extracts the original audio track from a selected video without re-encoding. */
class VideoToAudioActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var dark = false
    private var selectedVideo: Uri? = null
    private var convertedFile: File? = null
    @Volatile private var busy = false
    private lateinit var fileName: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var chooseButton: Button
    private lateinit var convertButton: Button
    private lateinit var downloadButton: Button

    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val fg get() = if (dark) 0xFFECEEF2.toInt() else 0xFF171816.toInt()
    private val muted get() = if (dark) 0xFF9BA3AF.toInt() else 0xFF62645F.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        ChatWorkTheme.applyWindow(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(24))
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(fg)
            contentDescription = "Back"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(52)))
        header.addView(TextView(this).apply {
            text = "Video To Audio"; textSize = 19f; setTextColor(fg)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        root.addView(View(this).apply { setBackgroundColor(if (dark) 0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt()) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(22), 0, dp(18))
        }
        body.addView(TextView(this).apply {
            text = "Extract audio from a video"
            textSize = 23f; setTextColor(fg); setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        body.addView(TextView(this).apply {
            text = "Choose a video from your phone, convert its audio track, then save the audio file to Downloads. The original video is not changed."
            textSize = 14f; setTextColor(muted); setPadding(0, dp(8), 0, dp(20))
        })
        fileName = TextView(this).apply {
            text = "No video selected"; textSize = 14f; setTextColor(fg)
            setPadding(dp(14), dp(16), dp(14), dp(16))
            background = rounded(if (dark) 0xFF171A1F.toInt() else 0xFFFFFFFF.toInt(), if (dark) 0xFF343A44.toInt() else 0xFFD8DAD4.toInt())
        }
        body.addView(fileName, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        chooseButton = button("Choose Video")
        chooseButton.setOnClickListener { chooseVideo() }
        body.addView(chooseButton, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(10) })
        convertButton = button("Convert To Audio")
        convertButton.isEnabled = false
        convertButton.setOnClickListener { startConversion() }
        body.addView(convertButton, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(12) })
        progress = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        body.addView(progress, LinearLayout.LayoutParams(-1, dp(8)))
        status = TextView(this).apply {
            text = "Supported videos depend on the audio codec available in the file."
            textSize = 12f; setTextColor(muted); setPadding(0, dp(8), 0, dp(14))
        }
        body.addView(status)
        downloadButton = button("Download Audio")
        downloadButton.visibility = View.GONE
        downloadButton.setOnClickListener { saveAudio() }
        body.addView(downloadButton, LinearLayout.LayoutParams(-1, dp(52)))
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun chooseVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, REQUEST_VIDEO)
    }

    @Deprecated("Uses the system document picker for broad Android compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_VIDEO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        selectedVideo = uri
        convertedFile?.delete()
        convertedFile = null
        downloadButton.visibility = View.GONE
        fileName.text = queryDisplayName(uri) ?: "Video selected"
        status.text = "Video ready. Tap Convert To Audio."
        convertButton.isEnabled = true
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun startConversion() {
        val source = selectedVideo ?: return
        if (busy) return
        busy = true
        chooseButton.isEnabled = false
        convertButton.isEnabled = false
        progress.visibility = View.VISIBLE
        downloadButton.visibility = View.GONE
        status.text = "Extracting audio… Keep ChatWork open."
        worker.execute {
            val result = runCatching { extractAudio(source) }
            runOnUiThread {
                busy = false
                chooseButton.isEnabled = true
                convertButton.isEnabled = selectedVideo != null
                progress.visibility = View.GONE
                result.onSuccess { file ->
                    convertedFile = file
                    status.text = "Audio conversion complete. Download the extracted audio below."
                    downloadButton.visibility = View.VISIBLE
                }.onFailure { error ->
                    status.text = error.message ?: "Could not extract audio from this video."
                    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun extractAudio(uri: Uri): File {
        val descriptor = contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open the selected video.")
        val extractor = MediaExtractor()
        val output = File(cacheDir, "video-audio-${System.currentTimeMillis()}.m4a")
        var muxer: MediaMuxer? = null
        var started = false
        try {
            descriptor.use { pfd ->
                extractor.setDataSource(pfd.fileDescriptor)
                val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                    extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: error("This video does not contain an audio track.")
                val format = extractor.getTrackFormat(audioTrack)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime !in SUPPORTED_MUXER_AUDIO_MIMES) {
                    error("This video's audio codec ($mime) cannot be exported directly on this Android device.")
                }
                extractor.selectTrack(audioTrack)
                muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val outTrack = muxer.addTrack(format)
                muxer.start()
                started = true
                val buffer = ByteBuffer.allocateDirect(1024 * 1024)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }
            }
            if (started) {
                muxer?.stop()
                started = false
            }
            check(output.isFile && output.length() > 0L) { "No audio data was found in this video." }
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun saveAudio() {
        val source = convertedFile ?: return
        if (!source.isFile || source.length() == 0L) {
            status.text = "Convert the video again before downloading."
            downloadButton.visibility = View.GONE
            return
        }
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "ChatWork-Audio-${System.currentTimeMillis()}.m4a")
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
                if (android.os.Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val collection = if (android.os.Build.VERSION.SDK_INT >= 29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val destination = contentResolver.insert(collection, values) ?: error("Could not create the download file.")
            contentResolver.openOutputStream(destination)?.use { sink ->
                source.inputStream().use { input -> input.copyTo(sink) }
            } ?: error("Could not write the audio file.")
            Toast.makeText(this, "Audio saved to Downloads.", Toast.LENGTH_LONG).show()
            status.text = "Downloaded · Downloads / ChatWork-Audio.m4a"
        }.onFailure {
            Toast.makeText(this, it.message ?: "Audio download failed.", Toast.LENGTH_LONG).show()
        }
    }

    private fun button(textValue: String) = Button(this).apply {
        text = textValue; isAllCaps = false; setTextColor(fg)
    }

    private fun rounded(color: Int, stroke: Int) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(14).toFloat(); setColor(color); setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        worker.shutdownNow()
        convertedFile?.delete()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_VIDEO = 7142
        private val SUPPORTED_MUXER_AUDIO_MIMES = setOf(
            "audio/mp4a-latm", "audio/3gpp", "audio/amr-wb", "audio/opus"
        )
    }
}
