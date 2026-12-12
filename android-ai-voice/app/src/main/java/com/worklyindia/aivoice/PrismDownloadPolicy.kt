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

    /** Removes invisible whitespace introduced by copy/paste in social URLs. */
    fun normalizeVideoUrl(value: String): String = value.trim().replace(Regex("\\s+"), "")

    /** Converts common extractor failures into actionable, non-misleading guidance. */
    fun videoDownloadFailureHint(output: String): String {
        val lower = output.lowercase()
        return when {
            listOf("login required", "login to confirm", "checkpoint_required", "challenge_required", "private account", "private video").any { it in lower } ->
                "This post appears to require an authorized login or is private/restricted. Public-link extraction cannot access it."
            listOf("429", "too many requests", "rate limit", "rate-limited").any { it in lower } ->
                "The platform is rate-limiting requests. Wait before retrying; repeated attempts may extend the restriction."
            listOf("ffmpeg not found", "ffmpeg is not installed", "ffmpeg executable").any { it in lower } ->
                "FFmpeg is missing or unavailable in the Debian runtime. Reinstall Video Tools and retry."
            listOf("unsupported url", "no suitable extractor", "unsupported webpage").any { it in lower } ->
                "This URL is not currently supported by the installed yt-dlp extractor. Update Video Tools and retry."
            else -> "The platform or network rejected extraction. The diagnostic output below contains the available cause."
        }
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
        // Magnet URIs are opaque to java.net.URI; read their query from the raw scheme-specific part.
        val schemeSpecific = uri.rawSchemeSpecificPart.orEmpty()
        if (!schemeSpecific.startsWith("?") || schemeSpecific.contains('#')) return false
        val query = schemeSpecific.substringAfter('?', "")
        return query.split('&').any {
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


/** Host-based platform identification for yt-dlp page URLs. This is a hint, not proof the extractor can access a post. */
internal object PrismPlatformDetector {
    data class Detection(val platform: String, val kind: String)

    private val platforms = listOf(
        "YouTube" to setOf("youtube.com", "youtu.be", "youtube-nocookie.com"),
        "Instagram" to setOf("instagram.com"),
        "Facebook" to setOf("facebook.com", "fb.watch"),
        "TikTok" to setOf("tiktok.com"),
        "X / Twitter" to setOf("x.com", "twitter.com"),
        "Reddit" to setOf("reddit.com", "redd.it"),
        "Vimeo" to setOf("vimeo.com"),
        "Dailymotion" to setOf("dailymotion.com", "dai.ly"),
        "Twitch" to setOf("twitch.tv"),
        "SoundCloud" to setOf("soundcloud.com"),
        "Bandcamp" to setOf("bandcamp.com"),
        "Mixcloud" to setOf("mixcloud.com"),
        "Rumble" to setOf("rumble.com"),
        "Bilibili" to setOf("bilibili.com", "b23.tv"),
        "Pinterest" to setOf("pinterest.com", "pin.it")
    )

    fun detect(value: String): Detection? {
        val uri = runCatching { java.net.URI(value.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.trimEnd('.') ?: return null
        val match = platforms.firstOrNull { (_, domains) ->
            domains.any { host == it || host.endsWith(".$it") }
        }
        return match?.let { Detection(it.first, "media") }
    }

    fun describe(value: String): String {
        val detected = detect(value)
        return when {
            detected != null -> "${detected.platform} detected · yt-dlp media link"
            PrismDownloadPolicy.isSupportedHttpUrl(value) -> {
                val path = runCatching { java.net.URI(value.trim()).path.orEmpty().lowercase() }.getOrDefault("")
                when {
                    listOf(".mp4", ".m4v", ".mov", ".webm", ".mkv", ".mp3", ".m4a", ".aac", ".flac", ".wav")
                        .any { path.endsWith(it) } -> "Direct media file detected"
                    PrismDownloadPolicy.isHlsOrDashManifest(value) -> "HLS / DASH stream detected"
                    else -> "Website link · direct file check will run"
                }
            }
            else -> ""
        }
    }
}
