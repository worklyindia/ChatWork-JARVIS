package com.worklyindia.aivoice

/** Pure download protocol rules shared by the worker and JVM tests. */
internal object PrismDownloadPolicy {
    data class ByteRange(val start: Long, val endInclusive: Long, val total: Long) {
        val length: Long get() = endInclusive - start + 1L
    }

    fun shouldAutoRemoveCompletedDownload(
        completedAtMillis: Long,
        cutoffMillis: Long,
        keepInList: Boolean
    ): Boolean = !keepInList && completedAtMillis > 0L && completedAtMillis <= cutoffMillis

    fun normalizeCategory(value: String): String =
        value.trim().take(40).ifBlank { "General" }

    fun scheduledAtFromDelayMinutes(delayMinutes: Long, nowMillis: Long = System.currentTimeMillis()): Long {
        require(delayMinutes in 0L..525600L) { "Schedule delay must be between 0 and 525600 minutes." }
        return if (delayMinutes == 0L) 0L else Math.addExact(nowMillis, java.util.concurrent.TimeUnit.MINUTES.toMillis(delayMinutes))
    }

    fun segmentRanges(totalBytes: Long, requestedConnections: Int): List<ByteRange> {
        require(totalBytes > 0L) { "Total size must be positive." }
        val count = minOf(requestedConnections.coerceIn(1, 32).toLong(), totalBytes)
            .toInt()
        val base = totalBytes / count
        val remainder = totalBytes % count
        var start = 0L
        return (0 until count).map { index ->
            val length = base + if (index.toLong() < remainder) 1L else 0L
            val range = ByteRange(start, start + length - 1L, totalBytes)
            start += length
            range
        }
    }

    fun parseContentRange(value: String?): ByteRange? {
        val match = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+)$", RegexOption.IGNORE_CASE)
            .matchEntire(value?.trim().orEmpty()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: return null
        if (start < 0L || end < start || total <= end) return null
        return ByteRange(start, end, total)
    }

    fun canReuseSegmentCheckpoint(checkpointExists: Boolean, partialLength: Long, expectedLength: Long): Boolean =
        checkpointExists && expectedLength > 0L && partialLength == expectedLength

    fun isTransientHttpStatus(code: Int): Boolean =
        code == 408 || code == 425 || code == 429 || code in 500..599

    fun isSupportedDownloadUrl(value: String): Boolean =
        isSupportedHttpUrl(value) || isSupportedFtpUrl(value) || isSupportedTorrentUrl(value)

    fun isSupportedTorrentUrl(value: String): Boolean {
        if (value.length !in 12..4096 || value.any { Character.isISOControl(it) }) return false
        val uri = runCatching { java.net.URI(value.trim()) }.getOrNull() ?: return false
        if (uri.rawUserInfo != null || uri.rawFragment != null) return false
        if (uri.scheme?.lowercase() in setOf("http", "https")) {
            return !uri.host.isNullOrBlank() && uri.path.orEmpty().endsWith(".torrent", true)
        }
        if (!uri.scheme.equals("magnet", true)) return false
        return uri.rawQuery.orEmpty().split('&').any {
            if (!it.substringBefore('=').equals("xt", true)) return@any false
            val exactTopic = it.substringAfter('=', "").lowercase()
            when {
                exactTopic.startsWith("urn:btih:") -> {
                    val hash = exactTopic.removePrefix("urn:btih:")
                    hash.matches(Regex("[a-f0-9]{40}")) || hash.matches(Regex("[a-z2-7]{32}"))
                }
                exactTopic.startsWith("urn:btmh:") -> {
                    val multihash = exactTopic.removePrefix("urn:btmh:")
                    multihash.matches(Regex("1220[a-f0-9]{64}"))
                }
                else -> false
            }
        }
    }

    fun isSupportedFtpUrl(value: String): Boolean {
        if (value.length > 4096 || value.any { Character.isISOControl(it) }) return false
        val uri = runCatching { java.net.URI(value.trim()) }.getOrNull() ?: return false
        val remotePath = uri.rawPath
        return uri.scheme?.lowercase() in setOf("ftp", "ftps") &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            !remotePath.isNullOrBlank() && remotePath != "/" &&
            uri.rawQuery == null && uri.rawFragment == null
    }

    fun isSupportedHttpUrl(value: String): Boolean {
        if (value.length > 4096 || value.any { Character.isISOControl(it) }) return false
        val uri = runCatching { java.net.URI(value.trim()) }.getOrNull() ?: return false
        return uri.scheme?.lowercase() in setOf("http", "https") &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null
    }

    fun safeFileName(value: String): String {
        val cleaned = value.trim().substringAfterLast('/').substringAfterLast(92.toChar())
            .replace(Regex("[^A-Za-z0-9._ -]"), "_").take(120)
        return if (cleaned.isBlank() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' })
            "chatwork-download.bin" else cleaned
    }

    fun strongValidator(etag: String?, lastModified: String?): String =
        etag.orEmpty().takeUnless { it.isBlank() || it.trimStart().startsWith("W/", true) }
            ?: lastModified.orEmpty()

    fun canResume(savedValidator: String?, currentValidator: String?): Boolean =
        !savedValidator.isNullOrBlank() && !currentValidator.isNullOrBlank() &&
            savedValidator == currentValidator

    fun canResume(
        savedValidator: String?,
        currentValidator: String?,
        savedTotalBytes: Long?,
        currentTotalBytes: Long
    ): Boolean = canResume(savedValidator, currentValidator) &&
        savedTotalBytes != null && currentTotalBytes > 0L &&
        savedTotalBytes == currentTotalBytes
}
