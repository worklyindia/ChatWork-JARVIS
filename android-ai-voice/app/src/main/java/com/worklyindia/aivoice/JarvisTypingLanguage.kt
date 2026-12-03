package com.worklyindia.aivoice

/**
 * The AI planner now generates text directly in the selected typing script.
 *
 * This boundary deliberately does not transliterate or rewrite the generated
 * value: doing so can damage natural Roman Hindi/Gujarati spelling and can
 * silently alter an explicitly dictated message. The planner receives both
 * primaryLanguage and typingLanguage and owns composition/script selection.
 */
internal object JarvisTypingLanguage {
    fun prepareForTyping(text: String, primaryLanguage: String, typingLanguage: String): String = text
}
