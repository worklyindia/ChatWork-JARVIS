package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.TimeUnit

/** yt-dlp + FFmpeg adapter that runs inside ChatWork's app-private Debian/PRoot runtime. */
class PrismVideoDownloadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val channelId = "chatwork_prism_downloads"
    private var notificationId = 0
    private var displayName = "ChatWork video download"
    private var lastUiUpdate = 0L

    override fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val rawUrl = inputData.getString(KEY_URL) ?: return Result.failure()
        // Remove accidental pasted whitespace (for example, after ?si= in YouTube share links).
        // Valid URL spaces must be percent-encoded as %20.
        val normalizedUrl = PrismDownloadPolicy.normalizeVideoUrl(rawUrl)
        if (!PrismMobileNetworkPolicy.isCellularConnected(applicationContext)) return Result.retry()
        if (!PrismDownloadPolicy.isSupportedHttpUrl(normalizedUrl)) return Result.failure(
            Data.Builder().putString("error", "Video downloads require an absolute HTTP or HTTPS page URL.").build()
        )
        val audioOnly = inputData.getBoolean(KEY_AUDIO_ONLY, false)
        val playlistZip = inputData.getBoolean(KEY_PLAYLIST_ZIP, false)
        if (audioOnly && playlistZip) return Result.failure(Data.Builder().putString("error", "Playlist ZIP is not available for MP3-only mode.").build())
        val quality = inputData.getString(KEY_QUALITY).orEmpty().ifBlank { "best" }
        val audioQuality = inputData.getString(KEY_AUDIO_QUALITY).orEmpty().takeIf { it in setOf("0", "2", "5", "9") } ?: "0"
        val downloadSubtitles = inputData.getBoolean(KEY_DOWNLOAD_SUBTITLES, false) && !audioOnly
        val embedChapters = inputData.getBoolean(KEY_EMBED_CHAPTERS, true) && !audioOnly
        val removeSponsorBlock = inputData.getBoolean(KEY_SPONSORBLOCK_REMOVE, true) && !audioOnly
        val subtitleLanguages = inputData.getString(KEY_SUBTITLE_LANGUAGES).orEmpty().ifBlank { "en,hi" }
        val formatSelector = runCatching { PrismVideoDownloadPolicy.formatSelector(quality) }.getOrElse {
            return Result.failure(Data.Builder().putString("error", it.message ?: "Invalid video quality.").build())
        }
        if (downloadSubtitles && !PrismVideoDownloadPolicy.isValidSubtitleLanguages(subtitleLanguages)) {
            return Result.failure(Data.Builder().putString("error", "Invalid subtitle language selection.").build())
        }
        val connections = inputData.getInt(KEY_CONNECTIONS, 8).coerceIn(1, 32)
        val speedLimitKbps = inputData.getLong(KEY_SPEED_LIMIT_KBPS, 0L).coerceIn(0L, 102400L)
        val expectedSha = inputData.getString(KEY_SHA256).orEmpty().lowercase()
        if (expectedSha.isNotBlank() && !expectedSha.matches(Regex("[a-f0-9]{64}"))) return Result.failure(
            Data.Builder().putString("error", "SHA-256 must be 64 hexadecimal characters.").build()
        )
        val requestedName = PrismDownloadPolicy.safeFileName(
            inputData.getString(KEY_NAME).orEmpty().ifBlank { if (audioOnly) "audio" else "video" }
        )
        displayName = requestedName
        notificationId = id.hashCode()
        return try {
            ensureChannel()
            setForegroundAsync(PrismDownloadForegroundInfo.dataSync(notificationId, notification(0L, 0L))).get(10, TimeUnit.SECONDS)
            val runner = JarvisLinuxCommandRunner(applicationContext)
            check(runner.isDebianInstalled()) {
                "Install the embedded Debian environment from Download Models > CODING before using video downloads."
            }
            check(runner.arePrismVideoToolsInstalled()) {
                "Install yt-dlp and FFmpeg using the Install Video Tools button in Prism Download Manager."
            }
            val directory = runner.prismVideoDirectory()
            val outputStem = requestedName.substringBeforeLast('.', requestedName)
                .replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { if (audioOnly) "audio" else "video" }
            val outputPrefix = "$id-$outputStem"
            val outputTemplate = if (playlistZip) "/root/chatwork-workspace/prism-downloads/$outputPrefix-%(playlist_index)03d-%(title)s.%(ext)s" else "/root/chatwork-workspace/prism-downloads/$outputPrefix.%(ext)s"
            val args = mutableListOf(
                "yt-dlp", if (playlistZip) "--yes-playlist" else "--no-playlist", "--newline", "--no-colors", "--no-overwrites",
                "--progress-template",
                "download:__CW_PRISM__%(progress._percent_str)s|%(progress.downloaded_bytes)s|%(progress.total_bytes_estimate)s",
                "--output", outputTemplate,
                "--concurrent-fragments", connections.toString(),
                "--socket-timeout", "30",
                "--retries", "10",
                "--fragment-retries", "10",
                "--extractor-retries", "3"
            )
            val proxyHost = inputData.getString(KEY_PROXY_HOST).orEmpty().trim()
            val proxyPort = inputData.getInt(KEY_PROXY_PORT, 0)
            val proxyType = inputData.getString(KEY_PROXY_TYPE).orEmpty().lowercase().ifBlank { "http" }
            if (proxyType !in setOf("http", "socks5")) throw IllegalArgumentException("Proxy type must be HTTP or SOCKS5.")
            if (proxyHost.isNotBlank()) {
                require(proxyPort in 1..65535 && proxyHost.matches(Regex("[A-Za-z0-9.:-]{1,253}"))) {
                    "Proxy host or port is invalid."
                }
                val credentials = PrismProxyCredentialVault.read(applicationContext)
                val userInfo = if (credentials != null &&
                    (credentials.username.isNotBlank() || credentials.password.isNotBlank())) {
                    android.net.Uri.encode(credentials.username) + ":" + android.net.Uri.encode(credentials.password) + "@"
                } else ""
                val scheme = if (proxyType == "socks5") "socks5" else "http"
                args += listOf("--proxy", "$scheme://$userInfo$proxyHost:$proxyPort")
            } else require(proxyPort == 0) { "Enter both proxy host and port, or clear both." }
            if (speedLimitKbps > 0L) args += listOf("--limit-rate", "${speedLimitKbps}K")
            if (audioOnly) {
                args += listOf("--format", "bestaudio/best", "--extract-audio", "--audio-format", "mp3", "--audio-quality", audioQuality)
            } else {
                args += listOf("--format", formatSelector, "--merge-output-format", "mp4")
                if (embedChapters) args += "--embed-chapters"
                if (removeSponsorBlock) args += listOf("--sponsorblock-remove", "all")
                if (downloadSubtitles) {
                    args += listOf(
                        "--write-subs", "--write-auto-subs", "--sub-langs", subtitleLanguages,
                        "--embed-subs", "--convert-subs", "srt"
                    )
                }
            }
            args += normalizedUrl
            val progressBuffer = StringBuilder()
            val startedAt = SystemClock.elapsedRealtime()
            val report = runner.executePrismVideoCommand(
                args,
                cancellation = JarvisAgentCancellation { isStopped }
            ) { chunk ->
                synchronized(progressBuffer) {
                    progressBuffer.append(chunk)
                    while (true) {
                        val newline = progressBuffer.indexOf("\n")
                        if (newline < 0) break
                        val line = progressBuffer.substring(0, newline).trim()
                        progressBuffer.delete(0, newline + 1)
                        if (line.startsWith("__CW_PRISM__")) parseProgress(line.removePrefix("__CW_PRISM__"), startedAt)
                    }
                    if (progressBuffer.length > 8192) progressBuffer.delete(0, progressBuffer.length - 4096)
                }
            }
            check(!isStopped) { "Video download paused." }
            check(report.exitCode == 0) {
                val diagnostic = report.output.takeLast(2500)
                "yt-dlp/FFmpeg failed (exit ${report.exitCode}). " +
                    PrismDownloadPolicy.videoDownloadFailureHint(diagnostic) + "\\n" + diagnostic
            }
            val candidates = directory.listFiles().orEmpty().filter { file ->
                file.isFile && !Files.isSymbolicLink(file.toPath()) &&
                    (if (playlistZip) file.name.startsWith("$outputPrefix-") else file.name.startsWith("$outputPrefix.")) &&
                    !file.name.endsWith(".part", true) && !file.name.endsWith(".ytdl", true) &&
                    !file.name.endsWith(".json", true) && file.length() > 0L &&
                    (playlistZip || (!file.name.endsWith(".srt", true) && !file.name.endsWith(".vtt", true)))
            }.sortedBy { it.name }
            check(if (playlistZip) candidates.isNotEmpty() else candidates.size == 1) {
                if (candidates.isEmpty()) "yt-dlp finished but no completed media file was found."
                else "More than one media output was found; refusing to publish an ambiguous result."
            }
            val source = if (playlistZip) {
                val archive = File(directory, "$outputPrefix.zip")
                archive.delete()
                ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                    candidates.forEach { media ->
                        val entryName = File(media.name.removePrefix("$outputPrefix-")).name
                        require(entryName.isNotBlank() && entryName != "." && entryName != "..") {
                            "Playlist produced an unsafe archive entry name."
                        }
                        zip.putNextEntry(ZipEntry(entryName))
                        media.inputStream().buffered().use { input -> input.copyTo(zip, 128 * 1024) }
                        zip.closeEntry()
                    }
                }
                check(archive.isFile && archive.length() > 0L) { "Could not create the playlist ZIP archive." }
                archive
            } else candidates.single()
            if (expectedSha.isNotBlank() && !sha256(source).equals(expectedSha, true)) {
                source.delete()
                return Result.failure(Data.Builder().putString("error", "SHA-256 verification failed.").build())
            }
            val finalName = if (playlistZip) {
                if (requestedName.endsWith(".zip", true)) requestedName else "$requestedName.zip"
            } else source.name.substringAfter("$outputPrefix.").let { "$outputStem.$it" }
            val finalBytes = source.length()
            val destination = File(
                applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(applicationContext.filesDir, "downloads"),
                "ChatWork/$finalName"
            )
            check(destination.parentFile?.mkdirs() == true || destination.parentFile?.isDirectory == true) {
                "Could not create the final video download folder."
            }
            val location = publish(source, finalName, destination, inputData.getString(KEY_DESTINATION_TREE_URI))
            runCatching { runner.deletePrismVideoArtifacts(id) }
            reportProgress(finalBytes, finalBytes, startedAt)
            val completedAt = System.currentTimeMillis()
            runCatching {
                val completionDb = PrismDownloadDatabase(applicationContext)
                try { completionDb.markCompleted(id, completedAt, location, finalBytes) } finally { completionDb.close() }
            }
            Result.success(Data.Builder().putString("location", location).putLong("bytes", finalBytes).putLong("completed_at", completedAt).build())
        } catch (failure: Throwable) {
            if (isStopped || failure is InterruptedException) Result.retry()
            else Result.failure(Data.Builder().putString("error", failure.message ?: "Video download failed.").build())
        }
    }

    private fun parseProgress(value: String, startedAt: Long) {
        val parts = value.split('|')
        if (parts.size < 3) return
        val downloaded = parts[1].toLongOrNull() ?: 0L
        val total = parts[2].toLongOrNull() ?: 0L
        setProgressAsync(Data.Builder().putLong("downloaded", downloaded).putLong("total", total).build())
        val now = SystemClock.elapsedRealtime()
        if (now - lastUiUpdate < 500L) return
        lastUiUpdate = now
        val speed = downloaded * 1000L / (now - startedAt).coerceAtLeast(1L)
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification(downloaded, total, speed))
    }

    private fun reportProgress(current: Long, total: Long, startedAt: Long) {
        setProgressAsync(Data.Builder().putLong("downloaded", current).putLong("total", total).build())
        val speed = current * 1000L / (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification(current, total, speed))
    }

    private fun publish(source: File, name: String, fallback: File, tree: String?): String {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        if (!tree.isNullOrBlank()) {
            val treeUri = Uri.parse(tree)
            val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            val uri = DocumentsContract.createDocument(applicationContext.contentResolver, root, mime, name)
                ?: error("Selected folder could not create the media file.")
            try {
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().buffered().use { it.copyTo(output, 128 * 1024) }
                } ?: error("Selected folder could not open the media file.")
                source.delete()
                return uri.toString()
            } catch (failure: Throwable) {
                applicationContext.contentResolver.delete(uri, null, null)
                throw failure
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ChatWork")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = applicationContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Android could not create a Downloads destination.")
            try {
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().buffered().use { it.copyTo(output, 128 * 1024) }
                } ?: error("Android could not open the Downloads destination.")
                applicationContext.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                source.delete()
                return uri.toString()
            } catch (failure: Throwable) {
                applicationContext.contentResolver.delete(uri, null, null)
                throw failure
            }
        }
        val saved = moveWithoutOverwrite(source, fallback.parentFile, name)
        return saved.absolutePath
    }

    private fun moveWithoutOverwrite(source: File, directory: File?, requestedName: String): File {
        val parent = directory ?: error("Download destination folder is unavailable.")
        check(parent.mkdirs() || parent.isDirectory) { "Could not create the final video download folder." }
        val dot = requestedName.lastIndexOf('.').takeIf { it > 0 }
        val stem = if (dot == null) requestedName else requestedName.substring(0, dot)
        val extension = if (dot == null) "" else requestedName.substring(dot)
        for (index in 0..9999) {
            val candidate = File(parent, if (index == 0) requestedName else "$stem ($index)$extension")
            val temporary = File(parent, ".${candidate.name}.${java.util.UUID.randomUUID()}.part")
            try {
                source.inputStream().buffered().use { input ->
                    temporary.outputStream().buffered().use { output -> input.copyTo(output, 128 * 1024) }
                }
                java.io.RandomAccessFile(temporary, "rw").use { it.fd.sync() }
                try {
                    Files.move(temporary.toPath(), candidate.toPath())
                    source.delete()
                    return candidate
                } catch (_: FileAlreadyExistsException) {
                    temporary.delete()
                }
            } catch (failure: Throwable) {
                temporary.delete()
                throw failure
            }
        }
        error("Could not find a free filename for this download.")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(channelId, "ChatWork downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(current: Long, total: Long, speed: Long = 0L): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(applicationContext, channelId)
            else @Suppress("DEPRECATION") Notification.Builder(applicationContext)
        val progress = if (total > 0L) " · " + (current * 100L / total).coerceIn(0L, 100L) + "%" else ""
        val speedText = if (speed > 0L) " · " + (speed / 1024L).coerceAtLeast(1L) + " KB/s" else ""
        builder.setContentTitle("ChatWork media download")
            .setContentText(displayName + progress + speedText)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
        if (total > 0L) builder.setProgress(100, (current * 100L / total).toInt().coerceIn(0, 100), false)
        return builder.build()
    }

    companion object {
        const val KEY_ID = "video_download_id"
        const val KEY_URL = "video_download_url"
        const val KEY_NAME = "video_download_name"
        const val KEY_SHA256 = "video_download_sha256"
        const val KEY_AUDIO_ONLY = "video_download_audio_only"
        const val KEY_AUDIO_QUALITY = "video_download_audio_quality"
        const val KEY_QUALITY = "video_download_quality"
        const val KEY_EMBED_CHAPTERS = "video_download_embed_chapters"
        const val KEY_SPONSORBLOCK_REMOVE = "video_download_sponsorblock_remove"
        const val KEY_DOWNLOAD_SUBTITLES = "video_download_subtitles"
        const val KEY_SUBTITLE_LANGUAGES = "video_download_subtitle_languages"
        const val KEY_CONNECTIONS = "video_download_connections"
        const val KEY_SPEED_LIMIT_KBPS = "video_download_speed_limit_kbps"
        const val KEY_DESTINATION_TREE_URI = "video_download_destination_tree_uri"
        const val KEY_PROXY_HOST = "video_download_proxy_host"
        const val KEY_PROXY_PORT = "video_download_proxy_port"
        const val KEY_PROXY_TYPE = "video_download_proxy_type"
        const val KEY_PLAYLIST_ZIP = "video_download_playlist_zip"
    }
}
