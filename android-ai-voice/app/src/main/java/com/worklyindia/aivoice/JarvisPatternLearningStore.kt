package com.worklyindia.aivoice

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Learns only successful app-selection preferences for coarse intent categories.
 * Message text, contacts, screen contents, and arbitrary user transcripts are
 * deliberately not accepted or persisted.
 */
class JarvisPatternLearningStore(context: Context) {
    data class Suggestion(val packageName: String, val confidence: Float, val observations: Int)
    private data class Entry(
        val category: String,
        val packageName: String,
        var successes: Int,
        var failures: Int,
        var updatedAt: Long
    )

    private val lock = Any()
    private val file = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
    private val entries = linkedMapOf<String, Entry>()

    init { synchronized(lock) { load() } }

    /** Learn only after a user-selected app action succeeded and was independently verified. */
    fun recordSuccessfulSelection(category: String, packageName: String, verified: Boolean) {
        recordVerifiedOutcome(category, packageName, succeeded = true, verified = verified)
    }

    /** Record an explicit, verified outcome. Failed attempts lower future suggestion confidence. */
    fun recordVerifiedOutcome(category: String, packageName: String, succeeded: Boolean, verified: Boolean) =
        synchronized(lock) {
            require(verified) { "Only verified outcomes may be learned." }
            val safeCategory = normalizeCategory(category)
            require(packageName.matches(PACKAGE_NAME)) { "Invalid Android package name." }
            val key = "$safeCategory|$packageName"
            val current = entries[key] ?: Entry(safeCategory, packageName, 0, 0, System.currentTimeMillis())
            if (succeeded) current.successes = (current.successes + 1).coerceAtMost(MAX_OBSERVATIONS)
            else current.failures = (current.failures + 1).coerceAtMost(MAX_OBSERVATIONS)
            current.updatedAt = System.currentTimeMillis()
            entries[key] = current
            prune()
            persist()
        }

    /** A direct user correction rewards the chosen app and penalizes the mistaken prediction. */
    fun recordUserCorrection(category: String, preferredPackage: String, incorrectPackage: String) =
        synchronized(lock) {
            val safeCategory = normalizeCategory(category)
            require(preferredPackage.matches(PACKAGE_NAME) && incorrectPackage.matches(PACKAGE_NAME)) {
                "Invalid Android package name."
            }
            require(preferredPackage != incorrectPackage) { "Correction must identify two different apps." }
            updateOutcome(safeCategory, preferredPackage, succeeded = true)
            updateOutcome(safeCategory, incorrectPackage, succeeded = false)
            prune()
            persist()
        }

    private fun updateOutcome(category: String, packageName: String, succeeded: Boolean) {
        val key = "$category|$packageName"
        val current = entries[key] ?: Entry(category, packageName, 0, 0, System.currentTimeMillis())
        if (succeeded) current.successes = (current.successes + 1).coerceAtMost(MAX_OBSERVATIONS)
        else current.failures = (current.failures + 1).coerceAtMost(MAX_OBSERVATIONS)
        current.updatedAt = System.currentTimeMillis()
        entries[key] = current
    }

    /**
     * Record a foreground app only when the Accessibility service independently
     * observes a window-state transition and the active root reports the same
     * package. Only coarse, known app categories are retained.
     */
    fun recordVerifiedForegroundPackage(packageName: String, verifiedForeground: Boolean) {
        if (!verifiedForeground || !packageName.matches(PACKAGE_NAME)) return
        val category = when (packageName) {
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
            "com.google.android.apps.messaging" -> "messaging"
            "com.google.android.youtube", "com.google.android.apps.youtube.music" -> "media.video"
            "com.google.android.gm", "com.microsoft.office.outlook" -> "email"
            "com.google.android.calendar", "com.samsung.android.calendar" -> "calendar"
            "com.google.android.apps.maps", "com.google.android.apps.navigation" -> "navigation"
            "com.android.settings", "com.android.settings.intelligence" -> "system.settings"
            else -> return
        }
        recordSuccessfulSelection(category, packageName, verified = true)
    }

    fun suggestPackage(category: String): Suggestion? = synchronized(lock) {
        val safeCategory = runCatching { normalizeCategory(category) }.getOrNull() ?: return null
        val ranked = entries.values.filter { it.category == safeCategory }
            .map { it to jarvisPatternConfidence(it.successes, it.failures) }
            .sortedWith(compareByDescending<Pair<Entry, Float>> { it.second }.thenByDescending { it.first.updatedAt })
        val best = ranked.firstOrNull() ?: return null
        val observations = best.first.successes + best.first.failures
        val runnerUp = ranked.getOrNull(1)?.second
        if (!shouldSuggestJarvisPattern(best.first.successes, best.first.failures, runnerUp)) return null
        Suggestion(best.first.packageName, best.second, observations)
    }

    fun clear() = synchronized(lock) {
        entries.clear()
        file.delete()
    }

    private fun normalizeCategory(value: String): String {
        val normalized = value.trim().lowercase()
        require(normalized.matches(CATEGORY)) { "Intent category must be a coarse allow-listed identifier." }
        return normalized
    }

    private fun prune() {
        while (entries.size > MAX_ENTRIES) {
            val oldest = entries.values.minByOrNull { it.updatedAt } ?: break
            entries.remove("${oldest.category}|${oldest.packageName}")
        }
    }

    private fun persist() {
        val array = JSONArray()
        entries.values.forEach { entry ->
            array.put(JSONObject()
                .put("category", entry.category)
                .put("packageName", entry.packageName)
                .put("successes", entry.successes)
                .put("failures", entry.failures)
                .put("updatedAt", entry.updatedAt))
        }
        val bytes = array.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Pattern store exceeded its size limit." }
        var output: FileOutputStream? = null
        try {
            output = file.startWrite()
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
        } catch (error: Exception) {
            output?.let(file::failWrite)
            throw IllegalStateException("Could not save JARVIS app-selection patterns.", error)
        }
    }

    private fun load() {
        if (!file.baseFile.exists()) return
        val bytes = FileInputStream(file.baseFile).use { it.readBytes() }
        require(bytes.size <= MAX_BYTES) { "Stored pattern data is too large." }
        val array = JSONArray(String(bytes, Charsets.UTF_8))
        require(array.length() <= MAX_ENTRIES) { "Stored pattern count is too large." }
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val category = normalizeCategory(item.getString("category"))
            val packageName = item.getString("packageName")
            require(packageName.matches(PACKAGE_NAME))
            val successes = item.getInt("successes")
            require(successes in 1..MAX_OBSERVATIONS)
            val updatedAt = item.getLong("updatedAt")
            require(updatedAt > 0L)
            val failures = item.optInt("failures", 0)
            require(failures in 0..MAX_OBSERVATIONS)
            val entry = Entry(category, packageName, successes, failures, updatedAt)
            entries["$category|$packageName"] = entry
        }
    }

    private companion object {
        const val FILE_NAME = "jarvis-app-patterns-v1.json"
        const val MAX_ENTRIES = 100
        const val MAX_OBSERVATIONS = 100_000
        const val MAX_BYTES = 64 * 1024
        val CATEGORY = Regex("[a-z][a-z0-9_.-]{1,47}")
        val PACKAGE_NAME = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+){1,7}")
    }
}
