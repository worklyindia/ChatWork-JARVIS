package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPHTTPClient
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.TimeUnit

/** FTP/explicit-or-implicit FTPS worker with binary transfers and validator-checked REST resume. */
class PrismFtpDownloadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val channelId = "chatwork_prism_downloads"
    private var notificationId = 0
    private var displayName = "ChatWork FTP download"

    override fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val rawUrl = inputData.getString(KEY_URL) ?: return Result.failure()
        if (!PrismMobileNetworkPolicy.isCellularConnected(applicationContext)) return Result.retry()
        val parsed = runCatching { URI(rawUrl) }.getOrNull() ?: return Result.failure()
        val secure = parsed.scheme.equals("ftps", true)
        if (!secure && !parsed.scheme.equals("ftp", true)) return Result.failure()
        val host = parsed.host?.takeIf { it.isNotBlank() } ?: return Result.failure()
        if (parsed.rawUserInfo != null || parsed.rawQuery != null || parsed.rawFragment != null) return Result.failure()
        val remotePath = URLDecoder.decode(parsed.rawPath.orEmpty().replace("+", "%2B"), "UTF-8")
        if (remotePath.isBlank() || remotePath == "/" ||
            remotePath.any { it.code < 32 || it.code == 127 }) return Result.failure()
        val port = parsed.port.takeIf { it > 0 } ?: if (secure) 990 else 21
        val name = PrismDownloadPolicy.safeFileName(
            inputData.getString(KEY_NAME).orEmpty().ifBlank { remotePath.substringAfterLast('/') }
        )
        displayName = name
        notificationId = id.hashCode()
        val expectedSha = inputData.getString(KEY_SHA256).orEmpty().lowercase()
        if (expectedSha.isNotBlank() && !expectedSha.matches(Regex("[a-f0-9]{64}"))) return Result.failure(
            Data.Builder().putString("error", "SHA-256 must be 64 hexadecimal characters.").build()
        )
        val root = applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(applicationContext.filesDir, "downloads")
        val folder = File(root, "ChatWork")
        if (!folder.exists() && !folder.mkdirs()) return Result.failure()
        val part = File(folder, id + ".part")
        val checkpoint = File(folder, id + ".ftp")
        val destination = File(folder, name)
        val proxyHost = inputData.getString(KEY_PROXY_HOST).orEmpty().trim()
        val proxyPort = inputData.getInt(KEY_PROXY_PORT, 0)
        val proxyType = inputData.getString(KEY_PROXY_TYPE).orEmpty().lowercase().ifBlank { "http" }
        if (proxyType !in setOf("http", "socks5") ||
            (proxyHost.isNotBlank() && (proxyPort !in 1..65535 || !proxyHost.matches(Regex("[A-Za-z0-9.:-]{1,253}")))) ||
            (proxyHost.isBlank() && proxyPort != 0)) {
            return Result.failure(Data.Builder().putString("error", "FTP proxy host, port or type is invalid.").build())
        }
        if (proxyHost.isNotBlank() && secure && proxyType == "http") {
            return Result.failure(Data.Builder().putString("error", "FTPS through an HTTP CONNECT proxy is not supported by the current TLS socket adapter. Use SOCKS5 for FTPS.").build())
        }
        val proxyCredentials = runCatching { PrismProxyCredentialVault.read(applicationContext) }.getOrElse {
            return Result.failure(Data.Builder().putString("error", it.message ?: "Proxy credentials are unavailable.").build())
        }
        val hasProxyCredentials = proxyCredentials != null &&
            (proxyCredentials.username.isNotBlank() || proxyCredentials.password.isNotBlank())
        val ftp: FTPClient = if (proxyHost.isNotBlank() && proxyType == "http" && !secure) {
            FTPHTTPClient(
                proxyHost, proxyPort,
                proxyCredentials?.username?.takeIf { it.isNotBlank() },
                proxyCredentials?.password?.takeIf { it.isNotBlank() }
            )
        } else if (secure) {
            FTPSClient("TLS", port == 990)
        } else FTPClient()
        if (proxyHost.isNotBlank() && !(proxyType == "http" && !secure)) {
            if (hasProxyCredentials) {
                return Result.failure(Data.Builder().putString(
                    "error",
                    "Authenticated proxy tunnelling is supported for FTP over HTTP proxy, but not FTPS or SOCKS5 in the current socket adapter."
                ).build())
            }
            ftp.setProxy(Proxy(
                if (proxyType == "socks5") Proxy.Type.SOCKS else Proxy.Type.HTTP,
                InetSocketAddress.createUnresolved(proxyHost, proxyPort)
            ))
        }
        return try {
            ensureChannel()
            setForegroundAsync(PrismDownloadForegroundInfo.dataSync(notificationId, notification(name, 0L, 0L))).get(10, TimeUnit.SECONDS)
            ftp.connectTimeout = 20000
            ftp.defaultTimeout = 20000
            ftp.setIpAddressFromPasvResponse(false)
            ftp.setRemoteVerificationEnabled(true)
            if (ftp is FTPSClient) ftp.setEndpointCheckingEnabled(true)
            ftp.soTimeout = 60000
            ftp.setDataTimeout(60000)
            ftp.connect(host, port)
            check(FTPReply.isPositiveCompletion(ftp.replyCode)) {
                "FTP connection rejected: " + ftp.replyString.orEmpty().trim()
            }
            val credentials = PrismFtpCredentialVault.read(applicationContext, host)
            val user = credentials?.username?.ifBlank { null } ?: "anonymous"
            val password = credentials?.password ?: "anonymous@"
            check(ftp.login(user, password)) { "FTP login failed: " + ftp.replyString.orEmpty().trim() }
            if (ftp is FTPSClient) {
                ftp.execPBSZ(0L)
                check(FTPReply.isPositiveCompletion(ftp.replyCode)) { "FTPS server refused PBSZ negotiation." }
                ftp.execPROT("P")
                check(FTPReply.isPositiveCompletion(ftp.replyCode)) { "FTPS server refused private data-channel protection." }
            }
            ftp.enterLocalPassiveMode()
            check(ftp.setFileType(FTP.BINARY_FILE_TYPE)) { "FTP server refused binary transfer mode." }
            val remoteSize = ftp.getSize(remotePath)?.toLongOrNull() ?: -1L
            val modified = ftp.getModificationTime(remotePath).orEmpty().trim()
            val state = Properties()
            if (checkpoint.isFile) runCatching { checkpoint.inputStream().use { state.load(it) } }
            var offset = if (part.isFile) part.length() else 0L
            val canResume = offset > 0L && remoteSize > 0L && modified.isNotBlank() &&
                state.getProperty("url") == rawUrl &&
                state.getProperty("size")?.toLongOrNull() == remoteSize &&
                state.getProperty("modified") == modified &&
                state.getProperty("bytes")?.toLongOrNull() == offset &&
                offset <= remoteSize
            if (offset > 0L && !canResume) {
                part.delete()
                checkpoint.delete()
                state.clear()
                offset = 0L
            }
            if (remoteSize > 0L) {
                state.setProperty("url", rawUrl)
                state.setProperty("size", remoteSize.toString())
                state.setProperty("modified", modified)
                state.setProperty("bytes", offset.toString())
                checkpoint.outputStream().use { state.store(it, "ChatWork FTP resume checkpoint") }
            }
            if (offset < 0L || (remoteSize > 0L && offset > remoteSize)) {
                part.delete(); checkpoint.delete()
                offset = 0L
            }
            if (remoteSize <= 0L && part.isFile) {
                part.delete()
                offset = 0L
            }
            if (remoteSize <= 0L || offset < remoteSize) {
                ftp.restartOffset = offset
                var input = ftp.retrieveFileStream(remotePath)
                if (input == null && offset > 0L) {
                    part.delete(); checkpoint.delete(); offset = 0L
                    ftp.restartOffset = 0L
                    input = ftp.retrieveFileStream(remotePath)
                }
                input ?: throw IOException("FTP server could not open the remote file: " + ftp.replyString.orEmpty().trim())
                var current = offset
                var lastCheckpoint = current
                val startedAt = SystemClock.elapsedRealtime()
                val speedLimit = inputData.getLong(KEY_SPEED_LIMIT_KBPS, 0L).coerceIn(0L, 102400L) * 1024L
                val throttle = FtpThrottle(speedLimit)
                FileOutputStream(part, offset > 0L).use { output ->
                    input.use { source ->
                        val buffer = ByteArray(if (speedLimit > 0L) (speedLimit / 10L).coerceIn(1024L, 65536L).toInt() else 65536)
                        while (true) {
                            check(!isStopped) { "FTP download paused." }
                            throttle.await(buffer.size.toLong())
                            val count = source.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            current += count
                            if (current - lastCheckpoint >= 256L * 1024L || (remoteSize > 0L && current == remoteSize)) {
                                output.flush()
                                output.fd.sync()
                                if (remoteSize > 0L && modified.isNotBlank()) {
                                    state.setProperty("bytes", current.toString())
                                    checkpoint.outputStream().use { state.store(it, "ChatWork FTP resume checkpoint") }
                                }
                                lastCheckpoint = current
                            }
                            reportProgress(current, remoteSize, startedAt)
                        }
                        output.flush()
                        output.fd.sync()
                    }
                }
                check(ftp.completePendingCommand()) { "FTP transfer did not complete: " + ftp.replyString.orEmpty().trim() }
            }
            check(!isStopped) { "FTP download stopped." }
            if (remoteSize > 0L) check(part.length() == remoteSize) { "FTP file size does not match the remote server." }
            if (expectedSha.isNotBlank() && !sha256(part).equals(expectedSha, true)) {
                part.delete(); checkpoint.delete()
                return Result.failure(Data.Builder().putString("error", "SHA-256 verification failed.").build())
            }
            val finalBytes = part.length()
            val location = publish(part, name, destination, inputData.getString(KEY_DESTINATION_TREE_URI))
            checkpoint.delete()
            val completedAt = System.currentTimeMillis()
            runCatching {
                val completionDb = PrismDownloadDatabase(applicationContext)
                try { completionDb.markCompleted(id, completedAt, location, finalBytes) } finally { completionDb.close() }
            }
            Result.success(Data.Builder().putString("location", location).putLong("bytes", finalBytes).putLong("completed_at", completedAt).build())
        } catch (failure: Throwable) {
            if (isStopped || failure is IOException || failure is InterruptedException) Result.retry()
            else Result.failure(Data.Builder().putString("error", failure.message ?: "FTP download failed.").build())
        } finally {
            runCatching { if (ftp.isConnected) ftp.disconnect() }
        }
    }

    private inner class FtpThrottle(private val bytesPerSecond: Long) {
        private val startedAt = System.nanoTime()
        private var reservedBytes = 0L
        fun await(bytes: Long) {
            if (bytesPerSecond <= 0L) return
            val target = synchronized(this) {
                reservedBytes += bytes
                startedAt + (reservedBytes.toDouble() * 1_000_000_000.0 / bytesPerSecond).toLong()
            }
            while (!isStopped) {
                val remaining = target - System.nanoTime()
                if (remaining <= 0L) return
                Thread.sleep(remaining / 1_000_000L, (remaining % 1_000_000L).toInt())
            }
            throw InterruptedException("FTP download paused.")
        }
    }

    private var lastUiUpdate = 0L
    private fun reportProgress(current: Long, total: Long, startedAt: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastUiUpdate < 500L && current != total) return
        lastUiUpdate = now
        setProgressAsync(Data.Builder().putLong("downloaded", current).putLong("total", total).build())
        val elapsed = ((now - startedAt).coerceAtLeast(1L))
        val speed = current * 1000L / elapsed
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification(displayName, current, total, speed))
    }

    private fun publish(part: File, name: String, fallback: File, tree: String?): String {
        if (!tree.isNullOrBlank()) {
            val treeUri = Uri.parse(tree)
            val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            val uri = DocumentsContract.createDocument(applicationContext.contentResolver, root, "application/octet-stream", name)
                ?: error("Selected folder could not create the download file.")
            try {
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    part.inputStream().buffered().use { it.copyTo(output, 128 * 1024) }
                } ?: error("Selected folder could not open the download file.")
                part.delete()
                return uri.toString()
            } catch (t: Throwable) {
                applicationContext.contentResolver.delete(uri, null, null)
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
                    part.inputStream().buffered().use { it.copyTo(output, 128 * 1024) }
                } ?: error("Android could not open the Downloads destination.")
                applicationContext.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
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
                // Keep both downloads.
            }
        }
        error("Could not find a free filename for this download.")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(channelId, "ChatWork downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(name: String, current: Long, total: Long, speed: Long = 0L): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(applicationContext, channelId)
            else @Suppress("DEPRECATION") Notification.Builder(applicationContext)
        val progress = if (total > 0L) " · " + (current * 100L / total).coerceIn(0L, 100L) + "%" else ""
        builder.setContentTitle("ChatWork FTP download")
            .setContentText(name + progress)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
        if (total > 0L) builder.setProgress(100, (current * 100L / total).toInt().coerceIn(0, 100), false)
        return builder.build()
    }

    companion object {
        const val KEY_ID = "ftp_download_id"
        const val KEY_URL = "ftp_download_url"
        const val KEY_NAME = "ftp_download_name"
        const val KEY_SHA256 = "ftp_download_sha256"
        const val KEY_SPEED_LIMIT_KBPS = "ftp_download_speed_limit_kbps"
        const val KEY_DESTINATION_TREE_URI = "ftp_download_destination_tree_uri"
        const val KEY_PROXY_HOST = "ftp_download_proxy_host"
        const val KEY_PROXY_PORT = "ftp_download_proxy_port"
        const val KEY_PROXY_TYPE = "ftp_download_proxy_type"
    }
}
