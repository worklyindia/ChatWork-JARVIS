package com.worklyindia.aivoice

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * User-started, bounded soak profiler. It observes the real device while the
 * user exercises JARVIS; it never fabricates load or benchmark scores.
 */
class JarvisRuntimeProfiler(private val context: Context) {
    data class Report(val file: File, val samples: Int, val durationMs: Long,
                      val minAvailableRamMb: Long, val maxPssMb: Long, val maxHeapMb: Long,
                      val maxThermalStatus: Int, val minBatteryPercent: Int)

    private data class Sample(
        val elapsedMs: Long, val totalRamMb: Long, val availableRamMb: Long,
        val pssMb: Long, val heapMb: Long, val thermal: Int,
        val batteryPercent: Int, val batteryTempC: Float, val batteryCurrentMa: Int,
        val processCpuMs: Long,
        val e5: Boolean, val speech: Boolean, val ocr: Boolean, val qwen: Boolean
    )

    private val handler = Handler(Looper.getMainLooper())
    private val samples = mutableListOf<Sample>()
    private var startedAt = 0L
    private var intervalMs = 5_000L
    private var durationMs = 300_000L
    private var running = false
    private var completion: ((Report) -> Unit)? = null
    private val sampler = object : Runnable {
        override fun run() {
            if (!running) return
            capture()
            val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
            if (elapsed >= durationMs) finish()
            else handler.postDelayed(this, intervalMs.coerceAtMost(durationMs - elapsed))
        }
    }

    @Synchronized
    fun start(
        durationMs: Long = 300_000L,
        intervalMs: Long = 5_000L,
        onComplete: (Report) -> Unit
    ): Boolean {
        if (running || durationMs !in 60_000L..1_800_000L || intervalMs !in 1_000L..30_000L ||
            (durationMs + intervalMs - 1L) / intervalMs > 400L
        ) return false
        this.durationMs = durationMs
        this.intervalMs = intervalMs
        this.completion = onComplete
        this.startedAt = android.os.SystemClock.elapsedRealtime()
        samples.clear()
        running = true
        capture()
        handler.postDelayed(sampler, intervalMs)
        return true
    }

    @Synchronized
    fun stop() {
        if (!running) return
        handler.removeCallbacks(sampler)
        finish()
    }

    @Synchronized
    fun isRunning(): Boolean = running

    private fun capture() {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val pssKb = runCatching {
            manager.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss ?: 0
        }.getOrDefault(0)
        val heapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            runCatching { power?.currentThermalStatus ?: 0 }.getOrDefault(0)
        } else 0
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
        val rawTemp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val temp = if (rawTemp >= 0) rawTemp / 10f else -1f
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val currentMicroAmps = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
        val currentMa = if (currentMicroAmps == Int.MIN_VALUE) -1 else currentMicroAmps / 1000
        val processCpuMs = Process.getElapsedCpuTime()
        val profile = runCatching { JarvisRuntimeArbiter.profile(context) }.getOrNull()
        synchronized(this) {
            if (!running) return
            if (samples.size < 400) samples += Sample(
                android.os.SystemClock.elapsedRealtime() - startedAt,
                memory.totalMem / MB, memory.availMem / MB, pssKb / 1024L, heapMb,
                thermal, percent, temp, currentMa, processCpuMs,
                profile?.embeddingSessionActive == true,
                profile?.speechModelActive == true,
                profile?.ocrActive == true,
                profile?.localLlmActive == true
            )
        }
    }

    @Synchronized
    private fun finish() {
        if (!running) return
        running = false
        handler.removeCallbacks(sampler)
        val snapshot = samples.toList()
        val callback = completion
        completion = null
        if (snapshot.isEmpty()) return
        Thread({
            val directory = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
                ?: context.filesDir, "jarvis-profiles")
            directory.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(directory, "jarvis-runtime-profile-$stamp.csv")
            file.bufferedWriter().use { out ->
                out.appendLine("elapsed_ms,total_ram_mb,available_ram_mb,process_pss_mb,java_heap_mb,thermal_status,battery_percent,battery_temp_c,battery_current_ma,process_cpu_ms,e5_active,speech_active,ocr_active,qwen_active")
                snapshot.forEach { s ->
                    out.appendLine(listOf(s.elapsedMs, s.totalRamMb, s.availableRamMb, s.pssMb,
                        s.heapMb, s.thermal, s.batteryPercent, s.batteryTempC, s.batteryCurrentMa, s.processCpuMs,
                        s.e5, s.speech, s.ocr, s.qwen).joinToString(","))
                }
            }
            val report = Report(
                file, snapshot.size, snapshot.last().elapsedMs,
                snapshot.minOf { it.availableRamMb }, snapshot.maxOf { it.pssMb },
                snapshot.maxOf { it.heapMb }, snapshot.maxOf { it.thermal },
                snapshot.filter { it.batteryPercent >= 0 }.minOfOrNull { it.batteryPercent } ?: -1
            )
            handler.post { callback?.invoke(report) }
        }, "JARVIS-runtime-profile-writer").start()
    }

    companion object { private const val MB = 1024L * 1024L }
}
