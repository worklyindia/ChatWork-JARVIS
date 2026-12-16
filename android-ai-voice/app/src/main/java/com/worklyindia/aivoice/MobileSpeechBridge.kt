package com.worklyindia.aivoice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong

/**
 * Adapter for Android's installed speech-recognition and text-to-speech services.
 * Calls are blocking only for the background worker that invokes them; Android
 * service objects and callbacks are always created/handled on the main looper.
 */
internal object MobileSpeechBridge {
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong(0L)
    private val activeTts = AtomicReference<TextToSpeech?>(null)
    private val activeRecognizer = AtomicReference<SpeechRecognizer?>(null)

    /** Cancels every in-flight recognizer/TTS utterance when the JARVIS session ends. */
    fun stopAll() {
        generation.incrementAndGet()
        main.post {
            runCatching { activeRecognizer.getAndSet(null)?.let { it.cancel(); it.destroy() } }
            runCatching { activeTts.getAndSet(null)?.let { it.stop(); it.shutdown() } }
        }
    }

    fun recognize(context: Context, language: String, timeoutMs: Long = 25_000L): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Mobile speech recognition must run off the main thread." }
        check(SpeechRecognizer.isRecognitionAvailable(context)) {
            "No Android speech-recognition service is installed. Install or enable Google Speech Services."
        }
        val session = generation.get()
        val finished = CountDownLatch(1)
        val result = AtomicReference("")
        val failure = AtomicReference<Throwable?>(null)
        val recognizerRef = AtomicReference<SpeechRecognizer?>(null)
        main.post {
            try {
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                recognizerRef.set(recognizer)
                activeRecognizer.set(recognizer)
                if (generation.get() != session) {
                    recognizer.destroy()
                    finished.countDown()
                    return@post
                }
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        failure.set(IllegalStateException("Android speech recognition failed (code $error). Try again or check Google Speech Services and internet availability."))
                        finished.countDown()
                    }
                    override fun onResults(results: Bundle?) {
                        if (generation.get() == session) {
                            result.set(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
                        }
                        finished.countDown()
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.forLanguageTag(language).toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.forLanguageTag(language).toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                }
                recognizer.startListening(intent)
            } catch (error: Throwable) {
                failure.set(error)
                finished.countDown()
            }
        }
        try {
            if (!finished.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                failure.set(IllegalStateException("Mobile speech recognition timed out."))
            }
        } catch (interrupted: InterruptedException) {
            // Barge-in cancels the recognizer intentionally. Treat that as a
            // cancelled turn, not as a microphone-service failure.
            if (generation.get() != session) {
                Thread.interrupted()
                return ""
            }
            Thread.currentThread().interrupt()
            throw interrupted
        }
        main.post {
            runCatching {
                recognizerRef.getAndSet(null)?.let { recognizer ->
                    activeRecognizer.compareAndSet(recognizer, null)
                    recognizer.destroy()
                }
            }
        }
        if (generation.get() != session) return ""
        failure.get()?.let { throw it }
        return result.get().trim()
    }

    /**
     * Keeps Android ASR alive across its short result segments. Segment text is
     * accumulated and returned once after a genuine trailing-silence window.
     * There is no total command-duration timer; only a no-speech startup timeout.
     */
    fun recognizeContinuous(context: Context, language: String, noSpeechTimeoutMs: Long = 15_000L): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Mobile speech recognition must run off the main thread." }
        check(SpeechRecognizer.isRecognitionAvailable(context)) {
            "No Android speech-recognition service is installed. Install or enable Google Speech Services."
        }
        val session = generation.get()
        val finished = CountDownLatch(1)
        val result = AtomicReference("")
        val recognizerRef = AtomicReference<SpeechRecognizer?>(null)
        val segments = StringBuilder()
        val finalizer = AtomicReference<Runnable?>(null)
        val finalized = java.util.concurrent.atomic.AtomicBoolean(false)
        val speechSeen = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish() {
            if (!finalized.compareAndSet(false, true)) return
            synchronized(segments) { result.set(segments.toString().trim()) }
            finished.countDown()
        }
        fun scheduleFinish(delay: Long) {
            finalizer.getAndSet(null)?.let(main::removeCallbacks)
            val task = Runnable { if (generation.get() == session) finish() }
            finalizer.set(task)
            main.postDelayed(task, delay)
        }
        main.post {
            try {
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                recognizerRef.set(recognizer)
                activeRecognizer.set(recognizer)
                if (generation.get() != session) { finish(); return@post }
                lateinit var listener: RecognitionListener
                val startNextRef = AtomicReference<(() -> Unit)?>(null)
                listener = object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {
                        speechSeen.set(true)
                        finalizer.getAndSet(null)?.let(main::removeCallbacks)
                    }
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { scheduleFinish(3_000L) }
                    override fun onError(error: Int) {
                        if (generation.get() != session || finalized.get()) { finish(); return }
                        val hasText = synchronized(segments) { segments.isNotBlank() }
                        if (hasText) scheduleFinish(3_000L)
                        main.postDelayed({ if (generation.get() == session && !finalized.get()) startNextRef.get()?.invoke() }, 450L)
                    }
                    override fun onResults(results: Bundle?) {
                        if (generation.get() != session || finalized.get()) { finish(); return }
                        val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                        if (phrase.isNotBlank()) speechSeen.set(true)
                        if (phrase.isNotBlank()) synchronized(segments) {
                            val existing = segments.toString().trim()
                            val left = existing.split(Regex("\\s+")).filter(String::isNotBlank)
                            val right = phrase.split(Regex("\\s+")).filter(String::isNotBlank)
                            var overlap = 0
                            for (n in minOf(8, left.size, right.size) downTo 1) {
                                if ((0 until n).all { left[left.size - n + it].equals(right[it], true) }) { overlap = n; break }
                            }
                            val delta = right.drop(overlap).joinToString(" ")
                            if (delta.isNotBlank()) {
                                if (segments.isNotEmpty()) segments.append(" ")
                                segments.append(delta)
                            }
                        }
                        scheduleFinish(3_000L)
                        main.postDelayed({ if (generation.get() == session && !finalized.get()) startNext() }, 280L)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        if (generation.get() == session && !finalized.get()) {
                            speechSeen.set(true)
                            finalizer.getAndSet(null)?.let(main::removeCallbacks)
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                }
                recognizer.setRecognitionListener(listener)
                startNextRef.set {
                    if (generation.get() != session || finalized.get()) {
                        finish()
                    } else {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.forLanguageTag(language).toLanguageTag())
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.forLanguageTag(language).toLanguageTag())
                            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_000L)
                            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
                        }
                        runCatching { recognizer.startListening(intent) }.onFailure {
                            main.postDelayed({ if (generation.get() == session && !finalized.get()) startNext() }, 600L)
                        }
                    }
                }
                main.postDelayed({
                    if (generation.get() == session && !finalized.get() && !speechSeen.get())
                        finish()
                }, noSpeechTimeoutMs)
                startNext()
            } catch (_: Throwable) {
                finish()
            }
        }
        try {
            finished.await()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            return ""
        } finally {
            finalizer.getAndSet(null)?.let(main::removeCallbacks)
            main.post {
                runCatching {
                    recognizerRef.getAndSet(null)?.let { recognizer ->
                        activeRecognizer.compareAndSet(recognizer, null)
                        recognizer.cancel()
                        recognizer.destroy()
                    }
                }
            }
        }
        return if (generation.get() == session) result.get() else ""
    }

    /**
     * Applies gentle prosody presets when Android's system TTS is selected.
     * These are delivery adjustments, not a claim that the assistant literally feels emotions.
     */
    fun speak(
        context: Context,
        text: String,
        language: String,
        emotion: JarvisEmotionEngine.Emotion = JarvisEmotionEngine.Emotion.NEUTRAL,
        timeoutMs: Long = 90_000L,
        voiceGender: String = "female",
        onPlaybackStart: () -> Unit = {},
        onPlaybackEnd: () -> Unit = {},
        onVoiceResolved: (String) -> Unit = {},
        onWord: (String) -> Unit = {}
    ) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Mobile TTS must run off the main thread." }
        val session = generation.get()
        val initialized = CountDownLatch(1)
        val spoken = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val engineRef = AtomicReference<TextToSpeech?>(null)
        val utteranceId = "jarvis-mobile-${System.nanoTime()}"
        main.post {
            try {
                val engine = TextToSpeech(context.applicationContext) { status ->
                    if (generation.get() != session) {
                        runCatching { engineRef.get()?.stop(); engineRef.get()?.shutdown() }
                        initialized.countDown()
                        spoken.countDown()
                    } else if (status != TextToSpeech.SUCCESS) {
                        failure.set(IllegalStateException("Phone Text-to-Speech engine could not initialize. Check Android Text-to-Speech settings."))
                        initialized.countDown()
                        spoken.countDown()
                    } else {
                        val locale = Locale.forLanguageTag(language)
                        val current = engineRef.get()
                        val languageStatus = current?.setLanguage(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                        if (languageStatus == TextToSpeech.LANG_MISSING_DATA || languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                            failure.set(IllegalStateException("Phone TTS does not support the selected language: $language. Install its voice data in Android Text-to-Speech settings."))
                            initialized.countDown()
                            spoken.countDown()
                        } else {
                            val (pitch, rate) = prosody(emotion)
                            current?.setPitch(pitch)
                            current?.setSpeechRate(rate)
                            // Android voice packs often expose gender in their voice IDs.
                            // Prefer a matching local voice when the selected engine provides one.
                            val requestedGender = voiceGender.lowercase(Locale.ROOT)
                                .takeIf { it == "male" || it == "female" } ?: "female"
                            val localeVoices = current?.voices
                                ?.filter { it.locale.language == locale.language }
                                .orEmpty()
                            fun genderOf(voice: android.speech.tts.Voice): String {
                                val identity = (voice.name + " " + voice.features.joinToString(" "))
                                    .lowercase(Locale.ROOT)
                                    .replace('_', ' ')
                                    .replace('-', ' ')
                                val saysFemale = Regex("\\bfemale\\b").containsMatchIn(identity)
                                val saysMale = Regex("\\bmale\\b").containsMatchIn(identity) && !saysFemale
                                return when {
                                    saysFemale -> "female"
                                    saysMale -> "male"
                                    else -> "unknown"
                                }
                            }
                            // Respect a positively identified requested voice. If Android does
                            // not identify the requested gender, prefer a female voice; if its
                            // metadata is also neutral/unknown, use that voice as the female
                            // fallback and keep the portrait female instead of guessing male.
                            val preferredVoice = localeVoices.firstOrNull { genderOf(it) == requestedGender }
                                ?: if (requestedGender == "male") {
                                    localeVoices.firstOrNull { genderOf(it) == "female" }
                                        ?: localeVoices.firstOrNull { genderOf(it) == "unknown" }
                                } else {
                                    localeVoices.firstOrNull { genderOf(it) == "female" }
                                        ?: localeVoices.firstOrNull { genderOf(it) == "unknown" }
                                }
                            if (preferredVoice == null) {
                                val available = localeVoices.take(8).joinToString { it.name }
                                failure.set(IllegalStateException(
                                    "No female or gender-neutral ${locale.displayName} voice is installed. Install another voice in Android Text-to-Speech settings. Available voices: $available"
                                ))
                                initialized.countDown()
                                spoken.countDown()
                            } else if (current?.setVoice(preferredVoice) != TextToSpeech.SUCCESS) {
                                failure.set(IllegalStateException(
                                    "Android could not activate the selected Mobile TTS voice. Check Android Text-to-Speech settings."
                                ))
                                initialized.countDown()
                                spoken.countDown()
                            } else {
                                val resolvedGender = genderOf(preferredVoice).let {
                                    if (it == "male") "male" else "female"
                                }
                                onVoiceResolved(resolvedGender)
                                initialized.countDown()
                                if (generation.get() == session) current?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                                else {
                                    current?.stop()
                                    current?.shutdown()
                                    spoken.countDown()
                                }
                            }
                        }
                    }
                }
                engineRef.set(engine)
                activeTts.set(engine)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {
                        if (id == utteranceId && generation.get() == session) onPlaybackStart()
                    }
                    override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                        if (id == utteranceId && generation.get() == session &&
                            start >= 0 && end > start && end <= text.length
                        ) {
                            val spokenWord = text.substring(start, end).trim()
                            if (spokenWord.isNotEmpty()) onWord(spokenWord)
                        }
                    }
                    override fun onDone(id: String?) {
                        if (id == utteranceId) {
                            onPlaybackEnd()
                            spoken.countDown()
                        }
                    }
                    override fun onStop(id: String?, interrupted: Boolean) {
                        if (id == utteranceId) {
                            onPlaybackEnd()
                            spoken.countDown()
                        }
                    }
                    @Deprecated("Deprecated in Android")
                    override fun onError(id: String?) {
                        if (id == utteranceId) {
                            failure.set(IllegalStateException("Phone TTS playback failed."))
                            onPlaybackEnd()
                            spoken.countDown()
                        }
                    }
                    override fun onError(id: String?, errorCode: Int) {
                        if (id == utteranceId) {
                            failure.set(IllegalStateException("Phone TTS playback failed (code $errorCode)."))
                            onPlaybackEnd()
                            spoken.countDown()
                        }
                    }
                })
            } catch (error: Throwable) {
                failure.set(error)
                initialized.countDown()
                spoken.countDown()
            }
        }
        try {
            if (!initialized.await(15, TimeUnit.SECONDS)) {
                failure.set(IllegalStateException("Phone TTS initialization timed out."))
            }
            if (failure.get() == null && !spoken.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                failure.set(IllegalStateException("Phone TTS playback timed out."))
            }
        } catch (interrupted: InterruptedException) {
            // Wake-word barge-in increments the speech generation and interrupts
            // the blocking worker. End only this utterance and let the assistant
            // process the newly captured command on its next loop.
            if (generation.get() != session) {
                Thread.interrupted()
                return
            }
            Thread.currentThread().interrupt()
            throw interrupted
        }
        main.post {
            runCatching {
                engineRef.getAndSet(null)?.let { engine ->
                    activeTts.compareAndSet(engine, null)
                    if (generation.get() == session) engine.shutdown()
                }
            }
        }
        if (generation.get() != session) return
        failure.get()?.let { throw it }
    }

    private fun prosody(emotion: JarvisEmotionEngine.Emotion): Pair<Float, Float> = when (emotion) {
        JarvisEmotionEngine.Emotion.HAPPY -> 1.07f to 1.04f
        JarvisEmotionEngine.Emotion.SAD -> 0.93f to 0.90f
        JarvisEmotionEngine.Emotion.ANGRY,
        JarvisEmotionEngine.Emotion.FRUSTRATED -> 0.94f to 0.92f
        JarvisEmotionEngine.Emotion.SURPRISED -> 1.10f to 1.06f
        JarvisEmotionEngine.Emotion.AFFECTIONATE -> 0.99f to 0.96f
        JarvisEmotionEngine.Emotion.PLAYFUL -> 1.08f to 1.07f
        JarvisEmotionEngine.Emotion.SHY -> 0.96f to 0.93f
        JarvisEmotionEngine.Emotion.LAUGHING -> 1.12f to 1.09f
        JarvisEmotionEngine.Emotion.NEUTRAL -> 1.0f to 1.0f
    }
}
