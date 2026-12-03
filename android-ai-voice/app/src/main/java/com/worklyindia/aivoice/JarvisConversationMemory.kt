package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-controlled, on-device conversation continuity.
 * Keeps only a small bounded text window; audio is never stored.
 */
object JarvisConversationMemory {
    data class Turn(val user: String, val assistant: String)

    private const val PREFS = "jarvis_conversation_memory_v1"
    private const val TURNS = "turns"
    private const val ENABLED = "enabled"
    private const val MAX_TURNS = 500
    private const val MAX_TEXT = 3_000
    private const val MAX_CONTEXT = 12_000

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(ENABLED, enabled)
        if (!enabled) edit.remove(TURNS)
        check(edit.commit()) { "Could not update JARVIS conversation-memory setting." }
    }

    @Synchronized
    fun remember(context: Context, user: String, assistant: String) {
        if (!isEnabled(context)) return
        val cleanUser = user.trim().take(MAX_TEXT)
        val cleanAssistant = assistant.trim().take(MAX_TEXT)
        if (cleanUser.isBlank() || cleanAssistant.isBlank()) return
        // Never persist a turn containing obvious credentials or payment secrets.
        if (!JarvisAdvancedCorePolicy.isMemoryContentAllowed(cleanUser) ||
            !JarvisAdvancedCorePolicy.isMemoryContentAllowed(cleanAssistant)
        ) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val turns = read(prefs).toMutableList()
        turns += Turn(cleanUser, cleanAssistant)
        while (turns.size > MAX_TURNS) turns.removeAt(0)
        val array = JSONArray()
        turns.forEach { array.put(JSONObject().put("user", it.user).put("assistant", it.assistant)) }
        check(prefs.edit().putString(TURNS, array.toString()).commit()) {
            "Could not save JARVIS conversation context."
        }
    }

    fun recentTurns(context: Context, limit: Int = 30): List<Turn> {
        if (!isEnabled(context)) return emptyList()
        require(limit in 1..MAX_TURNS)
        return read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).takeLast(limit)
    }

    fun context(context: Context, limit: Int = 8): String {
        if (!isEnabled(context)) return ""
        require(limit in 1..MAX_TURNS)
        val turns = read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).takeLast(limit)
        if (turns.isEmpty()) return ""
        val entries = turns.map { "User: ${it.user}\nJARVIS: ${it.assistant}" }.toMutableList()
        while (entries.size > 1 && entries.joinToString("\n").length > MAX_CONTEXT) entries.removeAt(0)
        return entries.joinToString("\n").takeLast(MAX_CONTEXT)
    }

    fun clear(context: Context) {
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(TURNS).commit()) {
            "Could not clear JARVIS conversation history."
        }
    }

    fun turnCount(context: Context): Int =
        if (isEnabled(context)) read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).size else 0

    private fun read(prefs: android.content.SharedPreferences): List<Turn> = runCatching {
        val array = JSONArray(prefs.getString(TURNS, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val user = item.optString("user").take(MAX_TEXT)
            val assistant = item.optString("assistant").take(MAX_TEXT)
            if (user.isBlank() || assistant.isBlank() ||
                !JarvisAdvancedCorePolicy.isMemoryContentAllowed(user) ||
                !JarvisAdvancedCorePolicy.isMemoryContentAllowed(assistant)
            ) null else Turn(user, assistant)
        }.takeLast(MAX_TURNS)
    }.getOrDefault(emptyList())
}

/** Selectable conversation character; the default is a warm JARVIS companion. */
object JarvisCompanionProfile {
    data class Profile(val id: String, val label: String, val directive: String)

    val profiles = listOf(
        Profile(
            "companion", "Warm natural companion",
            "Be warm, attentive, naturally expressive and confident. Speak like a trusted personal assistant, not a robotic helpdesk. Use light humour only when it fits. Acknowledge what the user said before answering, but avoid repetitive filler."
        ),
        Profile(
            "professional", "Professional and precise",
            "Be polished, calm, respectful and precise. Prioritize clear decisions, accurate details and practical next steps. Avoid slang and unnecessary familiarity."
        ),
        Profile(
            "calm", "Calm and concise",
            "Be calm, reassuring and concise. Use short spoken sentences, avoid overexplaining, and expand only when asked."
        ),
        Profile(
            "energetic", "Energetic and friendly",
            "Be upbeat, curious and encouraging without exaggeration. Keep the conversation lively while staying truthful and useful."
        )
    )

    private const val PREFS = "jarvis_companion_profile_v1"
    fun selected(context: Context): Profile {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("profile", "companion")
        return profiles.firstOrNull { it.id == id } ?: profiles.first()
    }
    fun select(context: Context, id: String) {
        require(profiles.any { it.id == id }) { "Unknown JARVIS personality profile." }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("profile", id).commit()) {
            "Could not save JARVIS personality."
        }
    }
    fun promptContext(context: Context): String =
        "Selected JARVIS personality: ${selected(context).label}. ${selected(context).directive} Address the user as Boss occasionally only when natural. Match the user's language and script. Do not imitate any real person's exact voice, identity or catchphrases. Never claim a task is complete without verified evidence."
}
