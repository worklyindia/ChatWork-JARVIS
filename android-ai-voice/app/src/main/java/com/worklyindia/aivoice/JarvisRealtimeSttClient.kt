package com.worklyindia.aivoice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Streams 16 kHz mono PCM to Sarvam Saaras v4 and forwards interim captions. */
internal object JarvisRealtimeSttClient {
    private const val RATE = 16000
    private const val FRAME_SAMPLES = 1600

    fun transcribe(
        context: Context,
        entry: JarvisMediaApiStore.Entry,
        language: String,
        shouldContinue: () -> Boolean = { true },
        onRecorderReady: (AudioRecord?) -> Unit = {},
        onPartial: (String) -> Unit
    ): String {
        val started = android.os.SystemClock.elapsedRealtime()
        return try {
            val result = transcribeInternal(context, entry, language, shouldContinue, onRecorderReady, onPartial)
            JarvisApiLogStore.record(context, entry, 200, android.os.SystemClock.elapsedRealtime() - started,
                responseSizeBytes = result.toByteArray(Charsets.UTF_8).size.toLong())
            result
        } catch (error: Throwable) {
            val status = Regex("HTTP\\s+(\\d{3})").find(error.message.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
            JarvisApiLogStore.record(context, entry, status, android.os.SystemClock.elapsedRealtime() - started, errorMessage = error.message)
            throw error
        }
    }

    private fun transcribeInternal(
        context: Context,
        entry: JarvisMediaApiStore.Entry,
        language: String,
        shouldContinue: () -> Boolean,
        onRecorderReady: (AudioRecord?) -> Unit,
        onPartial: (String) -> Unit
    ): String {
        require(entry.provider.id == "sarvam-stt") { "Realtime captions require Sarvam Saaras selected in JARVIS Setup." }
        val lang = when (language) { "hi" -> "hi-IN"; "gu" -> "gu-IN"; "en" -> "en-IN"; else -> "auto" }
        val socketBase = entry.endpoint.trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val modelId = entry.resourceId.takeIf { it.isNotBlank() } ?: "saaras:v4"
        val url = socketBase + "/speech-to-text-realtime/ws?model=" +
            URLEncoder.encode(modelId, "UTF-8") + "&language_code=" + URLEncoder.encode(lang, "UTF-8") +
            "&stream_type=fast&mode=transcribe&endpointing=vad&encoding=linear16&sample_rate=16000&threshold=0.3&silence_duration_ms=700&prefix_padding_ms=300&min_speech_duration_ms=250"
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "16 kHz microphone capture is not supported on this phone." }
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, FRAME_SAMPLES * 4))
        check(recorder.state == AudioRecord.STATE_INITIALIZED) { recorder.release(); "Microphone could not start. Check Android microphone permission." }
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).writeTimeout(15, TimeUnit.SECONDS).build()
        val opened = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val transcript = AtomicReference("")
        val transcriptLock = Any()
        val lastFinalAt = java.util.concurrent.atomic.AtomicLong(0L)
        val failure = AtomicReference<Throwable?>(null)
        val request = Request.Builder().url(url).header("api-subscription-key", entry.apiKey.trim()).build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.countDown() }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    val event = msg.optString("event").ifBlank { msg.optString("type") }
                    val data = msg.optJSONObject("data")
                    val text = msg.optString("transcript")
                        .takeIf { it.isNotBlank() && it != "null" }
                        ?: msg.optString("text").takeIf { it.isNotBlank() && it != "null" }
                        ?: data?.optString("transcript")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: data?.optString("text")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: ""
                    when (event) {
                        "transcript.partial" -> text.trim().takeIf { it.isNotBlank() }?.let(onPartial)
                        "transcript.final" -> {
                            if (text.isNotBlank()) synchronized(transcriptLock) {
                                val previous = transcript.get().trim()
                                val next = text.trim()
                                val left = previous.split(Regex("\\s+")).filter(String::isNotBlank)
                                val right = next.split(Regex("\\s+")).filter(String::isNotBlank)
                                var overlap = 0
                                for (n in minOf(8, left.size, right.size) downTo 1) {
                                    if ((0 until n).all { left[left.size - n + it].equals(right[it], true) }) { overlap = n; break }
                                }
                                val delta = right.drop(overlap).joinToString(" ")
                                transcript.set(listOf(previous, delta).filter(String::isNotBlank).joinToString(" "))
                                lastFinalAt.set(android.os.SystemClock.elapsedRealtime())
                            }
                        }
                        "error" -> {
                            val message = msg.optString("message")
                                .takeIf { it.isNotBlank() && it != "null" }
                                ?: data?.optString("message").orEmpty()
                            failure.set(IllegalStateException(message.ifBlank { "Sarvam realtime STT error" }))
                            completed.countDown()
                        }
                        "session.end" -> completed.countDown()
                    }
                } catch (error: Throwable) { failure.set(error); completed.countDown() }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failure.set(IllegalStateException(
                    response?.let { "Sarvam realtime connection failed · HTTP " + it.code }
                        ?: t.message ?: "Sarvam WebSocket disconnected."
                ))
                opened.countDown(); completed.countDown()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (transcript.get().isBlank() && failure.get() == null) failure.set(IllegalStateException("Sarvam socket closed: " + code + " " + reason))
                completed.countDown()
            }
        })
        val frame = ShortArray(FRAME_SAMPLES)
        try {
            check(opened.await(20, TimeUnit.SECONDS)) { "Timed out connecting to Sarvam realtime STT." }
            failure.get()?.let { throw it }
            recorder.startRecording()
            onRecorderReady(recorder)
            while (completed.count > 0L && shouldContinue() && !Thread.currentThread().isInterrupted) {
                val finalAt = lastFinalAt.get()
                if (finalAt > 0L && android.os.SystemClock.elapsedRealtime() - finalAt >= 3_000L) break
                val count = recorder.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (!shouldContinue()) break
                check(count >= 0) { "Microphone read failed: " + count }
                if (count == 0) continue
                val pcm = ByteArray(count * 2)
                for (i in 0 until count) { val sample = frame[i].toInt(); pcm[i * 2] = (sample and 255).toByte(); pcm[i * 2 + 1] = ((sample shr 8) and 255).toByte() }
                val message = JSONObject().put("event", "audio_input").put("audio", Base64.encodeToString(pcm, Base64.NO_WRAP))
                check(socket.send(message.toString())) { "Could not send live microphone audio to Sarvam." }
            }
            socket.send(JSONObject().put("event", "end").toString())
            completed.await(8, TimeUnit.SECONDS)
            failure.get()?.let { throw it }
            return transcript.get().also { check(it.isNotBlank()) { "No speech was detected. Please try again." } }
        } finally {
            onRecorderReady(null)
            runCatching { recorder.stop() }; recorder.release()
            socket.close(1000, "utterance complete")
            client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll()
        }
    }
}