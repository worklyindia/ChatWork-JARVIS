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
            runCatching { activeWorker.join(if (wakeDetected.get()) 10_500L else 900L) }
            if (activeWorker.isAlive) {
                running.set(false)
                runCatching { recorderRef.get()?.stop() }
                runCatching { activeWorker.join(900L) }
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
            val samples = ArrayList<Float>(rate * 6)

            while (running.get() && SystemClock.elapsedRealtime() - startedAt < 15_000L) {
                val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (count <= 0) break
                val now = SystemClock.elapsedRealtime()
                if (now - startedAt < 300L) continue

                if (!wakeDetected.get()) {
                    val phrase = runCatching { wakeSession.accept(buffer, count) }.getOrNull()
                    if (!phrase.isNullOrBlank()) {
                        wakeDetected.set(true)
                        waitForCommandUntil = now + 6_000L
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
                    for (i in 0 until count) samples.add(buffer[i] / 32768.0f)
                } else if (commandStarted) {
                    for (i in 0 until count) samples.add(buffer[i] / 32768.0f)
                    if (now - lastVoiceAt >= 1_000L) break
                }
                if (samples.size >= rate * 10) break
            }
            if (wakeDetected.get() && commandStarted && samples.size >= rate / 5) {
                commandSamples = samples.toFloatArray()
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
