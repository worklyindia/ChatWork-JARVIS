package com.worklyindia.aivoice

import android.content.Context
import java.util.Locale

/** Private local mood state: stores only a coarse label, intensity and bounded turn count. */
object JarvisMoodContinuity {
    enum class Mood(val key: String, val label: String, val speed: Float, val pitch: Float) {
        NEUTRAL("neutral", "natural", 1.00f, 1.00f),
        HAPPY("happy", "upbeat", 1.04f, 1.04f),
        PLAYFUL("playful", "playful", 1.05f, 1.03f),
        PLAYFUL_ANGRY("playful_angry", "mock-annoyed and teasing", 0.98f, 0.95f),
        CALM("calm", "calm", 0.96f, 0.98f),
        SAD_SUPPORT("sad_support", "gentle and supportive", 0.94f, 0.97f),
        SURPRISED("surprised", "brightly surprised", 1.03f, 1.02f)
    }
    data class State(val mood: Mood, val intensity: Int, val turnsRemaining: Int)
    private const val PREFS = "jarvis_mood_continuity_v1"
    private const val KEY_MOOD = "mood"
    private const val KEY_INTENSITY = "intensity"
    private const val KEY_TURNS = "turns_remaining"

    fun current(context: Context): State {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mood = Mood.values().firstOrNull { it.key == prefs.getString(KEY_MOOD, Mood.NEUTRAL.key) } ?: Mood.NEUTRAL
        val turns = prefs.getInt(KEY_TURNS, 0).coerceIn(0, 3)
        return if (turns == 0) State(Mood.NEUTRAL, 0, 0) else State(mood, prefs.getInt(KEY_INTENSITY, 0).coerceIn(0, 3), turns)
    }

    /** Stores only a coarse label; user/assistant text is never persisted by this class. */
    @Synchronized fun observe(context: Context, userText: String, assistantText: String): State {
        val user = userText.lowercase(Locale.ROOT)
        val answer = assistantText.lowercase(Locale.ROOT)
        val detected = classify(user, answer)
        val previous = current(context)
        val next = if (detected != null) State(detected, 2, 3) else if (previous.turnsRemaining > 1) previous.copy(turnsRemaining = previous.turnsRemaining - 1) else State(Mood.NEUTRAL, 0, 0)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MOOD, next.mood.key).putInt(KEY_INTENSITY, next.intensity).putInt(KEY_TURNS, next.turnsRemaining).apply()
        return next
    }

    internal fun classify(user: String, answer: String): Mood? = when {
        contains(user, "suicide", "kill myself", "self harm", "hurt myself") -> Mood.CALM
        contains(user, "sad", "upset", "depressed", "lonely", "cry", "dukhi", "udaas", "pareshan", "rona", "ઉદાસ", "દુઃખ", "પરેશાન", "उदास", "दुखी", "परेशान", "रोना") -> Mood.SAD_SUPPORT
        contains(user, "act angry", "pretend angry", "thoda gussa", "mazaak mein gussa", "મજાકમાં ગુસ્સો", "मजाक में गुस्सा") -> Mood.PLAYFUL_ANGRY
        contains(user, "angry", "furious", "irritated", "gussa", "naraz", "ગુસ્સો", "નારાજ", "गुस्सा", "नाराज़") -> Mood.CALM
        contains(user, "haha", "lol", "joke", "funny", "mazaak", "મજાક", "हंसी", "मजाक") -> Mood.PLAYFUL
        contains(user, "happy", "excited", "great news", "khush", "khushi", "ખુશ", "આનંદ", "खुश", "खुशी") -> Mood.HAPPY
        contains(user, "wow", "amazing", "surprise", "અરે વાહ", "वाह", "कमाल") -> Mood.SURPRISED
        contains(answer, "haha", "😂", "😄", "😆") -> Mood.PLAYFUL
        else -> null
    }

    fun promptContext(context: Context): String {
        val state = current(context)
        if (state.mood == Mood.NEUTRAL) return "Conversational mood: natural and neutral."
        return "Conversational mood continuity: " + state.mood.label + ", intensity " + state.intensity + "/3, retained for " + state.turnsRemaining + " turns. Keep this tone subtle and context-appropriate; update it naturally as the conversation changes. Never claim literal human feelings, guilt-trip the user, or use sadness/anger to pressure them."
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MOOD, Mood.NEUTRAL.key).putInt(KEY_INTENSITY, 0).putInt(KEY_TURNS, 0).apply()
    }
    private fun contains(text: String, vararg words: String): Boolean = words.any(text::contains)
}
