package com.worklyindia.aivoice

import java.util.Calendar
import java.util.Locale

/** Parses natural Hindi/Hinglish/English reminder requests into a local wall-clock alarm. */
object JarvisReminderParser {
    data class Reminder(val title: String, val triggerAtMillis: Long, val repeat: String = "none")
    sealed class Result {
        object NotReminder : Result()
        data class NeedsClarification(val question: String) : Result()
        data class Ready(val reminder: Reminder) : Result()
    }

    private val reminderIntent = Regex(
        "(?i)(remind me|reminder|yaad dila|yaad dilana|yaad rakhna|yaad karana|याद दिला|याद दिलाना|याद रखना|યાદ અપાવ|યાદ કરાવ)"
    )

    fun parse(text: String, nowMillis: Long = System.currentTimeMillis()): Result {
        val raw = text.trim()
        if (raw.isBlank() || !reminderIntent.containsMatchIn(raw)) return Result.NotReminder
        val normalized = raw.lowercase(Locale.ROOT)

        val relative = Regex(
            "(?:\\bin\\s*|\\bafter\\s*|\\b)(\\d{1,3})\\s*(minutes?|mins?|min|hours?|hrs?|hr|मिनट|मिनटों|घंटा|घंटे|घंटों|મિનિટ|કલાક)(?:\\s*(?:baad|later|mein|me|बाद|પછી))?"
        ).find(normalized)
        if (relative != null) {
            val amount = relative.groupValues[1].toLongOrNull() ?: return Result.NeedsClarification("Kitni der baad reminder chahiye?")
            if (amount !in 1L..100_000L) return Result.NeedsClarification("Reminder ka time 1 minute se 69 din ke beech batayein.")
            val unit = relative.groupValues[2]
            val isHours = unit.startsWith("h") || unit in setOf("घंटा", "घंटे", "घंटों", "કલાક")
            val millis = amount * if (isHours) 3_600_000L else 60_000L
            val title = extractTitle(raw, listOf(relative.value))
            return Result.Ready(Reminder(title, nowMillis + millis))
        }

        val dateTomorrow = Regex("(?i)\\b(kal|tomorrow)\\b|कल|કાલ").containsMatchIn(normalized)
        val dateAfterTomorrow = Regex("(?i)\\b(parso|day after tomorrow)\\b|परसों|પરમદિવસ").containsMatchIn(normalized)
        val dateToday = Regex("(?i)\\b(aaj|today)\\b|आज|આજે").containsMatchIn(normalized)
        val timeMatch = Regex(
            "(?i)(?<!\\d)(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s*(baje|vaj[e]?|o'?clock|बजे|વાગ્યે)?"
        ).findAll(normalized).lastOrNull()

        val markerMorning = listOf("subah", "morning", "सुबह", "સવારે").any(normalized::contains)
        val markerAfternoon = listOf("dopahar", "afternoon", "दोपहर", "બપોરે").any(normalized::contains)
        val markerEvening = listOf("shaam", "evening", "शाम", "સાંજે").any(normalized::contains)
        val markerNight = listOf("raat", "night", "रात", "રાત્રે").any(normalized::contains)

        if (timeMatch == null) {
            if (markerMorning || markerAfternoon || markerEvening || markerNight) {
                val hour = when {
                    markerMorning -> 9
                    markerAfternoon -> 14
                    markerEvening -> 18
                    else -> 21
                }
                return buildAt(raw, nowMillis, hour, 0, dateTomorrow, dateAfterTomorrow, dateToday, null)
            }
            return Result.NeedsClarification("Bilkul Boss. Kis time par yaad dilana hai?")
        }

        val hourRaw = timeMatch.groupValues[1].toIntOrNull() ?: return Result.NeedsClarification("Time dobara batayein.")
        val minute = timeMatch.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: 0
        if (hourRaw !in 0..23 || minute !in 0..59) return Result.NeedsClarification("Time valid format mein batayein, jaise 9:30 AM.")
        val suffix = timeMatch.groupValues[3].lowercase(Locale.ROOT)
        val hour = when {
            suffix == "am" -> if (hourRaw == 12) 0 else hourRaw
            suffix == "pm" -> if (hourRaw == 12) 12 else hourRaw + 12
            hourRaw > 12 -> hourRaw
            markerMorning -> if (hourRaw == 12) 0 else hourRaw
            markerAfternoon || markerEvening || markerNight -> if (hourRaw in 1..11) hourRaw + 12 else hourRaw
            else -> return Result.NeedsClarification("$hourRaw baje ka matlab subah ya shaam, Boss?")
        }
        return buildAt(raw, nowMillis, hour, minute, dateTomorrow, dateAfterTomorrow, dateToday, timeMatch.value)
    }

    private fun buildAt(
        raw: String,
        nowMillis: Long,
        hour: Int,
        minute: Int,
        tomorrow: Boolean,
        afterTomorrow: Boolean,
        today: Boolean,
        timePhrase: String?
    ): Result {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            when {
                afterTomorrow -> add(Calendar.DAY_OF_YEAR, 2)
                tomorrow -> add(Calendar.DAY_OF_YEAR, 1)
                today -> Unit
                timeInMillis <= nowMillis -> add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        if (calendar.timeInMillis <= nowMillis) return Result.NeedsClarification("Yeh time beet chuka hai. Koi future time batayein.")
        val title = extractTitle(raw, listOfNotNull(timePhrase))
        return Result.Ready(Reminder(title, calendar.timeInMillis))
    }

    private fun extractTitle(raw: String, timePhrases: List<String>): String {
        var title = raw
        timePhrases.filter { it.isNotBlank() }.forEach { phrase ->
            title = title.replace(phrase, " ", ignoreCase = true)
        }
        val removals = listOf(
            Regex("(?i)\\b(jarvis|chatwork|please|boss|mujhe|mere liye|remind me|reminder|yaad dila dena|yaad dila do|yaad dilana|yaad dila|yaad rakhna|yaad karana|set kar do|set kar dena|set a reminder|set reminder|remind)\\b"),
            Regex("(?i)\\b(kal|tomorrow|aaj|today|parso|day after tomorrow|subah|morning|dopahar|afternoon|shaam|evening|raat|night)\\b"),
            Regex("(कल|आज|परसों|सुबह|दोपहर|शाम|रात|કાલ|આજે|પરમદિવસ|સવારે|બપોરે|સાંજે|રાત્રે)"),
            Regex("(बजे|વાગ્યે)"),
            Regex("(याद दिला देना|याद दिला दो|याद दिलाना|याद रखना|याद दिला|યાદ અપાવી દેજો|યાદ અપાવજો|યાદ કરાવજો)"),
            Regex("(?i)\\b(\\d{1,2})(?::\\d{2})?\\s*(am|pm)?\\s*(baje|vaj[e]?|o'?clock)?\\b"),
            Regex("[,;.!?]+")
        )
        removals.forEach { title = it.replace(title, " ") }
        return title.replace(Regex("\\s+"), " ").trim().ifBlank { "Reminder" }.take(100)
    }
}
