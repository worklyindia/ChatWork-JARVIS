package com.worklyindia.aivoice

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Provider-specific REST adapters. A saved API is used only by its matching audio workflow. */
internal object JarvisCloudSpeechClient {
    private const val TIMEOUT = 45000

    private inline fun <T> withApiLog(context: Context, entry: JarvisMediaApiStore.Entry, block: () -> T): T {
        val started = android.os.SystemClock.elapsedRealtime()
        return try {
            val result = block()
            val size = when (result) { is File -> result.length(); is String -> result.toByteArray(Charsets.UTF_8).size.toLong(); else -> 0L }
            JarvisApiLogStore.record(context, entry, 200, android.os.SystemClock.elapsedRealtime() - started, responseSizeBytes = size)
            result
        } catch (error: Throwable) {
            val status = Regex("HTTP\\s+(\\d{3})").find(error.message.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
            JarvisApiLogStore.record(context, entry, status, android.os.SystemClock.elapsedRealtime() - started, errorMessage = error.message)
            throw error
        }
    }

    fun synthesize(
        context: Context,
        entry: JarvisMediaApiStore.Entry,
        text: String,
        language: String,
        output: File,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onFirstAudioReady: (File) -> Unit = {},
        onPartAudioReady: (Int, Int, File) -> Unit = { _, _, _ -> }
    ): File = withApiLog(context, entry) {
        synthesizeLongText(context, entry, text, language, output, onProgress, onFirstAudioReady, onPartAudioReady)
    }

    /** Split provider-safe utterances, expose the first complete playable segment, then assemble the final file. */
    private fun synthesizeLongText(
        context: Context,
        entry: JarvisMediaApiStore.Entry,
        text: String,
        language: String,
        output: File,
        onProgress: (Int, Int) -> Unit,
        onFirstAudioReady: (File) -> Unit,
        onPartAudioReady: (Int, Int, File) -> Unit
    ): File {
        require(text.isNotBlank()) { "Enter text to generate speech." }
        val parts = splitSpeechText(text, 180)
        val extension = if (entry.provider.id == "elevenlabs") "mp3" else "wav"
        val target = File(output.parentFile, output.nameWithoutExtension + "." + extension)
        val temporary = mutableListOf<File>()
        try {
            parts.forEachIndexed { index, part ->
                val partRequest = File(output.parentFile, output.nameWithoutExtension + "-part-$index.tmp")
                onProgress(index, parts.size)
                val generated = synthesizeInternal(context, entry, part, language, partRequest)
                temporary.add(generated)
                val readyCopy = File(output.parentFile, output.nameWithoutExtension + "-ready-$index.$extension")
                generated.copyTo(readyCopy, overwrite = true)
                onPartAudioReady(index, parts.size, readyCopy)
                if (index == 0) {
                    // A complete provider response is already a valid standalone WAV/MP3.
                    // Publish a separate preview file so later assembly never mutates audio
                    // currently being read by MediaPlayer.
                    val preview = File(output.parentFile, output.nameWithoutExtension + "-preview.$extension")
                    generated.copyTo(preview, overwrite = true)
                    check(preview.isFile && preview.length() > 44L) { "Could not prepare the first playable audio section." }
                    onFirstAudioReady(preview)
                }
                onProgress(index + 1, parts.size)
            }
            if (extension == "mp3") {
                java.io.FileOutputStream(target, false).use { out ->
                    temporary.forEach { file -> file.inputStream().use { input -> input.copyTo(out) } }
                }
            } else {
                java.io.RandomAccessFile(target, "rw").use { wav ->
                    wav.setLength(0L)
                    var pcmBytes = 0L
                    temporary.forEachIndexed { index, file ->
                        java.io.RandomAccessFile(file, "r").use { part ->
                            require(part.length() >= 44L) { "TTS provider returned an invalid WAV segment." }
                            val header = ByteArray(44)
                            part.readFully(header)
                            if (index == 0) wav.write(header)
                            else {
                                val reference = ByteArray(44)
                                wav.seek(0L); wav.readFully(reference)
                                require(header.copyOfRange(24, 36).contentEquals(reference.copyOfRange(24, 36))) {
                                    "TTS provider changed audio format between segments."
                                }
                            }
                            val buffer = ByteArray(32 * 1024)
                            // Header validation above moves the destination cursor; append at EOF.
                            wav.seek(wav.length())
                            part.seek(44L)
                            while (true) {
                                val count = part.read(buffer)
                                if (count < 0) break
                                wav.write(buffer, 0, count)
                                pcmBytes += count
                            }
                        }
                    }
                    require(pcmBytes <= Int.MAX_VALUE.toLong() - 36L) { "Generated WAV exceeds the RIFF file-size limit. Download in smaller sections." }
                    fun writeIntLeAt(position: Long, value: Int) {
                        wav.seek(position)
                        wav.write(value and 255); wav.write((value ushr 8) and 255)
                        wav.write((value ushr 16) and 255); wav.write((value ushr 24) and 255)
                    }
                    writeIntLeAt(4L, (36L + pcmBytes).toInt())
                    writeIntLeAt(40L, pcmBytes.toInt())
                }
            }
            check(target.isFile && target.length() > 44L) { "Could not assemble generated speech audio." }
            return target
        } finally {
            temporary.forEach { runCatching { it.delete() } }
        }
    }

    private fun splitSpeechText(text: String, maxChars: Int): List<String> {
        val result = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.isNotEmpty()) {
            if (remaining.length <= maxChars) {
                result.add(remaining)
                break
            }
            val sentenceBoundary = remaining.lastIndexOfAny(charArrayOf('.', '!', '?', '।', '\n'), maxChars)
            val wordBoundary = remaining.lastIndexOf(' ', maxChars)
            val cut = when {
                sentenceBoundary > maxChars / 2 -> sentenceBoundary + 1
                wordBoundary > 0 -> wordBoundary
                else -> maxChars
            }
            result.add(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut).trimStart()
        }
        return result.filter(String::isNotBlank)
    }

    private fun synthesizeInternal(context: Context, entry: JarvisMediaApiStore.Entry, text: String, language: String, output: File): File {
        require(text.isNotBlank()) { "Enter text to generate speech." }
        val base = entry.endpoint.trimEnd('/')
        val bytes: ByteArray
        val extension: String
        when (entry.provider.id) {
            "groq-tts" -> {
                require(language == "en" || language == "ar") { "Groq Orpheus currently supports English and Arabic only. Choose a provider with Hindi/Gujarati support for those languages." }
                val voice = entry.resourceId.ifBlank { error("Select a saved Groq Orpheus voice in JARVIS Setup.") }
                val model = if (voice in setOf("fahad","sultan","lulwa","noura","abdullah","aisha")) "canopylabs/orpheus-arabic-saudi" else "canopylabs/orpheus-v1-english"
                require(text.length <= 200) { "Groq Orpheus supports up to 200 characters per request." }
                val body = JSONObject().put("model", model).put("voice", voice).put("input", text)
                    .put("response_format", "wav").toString()
                bytes = requestBytes("$base/audio/speech", entry.apiKey, "Authorization", "Bearer ", body)
                extension = "wav"
            }
            "deepgram-tts" -> {
                val model = entry.resourceId.ifBlank { error("Select a saved Deepgram Aura voice/model in JARVIS Setup.") }
                val body = JSONObject().put("text", text).toString()
                bytes = requestBytes("$base/v1/speak?model=$model", entry.apiKey, "Authorization", "Token ", body)
                extension = "wav"
            }
            "elevenlabs" -> {
                val voiceId = entry.resourceId.ifBlank { error("Select a saved ElevenLabs voice in JARVIS Setup.") }
                val body = JSONObject().put("text", text).put("model_id", "eleven_multilingual_v2")
                    .put("voice_settings", JSONObject().put("stability", 0.48).put("similarity_boost", 0.78)).toString()
                bytes = requestBytes("$base/v1/text-to-speech/$voiceId?output_format=mp3_44100_128",
                    entry.apiKey, "xi-api-key", "", body)
                extension = "mp3"
            }
            "maya-clone" -> {
                require(language in setOf("hi", "en", "gu")) { "Maya personal voice supports Hindi, English and Gujarati only." }
                val voiceId = entry.resourceId.ifBlank { error("Enroll and select your saved personal voice in Personal Voice Clone.") }
                val body = JSONObject().put("model", "maya3").put("input", text)
                    .put("language", language).put("voice", voiceId).put("response_format", "wav").toString()
                bytes = requestBytes("$base/v1/audio/speech", entry.apiKey, "Authorization", "Bearer ", body)
                extension = "wav"
            }
            "sarvam" -> {
                val lang = when (language) { "hi" -> "hi-IN"; "gu" -> "gu-IN"; else -> "en-IN" }
                val body = JSONObject().put("text", text).put("target_language_code", lang)
                    .put("model", "bulbul:v4-flash").put("speaker", entry.resourceId.ifBlank { error("Select a saved Sarvam speaker in JARVIS Setup.") }).toString()
                val response = requestBytes("$base/text-to-speech", entry.apiKey, "api-subscription-key", "", body)
                val audio = JSONObject(response.toString(Charsets.UTF_8)).optJSONArray("audios")
                require(audio != null && audio.length() > 0) { "Sarvam returned no generated audio." }
                bytes = Base64.decode(audio.getString(0), Base64.DEFAULT)
                extension = "wav"
            }
            else -> error("Cloud TTS adapter is not available for ${entry.provider.label} yet. Choose Groq, Deepgram, ElevenLabs or Sarvam.")
        }
        require(bytes.size > 44) { "The provider returned an empty or invalid audio response." }
        val target = File(output.parentFile, output.nameWithoutExtension + "." + extension)
        target.writeBytes(bytes)
        check(target.isFile && target.length() > 44) { "Could not save generated audio." }
        if (target != output) output.delete()
        return target
    }

    fun transcribe(context: Context, entry: JarvisMediaApiStore.Entry, uri: Uri, language: String): String =
        withApiLog(context, entry) { transcribeInternal(context, entry, uri, language) }

    private fun transcribeInternal(context: Context, entry: JarvisMediaApiStore.Entry, uri: Uri, language: String): String {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "audio/m4a"
        val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.takeIf { it.isNotBlank() } ?: "recording.m4a"
        if (entry.provider.id == "sarvam-stt") {
            val durationMs = android.media.MediaMetadataRetriever().run {
                try {
                    setDataSource(context, uri)
                    extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally {
                    release()
                }
            }
            require(durationMs == null || durationMs <= 30_000L) {
                "Sarvam Saaras REST transcription supports audio up to 30 seconds per request. Trim the clip or use a supported batch workflow."
            }
        }
        val audio = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 40 * 1024 * 1024) { "Audio file exceeds the 40 MB cloud transcription limit." }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: error("Could not read the selected audio file.")
        return transcribeBytes(entry, audio, fileName, mime, language)
    }

    /**
     * Long-file STT pipeline: decode locally into <=30s WAV requests, upload each section,
     * and publish cumulative text immediately after each provider response.
     */
    fun transcribeStreaming(context: Context, entry: JarvisMediaApiStore.Entry, uri: Uri, language: String, onPartial: (String) -> Unit): String = withApiLog(context, entry) {
        val combined = StringBuilder()
        var previousText = ""
        var previousTail = FloatArray(0)
        var section = 0
        try {
            val decodedSamples = AudioFileDecoder.decodeChunks(context, uri, onChunk = { chunk ->
                if (chunk.none { it.isFinite() && kotlin.math.abs(it) > 0.0001f }) { chunk.fill(0f); return@decodeChunks }
                section++
                // 29 seconds plus a 1-second overlap stays within Sarvam's 30-second REST request limit.
                val requestSamples = FloatArray(previousTail.size + chunk.size)
                previousTail.copyInto(requestSamples)
                chunk.copyInto(requestSamples, previousTail.size)
                try {
                    val wav = pcm16Wav(requestSamples, OfflineSpeechRecognizer.SAMPLE_RATE)
                    val part = transcribeBytes(entry, wav, "chatwork-section-$section.wav", "audio/wav", language)
                    val clean = removeTranscriptOverlap(previousText, part)
                    if (clean.isNotBlank()) {
                        if (combined.isNotEmpty()) combined.append(" ")
                        combined.append(clean)
                        previousText = part
                        onPartial(combined.toString())
                    }
                } finally { requestSamples.fill(0f) }
                previousTail.fill(0f)
                previousTail = chunk.takeLast(OfflineSpeechRecognizer.SAMPLE_RATE).toFloatArray()
                chunk.fill(0f)
            })
            check(decodedSamples > 0L && combined.isNotBlank()) { "No speech was recognized in the selected audio." }
            combined.toString().trim()
        } finally { previousTail.fill(0f) }
    }

    private fun removeTranscriptOverlap(previous: String, current: String): String {
        if (previous.isBlank() || current.isBlank()) return current
        val left = previous.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val right = current.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        for (count in minOf(8, left.size, right.size) downTo 1) {
            if ((0 until count).all { left[left.size - count + it].equals(right[it], ignoreCase = true) }) return right.drop(count).joinToString(" ")
        }
        return current
    }

    private fun pcm16Wav(samples: FloatArray, sampleRate: Int): ByteArray {
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = (samples[i].coerceIn(-1f, 1f) * if (samples[i] < 0f) 32768f else 32767f).toInt()
            pcm[i * 2] = value.toByte()
            pcm[i * 2 + 1] = (value shr 8).toByte()
        }
        return ByteArrayOutputStream(44 + pcm.size).apply {
            fun ascii(value: String) { write(value.toByteArray(Charsets.US_ASCII)) }
            fun intLe(value: Int) { write(value and 255); write((value shr 8) and 255); write((value shr 16) and 255); write((value shr 24) and 255) }
            fun shortLe(value: Int) { write(value and 255); write((value shr 8) and 255) }
            ascii("RIFF"); intLe(36 + pcm.size); ascii("WAVE"); ascii("fmt "); intLe(16)
            shortLe(1); shortLe(1); intLe(sampleRate); intLe(sampleRate * 2); shortLe(2); shortLe(16)
            ascii("data"); intLe(pcm.size); write(pcm)
        }.toByteArray()
    }
    /** Uploads a live 16 kHz mono microphone utterance as a standards-compliant WAV file. */
    fun transcribePcm16(
        context: Context,
        entry: JarvisMediaApiStore.Entry,
        samples: FloatArray,
        language: String,
        sampleRate: Int = 16000
    ): String = withApiLog(context, entry) { transcribePcm16Internal(entry, samples, language, sampleRate) }

    private fun transcribePcm16Internal(
        entry: JarvisMediaApiStore.Entry,
        samples: FloatArray,
        language: String,
        sampleRate: Int
    ): String {
        require(samples.isNotEmpty()) { "No microphone audio was captured." }
        val maxSeconds = if (entry.provider.id == "sarvam-stt") 30 else 90
        require(samples.size <= sampleRate * maxSeconds) {
            if (entry.provider.id == "sarvam-stt") {
                "Sarvam Saaras REST transcription supports audio up to 30 seconds per request."
            } else {
                "Live utterance exceeds the 90-second cloud transcription limit."
            }
        }
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = (samples[i].coerceIn(-1f, 1f) * if (samples[i] < 0f) 32768f else 32767f).toInt()
            pcm[i * 2] = (value and 0xff).toByte()
            pcm[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        val wav = ByteArrayOutputStream(44 + pcm.size).apply {
            fun writeAscii(value: String) { write(value.toByteArray(Charsets.US_ASCII)) }
            fun writeIntLe(value: Int) {
                write(value and 0xff); write((value shr 8) and 0xff)
                write((value shr 16) and 0xff); write((value shr 24) and 0xff)
            }
            fun writeShortLe(value: Int) { write(value and 0xff); write((value shr 8) and 0xff) }
            writeAscii("RIFF"); writeIntLe(36 + pcm.size); writeAscii("WAVE")
            writeAscii("fmt "); writeIntLe(16); writeShortLe(1); writeShortLe(1)
            writeIntLe(sampleRate); writeIntLe(sampleRate * 2); writeShortLe(2); writeShortLe(16)
            writeAscii("data"); writeIntLe(pcm.size); write(pcm)
        }.toByteArray()
        return transcribeBytes(entry, wav, "jarvis-live-mic.wav", "audio/wav", language)
    }

    private fun transcribeBytes(
        entry: JarvisMediaApiStore.Entry,
        audio: ByteArray,
        fileName: String,
        mime: String,
        language: String
    ): String {
        require(audio.isNotEmpty()) { "Selected audio is empty." }
        require(audio.size <= 40 * 1024 * 1024) { "Audio exceeds the 40 MB cloud transcription limit." }
        val base = entry.endpoint.trimEnd('/')
        return when (entry.provider.id) {
            "groq-whisper" -> {
                val fields = linkedMapOf("model" to entry.resourceId.ifBlank { "whisper-large-v3-turbo" }, "response_format" to "json")
                if (language in setOf("hi", "gu", "en")) fields["language"] = language
                val response = multipart("$base/audio/transcriptions", entry.apiKey, "Authorization", "Bearer ",
                    fields, fileName, mime, audio)
                JSONObject(response.toString(Charsets.UTF_8)).optString("text").trim()
            }
            "deepgram-stt" -> {
                val lang = if (language in setOf("hi", "gu", "en")) language else "en"
                val url = "$base/v1/listen?model="+URLEncoder.encode(entry.resourceId.ifBlank { "nova-3" }, "UTF-8")+"&smart_format=true&language=" + URLEncoder.encode(lang, "UTF-8")
                val response = requestRaw(url, entry.apiKey, "Authorization", "Token ", mime, audio)
                val root = JSONObject(response.toString(Charsets.UTF_8))
                root.optJSONObject("results")?.optJSONArray("channels")?.optJSONObject(0)
                    ?.optJSONArray("alternatives")?.optJSONObject(0)?.optString("transcript").orEmpty().trim()
            }
            "elevenlabs-stt" -> {
                val fields = linkedMapOf("model_id" to entry.resourceId.ifBlank { "scribe_v2" })
                if (language in setOf("hi", "gu", "en")) fields["language_code"] = when (language) { "hi" -> "hin"; "gu" -> "guj"; else -> "eng" }
                val response = multipart("$base/v1/speech-to-text", entry.apiKey, "xi-api-key", "",
                    fields, fileName, mime, audio)
                JSONObject(response.toString(Charsets.UTF_8)).optString("text").trim()
            }
            "sarvam-stt" -> {
                val fields = linkedMapOf("model" to entry.resourceId.ifBlank { "saaras:v4" }, "mode" to "transcribe")
                if (language in setOf("hi", "gu", "en")) fields["language_code"] = when (language) {
                    "hi" -> "hi-IN"; "gu" -> "gu-IN"; else -> "en-IN"
                }
                val response = multipart("$base/speech-to-text", entry.apiKey, "api-subscription-key", "",
                    fields, fileName, mime, audio)
                val root = JSONObject(response.toString(Charsets.UTF_8))
                root.optString("transcript").ifBlank { root.optString("text") }.trim()
            }
            else -> error("Cloud STT adapter is not available for ${entry.provider.label} yet. Choose Groq Whisper, Deepgram, ElevenLabs Scribe or Sarvam Saaras.")
        }.also { check(it.isNotBlank()) { "The provider returned an empty transcript. Check the audio language and API quota." } }
    }

    private fun requestBytes(url: String, key: String, authHeader: String, prefix: String, body: String): ByteArray =
        requestRaw(url, key, authHeader, prefix, "application/json", body.toByteArray(Charsets.UTF_8))

    private fun requestRaw(url: String, key: String, authHeader: String, prefix: String, contentType: String, body: ByteArray): ByteArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT
            readTimeout = TIMEOUT
            doOutput = true
            setRequestProperty(authHeader, prefix + key.trim())
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("Accept", "*/*")
        }
        try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes() } ?: byteArrayOf()
            check(code in 200..299) { "Cloud audio API failed · HTTP $code · " + response.toString(Charsets.UTF_8).take(240) }
            return response
        } finally { connection.disconnect() }
    }

    private fun multipart(
        url: String, key: String, authHeader: String, prefix: String,
        fields: Map<String, String>, fileName: String, mime: String, audio: ByteArray
    ): ByteArray {
        val boundary = "ChatWorkAudio" + System.nanoTime().toString()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT
            readTimeout = TIMEOUT
            doOutput = true
            setRequestProperty(authHeader, prefix + key.trim())
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { out ->
                fields.forEach { (name, value) ->
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
                    out.write(value.toByteArray())
                    out.write("\r\n".toByteArray())
                }
                out.write("--$boundary\r\n".toByteArray())
                out.write("Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n".toByteArray())
                out.write("Content-Type: $mime\r\n\r\n".toByteArray())
                out.write(audio)
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes() } ?: byteArrayOf()
            check(code in 200..299) { "Cloud transcription API failed · HTTP $code · " + response.toString(Charsets.UTF_8).take(240) }
            return response
        } finally { connection.disconnect() }
    }
}
