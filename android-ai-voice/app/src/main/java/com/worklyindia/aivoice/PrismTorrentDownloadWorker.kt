package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Magnet downloads powered by aria2 inside ChatWork's existing app-private Debian runtime. */
class PrismTorrentDownloadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val channelId = "chatwork_prism_downloads"
    private var notificationId = 0
    private var displayName = "ChatWork torrent download"

    override fun doWork(): Result {
        val id = inputData.getString(KEY_ID).orEmpty()
        val magnet = inputData.getString(KEY_URL).orEmpty()
        if (!PrismMobileNetworkPolicy.isCellularConnected(applicationContext)) return Result.retry()
        if (!id.matches(Regex("[A-Za-z0-9-]{1,64}")) || !PrismDownloadPolicy.isSupportedTorrentUrl(magnet)) {
            return Result.failure(Data.Builder().putString("error", "A valid BitTorrent magnet link or .torrent URL is required.").build())
        }
        val maxPeers = inputData.getInt(KEY_MAX_PEERS, 8).coerceIn(1, 32)
        val name = PrismDownloadPolicy.safeFileName(
            inputData.getString(KEY_NAME).orEmpty().ifBlank { "torrent-download.zip" }
        ).let { if (it.endsWith(".zip", true)) it else "$it.zip" }
        displayName = name
        notificationId = id.hashCode()
        val runner = JarvisLinuxCommandRunner(applicationContext)
        if (!runner.isDebianInstalled()) return Result.failure(
            Data.Builder().putString("error", "Install Debian ARM64 from ChatWork Download Models > CODING before using Magnet downloads.").build()
        )
        val root = applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(applicationContext.filesDir, "downloads")
        val folder = File(root, "ChatWork")
        if (!folder.exists() && !folder.mkdirs()) return Result.failure()
        val part = File(folder, id + ".part")
        val relativeDir = "prism-torrents/$id"
        val relativeZip = "prism-torrents/$id.zip"
        val workspaceDir = "/root/chatwork-workspace/$relativeDir"
        val workspaceZip = "/root/chatwork-workspace/$relativeZip"
        var rpcClient: PrismAria2RpcClient? = null
        return try {
            ensureChannel()
            setForegroundAsync(PrismDownloadForegroundInfo.dataSync(notificationId, notification(name, 0L, 0L))).get(10, TimeUnit.SECONDS)
            val mkdir = runner.execute(listOf("mkdir", "-p", workspaceDir), approved = true)
            check(commandSucceeded(mkdir)) { commandError(mkdir, "Could not prepare the torrent workspace.") }
            val speedLimitKbps = inputData.getLong(KEY_SPEED_LIMIT_KBPS, 0L).coerceIn(0L, 102400L)
            val proxyHost = inputData.getString(KEY_PROXY_HOST).orEmpty().trim()
            val proxyPort = inputData.getInt(KEY_PROXY_PORT, 0)
            val proxyType = inputData.getString(KEY_PROXY_TYPE).orEmpty().lowercase().ifBlank { "http" }
            require(proxyType in setOf("http", "socks5")) { "Proxy type must be HTTP or SOCKS5." }
            if (proxyHost.isNotBlank()) {
                require(proxyPort in 1..65535 && proxyHost.matches(Regex("[A-Za-z0-9.:-]{1,253}"))) {
                    "Proxy host or port is invalid."
                }
            } else require(proxyPort == 0) { "Enter both proxy host and port, or clear both." }
            val fileSelection = inputData.getString(KEY_FILE_SELECTION).orEmpty().trim()
            if (!PrismDownloadPolicy.isValidTorrentFileSelection(fileSelection)) {
                throw IllegalArgumentException("Torrent file selection is invalid. Use indexes such as 1,3-5.")
            }
            val extraTrackers = PrismDownloadPolicy.normalizeTorrentTrackers(
                inputData.getStringArray(KEY_EXTRA_TRACKERS).orEmpty().joinToString("\n")
            )
            val rpcPort = 42000 + SecureRandom().nextInt(18000)
            val rpcSecret = UUID.randomUUID().toString().replace("-", "")
            val daemonArgs = listOf(
                "aria2c", "--no-conf=true", "--enable-rpc=true", "--rpc-listen-all=false",
                "--rpc-listen-port=$rpcPort", "--rpc-secret=$rpcSecret", "--daemon=true",
                "--console-log-level=warn", "--summary-interval=0", "--seed-time=0",
                "--dir=$workspaceDir"
            )
            val daemonStart = runner.execute(daemonArgs, approved = true)
            check(commandSucceeded(daemonStart)) {
                commandError(daemonStart, "Could not start the private aria2 diagnostics service.")
            }
            rpcClient = PrismAria2RpcClient(rpcPort, rpcSecret)
            rpcClient!!.waitUntilReady()
            val options = JSONObject()
                .put("dir", workspaceDir)
                .put("follow-torrent", "true")
                .put("seed-time", "0")
                .put("bt-stop-timeout", "60")
                .put("file-allocation", "none")
                .put("max-tries", "8")
                .put("retry-wait", "5")
                .put("connect-timeout", "30")
                .put("timeout", "60")
                .put("bt-max-peers", maxPeers.toString())
            if (fileSelection.isNotEmpty()) options.put("select-file", fileSelection)
            if (extraTrackers.isNotEmpty()) options.put("bt-tracker", extraTrackers.joinToString(","))
            if (speedLimitKbps > 0L) options.put("max-overall-download-limit", speedLimitKbps.toString() + "K")
            if (proxyHost.isNotBlank()) {
                options.put("all-proxy", (if (proxyType == "socks5") "socks5" else "http") + "://$proxyHost:$proxyPort")
                val credentials = PrismProxyCredentialVault.read(applicationContext)
                if (credentials != null) {
                    if (credentials.username.isNotBlank()) options.put("all-proxy-user", credentials.username)
                    if (credentials.password.isNotBlank()) options.put("all-proxy-passwd", credentials.password)
                }
            }
            var gid = rpcClient!!.addUri(magnet, options)
            val deadline = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)
            while (true) {
                check(!isStopped) { "Torrent download cancelled." }
                check(System.currentTimeMillis() < deadline) { "Torrent download exceeded the 24-hour worker limit." }
                val status = rpcClient!!.tellStatus(gid)
                val state = status.optString("status")
                val followedBy = status.optJSONArray("followedBy")
                if (state == "complete" && followedBy != null && followedBy.length() > 0) {
                    gid = followedBy.optString(0).ifBlank { gid }
                    continue
                }
                if (state == "error" || state == "removed") {
                    throw IllegalStateException(status.optString("errorMessage").ifBlank { "aria2 torrent failed: $state" })
                }
                val done = status.optString("completedLength").toLongOrNull() ?: 0L
                val total = status.optString("totalLength").toLongOrNull() ?: 0L
                val down = status.optString("downloadSpeed").toLongOrNull() ?: 0L
                val up = status.optString("uploadSpeed").toLongOrNull() ?: 0L
                val connections = status.optString("connections").toLongOrNull() ?: 0L
                val seeders = status.optString("numSeeders").toLongOrNull() ?: 0L
                val bitfield = status.optString("bitfield").take(2048)
                val peers = runCatching { rpcClient!!.getPeers(gid) }.getOrDefault(JSONArray())
                val peerDetails = JSONArray()
                for (index in 0 until minOf(peers.length(), 12)) {
                    val peer = peers.optJSONObject(index) ?: continue
                    peerDetails.put(JSONObject()
                        .put("peerId", peer.optString("peerId").take(24))
                        .put("ip", peer.optString("ip"))
                        .put("port", peer.optString("port"))
                        .put("download", peer.optString("downloadSpeed"))
                        .put("upload", peer.optString("uploadSpeed"))
                        .put("seeder", peer.optString("seeder"))
                        .put("amChoking", peer.optString("amChoking"))
                        .put("peerChoking", peer.optString("peerChoking"))
                        .put("bitfield", peer.optString("bitfield").take(64)))
                }
                setProgressAsync(Data.Builder()
                    .putLong("downloaded", done).putLong("total", total)
                    .putLong("torrent_peers", connections).putLong("torrent_seeders", seeders)
                    .putLong("torrent_download_speed", down).putLong("torrent_upload_speed", up)
                    .putString("torrent_piece_bitfield", bitfield)
                    .putString("torrent_peer_details", peerDetails.toString())
                    .build())
                if (total > 0L) getNotificationManager().notify(notificationId, notification(name, done, total))
                if (state == "complete") break
                Thread.sleep(1000L)
            }
            rpcClient!!.forceShutdown()
            rpcClient = null
            check(!isStopped) { "Torrent download cancelled." }
            runner.deleteWorkspacePath(relativeZip)
            val archive = runner.execute(
                listOf("zip", "-q", "-0", "-r", workspaceZip, workspaceDir),
                approved = true,
                cancellation = JarvisAgentCancellation { isStopped }
            )
            check(commandSucceeded(archive)) { commandError(archive, "Could not package the torrent files.") }
            check(!isStopped) { "Torrent download cancelled." }
            runner.exportWorkspaceFile(relativeZip, part)
            val expectedSha = inputData.getString(KEY_SHA256).orEmpty().lowercase()
            if (expectedSha.isNotBlank()) {
                require(expectedSha.matches(Regex("[a-f0-9]{64}"))) { "SHA-256 must be 64 hexadecimal characters." }
                check(sha256(part).equals(expectedSha, true)) {
                    part.delete()
                    "Torrent archive SHA-256 verification failed."
                }
            }
            val finalBytes = part.length()
            check(finalBytes > 0L) { "Torrent archive is empty." }
            val location = publish(part, name, inputData.getString(KEY_DESTINATION_TREE_URI))
            runCatching { runner.deleteWorkspacePath(relativeDir) }
            runCatching { runner.deleteWorkspacePath(relativeZip) }
            setProgressAsync(Data.Builder().putLong("downloaded", finalBytes).putLong("total", finalBytes).build())
            val completedAt = System.currentTimeMillis()
            runCatching {
                val completionDb = PrismDownloadDatabase(applicationContext)
                try { completionDb.markCompleted(id, completedAt, location, finalBytes) } finally { completionDb.close() }
            }
            Result.success(Data.Builder().putString("location", location).putLong("bytes", finalBytes).putLong("completed_at", completedAt).build())
        } catch (failure: Throwable) {
            Result.failure(Data.Builder().putString("error", failure.message ?: "Torrent download failed.").build())
        } finally {
            runCatching { rpcClient?.forceShutdown() }
        }
    }

    private fun commandSucceeded(result: JarvisLinuxCommandRunner.CommandResult): Boolean =
        result is JarvisLinuxCommandRunner.CommandResult.Completed && result.report.exitCode == 0

    private fun commandError(result: JarvisLinuxCommandRunner.CommandResult, fallback: String): String = when (result) {
        is JarvisLinuxCommandRunner.CommandResult.Completed -> result.report.output.takeLast(1200).ifBlank { fallback }
        is JarvisLinuxCommandRunner.CommandResult.NeedsConfirmation -> result.reason
        is JarvisLinuxCommandRunner.CommandResult.Rejected -> result.reason
    }

    private fun parseProgress(output: String): Pair<Long, Long>? {
        val line = output.lineSequence().lastOrNull { it.contains('%') } ?: return null
        val percent = Regex("""(\d{1,3})%""").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return null
        val size = Regex("""([0-9]+(?:\.[0-9]+)?)(KiB|MiB|GiB)/([0-9]+(?:\.[0-9]+)?)(KiB|MiB|GiB)""")
            .find(line)
        if (size != null) {
            fun bytes(value: String, unit: String): Long {
                val multiplier = when (unit) {
                    "KiB" -> 1024.0
                    "MiB" -> 1024.0 * 1024.0
                    else -> 1024.0 * 1024.0 * 1024.0
                }
                return ((value.toDoubleOrNull() ?: 0.0) * multiplier).toLong().coerceAtLeast(0L)
            }
            return bytes(size.groupValues[1], size.groupValues[2]) to bytes(size.groupValues[3], size.groupValues[4])
        }
        return percent.coerceIn(0L, 100L) to 100L
    }

    private fun publish(part: File, name: String, tree: String?): String {
        if (!tree.isNullOrBlank()) {
            val treeUri = Uri.parse(tree)
            val root = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            )
            val uri = android.provider.DocumentsContract.createDocument(
                applicationContext.contentResolver, root, "application/zip", name
            ) ?: error("Selected folder could not create the torrent archive.")
            try {
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    part.inputStream().buffered().use { it.copyTo(output, 128 * 1024) }
                } ?: error("Selected folder could not open the torrent archive.")
                part.delete()
                return uri.toString()
            } catch (t: Throwable) {
                applicationContext.contentResolver.delete(uri, null, null)
                throw t
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ChatWork")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = applicationContext.contentResolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            ) ?: error("Android could not create the torrent archive destination.")
            try {
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    part.inputStream().buffered().use { it.copyTo(output, 128 * 1024) }
                } ?: error("Android could not open the torrent archive destination.")
                applicationContext.contentResolver.update(uri, ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                part.delete()
                return uri.toString()
            } catch (t: Throwable) {
                applicationContext.contentResolver.delete(uri, null, null)
                throw t
            }
        }
        val parent = part.parentFile ?: error("Download destination is unavailable.")
        val dot = name.lastIndexOf('.').takeIf { it > 0 }
        val stem = if (dot == null) name else name.substring(0, dot)
        val extension = if (dot == null) "" else name.substring(dot)
        for (index in 0..9999) {
            val candidate = File(parent, if (index == 0) name else "$stem ($index)$extension")
            try {
                Files.move(part.toPath(), candidate.toPath())
                return candidate.absolutePath
            } catch (_: FileAlreadyExistsException) {
                // Keep existing files.
            }
        }
        error("Could not find a free filename for the torrent archive.")
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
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

    private fun getNotificationManager() =
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) getNotificationManager().createNotificationChannel(
            NotificationChannel(channelId, "ChatWork downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(name: String, current: Long, total: Long): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(applicationContext, channelId)
            else @Suppress("DEPRECATION") Notification.Builder(applicationContext)
        builder.setContentTitle("ChatWork torrent download")
            .setContentText(name)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
        if (total > 0L) builder.setProgress(100, (current * 100L / total).toInt().coerceIn(0, 100), false)
        return builder.build()
    }

    companion object {
        const val KEY_ID = "torrent_download_id"
        const val KEY_URL = "torrent_download_url"
        const val KEY_NAME = "torrent_download_name"
        const val KEY_SHA256 = "torrent_download_sha256"
        const val KEY_SPEED_LIMIT_KBPS = "torrent_download_speed_limit_kbps"
        const val KEY_MAX_PEERS = "torrent_download_max_peers"
        const val KEY_FILE_SELECTION = "torrent_download_file_selection"
        const val KEY_EXTRA_TRACKERS = "torrent_download_extra_trackers"
        const val KEY_DESTINATION_TREE_URI = "torrent_download_destination_tree_uri"
        const val KEY_PROXY_HOST = "torrent_download_proxy_host"
        const val KEY_PROXY_PORT = "torrent_download_proxy_port"
        const val KEY_PROXY_TYPE = "torrent_download_proxy_type"
    }
}
