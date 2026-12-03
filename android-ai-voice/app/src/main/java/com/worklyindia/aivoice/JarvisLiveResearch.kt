package com.worklyindia.aivoice

import java.util.Locale

/**
 * Conservative freshness-intent detector shared by voice and chat.
 * It routes only explicit current-information requests to grounded web research.
 */
object JarvisLiveResearch {
    private val freshnessTerms = listOf(
        "latest", "current", "today", "right now", "as of now", "this week",
        "recent update", "new update", "latest news", "live price", "current price",
        "abhi ka", "abhi ki", "aaj ka", "aaj ki", "aaj ke", "taaza", "taza",
        "naveen", "नवीनतम", "आज का", "आज की", "आज के", "अभी का", "अभी की",
        "ताज़ा", "ताजा", "वर्तमान", "लेटेस्ट", "નવીનતમ", "આજનું", "આજની",
        "હાલનું", "હાલની", "તાજું"
    )

    fun isFreshnessRequest(text: String): Boolean {
        val normalized = text.trim().lowercase(Locale.ROOT)
        if (normalized.isBlank()) return false
        return freshnessTerms.any { normalized.contains(it) } ||
            normalized.startsWith("weather ") ||
            normalized.startsWith("mausam ") ||
            normalized.startsWith("मौसम ") ||
            normalized.startsWith("ભાવ ") ||
            normalized.startsWith("price ")
    }
}
