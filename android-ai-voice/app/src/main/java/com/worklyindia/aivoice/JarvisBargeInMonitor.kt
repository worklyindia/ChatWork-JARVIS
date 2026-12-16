package com.worklyindia.aivoice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

/**
 * While JARVIS is busy, this monitor listens ONLY for the configured English
 * wake phrase using the already-loaded on-device Vosk session. Ordinary speech
 * is discarded. Audio is kept in memory only after the wake phrase is detected.
 */
internal class JarvisBargeInMonitor(
    private val wakeSession: WakeWordEngineFactory.Session,
    private val onWakeDetected: () -> Unit,
    private val onCommandCaptured: (FloatArray) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val wakeDetected = AtomicBoolean(false)
    private val recorderRef = AtomicReference<AudioRecord?>(null)
    private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread({ monitorLoop() }, "ChatWork-WakeGate").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        // Once the exact wake phrase has been heard, give the user time to say
        // the command even if the AI operation or TTS finishes first.
        if (!wakeDetected.get()) {
            running.set(false)
            runCatching { recorderRef.get()?.stop() }
        }
        val activeWorker = worker
        if (activeWorker != null && activeWorker !== Thread.currentThread()) {
            if (wakeDetected.get()) {
                // Once the wake phrase is accepted, do not truncate a long command
                // merely because the assistant's foreground operation has returned.
                // The monitor exits itself after the user's trailing-silence window.
                while (activeWorker.isAlive) runCatching { activeWorker.join(1_000L) }
            } else {
                runCatching { activeWorker.join(900L) }
                if (activeWorker.isAlive) {
                    running.set(false)
                    runCatching { recorderRef.get()?.stop() }
                    runCatching { activeWorker.join(900L) }
                }
            }
        }
    }

    private fun monitorLoop() {
        var commandSamples: FloatArray? = null
        var echoCanceler: AcousticEchoCanceler? = null
        var recorder: AudioRecord? = null
        try {
            val rate = WakeWordEngineFactory.SAMPLE_RATE
            val minBuffer = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) return
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, 4096)
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return
            recorderRef.set(recorder)
            if (!running.get()) return
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = runCatching {
                    AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            }
            recorder.startRecording()
            val buffer = ShortArray(320)
            val startedAt = SystemClock.elapsedRealtime()
            var commandStarted = false
            var lastVoiceAt = 0L
            var waitForCommandUntil = 0L
            val pcmBytes = java.io.ByteArrayOutputStream(rate * 4)

            while (running.get()) {
                val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (count <= 0) break
                val now = SystemClock.elapsedRealtime()
                if (now - startedAt < 300L) continue

                if (!wakeDetected.get()) {
                    val phrase = runCatching { wakeSession.accept(buffer, count) }.getOrNull()
                    if (!phrase.isNullOrBlank()) {
                        wakeDetected.set(true)
                        waitForCommandUntil = now + 15_000L
                        runCatching { wakeSession.reset() }
                        runCatching { onWakeDetected() }
                    }
                    // Do not buffer or retain any audio before the English wake phrase.
                    continue
                }

                if (!commandStarted && now > waitForCommandUntil) break

                var energy = 0.0
                for (i in 0 until count) {
                    val sample = buffer[i].toDouble()
                    energy += sample * sample
                }
                val rms = sqrt(energy / count)
                if (rms >= 600.0) {
                    commandStarted = true
                    lastVoiceAt = now
                    for (i in 0 until count) { val sample = buffer[i].toInt(); pcmBytes.write(sample and 255); pcmBytes.write((sample shr 8) and 255) }
                } else if (commandStarted) {
                    for (i in 0 until count) { val sample = buffer[i].toInt(); pcmBytes.write(sample and 255); pcmBytes.write((sample shr 8) and 255) }
                    if (now - lastVoiceAt >= 3_000L) break
                }
            }
            if (wakeDetected.get() && commandStarted && pcmBytes.size() >= rate / 5 * 2) {
                val bytes = pcmBytes.toByteArray()
                commandSamples = FloatArray(bytes.size / 2) { index ->
                    val low = bytes[index * 2].toInt() and 255
                    val high = bytes[index * 2 + 1].toInt()
                    ((low or (high shl 8)).toShort()).toFloat() / 32768.0f
                }
                bytes.fill(0)
            }
        } catch (_: SecurityException) {
            // Microphone permission may have been revoked while the session is open.
        } catch (_: IllegalStateException) {
            // Some Android audio HALs do not permit concurrent capture during playback.
        } finally {
            running.set(false)
            runCatching { echoCanceler?.enabled = false; echoCanceler?.release() }
            recorderRef.compareAndSet(recorder, null)
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
        }
        commandSamples?.let { samples ->
            // The captured command is passed to local STT and is never persisted here.
            runCatching { onCommandCaptured(samples) }
        }
    }
}
