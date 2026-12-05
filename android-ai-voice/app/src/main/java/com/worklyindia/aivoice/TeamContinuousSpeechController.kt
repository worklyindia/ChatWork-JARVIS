package com.worklyindia.aivoice

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Foreground full-duplex meeting input. Restarts Android ASR after each utterance
 * and exposes partial user speech so the activity can stop the current AI turn.
 * The controller is active only while the user has explicitly enabled the room mic.
 */
class TeamContinuousSpeechController(
    context: Context,
    private val languageTag: String,
    private val onSpeech: (String) -> Unit,
    private val onBargeIn: () -> Unit,
    private val onStatus: (String) -> Unit
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val recognizer: SpeechRecognizer? =
        if (SpeechRecognizer.isRecognitionAvailable(appContext)) SpeechRecognizer.createSpeechRecognizer(appContext) else null
    @Volatile private var active = false
    @Volatile private var assistantSpeech = ""
    @Volatile private var bargeInSent = false

    init {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                if (active) onStatus("MIC ON · Listening continuously")
            }
            override fun onBeginningOfSpeech() {
                if (active) onStatus("Hearing you…")
            }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (active) onStatus("Processing voice…")
            }
            override fun onError(error: Int) {
                if (active) {
                    onStatus("MIC ON · Reconnecting…")
                    main.postDelayed({ if (active) startRecognition() }, if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 450L)
                }
            }
            override fun onResults(results: android.os.Bundle?) {
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (active && phrase.isNotBlank() && !isAssistantEcho(phrase)) {
                    assistantSpeech = ""
                    bargeInSent = false
                    onSpeech(phrase)
                }
                if (active) main.postDelayed({ if (active) startRecognition() }, 280L)
            }
            override fun onPartialResults(partialResults: android.os.Bundle?) {
                val phrase = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (active && phrase.isNotBlank() && assistantSpeech.isNotBlank() &&
                    !isAssistantEcho(phrase) && !bargeInSent
                ) {
                    bargeInSent = true
                    assistantSpeech = ""
                    onBargeIn()
                }
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
        })
    }

    fun start() {
        check(recognizer != null) { "Speech recognition is unavailable on this device." }
        if (active) return
        active = true
        startRecognition()
    }

    fun stop() {
        active = false
        bargeInSent = false
        runCatching { recognizer?.cancel() }
    }

    fun setAssistantSpeech(text: String) {
        assistantSpeech = text.lowercase(Locale.ROOT)
        bargeInSent = false
    }

    private fun startRecognition() {
        val current = recognizer ?: return
        if (!active) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
        }
        runCatching { current.startListening(intent) }.onFailure {
            onStatus("Reconnecting microphone…")
            main.postDelayed({ if (active) startRecognition() }, 650L)
        }
    }

    private fun isAssistantEcho(phrase: String): Boolean {
        val spoken = assistantSpeech.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
        val heard = phrase.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()
        if (spoken.isBlank() || heard.isBlank()) return false
        if (spoken.contains(heard) || heard.contains(spoken)) return true
        val words = heard.split(Regex("\\s+")).filter { it.length > 2 }
        return words.isNotEmpty() && words.count { spoken.contains(it) }.toFloat() / words.size >= 0.72f
    }

    override fun close() {
        stop()
        runCatching { recognizer?.destroy() }
    }
}