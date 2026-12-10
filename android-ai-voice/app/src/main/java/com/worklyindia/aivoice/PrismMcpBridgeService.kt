package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Opt-in MCP Streamable HTTP and compact CLI endpoint, bound exclusively to 127.0.0.1. */
class PrismMcpBridgeService : Service() {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var serverThread: Thread? = null
    @Volatile private var stopping = false
    private val channelId = "chatwork_prism_mcp_bridge"
    private val notificationId = 38761

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBridge()
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (serverThread?.isAlive != true) {
            stopping = false
            serverThread = Thread({ serve() }, "ChatWork-Prism-MCP").apply { isDaemon = true; start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopBridge()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(channelId, "Prism local MCP bridge", NotificationManager.IMPORTANCE_LOW)
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        val stopIntent = Intent(this, PrismMcpBridgeService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = android.app.PendingIntent.getService(
            this, notificationId, stopIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notification = builder.setContentTitle("Prism MCP/CLI bridge is active")
            .setContentText("Loopback only · 127.0.0.1:" + PORT + " · authentication required")
            .setSmallIcon(android.R.drawable.stat_sys_download_done).setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(
            notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        ) else startForeground(notificationId, notification)
    }

    private fun serve() {
        try {
            val token = PrismMcpTokenVault.read(this) ?: error("MCP token is missing.")
            ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1")).use { socket ->
                server = socket
                runCatching {
                    val linux = JarvisLinuxCommandRunner(this)
                    if (linux.isDebianInstalled()) linux.installPrismCliBridge(token)
                }
                while (!stopping && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    Thread({ handleClient(client) }, "ChatWork-Prism-MCP-client").apply { isDaemon = true; start() }
                }
            }
        } catch (_: Throwable) {
            // The foreground notification remains visible so the user can stop/restart the bridge.
        } finally {
            server = null
            runCatching { JarvisLinuxCommandRunner(this).removePrismCliBridge() }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            runCatching {
                client.soTimeout = 8_000
                val input = client.getInputStream()
                val requestLine = readLine(input) ?: return@runCatching
                val parts = requestLine.split(' ')
                if (parts.size < 2 || parts[0] != "POST" || parts[1] !in setOf("/mcp", "/cli")) {
                    writeResponse(client, 404, "Not Found", "text/plain", "Not found".toByteArray())
                    return@runCatching
                }
                val headers = linkedMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val split = line.indexOf(':')
                    if (split > 0) headers[line.substring(0, split).trim().lowercase()] = line.substring(split + 1).trim()
                }
                val expected = PrismMcpTokenVault.read(this@PrismMcpBridgeService).orEmpty()
                val supplied = headers["authorization"].orEmpty().removePrefix("Bearer ")
                if (expected.isBlank() || !MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), supplied.toByteArray(Charsets.UTF_8))) {
                    writeResponse(client, 401, "Unauthorized", "text/plain", "Bearer token required".toByteArray())
                    return@runCatching
                }
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length !in 0..MAX_BODY_BYTES || headers["transfer-encoding"] != null) {
                    writeResponse(client, 413, "Payload Too Large", "text/plain", "Request body too large or unsupported".toByteArray())
                    return@runCatching
                }
                val body = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val count = input.read(body, offset, length - offset)
                    if (count < 0) break
                    offset += count
                }
                if (offset != length) {
                    writeResponse(client, 400, "Bad Request", "text/plain", "Incomplete request body".toByteArray())
                    return@runCatching
                }
                if (parts[1] == "/cli") {
                    val result = runCatching { executeCli(String(body, Charsets.UTF_8).trim()) }
                        .getOrElse { "ERROR: " + (it.message ?: "Command failed.") }
                    writeResponse(client, 200, "OK", "text/plain; charset=utf-8", result.toByteArray(Charsets.UTF_8))
                } else {
                    val request = JSONObject(String(body, Charsets.UTF_8))
                    val method = request.optString("method")
                    if (method == "notifications/initialized" || method.startsWith("notifications/")) {
                        writeResponse(client, 202, "Accepted", "application/json", ByteArray(0))
                    } else {
                        val response = handleJsonRpc(request)
                        writeResponse(client, 200, "OK", "application/json; charset=utf-8", response.toString().toByteArray(Charsets.UTF_8))
                    }
                }
            }.onFailure {
                runCatching { writeResponse(client, 400, "Bad Request", "text/plain", (it.message ?: "Bad request").toByteArray()) }
            }
        }
    }

    private fun handleJsonRpc(request: JSONObject): JSONObject {
        val response = JSONObject().put("jsonrpc", "2.0").put("id", request.opt("id"))
        val method = request.optString("method")
        val params = request.optJSONObject("params") ?: JSONObject()
        return try {
            val result = when (method) {
                "initialize" -> JSONObject().put("protocolVersion", "2024-11-05")
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", "chatwork-prism-android").put("version", "1.0"))
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", toolDefinitions())
                "tools/call" -> callTool(params.optString("name"), params.optJSONObject("arguments") ?: JSONObject())
                else -> throw IllegalArgumentException("Unsupported MCP method: " + method)
            }
            response.put("result", result)
        } catch (failure: Throwable) {
            response.put("error", JSONObject().put("code", -32000).put("message", failure.message ?: "Tool call failed."))
        }
    }

    private fun toolDefinitions(): JSONArray = JSONArray().apply {
        put(tool("prism_list_downloads", "List active and queued ChatWork downloads.", JSONObject()))
        put(tool("prism_download_history", "Read locally stored completed-download history.", JSONObject().put("limit", integerSchema(200, 1, 500))))
        put(tool("prism_add_download", "Queue a supported file, video, MP3, playlist, FTP(S), torrent or magnet download.", JSONObject()
            .put("url", stringSchema()).put("name", stringSchema()).put("category", stringSchema())
            .put("download_type", JSONObject().put("type", "string").put("enum", JSONArray(listOf("file", "video", "audio", "playlist"))))
            .put("video_quality", JSONObject().put("type", "string").put("enum", JSONArray(listOf("best", "8k hdr", "8k (4320p)", "2160p", "1440p", "1080p", "720p", "480p", "360p"))))
            .put("download_subtitles", JSONObject().put("type", "boolean"))
            .put("subtitle_languages", stringSchema())
            .put("connections", integerSchema(8, 1, 32)).put("wifi_only", JSONObject().put("type", "boolean")), listOf("url")))
        put(tool("prism_pause_download", "Pause a download without deleting its partial file.", JSONObject().put("id", stringSchema()), listOf("id")))
        put(tool("prism_resume_download", "Resume or restart a paused/failed download.", JSONObject().put("id", stringSchema()), listOf("id")))
        put(tool("prism_pause_all", "Pause all active downloads.", JSONObject()))
        put(tool("prism_start_all", "Start eligible paused or failed downloads.", JSONObject()))
        put(tool("prism_remove_from_queue", "Remove a queue record only; files are never deleted by this tool.", JSONObject().put("id", stringSchema()), listOf("id")))
    }

    private fun tool(name: String, description: String, properties: JSONObject, required: List<String> = emptyList()) =
        JSONObject().put("name", name).put("description", description)
            .put("inputSchema", JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(required)))

    private fun stringSchema() = JSONObject().put("type", "string").put("maxLength", 2048)
    private fun integerSchema(default: Int, min: Int, max: Int) =
        JSONObject().put("type", "integer").put("default", default).put("minimum", min).put("maximum", max)

    private fun callTool(name: String, args: JSONObject): JSONObject {
        val result = when (name) {
            "prism_list_downloads" -> listDownloads().toString()
            "prism_download_history" -> downloadHistory(args.optInt("limit", 200).coerceIn(1, 500)).toString()
            "prism_add_download" -> addDownload(args)
            "prism_pause_download" -> pauseDownload(args.getString("id"))
            "prism_resume_download" -> resumeDownload(args.getString("id"))
            "prism_pause_all" -> pauseAll()
            "prism_start_all" -> startAll()
            "prism_remove_from_queue" -> removeFromQueue(args.getString("id"))
            else -> throw IllegalArgumentException("Unknown Prism MCP tool: " + name)
        }
        return JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", result)))
    }

    private fun listDownloads(): JSONArray {
        val database = PrismDownloadDatabase(this)
        return try {
            JSONArray().apply {
                database.loadAll().forEach { item ->
                    val state = runCatching {
                        WorkManager.getInstance(this@PrismMcpBridgeService).getWorkInfosForUniqueWork(workName(item.id))
                            .get(3, TimeUnit.SECONDS).firstOrNull()?.state?.name ?: "READY"
                    }.getOrDefault("UNKNOWN")
                    put(JSONObject().put("id", item.id).put("url", item.url).put("name", item.name)
                        .put("category", item.category).put("type", item.downloadType).put("state", state)
                        .put("created_at", item.createdAt).put("scheduled_at", item.scheduledAt))
                }
            }
        } finally { database.close() }
    }

    private fun downloadHistory(limit: Int): JSONArray {
        val database = PrismDownloadDatabase(this)
        return try {
            JSONArray().apply {
                database.loadHistory(limit).forEach { row ->
                    put(JSONObject().put("id", row.id).put("url", row.url).put("name", row.name)
                        .put("type", row.downloadType).put("completed_at", row.completedAt)
                        .put("location", row.location).put("bytes", row.bytes))
                }
            }
        } finally { database.close() }
    }

    private fun addDownload(args: JSONObject): String {
        val url = args.getString("url").trim()
        val torrent = PrismDownloadPolicy.isSupportedTorrentUrl(url)
        val downloadType = args.optString("download_type", "file").ifBlank { "file" }
        require(downloadType in setOf("file", "video", "audio", "playlist")) { "Unsupported download type." }
        val urlValid = if (downloadType == "file") {
            torrent || PrismDownloadPolicy.isSupportedDownloadUrl(url)
        } else PrismDownloadPolicy.isSupportedHttpUrl(url)
        require(urlValid) { "Use a valid supported URL for the selected download type." }
        require(!torrent || downloadType == "file") { "Torrent links use the file download type." }
        val subtitleLanguages = if (args.optBoolean("download_subtitles", false)) {
            PrismVideoDownloadPolicy.normalizeSubtitleLanguages(args.optString("subtitle_languages", "en,hi"))
        } else "en,hi"
        val quality = args.optString("video_quality", "best").lowercase()
        PrismVideoDownloadPolicy.formatSelector(quality)
        val id = UUID.randomUUID().toString()
        val fallbackName = url.substringBefore('?').substringAfterLast('/').ifBlank { "chatwork-download.bin" }
        val name = PrismDownloadPolicy.safeFileName(args.optString("name").ifBlank { fallbackName })
        val record = PrismDownloadRecord(
            id = id, url = url, name = name, sha256 = "",
            connections = args.optInt("connections", 8).coerceIn(1, 32),
            speedLimitKbps = 0L, wifiOnly = args.optBoolean("wifi_only", true),
            category = PrismDownloadPolicy.normalizeCategory(args.optString("category", "General")),
            downloadType = downloadType,
            videoQuality = quality,
            subtitleLanguages = subtitleLanguages,
            downloadSubtitles = args.optBoolean("download_subtitles", false),
            createdAt = System.currentTimeMillis()
        )
        val database = PrismDownloadDatabase(this)
        try { database.upsert(record) } finally { database.close() }
        enqueue(record)
        return "Queued " + name + " (" + id + ")."
    }

    private fun pauseDownload(id: String): String {
        require(validId(id))
        WorkManager.getInstance(this).cancelUniqueWork(workName(id))
        return "Pause requested for " + id + ". Partial file retained."
    }

    private fun resumeDownload(id: String): String {
        require(validId(id))
        val database = PrismDownloadDatabase(this)
        val record = try { database.loadAll().firstOrNull { it.id == id } } finally { database.close() }
            ?: throw IllegalArgumentException("Download is not in the queue.")
        enqueue(record)
        return "Resume requested for " + record.name + "."
    }

    private fun pauseAll(): String {
        WorkManager.getInstance(this).cancelAllWorkByTag("chatwork_prism_download")
        return "Pause requested for all Prism downloads."
    }

    private fun startAll(): String {
        val database = PrismDownloadDatabase(this)
        val records = try { database.loadAll() } finally { database.close() }
        var started = 0
        records.forEach { record ->
            val state = runCatching {
                WorkManager.getInstance(this).getWorkInfosForUniqueWork(workName(record.id)).get(3, TimeUnit.SECONDS)
                    .firstOrNull()?.state
            }.getOrNull()
            if (state == null || state == androidx.work.WorkInfo.State.CANCELLED || state == androidx.work.WorkInfo.State.FAILED) {
                enqueue(record); started++
            }
        }
        return "Started " + started + " eligible download(s)."
    }

    private fun removeFromQueue(id: String): String {
        require(validId(id))
        val workManager = WorkManager.getInstance(this)
        val state = runCatching {
            workManager.getWorkInfosForUniqueWork(workName(id)).get(3, TimeUnit.SECONDS).firstOrNull()?.state
        }.getOrNull()
        require(state != androidx.work.WorkInfo.State.RUNNING) {
            "Pause the download first, then remove its queue record. This prevents a running worker from recreating its history."
        }
        workManager.cancelUniqueWork(workName(id))
        val database = PrismDownloadDatabase(this)
        try {
            require(database.loadAll().any { it.id == id }) { "Download is not in the queue." }
            database.delete(id)
        } finally { database.close() }
        return "Removed " + id + " from the queue only. Saved and partial files were not deleted."
    }

    private fun enqueue(item: PrismDownloadRecord) {
        val prefs = getSharedPreferences("chatwork_prism_downloads", MODE_PRIVATE)
        val isTorrent = item.url.startsWith("magnet:", true) ||
            runCatching { Uri.parse(item.url).path.orEmpty().endsWith(".torrent", true) }.getOrDefault(false)
        val isFtp = item.url.startsWith("ftp://", true) || item.url.startsWith("ftps://", true)
        val isVideo = item.downloadType in setOf("video", "audio", "playlist") ||
            (item.downloadType == "file" && PrismDownloadPolicy.isHlsOrDashManifest(item.url))
        val data = when {
            isVideo -> Data.Builder()
                .putString(PrismVideoDownloadWorker.KEY_ID, item.id).putString(PrismVideoDownloadWorker.KEY_URL, item.url)
                .putString(PrismVideoDownloadWorker.KEY_NAME, item.name).putString(PrismVideoDownloadWorker.KEY_SHA256, item.sha256)
                .putBoolean(PrismVideoDownloadWorker.KEY_AUDIO_ONLY, item.downloadType == "audio")
                .putBoolean(PrismVideoDownloadWorker.KEY_PLAYLIST_ZIP, item.downloadType == "playlist")
                .putString(PrismVideoDownloadWorker.KEY_QUALITY, item.videoQuality)
                .putBoolean(PrismVideoDownloadWorker.KEY_EMBED_CHAPTERS, prefs.getBoolean("video_embed_chapters", true))
                .putBoolean(PrismVideoDownloadWorker.KEY_SPONSORBLOCK_REMOVE, prefs.getBoolean("video_sponsorblock_remove", true))
                .putBoolean(PrismVideoDownloadWorker.KEY_DOWNLOAD_SUBTITLES, item.downloadSubtitles)
                .putString(PrismVideoDownloadWorker.KEY_SUBTITLE_LANGUAGES, item.subtitleLanguages)
                .putInt(PrismVideoDownloadWorker.KEY_CONNECTIONS, item.connections)
                .putLong(PrismVideoDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putString(PrismVideoDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .build()
            isTorrent -> Data.Builder()
                .putString(PrismTorrentDownloadWorker.KEY_ID, item.id).putString(PrismTorrentDownloadWorker.KEY_URL, item.url)
                .putString(PrismTorrentDownloadWorker.KEY_NAME, item.name).putString(PrismTorrentDownloadWorker.KEY_SHA256, item.sha256)
                .putLong(PrismTorrentDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putInt(PrismTorrentDownloadWorker.KEY_MAX_PEERS, item.connections)
                .putString(PrismTorrentDownloadWorker.KEY_FILE_SELECTION, prefs.getString("torrent_file_selection", ""))
                .putStringArray(PrismTorrentDownloadWorker.KEY_EXTRA_TRACKERS,
                    runCatching { PrismDownloadPolicy.normalizeTorrentTrackers(prefs.getString("torrent_trackers", "").orEmpty()).map { it as String? }.toTypedArray() }
                        .getOrDefault(emptyArray<String?>()))
                .putString(PrismTorrentDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .build()
            isFtp -> Data.Builder()
                .putString(PrismFtpDownloadWorker.KEY_ID, item.id).putString(PrismFtpDownloadWorker.KEY_URL, item.url)
                .putString(PrismFtpDownloadWorker.KEY_NAME, item.name).putString(PrismFtpDownloadWorker.KEY_SHA256, item.sha256)
                .putLong(PrismFtpDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putString(PrismFtpDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .build()
            else -> Data.Builder()
                .putString(PrismHttpDownloadWorker.KEY_ID, item.id).putString(PrismHttpDownloadWorker.KEY_URL, item.url)
                .putString(PrismHttpDownloadWorker.KEY_NAME, item.name).putString(PrismHttpDownloadWorker.KEY_SHA256, item.sha256)
                .putInt(PrismHttpDownloadWorker.KEY_CONNECTIONS, item.connections)
                .putLong(PrismHttpDownloadWorker.KEY_SPEED_LIMIT_KBPS, item.speedLimitKbps)
                .putString(PrismHttpDownloadWorker.KEY_DESTINATION_TREE_URI, prefs.getString("destination_tree_uri", ""))
                .putString(PrismHttpDownloadWorker.KEY_PROXY_HOST, prefs.getString("http_proxy_host", ""))
                .putInt(PrismHttpDownloadWorker.KEY_PROXY_PORT, prefs.getInt("http_proxy_port", 0))
                .putString(PrismHttpDownloadWorker.KEY_PROXY_TYPE, prefs.getString("http_proxy_type", "http"))
                .build()
        }
        val constraints = Constraints.Builder().setRequiredNetworkType(
            if (item.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        ).build()
        val request = when {
            isVideo -> OneTimeWorkRequestBuilder<PrismVideoDownloadWorker>().setInputData(data).setConstraints(constraints)
                .setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
            isTorrent -> OneTimeWorkRequestBuilder<PrismTorrentDownloadWorker>().setInputData(data).setConstraints(constraints)
                .setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
            isFtp -> OneTimeWorkRequestBuilder<PrismFtpDownloadWorker>().setInputData(data).setConstraints(constraints)
                .setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
            else -> OneTimeWorkRequestBuilder<PrismHttpDownloadWorker>().setInputData(data).setConstraints(constraints)
                .setInitialDelay((item.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS).addTag("chatwork_prism_download").build()
        }
        WorkManager.getInstance(this).enqueueUniqueWork(workName(item.id), ExistingWorkPolicy.REPLACE, request)
    }

    private fun executeCli(command: String): String {
        require(command.length in 1..4096) { "CLI command is empty or too long." }
        val parts = command.split(Regex("\\s+"), limit = 3)
        return when (parts[0].lowercase()) {
            "list" -> listDownloads().toString(2)
            "history" -> downloadHistory(100).toString(2)
            "add" -> {
                require(parts.size >= 2) { "Usage: add <url>" }
                addDownload(JSONObject().put("url", parts[1]))
            }
            "pause" -> { require(parts.size == 2); pauseDownload(parts[1]) }
            "resume" -> { require(parts.size == 2); resumeDownload(parts[1]) }
            "remove" -> { require(parts.size == 2); removeFromQueue(parts[1]) }
            "pause-all" -> pauseAll()
            "start-all" -> startAll()
            else -> "Usage: list | history | add <url> | pause <id> | resume <id> | remove <id> | pause-all | start-all"
        }
    }

    private fun workName(id: String) = "chatwork_prism_" + id
    private fun validId(id: String) = id.matches(Regex("[A-Za-z0-9-]{1,64}"))

    private fun readLine(input: java.io.InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (bytes.size() < 8192) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString(Charsets.US_ASCII.name()).trimEnd('\r')
            if (value == 10) return bytes.toString(Charsets.US_ASCII.name()).trimEnd('\r')
            bytes.write(value)
        }
        throw IllegalArgumentException("HTTP header line is too long.")
    }

    private fun writeResponse(socket: Socket, status: Int, reason: String, type: String, body: ByteArray) {
        val header = "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type +
            "\r\nContent-Length: " + body.size + "\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            if (body.isNotEmpty()) write(body)
            flush()
        }
    }

    private fun stopBridge() {
        stopping = true
        runCatching { server?.close() }
        server = null
        serverThread?.interrupt()
        serverThread = null
        runCatching { JarvisLinuxCommandRunner(this).removePrismCliBridge() }
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    companion object {
        const val ACTION_START = "com.worklyindia.chatwork.PRISM_MCP_START"
        const val ACTION_STOP = "com.worklyindia.chatwork.PRISM_MCP_STOP"
        const val PORT = 38761
        private const val MAX_BODY_BYTES = 1_048_576
    }
}