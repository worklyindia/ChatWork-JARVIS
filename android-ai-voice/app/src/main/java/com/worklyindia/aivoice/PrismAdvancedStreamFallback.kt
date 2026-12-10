package com.worklyindia.aivoice

import android.content.Context
import java.io.File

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

    private const val MAX_OUTPUT_BYTES = 16L * 1024L * 1024L * 1024L
}
