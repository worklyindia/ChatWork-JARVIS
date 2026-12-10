package com.worklyindia.aivoice

internal object PrismVideoDownloadPolicy {
    private val qualityLimits = mapOf(
        "8k (4320p)" to 4320,
        "4320p" to 4320,
        "2160p" to 2160,
        "1440p" to 1440,
        "1080p" to 1080,
        "720p" to 720,
        "480p" to 480,
        "360p" to 360
    )

    fun formatSelector(quality: String): String {
        val normalized = quality.trim().lowercase()
        val height = qualityLimits[normalized] ?: return when (normalized) {
            "best", "" -> "bestvideo*+bestaudio/best"
            "8k hdr", "4320p hdr" -> "bv*[height<=4320][dynamic_range*=HDR]+ba/b[height<=4320]"
            else -> throw IllegalArgumentException("Unsupported video quality selection.")
        }
        return "bv*[height<=$height]+ba/b[height<=$height]"
    }

    fun isValidSubtitleLanguages(value: String): Boolean {
        if (value.isBlank() || value.length > 64) return false
        return value.split(',').all { it.matches(Regex("[A-Za-z0-9-]{1,16}")) }
    }

    fun normalizeSubtitleLanguages(value: String): String {
        require(isValidSubtitleLanguages(value)) {
            "Subtitle languages must be comma-separated language codes, for example en,hi."
        }
        return value.split(',').joinToString(",") { it.lowercase() }
    }
}
