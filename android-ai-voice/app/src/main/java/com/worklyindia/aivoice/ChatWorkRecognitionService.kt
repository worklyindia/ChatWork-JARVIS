package com.worklyindia.aivoice

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * System recognition-service endpoint required for ChatWork to be enumerated
 * as a complete VoiceInteractionService assistant.
 *
 * JARVIS continues to use its separately configured STT engines (Android speech,
 * Vosk or IndicConformer) for its own conversations. This endpoint returns a clear
 * unsupported error instead of silently claiming a transcription succeeded.
 */
class ChatWorkRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}
