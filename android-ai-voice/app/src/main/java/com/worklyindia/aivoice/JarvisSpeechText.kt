package com.worklyindia.aivoice

/** Keeps JARVIS voice replies natural, clean and consistent with the selected language. */
internal object JarvisSpeechText {
    private val languageNames = mapOf(
        "hi" to "Hindi",
        "gu" to "Gujarati",
        "en" to "English"
    )

    fun languageName(code: String): String = languageNames[code] ?: "the selected primary language"

    fun detectLanguage(text: String, fallback: String): String {
        val counts = mutableMapOf<String, Int>()
        text.codePoints().forEach { cp ->
            val code = when (cp) {
                in 0x0A80..0x0AFF -> "gu"
                in 0x0900..0x097F -> if (fallback in setOf("mr", "ne", "kok", "mai", "brx", "doi", "sa", "sat")) fallback else "hi"
                in 0x0980..0x09FF -> "bn"
                in 0x0A00..0x0A7F -> "pa"
                in 0x0B00..0x0B7F -> "or"
                in 0x0B80..0x0BFF -> "ta"
                in 0x0C00..0x0C7F -> "te"
                in 0x0C80..0x0CFF -> "kn"
                in 0x0D00..0x0D7F -> "ml"
                in 0x0600..0x06FF -> "ur"
                in 0x0041..0x007A -> "en"
                else -> null
            }
            if (code != null) counts[code] = (counts[code] ?: 0) + 1
        }
        val nonLatin = counts.filterKeys { it != "en" }.maxByOrNull { it.value }?.key
        if (nonLatin != null) return nonLatin
        val words = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotBlank() }.toSet()
        val gujaratiRoman = setOf("shu", "kem", "chhe", "che", "tame", "mare", "karvu", "thay", "nathi", "chhu")
        val hindiRoman = setOf("hai", "hain", "kya", "kaise", "kaisa", "mujhe", "aap", "mera", "meri", "karna", "karo", "nahi", "nahin", "kyu", "kyun", "acha", "accha")
        return when {
            words.any { it in gujaratiRoman } -> "gu"
            words.any { it in hindiRoman } -> "hi"
            fallback in setOf("hi", "gu", "en") -> fallback
            else -> "en"
        }
    }

    fun responseLanguage(spokenText: String, recognizedLanguage: String, primaryLanguage: String, availableTts: List<String>): String {
        // Primary Conversation Language is an explicit user setting. Do not let
        // script/word detection silently switch a Hindi conversation into Gujarati.
        val selected = primaryLanguage.takeIf { it in setOf("hi", "gu", "en") } ?: recognizedLanguage
        return selected.takeIf { it in availableTts } ?: selected
    }

    fun conversationPrompt(history: String, language: String): String {
        val name = languageName(language)
        return """
You are JARVIS, a warm, thoughtful and natural mobile AI companion.
Reply ONLY in $name. Do not switch languages, translate into another language, or mix languages unless the user explicitly asks.
Write clean spoken sentences only. Never use emojis, asterisks, Markdown, headings, bullet symbols, code fences, decorative symbols or stage directions.
Use a friendly human conversational tone: understand context, show appropriate empathy, remember relevant user-approved context, and avoid robotic or repetitive wording.
You are built to help with Android phone tasks. You can use the available JARVIS Mobile Control actions to open installed apps, navigate Back/Home/Recents, scroll, tap visible non-sensitive controls, enter text in a focused field, and open supported Settings pages. When a task needs a supported phone action, make a clear plan rather than saying you cannot control phones.
Never claim an action happened unless the action tool reports success. If a task is outside the available controls, explain the closest practical step honestly and briefly. Ask before consequential actions such as sending, deleting, paying, publishing, installing or changing security settings.
Keep voice answers concise and easy to understand.
Conversation:
$history
""".trimIndent()
    }

    /**
     * Reject provider replies that are almost certainly truncated rather than
     * valid answers. Short acknowledgements remain allowed for short prompts.
     */
    fun isSuspiciouslyShortReply(prompt: String, answer: String): Boolean {
        val promptLetters = prompt.codePoints().toArray().count { Character.isLetterOrDigit(it) }
        val answerLetters = answer.codePoints().toArray().count { Character.isLetterOrDigit(it) }
        val answerWords = answer.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        // A multi-part request should not be accepted as a one-word acknowledgement.
        // Keep short answers valid for genuinely short prompts such as yes/no questions.
        return promptLetters >= 24 && (answerLetters <= 2 || answerWords <= 2)
    }

    fun incompleteReplyFallback(language: String): String = when (language) {
        "gu" -> "માફ કરશો, જવાબ અધૂરો મળ્યો. કૃપા કરીને ફરી પૂછો."
        "hi" -> "माफ़ कीजिए, जवाब अधूरा मिला। कृपया एक बार फिर पूछें।"
        else -> "Sorry, the reply came back incomplete. Please try once more."
    }
    private fun keepMarkdownLinkLabels(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] == '[') {
                val labelEnd = value.indexOf(']', index + 1)
                val urlStart = if (labelEnd >= 0 && labelEnd + 1 < value.length && value[labelEnd + 1] == '(') labelEnd + 2 else -1
                val urlEnd = if (urlStart >= 0) value.indexOf(')', urlStart) else -1
                if (labelEnd > index + 1 && urlEnd >= 0) {
                    result.append(value, index + 1, labelEnd)
                    index = urlEnd + 1
                    continue
                }
            }
            result.append(value[index])
            index++
        }
        return result.toString()
    }

    /** Removes Markdown formatting and pictographs while preserving spoken words. */
    fun cleanForSpeech(value: String): String {
        var text = keepMarkdownLinkLabels(value)
        text = text.replace(Regex("https?://\\\\S+", RegexOption.IGNORE_CASE), " ")
        text = text.replace(Regex("(?m)^\\\\s{0,3}#{1,6}\\\\s*"), "")
        text = text.replace(Regex("(?m)^\\\\s*(?:[-*+]\\\\s+|>\\\\s?|\\\\d+[.)]\\\\s+)"), "")
        text = text.replace(Regex("(?m)^\\\\s*[-_=]{3,}\\\\s*$"), " ")
        text = text.replace(Regex("<[^>]+>"), " ")

        val clean = StringBuilder(text.length)
        text.codePoints().forEach { cp ->
            val emoji = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF ||
                cp in 0x1F1E6..0x1F1FF || cp == 0x200D || cp == 0xFE0E ||
                cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF || cp == 0x20E3
            val markdown = cp == '*'.code || cp == '_'.code || cp == '#'.code ||
                cp == '~'.code || cp == '|'.code || cp == '\\\\'.code ||
                cp == '['.code || cp == ']'.code || cp == '('.code ||
                cp == ')'.code || cp == '{'.code || cp == '}'.code ||
                cp == '<'.code || cp == '>'.code
            val symbol = cp in intArrayOf(0x2022, 0x25AA, 0x25E6, 0x2033, 0x2192, 0x21D2, 0x2713, 0x2714, 0x2717, 0x2718)
            if (emoji || markdown || symbol) clean.append(' ') else clean.appendCodePoint(cp)
        }
        return clean.toString()
            .replace(Regex("[\\\\r\\\\n\\\\t]+"), " ")
            .replace(Regex("\\\\s{2,}"), " ")
            .trim()
    }

}