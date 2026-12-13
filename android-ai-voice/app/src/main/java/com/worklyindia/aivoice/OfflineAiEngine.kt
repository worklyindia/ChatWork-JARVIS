package com.worklyindia.aivoice

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

/**
 * On-device GGUF inference for supported local models through the pinned llama.cpp Android native build.
 * Call loadModel/generate from a background executor, never the Android main thread.
 */
class OfflineAiEngine {
    companion object {
        const val MIN_VALID_MODEL_BYTES = 400_000_000L
        const val MIN_RUNTIME_FREE_RAM_BYTES = 512L * 1024L * 1024L
        // The JNI runtime owns one process-wide llama model. Keep Kotlin state and
        // lifecycle operations process-wide too, so a model test cannot leave a
        // different Activity believing that an unloaded native model is still ready.
        private val processLock = Any()
        @Volatile private var loadedModelPath: String? = null
        @Volatile private var runtimeContext: Context? = null
    }

    val isLoaded: Boolean get() = loadedModelPath != null
    private val nativeAvailable = runCatching { System.loadLibrary("worklyllama") }.isSuccess
    @Volatile private var partialResponseListener: ((String) -> Unit)? = null

    @Suppress("unused")
    private fun onNativeToken(value: String) {
        partialResponseListener?.invoke(value)
    }

    fun loadModel(file: File, context: Context? = null): Boolean = synchronized(processLock) {
        check(nativeAvailable) { "The offline AI native engine is not available in this app build." }
        if (!file.isFile || file.length() < MIN_VALID_MODEL_BYTES) {
            throw IllegalStateException("The offline AI model file is missing or incomplete.")
        }
        if (loadedModelPath == file.absolutePath) {
            runtimeContext = context?.applicationContext ?: runtimeContext
            return true
        }
        // llama.cpp owns one process-wide native model. Unload the previous
        // selection before admitting a different GGUF so two models never overlap.
        if (loadedModelPath != null) {
            nativeUnloadModel()
            loadedModelPath = null
            runtimeContext = null
            JarvisRuntimeArbiter.releaseLocalLlm()
            runCatching { System.gc(); System.runFinalization() }
        }
        // Release the E5 ONNX session before loading a multi-GB local LLM.
        // The two runtimes must not compete for memory on 6 GB handsets.
        JarvisSemanticRuntime.close()
        // Drop reclaimable Java/native caches before mapping the multi-GB GGUF.
        // The weights are memory-mapped by llama.cpp (no mlock), so Android may
        // reclaim clean pages under pressure instead of pinning the whole model.
        runCatching { System.gc(); System.runFinalization() }
        var reserved = false
        if (context != null) {
            val failure = runtimeBudgetFailure(context, file)
            check(failure == null) { failure ?: "Local model runtime budget is unavailable." }
            check(JarvisRuntimeArbiter.acquireLocalLlm(context)) {
                JarvisRuntimeArbiter.localLlmBudgetFailure(context)
                    ?: "Another local inference runtime currently owns the memory budget."
            }
            reserved = true
        }
        val loaded = try {
            nativeLoadModel(file.absolutePath)
        } catch (failure: Throwable) {
            if (reserved) JarvisRuntimeArbiter.finishLocalLlmLoad(false)
            throw failure
        }
        if (reserved) JarvisRuntimeArbiter.finishLocalLlmLoad(loaded)
        loadedModelPath = if (loaded) file.absolutePath else null
        runtimeContext = if (loaded) context?.applicationContext else null
        loaded
    }

    fun generate(prompt: String, onPartial: (String) -> Unit = {}): String = synchronized(processLock) {
        check(loadedModelPath != null) { "Load the offline AI model first." }
        require(prompt.isNotBlank()) { "Enter a message first." }
        runtimeContext?.let { context ->
            val failure = runtimeBudgetFailure(context, loadedModelPath?.let(::File))
            if (failure != null) {
                // A loaded multi-GB model must not remain resident when Android
                // reports low headroom or severe thermal pressure on a 6 GB phone.
                runCatching { nativeUnloadModel() }
                loadedModelPath = null
                runtimeContext = null
                JarvisRuntimeArbiter.releaseLocalLlm()
                partialResponseListener = null
                runCatching { System.gc(); System.runFinalization() }
                throw IllegalStateException(
                    "$failure The local AI model was unloaded to protect ChatWork and Android."
                )
            }
        }
        partialResponseListener = onPartial
        try {
            // Keep a bounded generation budget so supported local models can finish short answers on mobile.
            // The native engine uses a 1024-token context to limit memory pressure on mobile.
            val result = nativeGenerate(prompt.trim().take(1800), 192).trim()
            check(result.isNotEmpty()) { "The model returned an empty response. Try a shorter message or reload the model." }
            result
        } finally {
            partialResponseListener = null
        }
    }

    fun unload() = synchronized(processLock) {
        if (loadedModelPath != null) nativeUnloadModel()
        loadedModelPath = null
        runtimeContext = null
        JarvisRuntimeArbiter.releaseLocalLlm()
        // Let Android reclaim memory-mapped pages after the native model is freed.
        runCatching { System.gc() }
    }

    /** Runtime admission check for the currently loaded multi-GB local model. */
    private fun runtimeBudgetFailure(context: Context, modelFile: File? = null): String? {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return "Android memory information is unavailable."
        val memory = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memory)

        if (memory.lowMemory) {
            return "Android reports low memory. The local model is paused to protect ChatWork."
        }

        val physicalRam = memory.totalMem.coerceAtLeast(0L)
        val minimumAvailable = if (
            physicalRam in (5L * 1024L * 1024L * 1024L)..(7L * 1024L * 1024L * 1024L)
        ) 1_280L * 1024L * 1024L else MIN_RUNTIME_FREE_RAM_BYTES
        if (memory.availMem < minimumAvailable) {
            val availableMb = memory.availMem / (1024L * 1024L)
            val requiredMb = minimumAvailable / (1024L * 1024L)
            return "Only ${availableMb} MB RAM is available; the local model needs at least ${requiredMb} MB free."
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (powerManager != null &&
                powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            ) {
                return "Android reports severe thermal pressure. Wait for the device to cool before local inference."
            }
        }
        return null
    }

    private external fun nativeLoadModel(modelPath: String): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeUnloadModel()
}
