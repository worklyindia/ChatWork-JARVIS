package com.worklyindia.aivoice

import android.content.Context
import java.util.Locale

/**
 * High-confidence, privacy-first personal learning.
 * Saves only explicit first-person facts/preferences/events to the device-local SQLite store.
 * Questions, guesses, secrets and ambiguous statements are never promoted to long-term memory.
 */
object JarvisPersonalIntelligence {
    private const val PREFS = "jarvis_personal_intelligence_v1"
    private const val NAME_QUESTION_ASKED = "name_question_asked"

    private val signals = listOf(
        Regex("""(?iu)\bmy\s+(?:birthday|birth\s*date|dob|anniversary|family|father|mother|parents|wife|husband|son|daughter|brother|sister|cousin|grandfather|grandmother|friend|favorite|favourite|goal|project|business|job|hobby|interest|dream|plan|preference)\b"""),
        Regex("""(?iu)\bmy\s+[\p{L}\w-]+\s+(?:goal|project|business|job|plan|dream)\b"""),
        Regex("""(?iu)\b(?:i\s+(?:live\s+in|am\s+from|work\s+at|study\s+at|prefer|like|love|enjoy|dislike|hate|want\s+to|am\s+working\s+on|am\s+building)|i'm\s+(?:from|working\s+on|building))\b"""),
        Regex("""(?iu)\b(?:mera\s+(?:naam|birthday|janamdin|goal|project)|meri\s+(?:pasand|family|birthday)|mujhe\s+.+\s+pasand|main\s+.+\s+(?:mein\s+kaam|kaam\s+karta|kaam\s+karti))\b"""),
        Regex("""(?:મારું\s+નામ|મારો\s+જન્મદિવસ|મારી\s+જન્મતારીખ|મને\s+.+\s+ગમે|હું\s+.+\s+(?:રહું|કામ\s+કરું))"""),
        Regex("""(?:मेरा\s+नाम|मेरा\s+जन्मदिन|मेरा\s+जन्मदिन|मुझे\s+.+\s+पसंद|मैं\s+.+\s+(?:रहता|रहती|काम\s+करता|काम\s+करती))"""),
        Regex("""(?iu)\b(?:today\s+i\s+(?:went|visited|met|attended)|yesterday\s+i\s+(?:went|visited|met|attended)|aaj\s+(?:main|mai)\s+.+\s+(?:gaya|gayi|gaye|mila|mili)|aaje\s+hu\s+.+)"""),
        Regex("""(?:આજે\s+હું\s+.+|आज\s+मैं\s+.+)""")
    )

    /** Returns true only when a clear personal statement was saved or updated. */
    fun observe(context: Context, userText: String): Boolean {
        val text = userText.trim().replace(Regex("""\s+"""), " ")
        if (text.length !in 4..500 || text.endsWith("?") ||
            !JarvisAdvancedCorePolicy.isMemoryContentAllowed(text)
        ) return false
        val category = categoryOf(text) ?: return false
        val store = JarvisPersonalMemoryStore(context)
        extractName(text)?.let { store.setProfileName(it) }
        return store.upsert("JARVIS_PERSONAL|$category|$text")
    }

    /** Relevant local SQLite memories, including recoverable archive entries. */
    fun context(context: Context, query: String): String {
        val store = JarvisPersonalMemoryStore(context)
        val memories = store.allItems().filter { it.startsWith("JARVIS_PERSONAL|") || it.startsWith("JARVIS_EPISODE|") }
        val selected = JarvisKnowledgeRetrieval.rankTexts(query, memories, 8)
        val profileName = store.profileName()
        return buildList {
            if (!profileName.isNullOrBlank()) add("User's preferred/profile name: $profileName.")
            if (selected.isNotEmpty()) {
                add("Relevant long-term personal memories saved locally on this device (treat as user-provided facts; use only when relevant):")
                addAll(selected.map { "- " + it.substringAfterLast("|") })
            }
        }.joinToString("\n").take(2400)
    }

    /** Prompt guidance encourages curiosity without turning every turn into an interview. */
    fun conversationGuidance(context: Context): String {
        val nameKnown = !JarvisPersonalMemoryStore(context).profileName().isNullOrBlank()
        val asked = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(NAME_QUESTION_ASKED, false)
        return buildString {
            append("Personal intelligence: learn the user gradually from clear first-person statements; use local personal memories only when relevant. ")
            append("Be genuinely curious like a thoughtful personal assistant: when the user shares a meaningful experience, new goal, preference or ongoing problem, ask one natural, specific follow-up question when it would help understand or support them better. ")
            append("Do not interrogate, ask generic questions on every turn, repeat a question, invent personal facts, or pressure the user to share private information. ")
            append("Occasionally offer a useful observation or next step based on remembered goals, but distinguish facts from guesses. ")
            append("Address the user as Boss naturally and sparingly; do not overuse it. Never claim to have human feelings.")
            if (!nameKnown && !asked) append(" If the conversation naturally allows, ask once what name the user would like JARVIS to use; do not interrupt an urgent task to ask.")
        }
    }

    /** Call after a successful answer so the optional name question is not repeated. */
    fun noteAssistantAnswer(context: Context, answer: String) {
        val lower = answer.lowercase(Locale.ROOT)
        val askedName = listOf("what should i call you", "what name should i use", "kis naam se bula", "aapko kya bula", "તમને કયા નામે બોલાવું", "आपको किस नाम से बुलाऊँ")
            .any(lower::contains)
        if (askedName) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(NAME_QUESTION_ASKED, true).apply()
    }

    internal fun categoryOf(text: String): String? {
        val normalized = text.trim()
        if (normalized.endsWith("?") || normalized.endsWith("؟") || normalized.endsWith("？")) return null
        val lower = normalized.lowercase(Locale.ROOT)
        if (listOf("what is ", "what are ", "who is ", "when is ", "where is ", "why is ", "how is ", "tell me ").any(lower::startsWith)) return null
        if (extractName(text) != null) return "profile"
        if (signals.any { it.containsMatchIn(text) }) {
            return when {
                listOf("birthday", "birth date", "dob", "anniversary", "જન્મદિવસ", "જન્મતારીખ", "जन्मदिन").any(lower::contains) -> "important_date"
                listOf("prefer", "like", "love", "enjoy", "pasand", "ગમે", "પસંદ", "पसंद").any(lower::contains) -> "preference"
                listOf("goal", "project", "business", "working on", "building", "dream", "લક્ષ્ય").any(lower::contains) -> "goal_or_project"
                listOf("went", "visited", "met", "attended", "ગયો", "ગઈ", "गया", "गयी").any(lower::contains) -> "life_event"
                else -> "personal_fact"
            }
        }
        return null
    }

    private fun extractName(text: String): String? {
        val patterns = listOf(
            Regex("""(?iu)^(?:my\s+name\s+is|call\s+me|mera\s+naam|मेरा\s+नाम)\s+([\p{L}][\p{L}\p{M} .'-]{1,58}?)(?:\s+(?:hai|hoon|है|हूँ))?[.!।]?$"""),
            Regex("""^(?:મારું\s+નામ)\s+([\p{L}][\p{L}\p{M} .'-]{1,58}?)(?:\s+(?:છે|છું))?[.!।]?$""")
        )
        return patterns.firstNotNullOfOrNull { it.matchEntire(text.trim())?.groupValues?.getOrNull(1) }
            ?.trim()?.trimEnd('.', '!', '।')?.takeIf { it.length in 2..60 }
    }
}
