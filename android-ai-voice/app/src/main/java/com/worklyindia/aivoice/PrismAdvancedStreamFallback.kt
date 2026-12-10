package com.worklyindia.aivoice

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.ArrayDeque

/**
 * Uses the bundled Debian FFmpeg demuxers for finite HLS/DASH manifests whose
 * valid features exceed the conservative native segment parser. FFmpeg performs
 * stream selection/muxing (including alternate audio, discontinuities and DASH
 * Period boundaries); DRM and SAMPLE-AES are rejected before this adapter runs.
 */
internal object PrismAdvancedStreamFallback {
    fun download(
        context: Context,
        id: String,
        manifestUrl: String,
        destination: File,
        isStopped: () -> Boolean,
        proxyHost: String = "",
        proxyPort: Int = 0,
        proxyType: String = "http",
        liveCapture: Boolean = false,
        onProgress: (Long) -> Unit = {}
    ): String {
        require(PrismDownloadPolicy.isSupportedHttpUrl(manifestUrl)) {
            "Advanced HLS/DASH fallback requires an HTTP or HTTPS manifest URL."
        }
        require(proxyType.lowercase() == "http" || proxyHost.isBlank()) {
            "The FFmpeg stream fallback currently supports HTTP proxy routing only; SOCKS5 is not supported by this fallback."
        }
        val runner = JarvisLinuxCommandRunner(context)
        check(runner.isDebianInstalled()) {
            "This advanced HLS/DASH stream requires the optional Debian ARM64 runtime with FFmpeg installed."
        }
        check(runner.arePrismVideoToolsInstalled()) {
            "Install or update the optional yt-dlp/FFmpeg tools in ChatWork Download Models > CODING, then retry."
        }
        check(!isStopped()) { "Stream download was cancelled." }
        val manifestPath = manifestUrl.substringBefore('?').substringBefore('#').lowercase()
        if (manifestPath.endsWith(".m3u8") || manifestPath.endsWith(".m3u")) {
            assertHlsPlaylistTreeIsNotDrm(context, manifestUrl, proxyHost, proxyPort)
        }

        val safeId = id.replace(Regex("[^A-Za-z0-9-]"), "").take(48)
        require(safeId.isNotBlank()) { "Invalid stream download ID." }
        val outputName = "$safeId-advanced-stream.mkv"
        val relativePath = "prism-downloads/$outputName"
        val output = File(runner.prismVideoDirectory(), outputName)
        if (output.exists()) check(output.delete()) { "Could not clear the previous temporary stream output." }

        val args = mutableListOf(
            "ffmpeg", "-nostdin", "-y", "-hide_banner", "-loglevel", "error", "-progress", "pipe:1", "-nostats",
            "-protocol_whitelist", "file,http,https,tcp,tls,crypto"
        )
        if (proxyHost.isNotBlank()) {
            require(proxyPort in 1..65535 && proxyHost.matches(Regex("[A-Za-z0-9.:-]{1,253}"))) {
                "Proxy host or port is invalid."
            }
            val credentials = PrismProxyCredentialVault.read(context)
            val userInfo = if (credentials != null &&
                (credentials.username.isNotBlank() || credentials.password.isNotBlank())) {
                android.net.Uri.encode(credentials.username) + ":" + android.net.Uri.encode(credentials.password) + "@"
            } else ""
            args += listOf("-http_proxy", "http://$userInfo$proxyHost:$proxyPort")
        }
        if (liveCapture) args += listOf("-t", "7200") // bounded two-hour live capture; user can cancel earlier.
        args += listOf(
            "-i", manifestUrl,
            "-map", "0:v?", "-map", "0:a?",
            "-map_metadata", "0", "-map_chapters", "0",
            "-c", "copy", "-max_muxing_queue_size", "4096", "-fs", MAX_OUTPUT_BYTES.toString(),
            "-f", "matroska", "/root/chatwork-workspace/$relativePath"
        )
        try {
            val progressBuffer = StringBuilder()
            val report = runner.executePrismVideoCommand(
                args,
                cancellation = JarvisAgentCancellation { isStopped() }
            ) { chunk ->
                synchronized(progressBuffer) {
                    progressBuffer.append(chunk)
                    while (true) {
                        val newline = progressBuffer.indexOf("\\n")
                        if (newline < 0) break
                        val line = progressBuffer.substring(0, newline).trim()
                        progressBuffer.delete(0, newline + 1)
                        if (line.startsWith("out_time_ms=")) onProgress(output.length())
                    }
                    if (progressBuffer.length > 4096) progressBuffer.delete(0, progressBuffer.length - 2048)
                }
            }
            check(report.exitCode == 0) {
                "FFmpeg could not mux the advanced stream (exit ${report.exitCode}). " +
                    report.output.takeLast(1200)
            }
            check(!isStopped()) { "Stream download was cancelled." }
            check(output.isFile && output.length() > 0L) {
                "FFmpeg finished without producing a valid stream file."
            }
            check(output.length() < MAX_OUTPUT_BYTES) { "Advanced stream reached the 16 GB safety cap; partial output was discarded." }
            runner.exportWorkspaceFile(relativePath, destination)
            check(destination.isFile && destination.length() == output.length()) {
                "Advanced stream export failed size verification."
            }
            return ".mkv"
        } finally {
            output.delete()
        }
    }


    /**
     * Inspect root HLS and same-origin variant/audio playlists before FFmpeg fallback.
     * If a child is cross-origin or cannot be inspected, fail closed rather than
     * letting FFmpeg process an unverified encrypted rendition.
     */
    private fun assertHlsPlaylistTreeIsNotDrm(
        context: Context,
        manifestUrl: String,
        proxyHost: String,
        proxyPort: Int
    ) {
        val queue = ArrayDeque<URL>()
        queue.add(URL(manifestUrl))
        val visited = mutableSetOf<String>()
        var allowedHost: String? = null
        while (queue.isNotEmpty()) {
            require(visited.size < MAX_HLS_PREFLIGHT_PLAYLISTS) {
                "HLS master references too many playlists; refusing an unverified FFmpeg fallback."
            }
            val requested = queue.removeFirst()
            if (!visited.add(requested.toString())) continue
            val (text, finalUrl) = fetchHlsPreflightText(context, requested, allowedHost, proxyHost, proxyPort)
            if (allowedHost == null) allowedHost = finalUrl.host.lowercase()
            val lines = text.lineSequence().map { it.trim() }.toList()
            for (line in lines) {
                if (!line.startsWith("#EXT-X-KEY:", true) &&
                    !line.startsWith("#EXT-X-SESSION-KEY:", true)) continue
                val attributes = line.substringAfter(':')
                val method = Regex("""(?:^|,)METHOD=([^,]+)""", RegexOption.IGNORE_CASE)
                    .find(attributes)?.groupValues?.get(1)?.trim('"')?.uppercase().orEmpty()
                val keyFormat = Regex("""(?:^|,)KEYFORMAT="([^"]+)"""", RegexOption.IGNORE_CASE)
                    .find(attributes)?.groupValues?.get(1)
                require(!method.startsWith("SAMPLE-AES") &&
                    (keyFormat.isNullOrBlank() || keyFormat.equals("identity", true))) {
                    "HLS SAMPLE-AES or non-identity key formats are protected and cannot be downloaded."
                }
            }
            lines.forEachIndexed { index, line ->
                val references = mutableListOf<String>()
                if (line.startsWith("#EXT-X-STREAM-INF:", true)) {
                    lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.let(references::add)
                }
                if (line.startsWith("#EXT-X-MEDIA:", true) ||
                    line.startsWith("#EXT-X-I-FRAME-STREAM-INF:", true)) {
                    Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE)
                        .find(line)?.groupValues?.get(1)?.let(references::add)
                }
                references.forEach { reference ->
                    val child = finalUrl.toURI().resolve(reference).toURL()
                    require(child.protocol.equals("http", true) || child.protocol.equals("https", true)) {
                        "HLS child playlist uses an unsupported protocol."
                    }
                    require(child.host.equals(allowedHost, true)) {
                        "HLS references a cross-origin child playlist; refusing fallback because its encryption cannot be verified."
                    }
                    if (child.toString() !in visited) queue.add(child)
                }
            }
        }
    }

    private fun fetchHlsPreflightText(
        context: Context,
        initial: URL,
        expectedHost: String?,
        proxyHost: String,
        proxyPort: Int
    ): Pair<String, URL> {
        var current = initial
        repeat(6) {
            require(current.protocol.equals("http", true) || current.protocol.equals("https", true)) {
                "HLS playlist URL must use HTTP or HTTPS."
            }
            if (expectedHost != null) require(current.host.equals(expectedHost, true)) {
                "HLS child playlist redirected to another host; refusing unverified fallback."
            }
            val connection = if (proxyHost.isBlank()) {
                current.openConnection() as HttpURLConnection
            } else {
                require(proxyPort in 1..65535) { "Proxy port must be between 1 and 65535." }
                current.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxyHost, proxyPort))) as HttpURLConnection
            }
            connection.instanceFollowRedirects = false
            try {
                connection.connectTimeout = 12000
                connection.readTimeout = 16000
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "ChatWork-Android")
                if (proxyHost.isNotBlank()) {
                    val credentials = PrismProxyCredentialVault.read(context)
                    if (credentials != null && (credentials.username.isNotBlank() || credentials.password.isNotBlank())) {
                        val raw = credentials.username + ":" + credentials.password
                        connection.setRequestProperty(
                            "Proxy-Authorization",
                            "Basic " + Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        )
                    }
                }
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalArgumentException("HLS playlist redirect omitted its target.")
                    val next = URL(current, location)
                    if (expectedHost != null) require(next.host.equals(expectedHost, true)) {
                        "HLS playlist redirected to another host; refusing unverified fallback."
                    }
                    current = next
                    return@repeat
                }
                require(status == HttpURLConnection.HTTP_OK) { "HLS DRM preflight returned HTTP $status." }
                val length = connection.getHeaderFieldLong("Content-Length", -1L)
                require(length <= PrismHlsParser.MAX_PLAYLIST_CHARS) { "HLS playlist exceeds the 4 MB preflight limit." }
                val output = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size().toLong() + count <= PrismHlsParser.MAX_PLAYLIST_CHARS) {
                            "HLS playlist exceeds the 4 MB preflight limit."
                        }
                        output.write(buffer, 0, count)
                    }
                }
                return output.toString(Charsets.UTF_8.name()) to current
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalArgumentException("HLS playlist redirects exceeded the preflight limit.")
    }

    private const val MAX_HLS_PREFLIGHT_PLAYLISTS = 16
    private const val MAX_OUTPUT_BYTES = 16L * 1024L * 1024L * 1024L
}
