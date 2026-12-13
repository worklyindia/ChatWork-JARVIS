package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Base64
import android.content.ContentValues
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.os.Environment
import android.os.Build
import android.os.SystemClock
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.net.HttpURLConnection
import java.net.URL
import java.net.Proxy
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.min

/** Resumable Android HTTP(S) downloader with server-aware byte-range segmentation. */
class PrismHttpDownloadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val channelId = "chatwork_prism_downloads"
    private var activeNotificationId = 0
    private var activeNotificationName = "ChatWork download"
    private var httpProxy: Proxy? = null
    private var activeProxyType: String = "http"

    override fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val rawUrl = inputData.getString(KEY_URL) ?: return Result.failure()
        if (!PrismMobileNetworkPolicy.isCellularConnected(applicationContext)) return Result.retry()
        val name = safeName(inputData.getString(KEY_NAME).orEmpty())
        activeNotificationId = id.hashCode()
        activeNotificationName = name
        val checksum = inputData.getString(KEY_SHA256).orEmpty().lowercase()
        if (checksum.isNotBlank() && !checksum.matches(Regex("[a-f0-9]{64}"))) return Result.failure(
            Data.Builder().putString("error", "SHA-256 must be 64 hexadecimal characters.").build()
        )
        val connections = inputData.getInt(KEY_CONNECTIONS, 8).coerceIn(1, 32)
        val speedLimitKbps = inputData.getLong(KEY_SPEED_LIMIT_KBPS, 0L).coerceIn(0L, 102400L)
        if (!PrismDownloadPolicy.isSupportedHttpUrl(rawUrl)) return Result.failure()
        val proxyHost = inputData.getString(KEY_PROXY_HOST).orEmpty().trim()
        val proxyPort = inputData.getInt(KEY_PROXY_PORT, 0)
        val proxyType = inputData.getString(KEY_PROXY_TYPE).orEmpty().lowercase().ifBlank { "http" }
        if (proxyType !in setOf("http", "socks5")) return Result.failure(
            Data.Builder().putString("error", "Proxy type must be HTTP or SOCKS5.").build()
        )
        if (proxyHost.isNotBlank() && proxyPort !in 1..65535) return Result.failure(
            Data.Builder().putString("error", "HTTP proxy port must be between 1 and 65535.").build()
        )
        if (proxyHost.isBlank() && proxyPort != 0) return Result.failure(
            Data.Builder().putString("error", "Enter both HTTP proxy host and port, or leave both blank.").build()
        )
        val proxyCredentials = runCatching { PrismProxyCredentialVault.read(applicationContext) }.getOrElse {
            return Result.failure(Data.Builder().putString("error", it.message ?: "Proxy credentials are unavailable.").build())
        }
        if (proxyHost.isNotBlank() && proxyType == "socks5" && proxyCredentials != null &&
            (proxyCredentials.username.isNotBlank() || proxyCredentials.password.isNotBlank())) {
            return Result.failure(Data.Builder().putString("error", "Authenticated SOCKS5 is not supported by Android's per-connection URL proxy API. Use an unauthenticated SOCKS5 endpoint or an HTTP proxy with credentials.").build())
        }
        activeProxyType = proxyType
        httpProxy = if (proxyHost.isBlank()) null else runCatching {
            Proxy(if (proxyType == "socks5") Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxyHost, proxyPort))
        }.getOrElse { return Result.failure(Data.Builder().putString("error", "Invalid HTTP proxy host.").build()) }
        val url = runCatching { URL(rawUrl) }.getOrNull() ?: return Result.failure()

        val root = applicationContext.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
            ?: File(applicationContext.filesDir, "downloads")
        val folder = File(root, "ChatWork")
        if (!folder.exists() && !folder.mkdirs()) return Result.failure()
        val part = File(folder, id + ".part")
        val checkpoints = File(folder, id + ".segments")
        val destination = File(folder, name)
        val hlsCheckpoint = File(folder, id + ".hls")
        val dashCheckpoint = File(folder, id + ".dash")
        val active = ConcurrentHashMap.newKeySet<HttpURLConnection>()
        return try {
            ensureChannel()
            setForegroundAsync(PrismDownloadForegroundInfo.dataSync(activeNotificationId, notification(name, 0, 0))).get(10, TimeUnit.SECONDS)
            val throttle = TransferThrottle(speedLimitKbps * 1024L)
            val manifestPath = rawUrl.substringBefore('?').substringBefore('#')
            val isHls = manifestPath.endsWith(".m3u8", true) || manifestPath.endsWith(".m3u", true)
            val isDash = manifestPath.endsWith(".mpd", true)
            val finalName = if (isHls) {
                val extension = try {
                    downloadHls(url, part, hlsCheckpoint, active, throttle)
                } catch (failure: Throwable) {
                    val message = generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" ")
                    val liveCapture = message.contains("Live HLS playlists cannot be downloaded", true)
                    val advanced = liveCapture ||
                        message.contains("HLS discontinuity sequences", true) ||
                        message.contains("separate audio rendition", true)
                    if (!advanced) throw failure
                    hlsCheckpoint.delete()
                    PrismAdvancedStreamFallback.download(
                        applicationContext, id, rawUrl, part, { isStopped },
                        proxyHost, proxyPort, proxyType, liveCapture
                    ) { bytes -> reportProgress(bytes, 0L) }
                }
                when {
                    extension == ".mkv" -> name.substringBeforeLast('.', name) + extension
                    name.substringAfterLast('.', "").equals("m3u8", true) ||
                        name.substringAfterLast('.', "").equals("m3u", true) -> name.substringBeforeLast('.') + extension
                    !name.contains('.') -> name + extension
                    else -> name.substringBeforeLast('.', name) + extension
                }
            } else if (isDash) {
                val extension = try {
                    downloadDash(url, part, dashCheckpoint, active, throttle)
                } catch (failure: Throwable) {
                    val message = generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" ")
                    val advanced = message.contains("multiple periods", true) ||
                        message.contains("separate audio/video adaptation sets", true) ||
                        message.contains("video-only", true)
                    if (!advanced) throw failure
                    dashCheckpoint.delete()
                    PrismAdvancedStreamFallback.download(
                        applicationContext, id, rawUrl, part, { isStopped },
                        proxyHost, proxyPort, proxyType
                    ) { bytes -> reportProgress(bytes, 0L) }
                }
                when {
                    extension == ".mkv" -> name.substringBeforeLast('.', name) + extension
                    name.substringAfterLast('.', "").equals("mpd", true) -> name.substringBeforeLast('.') + extension
                    !name.contains('.') -> name + extension
                    else -> name
                }
            } else {
                val probe = probe(url, active)
                if (probe.supportsRanges && probe.totalBytes > 0L && connections > 1) {
                    try {
                        segmented(url, part, checkpoints, probe, connections, active, throttle)
                    } catch (t: Throwable) {
                        val message = generateSequence(t) { it.cause }.mapNotNull { it.message }.joinToString(" ")
                        if (message.contains("did not honor byte ranges") || message.contains("Invalid Content-Range") ||
                            message.contains("refused parallel connections")) {
                            part.delete(); checkpoints.delete()
                            sequential(url, part, probe, active, throttle)
                        } else throw t
                    }
                } else {
                    sequential(url, part, probe, active, throttle)
                }
                name
            }
            check(!isStopped) { "Download stopped." }
            if (checksum.isNotBlank()) {
                if (!sha256(part).equals(checksum, true)) {
                    part.delete(); checkpoints.delete()
                    return Result.failure(Data.Builder().putString("error", "SHA-256 verification failed.").build())
                }
            }
            val finalBytes = part.length()
            val selectedTree = inputData.getString(KEY_DESTINATION_TREE_URI)
            val savedLocation = publishToDownloads(part, finalName, File(folder, finalName), selectedTree)
            checkpoints.delete()
            hlsCheckpoint.delete()
            dashCheckpoint.delete()
            val completedAt = System.currentTimeMillis()
            runCatching {
                val completionDb = PrismDownloadDatabase(applicationContext)
                try { completionDb.markCompleted(id, completedAt, savedLocation, finalBytes) } finally { completionDb.close() }
            }
            Result.success(Data.Builder().putString("location", savedLocation).putLong("bytes", finalBytes).putLong("completed_at", completedAt).build())
        } catch (t: Throwable) {
            if (isStopped || generateSequence(t) { it.cause }.any { it is InterruptedException || it is java.io.IOException }) Result.retry()
            else Result.failure(Data.Builder().putString("error", t.message ?: "Download failed.").build())
        } finally {
            active.forEach { runCatching { it.disconnect() } }
        }
    }

    private fun downloadHls(
        url: URL,
        part: File,
        checkpoint: File,
        active: MutableSet<HttpURLConnection>,
        throttle: TransferThrottle
    ): String {
        var manifestUrl = url
        var fetched = fetchManifestText(manifestUrl, active)
        var playlist = PrismHlsParser.parse(fetched.first, fetched.second.toString())
        var redirects = 0
        while (playlist.isMaster && redirects++ < 3) {
            val selectedVariant = playlist.variants.firstOrNull { it.audioGroup.isNullOrBlank() }
                ?: throw IllegalArgumentException("HLS playlist uses a separate audio rendition; that format is not supported yet.")
            manifestUrl = URL(selectedVariant.uri.toString())
            fetched = fetchManifestText(manifestUrl, active)
            playlist = PrismHlsParser.parse(fetched.first, fetched.second.toString())
        }
        check(!playlist.isMaster && playlist.isVod) { "HLS master playlist nesting is too deep." }
        val resources = listOfNotNull(playlist.initSegment) + playlist.segments
        check(resources.size <= PrismHlsParser.MAX_SEGMENTS + 1) { "HLS playlist contains too many segments." }
        resources.forEach { resource ->
            check(PrismDownloadPolicy.isSupportedHttpUrl(resource.toString())) {
                "HLS playlist contains an unsupported segment URL."
            }
        }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((manifestUrl.toString() + "\n" + fetched.first).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val state = Properties()
        if (checkpoint.isFile) runCatching { checkpoint.inputStream().use { state.load(it) } }
        val hasCheckpoint = checkpoint.isFile && checkpoint.length() > 0L
        val savedBytes = state.getProperty("bytes")?.toLongOrNull() ?: -1L
        val nextSegment = state.getProperty("next_segment")?.toIntOrNull() ?: 0
        if (!hasCheckpoint || state.getProperty("fingerprint") != fingerprint ||
            savedBytes < 0L || part.length() != savedBytes ||
            nextSegment !in 0..playlist.segments.size
        ) {
            part.delete()
            checkpoint.delete()
            state.clear()
            state.setProperty("fingerprint", fingerprint)
            state.setProperty("next_segment", "0")
            state.setProperty("bytes", "0")
            state.setProperty("init_done", "false")
            checkpoint.outputStream().use { state.store(it, "ChatWork HLS checkpoints") }
        }
        var written = part.length()
        if (playlist.initSegment != null && state.getProperty("init_done") != "true") {
            written += streamManifestResource(playlist.initSegment, part, true, active, throttle, written)
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            state.setProperty("init_done", "true")
            state.setProperty("bytes", written.toString())
            checkpoint.outputStream().use { state.store(it, "ChatWork HLS checkpoints") }
            reportProgress(written, 0L)
        }
        val keyCache = mutableMapOf<String, ByteArray>()
        var index = state.getProperty("next_segment")?.toIntOrNull() ?: 0
        while (index < playlist.segments.size) {
            check(!isStopped) { "HLS download paused." }
            written += appendHlsSegment(
                playlist.segments[index], playlist.segmentRanges.getOrNull(index),
                playlist.segmentKeys.getOrNull(index), playlist.sequenceNumbers.getOrNull(index) ?: index.toLong(),
                keyCache, part, active, throttle, written
            )
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            index++
            state.setProperty("next_segment", index.toString())
            state.setProperty("bytes", written.toString())
            checkpoint.outputStream().use { state.store(it, "ChatWork HLS checkpoints") }
            reportProgress(written, 0L)
        }
        check(!isStopped && written > 0L && part.length() == written) { "HLS download is incomplete." }
        return if (playlist.initSegment != null) ".mp4" else ".ts"
    }

    private fun appendHlsSegment(
        uri: java.net.URI,
        range: PrismHlsParser.ByteRange?,
        key: PrismHlsParser.Key?,
        sequence: Long,
        keyCache: MutableMap<String, ByteArray>,
        part: File,
        active: MutableSet<HttpURLConnection>,
        throttle: TransferThrottle,
        alreadyWritten: Long
    ): Long {
        if (key == null) {
            return streamManifestResource(uri, part, true, active, throttle, alreadyWritten,
                range?.offset, range?.length)
        }
        val temporary = File(part.parentFile, part.name + ".hls-encrypted-" + sequence)
        temporary.delete()
        try {
            streamManifestResource(uri, temporary, false, active, throttle, alreadyWritten,
                range?.offset, range?.length)
            val keyBytes = keyCache.getOrPut(key.uri.toString()) { fetchHlsKey(key.uri, active) }
            val iv = key.iv ?: ByteBuffer.allocate(16).putLong(0L).putLong(sequence).array()
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
            var plainBytes = 0L
            CipherInputStream(temporary.inputStream().buffered(), cipher).use { input ->
                FileOutputStream(part, true).buffered(128 * 1024).use { output ->
                    val buffer = ByteArray(throttle.bufferSize)
                    while (true) {
                        check(!isStopped) { "HLS download paused." }
                        val count = input.read(buffer)
                        if (count < 0) break
                        throttle.await(count.toLong())
                        plainBytes += count
                        check(plainBytes <= MAX_HLS_SEGMENT_BYTES &&
                            alreadyWritten + plainBytes <= MAX_HLS_TOTAL_BYTES) {
                            "Decrypted HLS media exceeds the configured safety limit."
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            check(plainBytes > 0L) { "HLS AES-128 segment decrypted to an empty file." }
            return plainBytes
        } finally { temporary.delete() }
    }

    private fun fetchHlsKey(uri: java.net.URI, active: MutableSet<HttpURLConnection>): ByteArray {
        check(PrismDownloadPolicy.isSupportedHttpUrl(uri.toString())) { "HLS AES-128 key URL is invalid." }
        val connection = openConnection(URL(uri.toString()))
        active.add(connection)
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "ChatWork-Android")
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            val status = connection.responseCode
            check(status == HttpURLConnection.HTTP_OK) { "HLS AES-128 key returned HTTP " + status + "." }
            val declared = connection.getHeaderFieldLong("Content-Length", -1L)
            check(declared < 0L || declared == 16L) { "HLS AES-128 key must be exactly 16 bytes." }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(32)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 16) { "HLS AES-128 key is larger than 16 bytes." }
                    output.write(buffer, 0, count)
                }
            }
            val bytes = output.toByteArray()
            check(bytes.size == 16) { "HLS AES-128 key must be exactly 16 bytes." }
            return bytes
        } finally {
            active.remove(connection)
            connection.disconnect()
        }
    }

    private fun downloadDash(
        url: URL,
        part: File,
        checkpoint: File,
        active: MutableSet<HttpURLConnection>,
        throttle: TransferThrottle
    ): String {
        val fetched = fetchManifestText(url, active)
        val manifest = PrismDashParser.parse(fetched.first, fetched.second.toString())
        val resources = listOfNotNull(manifest.initSegment) + manifest.segments
        check(resources.size <= PrismDashParser.MAX_SEGMENTS + 1) { "DASH manifest contains too many segments." }
        resources.forEach { resource ->
            check(PrismDownloadPolicy.isSupportedHttpUrl(resource.toString())) {
                "DASH manifest contains an unsupported segment URL."
            }
        }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((fetched.second.toString() + "\n" + fetched.first).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val state = Properties()
        if (checkpoint.isFile) runCatching { checkpoint.inputStream().use { state.load(it) } }
        val hasCheckpoint = checkpoint.isFile && checkpoint.length() > 0L
        val savedBytes = state.getProperty("bytes")?.toLongOrNull() ?: -1L
        val nextSegment = state.getProperty("next_segment")?.toIntOrNull() ?: 0
        if (!hasCheckpoint || state.getProperty("fingerprint") != fingerprint ||
            savedBytes < 0L || part.length() != savedBytes ||
            nextSegment !in 0..manifest.segments.size
        ) {
            part.delete()
            checkpoint.delete()
            state.clear()
            state.setProperty("fingerprint", fingerprint)
            state.setProperty("next_segment", "0")
            state.setProperty("bytes", "0")
            state.setProperty("init_done", "false")
            checkpoint.outputStream().use { state.store(it, "ChatWork DASH checkpoints") }
        }
        var written = part.length()
        if (manifest.initSegment != null && state.getProperty("init_done") != "true") {
            written += streamManifestResource(manifest.initSegment, part, true, active, throttle, written)
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            state.setProperty("init_done", "true")
            state.setProperty("bytes", written.toString())
            checkpoint.outputStream().use { state.store(it, "ChatWork DASH checkpoints") }
            reportProgress(written, 0L)
        }
        var index = state.getProperty("next_segment")?.toIntOrNull() ?: 0
        while (index < manifest.segments.size) {
            check(!isStopped) { "DASH download paused." }
            written += streamManifestResource(manifest.segments[index], part, true, active, throttle, written)
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            index++
            state.setProperty("next_segment", index.toString())
            state.setProperty("bytes", written.toString())
            checkpoint.outputStream().use { state.store(it, "ChatWork DASH checkpoints") }
            reportProgress(written, 0L)
        }
        check(!isStopped && written > 0L && part.length() == written) { "DASH download is incomplete." }
        return manifest.extension
    }

    private fun fetchManifestText(
        url: URL,
        active: MutableSet<HttpURLConnection>
    ): Pair<String, URL> {
        val connection = openConnection(url)
        active.add(connection)
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/vnd.apple.mpegurl, application/x-mpegURL, application/dash+xml, */*")
            connection.setRequestProperty("User-Agent", "ChatWork-Android")
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            val status = connection.responseCode
            if (PrismDownloadPolicy.isTransientHttpStatus(status)) {
                throw java.io.IOException("Temporary HLS HTTP $status")
            }
            check(status == HttpURLConnection.HTTP_OK) { "HLS playlist returned HTTP $status." }
            val length = connection.getHeaderFieldLong("Content-Length", -1L)
            check(length <= PrismHlsParser.MAX_PLAYLIST_CHARS) { "HLS playlist exceeds the 4 MB safety limit." }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size().toLong() + count <= PrismHlsParser.MAX_PLAYLIST_CHARS) {
                        "HLS playlist exceeds the 4 MB safety limit."
                    }
                    output.write(buffer, 0, count)
                }
            }
            return output.toString(Charsets.UTF_8.name()) to URL(connection.url.toString())
        } finally {
            active.remove(connection)
            connection.disconnect()
        }
    }

    private fun streamManifestResource(
        url: java.net.URI,
        part: File,
        append: Boolean,
        active: MutableSet<HttpURLConnection>,
        throttle: TransferThrottle,
        alreadyWritten: Long,
        rangeStart: Long? = null,
        rangeLength: Long? = null
    ): Long {
        require((rangeStart == null) == (rangeLength == null)) { "Media byte range is incomplete." }
        if (rangeLength != null) require(rangeStart!! >= 0L && rangeLength > 0L) { "Media byte range is invalid." }
        val connection = openConnection(URL(url.toString()))
        active.add(connection)
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "ChatWork-Android")
            if (rangeStart != null && rangeLength != null) {
                connection.setRequestProperty("Range", "bytes=" + rangeStart + "-" + (rangeStart + rangeLength - 1L))
            }
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
            val status = connection.responseCode
            if (PrismDownloadPolicy.isTransientHttpStatus(status)) {
                throw java.io.IOException("Temporary media segment HTTP $status")
            }
            if (rangeStart != null && rangeLength != null) {
                check(status == HttpURLConnection.HTTP_PARTIAL) { "HLS byte-range segment server did not return HTTP 206." }
                val parsed = PrismDownloadPolicy.parseContentRange(connection.getHeaderField("Content-Range"))
                check(parsed != null && parsed.start == rangeStart &&
                    parsed.endInclusive == rangeStart + rangeLength - 1L) { "HLS byte-range response did not match the requested range." }
            } else check(status == HttpURLConnection.HTTP_OK) { "Media segment returned HTTP $status." }
            val declared = connection.getHeaderFieldLong("Content-Length", -1L)
            check(declared <= MAX_HLS_SEGMENT_BYTES && (rangeLength == null || declared < 0L || declared == rangeLength)) {
                "Media segment exceeds or does not match the declared byte range."
            }
            var countWritten = 0L
            FileOutputStream(part, append).buffered(128 * 1024).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(throttle.bufferSize)
                    while (true) {
                        check(!isStopped) { "HLS download paused." }
                        throttle.await(buffer.size.toLong())
                        val count = input.read(buffer)
                        if (count < 0) break
                        countWritten += count
                        check(countWritten <= MAX_HLS_SEGMENT_BYTES &&
                            alreadyWritten + countWritten <= MAX_HLS_TOTAL_BYTES) {
                            "Media download exceeds the configured safety limit."
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (rangeLength != null) {
                check(countWritten == rangeLength) { "HLS byte-range response was truncated or exceeded its requested length." }
            }
            return countWritten
        } finally {
            active.remove(connection)
            connection.disconnect()
        }
    }

    private data class Probe(val supportsRanges: Boolean, val totalBytes: Long, val validator: String)

    /**
     * Follow redirects explicitly so a stored Hugging Face token is sent only to
     * huggingface.co. Signed CDN redirects receive the signed URL, never the token.
     */
    private fun openPrismConnection(
        initialUrl: URL,
        configure: (HttpURLConnection) -> Unit
    ): HttpURLConnection {
        var current = initialUrl
        repeat(10) {
            check(!isStopped) { "Download paused." }
            val connection = openConnection(current)
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            if (current.host.equals("huggingface.co", ignoreCase = true)) {
                val token = runCatching { PrismHuggingFaceTokenVault.read(applicationContext) }.getOrNull()
                if (!token.isNullOrBlank()) connection.setRequestProperty("Authorization", "Bearer $token")
            }
            configure(connection)
            val status = connection.responseCode
            if (status !in 300..399) return connection
            val location = connection.getHeaderField("Location")
            if (location.isNullOrBlank()) return connection
            val next = runCatching { URL(current, location) }.getOrElse {
                connection.disconnect()
                throw java.io.IOException("Server returned an invalid redirect URL.", it)
            }
            if (next.protocol !in setOf("http", "https")) {
                connection.disconnect()
                throw java.io.IOException("Redirect used an unsupported protocol.")
            }
            connection.disconnect()
            current = next
        }
        throw java.io.IOException("Too many download redirects.")
    }


    private fun openConnection(url: URL): HttpURLConnection {
        val connection = (if (httpProxy == null) url.openConnection() else url.openConnection(httpProxy)) as HttpURLConnection
        if (httpProxy != null && activeProxyType == "http") {
            val credentials = PrismProxyCredentialVault.read(applicationContext)
            if (credentials != null && (credentials.username.isNotBlank() || credentials.password.isNotBlank())) {
                val raw = credentials.username + ":" + credentials.password
                val encoded = Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                connection.setRequestProperty("Proxy-Authorization", "Basic $encoded")
            }
        }
        return connection
    }

    private fun probe(url: URL, active: MutableSet<HttpURLConnection>): Probe {
        val c = openPrismConnection(url) {
            it.requestMethod = "GET"
            it.setRequestProperty("Range", "bytes=0-0")
            it.setRequestProperty("Accept-Encoding", "identity")
        }
        active.add(c)
        return try {
            val code = c.responseCode
            if (PrismDownloadPolicy.isTransientHttpStatus(code)) throw java.io.IOException("Temporary HTTP $code")
            val validator = PrismDownloadPolicy.strongValidator(c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
            if (code == 206) {
                val range = PrismDownloadPolicy.parseContentRange(c.getHeaderField("Content-Range"))
                runCatching { c.inputStream.use { it.read() } }
                Probe(range != null && range.start == 0L && range.endInclusive == 0L, range?.total ?: -1L, validator)
            } else Probe(false, c.getHeaderFieldLong("Content-Length", -1L), validator)
        } finally { active.remove(c); c.disconnect() }
    }

    private fun segmented(url: URL, part: File, checkpoint: File, probe: Probe, requested: Int, active: MutableSet<HttpURLConnection>, throttle: TransferThrottle) {
        val total = probe.totalBytes
        val ranges = PrismDownloadPolicy.segmentRanges(total, requested)
        val count = ranges.size
        val done = Properties()
        if (checkpoint.isFile) runCatching { checkpoint.inputStream().use { done.load(it) } }
        val hasSavedState = checkpoint.isFile && checkpoint.length() > 0L
        if (hasSavedState && !PrismDownloadPolicy.canReuseSegmentCheckpoint(
                checkpointExists = true, partialLength = part.length(), expectedLength = total
            )) {
            // A checkpoint alone is not proof that its preallocated data file survived.
            part.delete(); checkpoint.delete(); done.clear()
        }
        if (hasSavedState && done.isNotEmpty() && !PrismDownloadPolicy.canResume(
                done.getProperty("validator"), probe.validator,
                done.getProperty("total")?.toLongOrNull(), total
            )) {
            // Never combine bytes from two different server representations.
            part.delete(); checkpoint.delete(); done.clear()
        }
        if (probe.validator.isNotBlank()) done.setProperty("validator", probe.validator)
        done.setProperty("total", total.toString())
        checkpoint.outputStream().use { done.store(it, "ChatWork download checkpoints") }
        RandomAccessFile(part, "rw").use { it.setLength(total) }
        val finishedBytes = ranges.indices.filter { done.getProperty(it.toString()) == "done" }
            .sumOf { ranges[it].length }
        val progress = AtomicLong(finishedBytes)
        val pool = Executors.newFixedThreadPool(count)
        val jobs = (0 until count).filter { done.getProperty(it.toString()) != "done" }.map { index ->
            pool.submit {
                val range = ranges[index]
                val start = range.start
                val end = range.endInclusive
                check(!isStopped) { "Download paused." }
                val c = openPrismConnection(url) {
                    it.setRequestProperty("Range", "bytes=" + start + "-" + end)
                    it.setRequestProperty("Accept-Encoding", "identity")
                    if (probe.validator.isNotBlank()) it.setRequestProperty("If-Range", probe.validator)
                }
                active.add(c)
                try {
                    val responseCode = c.responseCode
                    if (responseCode == 403 || responseCode == 429 || responseCode == 503) {
                        throw java.io.IOException("Server refused parallel connections (HTTP $responseCode).")
                    }
                    if (PrismDownloadPolicy.isTransientHttpStatus(responseCode)) {
                        throw java.io.IOException("Temporary HTTP $responseCode")
                    }
                    check(responseCode == 206) { "Server did not honor byte ranges; retry with one connection." }
                    val receivedRange = PrismDownloadPolicy.parseContentRange(c.getHeaderField("Content-Range"))
                    check(receivedRange == range) { "Invalid Content-Range response." }
                    var bytes = 0L
                    RandomAccessFile(part, "rw").use { out ->
                        c.inputStream.use { input ->
                            out.seek(start)
                            val buffer = ByteArray(throttle.bufferSize)
                            while (true) {
                                check(!isStopped) { "Download paused." }
                                throttle.await(buffer.size.toLong())
                                val n = input.read(buffer); if (n < 0) break
                                out.write(buffer, 0, n); bytes += n
                                val current = progress.addAndGet(n.toLong())
                                reportProgress(current, total)
                            }
                        }
                    }
                    check(bytes == end - start + 1L) { "Incomplete segment; retry to resume." }
                    RandomAccessFile(part, "rw").use { it.fd.sync() }
                    synchronized(done) {
                        done.setProperty(index.toString(), "done")
                        checkpoint.outputStream().use { done.store(it, "ChatWork segment checkpoints") }
                    }
                } finally { active.remove(c); c.disconnect() }
            }
        }
        try {
            jobs.forEach { it.get() }
        } catch (failure: Throwable) {
            // Stop every peer before a single-stream fallback can truncate the partial file.
            active.forEach { runCatching { it.disconnect() } }
            pool.shutdownNow()
            pool.awaitTermination(35, TimeUnit.SECONDS)
            throw failure
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(35, TimeUnit.SECONDS)
        }
        check(!isStopped && part.length() == total) { "Download incomplete." }
        reportProgress(total, total)
    }

    private fun sequential(url: URL, part: File, probe: Probe, active: MutableSet<HttpURLConnection>, throttle: TransferThrottle) {
        var offset = if (part.isFile) part.length() else 0L
        val saved = Properties()
        if (checkpointFile(part).isFile) runCatching { checkpointFile(part).inputStream().use { saved.load(it) } }
        if (offset > 0L && !PrismDownloadPolicy.canResume(
                saved.getProperty("validator"), probe.validator,
                saved.getProperty("total")?.toLongOrNull(), probe.totalBytes
            )) {
            part.delete(); checkpointFile(part).delete(); offset = 0L
        }
        if (probe.validator.isNotBlank()) {
            saved.setProperty("validator", probe.validator)
            saved.setProperty("total", probe.totalBytes.toString())
            checkpointFile(part).outputStream().use { saved.store(it, "ChatWork resume validator") }
        }
        val c = openPrismConnection(url) {
            if (offset > 0L) {
                it.setRequestProperty("Range", "bytes=" + offset + "-")
                it.setRequestProperty("If-Range", probe.validator)
            }
            it.setRequestProperty("Accept-Encoding", "identity")
        }
        active.add(c)
        try {
            val code = c.responseCode
            if (PrismDownloadPolicy.isTransientHttpStatus(code)) throw java.io.IOException("Temporary HTTP $code")
            val append = offset > 0L && code == 206
            if (offset > 0L && !append) offset = 0L
            check(code == 200 || code == 206) { "HTTP " + code }
            val resumeRange = if (append) PrismDownloadPolicy.parseContentRange(c.getHeaderField("Content-Range")) else null
            if (append) {
                check(resumeRange != null && resumeRange.start == offset) { "Invalid resume Content-Range response." }
                check(probe.totalBytes <= 0L || resumeRange.total == probe.totalBytes) { "Remote file size changed; restart download." }
            }
            val total = if (append) resumeRange!!.total
                else c.getHeaderFieldLong("Content-Length", probe.totalBytes)
            var current = offset
            if (append) {
                RandomAccessFile(part, "rw").use { out ->
                    out.seek(offset)
                    c.inputStream.use { input ->
                        val buffer = ByteArray(throttle.bufferSize)
                        while (true) {
                            check(!isStopped) { "Download paused." }
                            throttle.await(buffer.size.toLong())
                            val n = input.read(buffer); if (n < 0) break
                            out.write(buffer, 0, n); current += n
                            reportProgress(current, total)
                        }
                    }
                }
            } else {
                part.outputStream().buffered().use { out ->
                    c.inputStream.use { input ->
                        val buffer = ByteArray(throttle.bufferSize)
                        while (true) {
                            check(!isStopped) { "Download paused." }
                            throttle.await(buffer.size.toLong())
                            val n = input.read(buffer); if (n < 0) break
                            out.write(buffer, 0, n); current += n
                            reportProgress(current, total)
                        }
                    }
                }
            }
            RandomAccessFile(part, "rw").use { it.fd.sync() }
            if (total > 0L) check(part.length() == total) { "File size does not match server response." }
        } finally { active.remove(c); c.disconnect() }
    }


    /** Shared across all segment threads so the configured cap applies to the whole file. */
    private inner class TransferThrottle(private val bytesPerSecond: Long) {
        private val startedAt = System.nanoTime()
        private var transferred = 0L
        val bufferSize: Int = if (bytesPerSecond <= 0L) 65536
            else (bytesPerSecond / 10L).coerceIn(1024L, 65536L).toInt()

        fun await(bytes: Long) {
            if (bytesPerSecond <= 0L || bytes <= 0L) return
            // Reserve a global time slot under the lock, then sleep outside it so
            // independent segment workers can continue transferring concurrently.
            val targetNanos = synchronized(this) {
                transferred += bytes
                startedAt + (transferred.toDouble() * 1_000_000_000.0 / bytesPerSecond).toLong()
            }
            while (!isStopped) {
                val remaining = targetNanos - System.nanoTime()
                if (remaining <= 0L) return
                val millis = remaining / 1_000_000L
                val nanos = (remaining % 1_000_000L).toInt()
                Thread.sleep(millis, nanos)
            }
            throw InterruptedException("Download paused.")
        }
    }

    private var lastProgressUpdateMs = 0L

    @Synchronized
    private fun reportProgress(current: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        if (current < total && now - lastProgressUpdateMs < 500L) return
        lastProgressUpdateMs = now
        setProgressAsync(Data.Builder().putLong("downloaded", current).putLong("total", total).build())
        if (activeNotificationId != 0) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(activeNotificationId, notification(activeNotificationName, current, total))
        }
    }

    private fun checkpointFile(part: File): File = File(part.parentFile, part.nameWithoutExtension + ".segments")

    private fun publishToDownloads(part: File, name: String, fallback: File, destinationTree: String?): String {
        if (!destinationTree.isNullOrBlank()) {
            val treeUri = Uri.parse(destinationTree)
            val rootDocument = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri)
            )
            val fileUri = DocumentsContract.createDocument(
                applicationContext.contentResolver, rootDocument, "application/octet-stream", name
            ) ?: error("Selected folder could not create the download file.")
            try {
                applicationContext.contentResolver.openOutputStream(fileUri, "w")?.use { output ->
                    part.inputStream().buffered().use { input -> input.copyTo(output, 128 * 1024) }
                } ?: error("Selected folder could not open the download file.")
                part.delete()
                return fileUri.toString()
            } catch (t: Throwable) {
                applicationContext.contentResolver.delete(fileUri, null, null)
                throw t
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ChatWork")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = applicationContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Android could not create a Downloads destination.")
            try {
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    part.inputStream().buffered().use { input -> input.copyTo(output, 128 * 1024) }
                } ?: error("Android could not open the Downloads destination.")
                val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                applicationContext.contentResolver.update(uri, ready, null, null)
                part.delete()
                return uri.toString()
            } catch (t: Throwable) {
                applicationContext.contentResolver.delete(uri, null, null)
                throw t
            }
        }
        val saved = moveWithoutOverwrite(part, fallback.parentFile, name)
        return saved.absolutePath
    }

    private fun moveWithoutOverwrite(part: File, directory: File?, requestedName: String): File {
        val parent = directory ?: error("Download destination folder is unavailable.")
        val dot = requestedName.lastIndexOf('.').takeIf { it > 0 }
        val stem = if (dot == null) requestedName else requestedName.substring(0, dot)
        val extension = if (dot == null) "" else requestedName.substring(dot)
        for (index in 0..9999) {
            val candidateName = if (index == 0) requestedName else "$stem ($index)$extension"
            val candidate = File(parent, candidateName)
            try {
                Files.move(part.toPath(), candidate.toPath())
                return candidate
            } catch (_: FileAlreadyExistsException) {
                // Preserve the existing download and try a numbered filename.
            }
        }
        error("Could not find a free filename for this download.")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun safeName(value: String): String = PrismDownloadPolicy.safeFileName(value)

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(channelId, "ChatWork downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(name: String, current: Long, total: Long): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(applicationContext, channelId)
            else @Suppress("DEPRECATION") Notification.Builder(applicationContext)
        b.setContentTitle("ChatWork download").setContentText(name)
            .setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true)
        if (total > 0L) b.setProgress(100, ((current * 100L) / total).toInt().coerceIn(0, 100), false)
        return b.build()
    }

    companion object {
        const val KEY_ID = "download_id"
        const val KEY_URL = "download_url"
        const val KEY_NAME = "download_name"
        const val KEY_SHA256 = "download_sha256"
        const val KEY_CONNECTIONS = "download_connections"
        const val KEY_SPEED_LIMIT_KBPS = "download_speed_limit_kbps"
        const val KEY_DESTINATION_TREE_URI = "download_destination_tree_uri"
        const val KEY_PROXY_HOST = "download_proxy_host"
        const val KEY_PROXY_PORT = "download_proxy_port"
        const val KEY_PROXY_TYPE = "download_proxy_type"
        private const val MAX_HLS_SEGMENT_BYTES = 2L * 1024L * 1024L * 1024L
        private const val MAX_HLS_TOTAL_BYTES = 16L * 1024L * 1024L * 1024L
    }
}
