package com.worklyindia.aivoice

import java.net.URI

/** Extracts reviewable direct-download links from a bounded HTML page; never starts downloads. */
internal object PrismSiteGrabber {
    data class Link(val url: String, val label: String)

    private val downloadableExtensions = setOf(
        "7z", "apk", "bin", "csv", "dmg", "doc", "docx", "exe", "flac", "gguf", "gz",
        "iso", "jpeg", "jpg", "json", "m3u8", "m4a", "mkv", "mp3", "mp4", "mpd",
        "onnx", "pdf", "png", "rar", "safetensors", "tar", "tgz", "txt", "wav",
        "webm", "webp", "zip", "torrent"
    )

    fun extractLinks(html: String, pageUrl: String, maxLinks: Int = 100): List<Link> {
        require(html.length <= MAX_HTML_CHARS) { "Site Grabber page exceeds the 2 MB safety limit." }
        require(maxLinks in 1..200)
        val base = URI(pageUrl)
        require(base.scheme?.lowercase() in setOf("http", "https") && !base.host.isNullOrBlank()) {
            "Site Grabber needs an absolute HTTP or HTTPS page URL."
        }
        val pattern = Regex("""(?is)<a\\b[^>]*?href\\s*=\\s*["']([^"']+)["'][^>]*>(.*?)</a\\s*>""")
        val seen = linkedSetOf<String>()
        val result = mutableListOf<Link>()
        pattern.findAll(html).forEach { match ->
            if (result.size >= maxLinks) return@forEach
            val raw = decodeEntities(match.groupValues[1].trim())
            if (raw.isBlank() || raw.startsWith("javascript:", true) ||
                raw.startsWith("data:", true) || raw.startsWith("mailto:", true)) return@forEach
            val resolved = runCatching { base.resolve(raw).normalize() }.getOrNull() ?: return@forEach
            if (resolved.scheme?.lowercase() !in setOf("http", "https") || resolved.host.isNullOrBlank() ||
                resolved.userInfo != null) return@forEach
            val path = resolved.path.orEmpty()
            val extension = path.substringAfterLast('.', "").lowercase()
            if (extension !in downloadableExtensions) return@forEach
            val url = resolved.toASCIIString()
            if (!PrismDownloadPolicy.isSupportedDownloadUrl(url) || !seen.add(url)) return@forEach
            val label = decodeEntities(match.groupValues[2].replace(Regex("<[^>]+>"), " "))
                .replace(Regex("\\s+"), " ").trim().take(120).ifBlank { path.substringAfterLast('/') }
            result += Link(url, label)
        }
        return result
    }

    private fun decodeEntities(value: String): String = value
        .replace("&amp;", "&", true)
        .replace("&quot;", "\"", true)
        .replace("&#39;", "'", true)
        .replace("&lt;", "<", true)
        .replace("&gt;", ">", true)
        .replace("&#x2F;", "/", true)

    const val MAX_HTML_CHARS = 2 * 1024 * 1024
}
