package com.worklyindia.aivoice

import java.util.Locale

/**
 * Deterministic post-navigation checks for common Android app and Settings routes.
 * Returns null when the screen does not expose enough structured evidence.
 */
internal object JarvisAppStateVerifier {
    private val knownPackages = mapOf(
        "youtube" to setOf("com.google.android.youtube"),
        "whatsapp" to setOf("com.whatsapp", "com.whatsapp.w4b"),
        "whatsapp business" to setOf("com.whatsapp", "com.whatsapp.w4b"),
        "wa business" to setOf("com.whatsapp", "com.whatsapp.w4b"),
        "phone" to setOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer"),
        "contacts" to setOf("com.google.android.contacts", "com.android.contacts")
    )

    fun foregroundPackage(screen: String): String? {
        val match = Regex("(?m)^Foreground app: (.+?)\\. Last accessibility event package:")
            .find(screen) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotBlank() }
    }

    fun verifyOpenApp(target: String, screen: String): Boolean? {
        val foreground = foregroundPackage(screen) ?: return null
        val normalizedTarget = normalize(target)
        val expected = knownPackages[normalizedTarget]
        if (expected != null) return foreground in expected
        val packageKey = normalize(foreground.substringAfterLast('.'))
        if (normalizedTarget.isBlank()) return null
        return packageKey == normalizedTarget || packageKey.contains(normalizedTarget) ||
            normalize(screen).contains(normalizedTarget)
    }

    fun verifySettings(target: String, screen: String): Boolean? {
        val foreground = foregroundPackage(screen) ?: return null
        if (!foreground.contains("settings", ignoreCase = true)) return false
        val labels = when (target.lowercase(Locale.ROOT).trim()) {
            "wifi" -> listOf("wi fi", "wifi", "internet", "network")
            "bluetooth" -> listOf("bluetooth")
            "display" -> listOf("display", "brightness", "screen")
            "sound" -> listOf("sound", "volume")
            "notifications" -> listOf("notification")
            "location" -> listOf("location")
            "accessibility" -> listOf("accessibility")
            "battery" -> listOf("battery")
            "date_time" -> listOf("date", "time")
            "language" -> listOf("language", "languages")
            "app_details", "chatwork_app" -> listOf("chatwork", "app info", "app details")
            else -> return null
        }
        val screenText = normalize(screen)
        return labels.any { screenText.contains(it) }
    }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
}
