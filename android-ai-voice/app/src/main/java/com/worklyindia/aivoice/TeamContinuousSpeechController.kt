package com.worklyindia.aivoice

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Half-duplex meeting voice input.
 * Partial results are shown live in the meeting composer. A final result is
 * emitted after Android detects the end of the user's utterance. During AI TTS,
 * recognition is cancelled and held until the complete queued reply finishes.
 */
class TeamContinuousSpeechController(
    context: Context,
    private val languageTag: String,
    private val onSpeech: (String) -> Unit,
    private val onPartialSpeech: (String) -> Unit,
    private val onStatus: (String) -> Unit
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val recognizer: SpeechRecognizer? =
        if (SpeechRecognizer.isRecognitionAvailable(appContext)) SpeechRecognizer.createSpeechRecognizer(appContext) else null

    @Volatile private var active = false
    @Volatile private var pausedForAssistant = false

    init {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                if (active && !pausedForAssistant) onStatus("MIC ON · Listening continuously")
            }

            override fun onBeginningOfSpeech() {
                if (active && !pausedForAssistant) onStatus("Hearing you…")
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (active && !pausedForAssistant) onStatus("Processing voice…")
            }

            override fun onError(error: Int) {
                if (active && !pausedForAssistant) {
                    onStatus("MIC ON · Reconnecting…")
                    main.postDelayed(
                        { if (active && !pausedForAssistant) startRecognition() },
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 450L
                    )
                }
            }

            override fun onResults(results: android.os.Bundle?) {
                if (!active || pausedForAssistant) return
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                if (phrase.isNotBlank()) {
                    onPartialSpeech("")
                    onSpeech(phrase)
                }
                main.postDelayed({ if (active && !pausedForAssistant) startRecognition() }, 280L)
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (!active || pausedForAssistant) return
                val phrase = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                if (phrase.isNotBlank()) onPartialSpeech(phrase)
            }

            override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
        })
    }

    fun start() {
        check(recognizer != null) { "Speech recognition is unavailable on this device." }
        if (active) return
        active = true
        pausedForAssistant = false
        startRecognition()
    }

    /** Pause recognition internally during AI audio; keep the meeting mic control visually ON. */
    fun pauseForAssistant() {
        if (!active || pausedForAssistant) return
        pausedForAssistant = true
        onPartialSpeech("")
        onStatus("AI speaking")
        runCatching { recognizer?.cancel() }
    }

    /** Resume only when the recognizer is still active; stop() means the user explicitly turned mic OFF. */
    fun resumeAfterAssistant() {
        if (!active || !pausedForAssistant) return
        pausedForAssistant = false
        onStatus("MIC ON · Listening continuously")
        startRecognition()
    }

    fun stop() {
        active = false
        pausedForAssistant = false
        onPartialSpeech("")
        runCatching { recognizer?.cancel() }
    }

    private fun startRecognition() {
        val current = recognizer ?: return
        if (!active || pausedForAssistant) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            // Ask Android ASR to finalize promptly after the user pauses.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 250L)
        }
        runCatching { current.startListening(intent) }.onFailure {
            onStatus("Reconnecting microphone…")
            main.postDelayed({ if (active && !pausedForAssistant) startRecognition() }, 650L)
        }
    }

    override fun close() {
        stop()
        runCatching { recognizer?.destroy() }
    }
}