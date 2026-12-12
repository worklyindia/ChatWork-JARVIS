package com.worklyindia.aivoice

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

/**
 * Same-host, bounded breadth-first Site Grabber crawler.
 * It only collects candidate URLs for user review; it never starts downloads.
 */
internal object PrismSiteCrawler {
    data class Result(val pagesScanned: Int, val links: List<PrismSiteGrabber.Link>)

    fun crawl(startUrl: String, maxPages: Int = 10, maxDepth: Int = 2): Result {
        require(maxPages in 1..20) { "Site Grabber can scan between 1 and 20 pages." }
        require(maxDepth in 0..3) { "Site Grabber depth must be between 0 and 3." }
        val start = normalizePageUrl(startUrl)
        val origin = URI(start)
        val allowedHost = origin.host.lowercase()
        val allowedScheme = origin.scheme.lowercase()
        val allowedPort = effectivePort(origin)
        val queue = ArrayDeque<Pair<String, Int>>()
        val visited = linkedSetOf<String>()
        val found = linkedMapOf<String, PrismSiteGrabber.Link>()
        queue.add(start to 0)

        while (queue.isNotEmpty() && visited.size < maxPages && found.size < MAX_LINKS) {
            val (url, depth) = queue.removeFirst()
            if (!visited.add(url)) continue
            val html = fetchHtml(url, allowedHost, allowedScheme, allowedPort)
            val pageUri = URI(url)
            PrismSiteGrabber.extractLinks(html, url, MAX_LINKS).forEach { link ->
                found.putIfAbsent(link.url, link)
            }
            if (depth >= maxDepth) continue
            extractPageUrls(html, url).forEach { candidate ->
                val candidateUri = runCatching { URI(candidate) }.getOrNull() ?: return@forEach
                if (candidateUri.host?.equals(allowedHost, true) == true &&
                    candidateUri.scheme in listOf("http", "https") &&
                    candidateUri.path.orEmpty().substringAfterLast('.', "").lowercase() !in NON_PAGE_EXTENSIONS &&
                    candidate !in visited && queue.none { it.first == candidate } &&
                    queue.size + visited.size < maxPages * 3) {
                    queue.add(candidate to depth + 1)
                }
            }
        }
        return Result(visited.size, found.values.take(MAX_LINKS))
    }

    private fun fetchHtml(initialUrl: String, allowedHost: String, allowedScheme: String, allowedPort: Int): String {
        var current = initialUrl
        repeat(MAX_REDIRECTS + 1) { redirect ->
            val uri = URI(current)
            require(uri.host?.equals(allowedHost, true) == true && uri.scheme?.equals(allowedScheme, true) == true &&
                effectivePort(uri) == allowedPort) { "Site Grabber stopped at a cross-origin redirect." }
            require(uri.scheme == "http" || uri.scheme == "https") { "Only HTTP and HTTPS pages are allowed." }
            requirePublicHost(uri.host)
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "ChatWork-Android-SiteGrabber/2")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    require(redirect < MAX_REDIRECTS) { "Site Grabber exceeded the redirect limit." }
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalArgumentException("Site Grabber received a redirect without a destination.")
                    val next = URI(current).resolve(location).normalize()
                    require(next.host?.equals(allowedHost, true) == true && next.scheme?.equals(allowedScheme, true) == true &&
                        effectivePort(next) == allowedPort && next.userInfo == null) {
                        "Site Grabber blocked a cross-origin or credential-bearing redirect."
                    }
                    current = next.toASCIIString()
                    return@repeat
                }
                require(status in 200..299) { "Site Grabber page returned HTTP $status." }
                val type = connection.contentType.orEmpty().lowercase()
                require(type.contains("html") || type.contains("xhtml") || type.isBlank()) {
                    "Site Grabber skipped a non-HTML page."
                }
                require(connection.contentLengthLong <= MAX_PAGE_BYTES) {
                    "Site Grabber page exceeds the 2 MB safety limit."
                }
                return connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_PAGE_BYTES) { "Site Grabber page exceeds the 2 MB safety limit." }
                        output.write(buffer, 0, count)
                    }
                    output.toString(Charsets.UTF_8.name())
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Site Grabber could not follow the page redirect.")
    }

    internal fun extractPageUrls(html: String, pageUrl: String): List<String> {
        require(html.length <= MAX_PAGE_BYTES) { "Site Grabber page exceeds the 2 MB safety limit." }
        val base = URI(pageUrl)
        val pattern = Regex("""(?is)<a\b[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>""")
        val result = linkedSetOf<String>()
        pattern.findAll(html).forEach { match ->
            if (result.size >= MAX_LINKS) return@forEach
            val raw = match.groupValues[1].trim()
            if (raw.isBlank() || raw.startsWith("#") || raw.startsWith("javascript:", true) ||
                raw.startsWith("mailto:", true) || raw.startsWith("data:", true)) return@forEach
            val uri = runCatching { base.resolve(raw).normalize() }.getOrNull() ?: return@forEach
            if (uri.scheme !in listOf("http", "https") || uri.host?.equals(base.host, true) != true ||
                !uri.scheme.equals(base.scheme, true) || effectivePort(uri) != effectivePort(base) ||
                uri.userInfo != null) return@forEach
            val ext = uri.path.orEmpty().substringAfterLast('.', "").lowercase()
            if (ext in NON_PAGE_EXTENSIONS) return@forEach
            val canonical = URI(uri.scheme, null, uri.host.lowercase(), uri.port, uri.path, uri.query, null).toASCIIString()
            if (canonical.length <= 2048) result.add(canonical)
        }
        return result.toList()
    }

    private fun effectivePort(uri: URI): Int = if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80

    private fun normalizePageUrl(value: String): String {

        val uri = URI(value.trim()).normalize()
        require(uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank() &&
            uri.userInfo == null) { "Enter a valid public HTTP or HTTPS page URL." }
        return URI(uri.scheme.lowercase(), null, uri.host.lowercase(), uri.port, uri.path, uri.query, null).toASCIIString()
    }

    private fun requirePublicHost(host: String) {
        require(!host.equals("localhost", true) && !host.endsWith(".localhost", true) &&
            !host.endsWith(".local", true)) { "Site Grabber cannot access local or private network hosts." }
        val addresses = InetAddress.getAllByName(host)
        require(addresses.isNotEmpty() && addresses.size <= 16) { "Site Grabber could not safely resolve this host." }
        require(addresses.all { address ->
            !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress &&
                !address.isSiteLocalAddress && !address.isMulticastAddress
        }) { "Site Grabber blocked a host resolving to a local or private network address." }
    }

    private val NON_PAGE_EXTENSIONS = setOf(
        "7z", "apk", "bin", "csv", "dmg", "doc", "docx", "exe", "flac", "gguf", "gz", "iso",
        "jpeg", "jpg", "json", "m3u8", "m4a", "mkv", "mp3", "mp4", "mpd", "onnx", "pdf",
        "png", "rar", "safetensors", "tar", "tgz", "torrent", "wav", "webm", "webp", "zip"
    )
    const val MAX_PAGE_BYTES = 2 * 1024 * 1024
    const val MAX_LINKS = 200
    private const val MAX_REDIRECTS = 5
}