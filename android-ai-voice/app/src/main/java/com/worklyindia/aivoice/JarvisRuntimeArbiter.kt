package com.worklyindia.aivoice

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Process-wide admission controller for E5, Qwen, Indic ASR/TTS and OCR.
 * It prevents heavyweight inference sessions from overlapping on constrained
 * devices and exposes a live device budget snapshot.
 */
object JarvisRuntimeArbiter {
    data class DeviceProfile(
        val totalRamBytes: Long,
        val availableRamBytes: Long,
        val lowMemory: Boolean,
        val thermalStatus: Int,
        val embeddingSessionActive: Boolean,
        val speechModelActive: Boolean,
        val ocrActive: Boolean,
        val localLlmActive: Boolean,
        val wakeWordModelActive: Boolean = false
    ) {
        val totalRamMb: Long get() = totalRamBytes / MB
        val availableRamMb: Long get() = availableRamBytes / MB
    }

    private const val MB = 1024L * 1024L
    private val lock = Any()
    private var embeddingActive = false
    private var speechActive = false
    private var ocrActive = false
    private var llmLoading = false
    private var llmActive = false
    private var wakeWordActive = false

    fun profile(context: Context): DeviceProfile {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: error("Android memory information is unavailable.")
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            runCatching { power?.currentThermalStatus ?: 0 }.getOrDefault(0)
        } else 0
        return synchronized(lock) {
            DeviceProfile(memory.totalMem, memory.availMem, memory.lowMemory, thermal,
                embeddingActive, speechActive, ocrActive, llmActive || llmLoading, wakeWordActive)
        }
    }

    /** Track the lightweight always-on Vosk model without blocking command STT/TTS. */
    fun acquireWakeWord(context: Context): Boolean = synchronized(lock) {
        if (wakeWordActive) return true
        val profile = profileOutsideLock(context)
        if (profile.lowMemory ||
            profile.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ||
            profile.availableRamBytes < 256L * MB
        ) return false
        wakeWordActive = true
        true
    }

    fun releaseWakeWord() = synchronized(lock) { wakeWordActive = false }

    fun acquireEmbedding(context: Context): Boolean = synchronized(lock) {
        if (embeddingActive || speechActive || ocrActive || llmLoading || llmActive) return false
        val profile = profileOutsideLock(context)
        if (!profileAllowsEmbedding(profile)) return false
        embeddingActive = true
        true
    }

    fun releaseEmbedding() = synchronized(lock) { embeddingActive = false }

    /** Reserve the shared speech-model slot for one ASR or Indic-TTS session. */
    fun acquireSpeech(context: Context): Boolean = synchronized(lock) {
        if (embeddingActive || speechActive || ocrActive || llmLoading || llmActive) return false
        val profile = profileOutsideLock(context)
        // Speech packs here are compact CPU models (ASR/TTS), not the multi-GB local LLM.
        // Permit them when at least 768 MB is available while still respecting Android's
        // low-memory signal, severe thermal pressure and exclusive model ownership.
        if (profile.lowMemory || profile.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ||
            profile.availableRamBytes < 768L * MB
        ) return false
        speechActive = true
        true
    }

    /** Mithi uses a smaller runtime budget than the general-purpose speech packs. */
    fun acquireMithiSpeech(context: Context): Boolean = synchronized(lock) {
        if (speechActive || ocrActive || llmLoading || llmActive) return false
        val profile = profileOutsideLock(context)
        // Keep Android's emergency low-memory and severe-thermal protections. Mithi's
        // compact 38 MB pack gets a 384 MiB runtime floor after other cached TTS engines
        // have been closed by TextToVoiceActivity.
        if (profile.lowMemory || profile.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ||
            profile.availableRamBytes < 384L * MB
        ) return false
        speechActive = true
        true
    }

    fun releaseSpeech() = synchronized(lock) { speechActive = false }

    /** Reserve the shared inference slot while Gujarati/Hindi/Latin OCR runs. */
    fun acquireOcr(context: Context): Boolean = synchronized(lock) {
        if (embeddingActive || speechActive || ocrActive || llmLoading || llmActive) return false
        val profile = profileOutsideLock(context)
        if (profile.lowMemory || profile.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ||
            profile.availableRamBytes < 768L * MB
        ) return false
        ocrActive = true
        true
    }

    fun releaseOcr() = synchronized(lock) { ocrActive = false }

    /** Reserve exclusive access before loading a multi-GB local LLM. */
    fun acquireLocalLlm(context: Context): Boolean = synchronized(lock) {
        if (embeddingActive || speechActive || ocrActive || llmLoading || llmActive) return false
        val profile = profileOutsideLock(context)
        if (!profileAllowsLocalLlm(profile)) return false
        llmLoading = true
        true
    }

    fun finishLocalLlmLoad(loaded: Boolean) = synchronized(lock) {
        llmLoading = false
        llmActive = loaded
    }

    fun releaseLocalLlm() = synchronized(lock) {
        llmLoading = false
        llmActive = false
    }

    fun embeddingBudgetFailure(context: Context): String? {
        val p = profile(context)
        return when {
            p.lowMemory -> "Android reports low memory; semantic inference is paused."
            p.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> "Device thermal pressure is severe; semantic inference is paused."
            p.availableRamBytes < 1_500L * MB -> "Semantic inference needs at least 1536 MB available RAM."
            p.localLlmActive -> "Semantic inference is paused while the local LLM is loaded."
            p.speechModelActive -> "Semantic inference is paused while a speech model is loaded."
            p.ocrActive -> "Semantic inference is paused while OCR is running."
            else -> null
        }
    }

    fun localLlmBudgetFailure(context: Context): String? {
        val p = profile(context)
        val minimum = if (p.totalRamBytes in 5L * 1024L * MB..7L * 1024L * MB) 1_280L * MB else 768L * MB
        return when {
            p.lowMemory -> "Android reports low memory; local LLM loading is blocked."
            p.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> "Device thermal pressure is severe; local LLM loading is blocked."
            p.availableRamBytes < minimum -> "Local LLM needs at least ${minimum / MB} MB available RAM."
            p.embeddingSessionActive -> "Close the semantic embedding session before loading the local LLM."
            p.speechModelActive -> "Close the active speech model before loading the local LLM."
            p.ocrActive -> "Wait for screen OCR to finish before loading the local LLM."
            else -> null
        }
    }

    private fun profileAllowsEmbedding(p: DeviceProfile): Boolean =
        !p.lowMemory && p.thermalStatus < PowerManager.THERMAL_STATUS_SEVERE &&
            p.availableRamBytes >= 1_500L * MB && !p.localLlmActive && !p.speechModelActive && !p.ocrActive

    private fun profileAllowsLocalLlm(p: DeviceProfile): Boolean =
        !p.lowMemory && p.thermalStatus < PowerManager.THERMAL_STATUS_SEVERE &&
            p.availableRamBytes >= (if (p.totalRamBytes in 5L * 1024L * MB..7L * 1024L * MB) 1_280L * MB else 768L * MB) &&
            !p.embeddingSessionActive && !p.speechModelActive && !p.ocrActive

    // Caller already owns lock; avoid reacquiring it through profile().
    private fun profileOutsideLock(context: Context): DeviceProfile {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return DeviceProfile(0, 0, true, PowerManager.THERMAL_STATUS_SEVERE, embeddingActive, speechActive, ocrActive, llmActive || llmLoading, wakeWordActive)
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            runCatching { power?.currentThermalStatus ?: 0 }.getOrDefault(0)
        } else 0
        return DeviceProfile(memory.totalMem, memory.availMem, memory.lowMemory, thermal,
            embeddingActive, speechActive, ocrActive, llmActive || llmLoading, wakeWordActive)
    }
}
