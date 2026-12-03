package com.worklyindia.aivoice

import java.util.Locale

/**
 * Lightweight multilingual sentiment cues for JARVIS voice turns.
 * This is a conversational heuristic, not a clinical or guaranteed emotion detector.
 */
internal object JarvisEmotionEngine {
    enum class Emotion(val label: String) {
        NEUTRAL("NEUTRAL"),
        HAPPY("HAPPY"),
        SAD("CARING"),
        ANGRY("CALM"),
        FRUSTRATED("SOOTHING"),
        SURPRISED("SURPRISED"),
        AFFECTIONATE("WARM"),
        PLAYFUL("PLAYFUL"),
        SHY("SHY"),
        LAUGHING("LAUGHING")
    }

    fun detect(text: String): Emotion {
        val raw = text.lowercase(Locale.ROOT)
        val value = raw
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (value.isBlank()) {
            return when {
                raw.contains("😂") || raw.contains("🤣") -> Emotion.LAUGHING
                raw.contains("🥰") || raw.contains("😍") || raw.contains("❤️") -> Emotion.AFFECTIONATE
                raw.contains("😊") || raw.contains("😄") || raw.contains("😁") -> Emotion.HAPPY
                raw.contains("😢") || raw.contains("😭") -> Emotion.SAD
                raw.contains("😡") || raw.contains("🤬") -> Emotion.ANGRY
                raw.contains("😮") || raw.contains("😲") || raw.contains("😱") -> Emotion.SURPRISED
                else -> Emotion.NEUTRAL
            }
        }

        fun hasAny(vararg terms: String) = terms.any { term -> value.contains(term) }

        return when {
            hasAny("love you", "miss you", "thank you so much", "i adore", "pyaar", "prem", "હું તને પ્રેમ", "આભાર", "😊", "🥰") ->
                Emotion.AFFECTIONATE
            hasAny("haha", "hahaha", "lol", "lmao", "હાહા", "હસવું", "😂", "🤣") ->
                Emotion.LAUGHING
            hasAny("shy", "blushing", "embarrassed", "sharma", "sharm", "શરમ", "લાજ") ->
                Emotion.SHY
            hasAny("just kidding", "kidding", " मजाक", "masti", "મસ્તી", "ચાલ મજાક") ->
                Emotion.PLAYFUL
            hasAny("wow", "amazing", "unbelievable", "seriously", "kya", "વાહ", "અરે") ->
                Emotion.SURPRISED
            hasAny("angry", "gussa", "ગुस્સો", "ગુસ્સો", "hate", "shut up", "bakwas", "ખરાબ") ->
                Emotion.ANGRY
            hasAny("frustrated", "annoyed", "irritated", "pareshan", " परेशान", "કંટાળી", "થાકી ગયો", "fed up") ->
                Emotion.FRUSTRATED
            hasAny("sad", "dukhi", "udaas", "रो रहा", "अकेला", "દુઃખી", "ઉદાસ", "રડું") ->
                Emotion.SAD
            hasAny("happy", "khush", "great", "awesome", "mast", "ખુશ", "આનંદ", "મજા") ->
                Emotion.HAPPY
            else -> Emotion.NEUTRAL
        }
    }

    fun assistantResponse(userEmotion: Emotion): Emotion = when (userEmotion) {
        Emotion.ANGRY, Emotion.FRUSTRATED -> Emotion.FRUSTRATED
        Emotion.SAD -> Emotion.SAD
        Emotion.HAPPY -> Emotion.HAPPY
        Emotion.SURPRISED -> Emotion.SURPRISED
        Emotion.AFFECTIONATE, Emotion.SHY -> Emotion.AFFECTIONATE
        Emotion.PLAYFUL, Emotion.LAUGHING -> Emotion.PLAYFUL
        Emotion.NEUTRAL -> Emotion.NEUTRAL
    }

    fun guidance(emotion: Emotion): String = when (emotion) {
        Emotion.HAPPY -> "The user sounds happy. Respond warmly and positively; share their enthusiasm without exaggerating."
        Emotion.SAD -> "The user may feel sad. Be empathetic, gentle and supportive; do not dismiss their feelings or force cheerfulness."
        Emotion.ANGRY -> "The user may be angry. Stay calm, respectful and non-defensive. Acknowledge the concern and focus on a practical solution."
        Emotion.FRUSTRATED -> "The user may be frustrated. Be patient, concise and reassuring. Acknowledge the difficulty and give one clear next step."
        Emotion.SURPRISED -> "The user may be surprised. Respond with engaged curiosity and clarify facts without assuming too much."
        Emotion.AFFECTIONATE -> "The user sounds affectionate. Be warm and appreciative while keeping healthy, respectful boundaries."
        Emotion.PLAYFUL -> "The user is being playful. Be light, witty and friendly without losing clarity."
        Emotion.SHY -> "The user may feel shy or embarrassed. Be gentle, reassuring and never tease or pressure them."
        Emotion.LAUGHING -> "The user is laughing. Respond with light humor if appropriate, while staying relevant."
        Emotion.NEUTRAL -> "Use a natural, friendly conversational tone."
    }
}
