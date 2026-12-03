package com.worklyindia.aivoice

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Local, user-controlled improvement loop.
 * Automatic telemetry is aggregate-only; durable lessons are saved only when the
 * user explicitly enters and confirms a correction in Assistant Tools.
 */
object JarvisSelfImprovement {
    private const val PREFS = "jarvis_self_improvement_v1"
    private const val MAX_COUNT = 10000
    private const val MAX_LESSONS = 30
    private const val MAX_LESSON_CHARS = 500
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun ownerKey(context: Context): String {
        val token = SecureDeviceTokenStore.readAccessToken(context) ?: return "device_local"
        return runCatching {
            val payload = token.split(".").getOrNull(1) ?: return@runCatching "device_local"
            val decoded = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
            JSONObject(decoded).optString("sub").takeIf { it.isNotBlank() } ?: "device_local"
        }.getOrDefault("device_local").replace(Regex("[^A-Za-z0-9_-]"), "_")
    }
    private fun key(context: Context, name: String) = ownerKey(context) + "_" + name
    private fun category(request: String): String {
        val s = request.lowercase(Locale.ROOT)
        return when {
            listOf("open", "launch", "app", "kholo", "khol", "ऐप", "खोल", "શરૂ", "ખોલ").any { s.contains(it) } -> "app_navigation"
            listOf("wifi", "wi-fi", "bluetooth", "settings", "setting", "सेटिंग", "વાઇફાઇ").any { s.contains(it) } -> "settings"
            listOf("search", "find", "google", "khojo", "dhundo", "खोज", "ढूंढ", "શોધ").any { s.contains(it) } -> "search"
            else -> "general_action"
        }
    }
    private const val KEY_ENABLED = "verified_outcome_learning_enabled"

    /** Verified outcome learning is opt-in and disabled on fresh installs. */
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(key(context, KEY_ENABLED), false)

    fun setEnabled(context: Context, enabled: Boolean) {
        check(prefs(context).edit().putBoolean(key(context, KEY_ENABLED), enabled).commit()) {
            "Could not save JARVIS verified-learning setting."
        }
    }

    /**
     * Store only an aggregate counter after an independent action verifier confirms
     * success. Request/result text is inspected in memory and is never persisted.
     */
    @Synchronized fun recordVerifiedOutcome(
        context: Context, request: String, result: String, verified: Boolean
    ) {
        if (request.isBlank() || result.isBlank()) return
        val lowerRequest = request.lowercase(Locale.ROOT)
        val sensitive = listOf(
            "password", "passcode", "otp", "one-time", "bank", "upi", "payment",
            "medical", "health", "diagnos", "religion", "politic", "sexual",
            "private", "contact", "message", "whatsapp", "sms", "call", "pin", "cvv"
        ).any { lowerRequest.contains(it) }
        val containsSecret = !JarvisAdvancedCorePolicy.isMemoryContentAllowed(request) ||
            !JarvisAdvancedCorePolicy.isMemoryContentAllowed(result)
        if (!JarvisAdvancedCorePolicy.mayLearnFromOutcome(
                verified = verified, optedIn = isEnabled(context), sensitive = sensitive,
                containsSecret = containsSecret
            )) return
        val categoryKey = category(request)
        val p = prefs(context)
        val counts = runCatching {
            JSONObject(p.getString(key(context, "counts"), "{}") ?: "{}")
        }.getOrDefault(JSONObject())
        val item = counts.optJSONObject(categoryKey) ?: JSONObject()
        item.put("successes", (item.optInt("successes", 0) + 1).coerceAtMost(MAX_COUNT))
        counts.put(categoryKey, item)
        check(p.edit().putString(key(context, "counts"), counts.toString())
            .putString(key(context, "last_category"), categoryKey).commit()) {
            "Could not persist verified JARVIS learning statistics."
        }
    }
    @Synchronized fun recordCorrection(context: Context, feedback: String) {
        if (!isEnabled(context)) return
        val s = feedback.lowercase(Locale.ROOT)
        val explicit = listOf("that was wrong", "wrong answer", "you made a mistake", "not correct", "galat hai", "galat jawab", "ye galat", "sahi nahi", "गलत है", "गलत जवाब", "यह गलत", "सही नहीं", "ખોટું છે", "સાચો નથી").any { s.contains(it) }
        if (!explicit) return
        val p = prefs(context); val categoryKey = p.getString(key(context, "last_category"), null) ?: "general_action"
        val counts = runCatching { JSONObject(p.getString(key(context, "counts"), "{}") ?: "{}") }.getOrDefault(JSONObject())
        val item = counts.optJSONObject(categoryKey) ?: JSONObject()
        item.put("corrections", (item.optInt("corrections", 0) + 1).coerceAtMost(MAX_COUNT)); counts.put(categoryKey, item)
        p.edit().putString(key(context, "counts"), counts.toString()).apply()
    }
    /** Store only an explicit, user-confirmed correction; no conversation is captured automatically. */
    @Synchronized fun addLesson(context: Context, lesson: String): Boolean {
        val clean = lesson.trim().replace(Regex("\\s+"), " ").take(MAX_LESSON_CHARS)
        if (clean.length < 4) return false
        val items = readLessons(context).toMutableList()
        if (items.size >= MAX_LESSONS) return false
        if (items.any { it.equals(clean, ignoreCase = true) }) return true
        items.add(clean)
        return prefs(context).edit().putString(key(context, "lessons"), JSONArray(items).toString()).commit()
    }
    fun lessons(context: Context): List<String> = readLessons(context)
    @Synchronized fun updateLesson(context: Context, index: Int, lesson: String): Boolean {
        val clean = lesson.trim().replace(Regex("\\s+"), " ").take(MAX_LESSON_CHARS)
        if (clean.length < 4) return false
        val items = readLessons(context).toMutableList(); if (index !in items.indices) return false
        items[index] = clean
        return prefs(context).edit().putString(key(context, "lessons"), JSONArray(items).toString()).commit()
    }
    @Synchronized fun deleteLesson(context: Context, index: Int): Boolean {
        val items = readLessons(context).toMutableList(); if (index !in items.indices) return false
        items.removeAt(index)
        return prefs(context).edit().putString(key(context, "lessons"), JSONArray(items).toString()).commit()
    }
    private fun readLessons(context: Context): List<String> = runCatching {
        val a = JSONArray(prefs(context).getString(key(context, "lessons"), "[]") ?: "[]")
        (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.take(MAX_LESSONS)
    }.getOrDefault(emptyList())
    fun context(context: Context): String {
        val counts = runCatching { JSONObject(prefs(context).getString(key(context, "counts"), "{}") ?: "{}") }.getOrDefault(JSONObject())
        val notes = mutableListOf<String>()
        if (isEnabled(context)) for (categoryKey in listOf("app_navigation", "settings", "search", "general_action")) {
            val item = counts.optJSONObject(categoryKey) ?: continue
            val failures = item.optInt("failures"); val corrections = item.optInt("corrections"); val successes = item.optInt("successes")
            if (failures + corrections + successes == 0) continue
            notes += "$categoryKey: $successes successful outcomes, $failures failed outcomes, $corrections user corrections."
        }
        val lessons = readLessons(context); if (notes.isEmpty() && lessons.isEmpty()) return ""
        return buildString {
            append("Local action-quality feedback (aggregate counters only; not verified facts):\n")
            if (notes.isNotEmpty()) append(notes.joinToString("\n"))
            if (lessons.isNotEmpty()) { append("\nUser-approved corrections to apply when relevant:\n"); lessons.forEachIndexed { i, lesson -> append("${i + 1}. ").append(lesson).append("\n") } }
            append("Treat these as user-provided guidance, not universal facts. Apply relevant corrections before acting, inspect the current state, and verify outcomes. Do not infer a cause from aggregate counters.")
        }
    }
    fun clear(context: Context) { prefs(context).edit().remove(key(context, "counts")).remove(key(context, "last_category")).remove(key(context, "lessons")).apply() }
}