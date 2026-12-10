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

    /** Expands Prism-style numeric and alphabetic URL ranges, bounded to 50 outputs. */
    fun expandBatchPatterns(lines: List<String>, maxItems: Int = 50): List<String> {
        require(maxItems in 1..50) { "Batch limit must be between 1 and 50." }
        val result = mutableListOf<String>()
        val rangePattern = Regex("""\[(\d+)-(\d+)]|\[([A-Za-z])-([A-Za-z])]""")
        for (line in lines) {
            val source = line.trim()
            if (source.isEmpty()) continue
            var expanded = listOf(source)
            while (true) {
                val sample = expanded.firstOrNull()?.let { rangePattern.find(it) } ?: break
                val numeric = sample.groupValues[1].isNotEmpty()
                val count = if (numeric) {
                    val start = sample.groupValues[1].toLongOrNull()
                        ?: throw IllegalArgumentException("URL range start is invalid.")
                    val end = sample.groupValues[2].toLongOrNull()
                        ?: throw IllegalArgumentException("URL range end is invalid.")
                    require(end >= start) { "URL ranges must count upward." }
                    end - start + 1L
                } else {
                    val start = sample.groupValues[3][0].code
                    val end = sample.groupValues[4][0].code
                    require(end >= start) { "URL letter ranges must count forward." }
                    (end - start + 1).toLong()
                }
                require(count in 1L..maxItems.toLong() &&
                    result.size.toLong() + expanded.size.toLong() * count <= maxItems.toLong()) {
                    "URL pattern expands beyond the $maxItems-link batch limit."
                }
                val next = mutableListOf<String>()
                expanded.forEach { current ->
                    val match = rangePattern.find(current)
                    if (match == null) {
                        next += current
                    } else if (match.groupValues[1].isNotEmpty()) {
                        val start = match.groupValues[1].toLong()
                        val end = match.groupValues[2].toLong()
                        val width = maxOf(match.groupValues[1].length, match.groupValues[2].length)
                        for (value in start..end) {
                            next += current.replaceRange(match.range, value.toString().padStart(width, '0'))
                        }
                    } else {
                        val start = match.groupValues[3][0].code
                        val end = match.groupValues[4][0].code
                        for (value in start..end) {
                            next += current.replaceRange(match.range, value.toChar().toString())
                        }
                    }
                }
                expanded = next
            }
            require(result.size + expanded.size <= maxItems) {
                "URL pattern expands beyond the $maxItems-link batch limit."
            }
            result.addAll(expanded)
        }
        return result.distinct().also {
            require(it.size <= maxItems) { "Batch can contain up to $maxItems unique links." }
        }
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

    fun isHlsOrDashManifest(value: String): Boolean {
        val path = runCatching { java.net.URI(value).path.orEmpty().lowercase() }.getOrDefault("")
        return path.endsWith(".m3u8") || path.endsWith(".mpd")
    }

    fun isValidTorrentFileSelection(value: String): Boolean {
        val clean = value.trim()
        if (clean.isEmpty()) return true
        if (clean.length > 256) return false
        val parts = clean.split(',')
        if (parts.size > 64) return false
        return parts.all { part ->
            val range = part.trim().split('-')
            range.size in 1..2 && range.all { it.toIntOrNull()?.let { n -> n in 1..1_000_000 } == true } &&
                (range.size == 1 || range[0].toInt() <= range[1].toInt())
        }
    }

    fun normalizeTorrentTrackers(value: String): List<String> {
        val trackers = value.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        require(trackers.size <= 20) { "Add no more than 20 additional trackers." }
        trackers.forEach { tracker ->
            val uri = runCatching { java.net.URI(tracker) }.getOrNull()
                ?: throw IllegalArgumentException("Invalid tracker URL.")
            require(uri.scheme?.lowercase() in setOf("http", "https", "udp") &&
                !uri.host.isNullOrBlank() && uri.userInfo == null) { "Trackers must be absolute HTTP, HTTPS or UDP URLs without credentials." }
        }
        return trackers
    }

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
