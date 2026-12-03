package com.worklyindia.aivoice

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Automatically captures high-confidence first-person travel statements as dated,
 * device-local episodic memories. It deliberately does not infer facts from questions.
 */
object JarvisAutoEpisodicMemory {
    private const val PREFIX = "JARVIS_EPISODE|"

    fun observe(context: Context, userText: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!JarvisConversationMemory.isEnabled(context)) return false
        val place = extractTravelPlace(userText) ?: return false
        val date = dateKey(nowMillis)
        val fact = "$PREFIX$date|User went to $place."
        if (!JarvisAdvancedCorePolicy.isMemoryContentAllowed(fact)) return false
        val saved = JarvisPersonalMemoryStore(context).upsert(fact)
        if (saved && JarvisSemanticModelManager.isInstalled(context)) {
            runCatching { JarvisSemanticIndexWorker.enqueue(context) }
        }
        return saved
    }

    /** Returns only dated travel facts relevant to a relative-date or travel-recall question. */
    fun context(context: Context, query: String, nowMillis: Long = System.currentTimeMillis()): String {
        if (!JarvisConversationMemory.isEnabled(context)) return ""
        val events = JarvisPersonalMemoryStore(context).allItems()
            .filter { it.startsWith(PREFIX) && it.length > PREFIX.length + 11 }
        if (events.isEmpty()) return ""
        val lower = query.lowercase(Locale.ROOT)
        val daysAgo = Regex("""(?iu)(\d{1,3})\s*(?:din|दिन|દિવસ|days?)\s*(?:pehle|pahle|पहले|પહેલાં|ago)""")
            .find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val targetDate = daysAgo?.takeIf { it in 0..3650 }?.let {
            val calendar = Calendar.getInstance().apply { timeInMillis = nowMillis; add(Calendar.DAY_OF_YEAR, -it) }
            dateKey(calendar.timeInMillis)
        }
        val selected = if (targetDate != null) {
            events.filter { it.startsWith("$PREFIX$targetDate|") }.takeLast(3)
        } else if (isTravelRecallQuestion(lower)) {
            events.takeLast(5).asReversed()
        } else emptyList()
        if (selected.isEmpty()) return ""
        return selected.joinToString("\n") { event ->
            val parts = event.removePrefix(PREFIX).split("|", limit = 2)
            val date = parts.getOrNull(0).orEmpty()
            val detail = parts.getOrNull(1).orEmpty()
            "- $date: $detail"
        }.let { "Relevant dated personal experiences saved on this device:\n$it\nUse these as past user statements, not as live location." }
    }

    private fun extractTravelPlace(raw: String): String? {
        val text = raw.trim().trimEnd('.', '!', '?', '।')
        val patterns = listOf(
            Regex("""(?iu)^(?:aaj|aj|today)\s+(?:main|mai|me)\s+(.+?)\s+(?:gaya|gayi|gaye|gya|gai|gye)(?:\s+(?:tha|thi|the))?$"""),
            Regex("""(?iu)^(?:today\s+)?i\s+went\s+to\s+(.+?)(?:\s+today)?$"""),
            Regex("""(?iu)^aaje\s+hu\s+(.+?)\s+(?:gayo|gayi|gaya)(?:\s+(?:hato|hati|hata))?$"""),
            Regex("""^आज\s+मैं\s+(.+?)\s+(?:गया|गयी|गए)(?:\s+(?:था|थी|थे))?$"""),
            Regex("""^આજે\s+હું\s+(.+?)\s+(?:ગયો|ગઈ|ગયા)(?:\s+(?:હતો|હતી|હતા))?$""")
        )
        val candidate = patterns.firstNotNullOfOrNull { it.matchEntire(text)?.groupValues?.getOrNull(1) }
            ?.trim()?.trim(',', '.', '!')
            ?: return null
        if (candidate.length !in 2..80) return null
        if (candidate.split(Regex("""\s+""")).size > 6) return null
        return candidate.replace(Regex("""\s+"""), " ")
    }

    private fun isTravelRecallQuestion(query: String): Boolean =
        listOf("where did i go", "where i went", "kahaan gaya", "kahan gaya", "kaha gaya",
            "kahaan gaye", "kahan gaye", "kya mai gaya", "mai kahan", "main kahan",
            "ક્યાં ગયો", "ક્યાં ગયા", "ક્યાં ગઈ", "कहाँ गया", "कहाँ गए", "कहाँ गई", "ક્યાં ગયો હતો", "ક્યાં ગઈ હતી")
            .any { query.contains(it) }

    private fun dateKey(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(millis))
}
