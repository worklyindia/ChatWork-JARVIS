package com.worklyindia.aivoice

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File
import java.security.MessageDigest

/**
 * Downloads optional offline speech packs without bundling model weights in the APK.
 * Each file is tracked independently so completed files survive app updates/reboots
 * and retries enqueue only missing or invalid files.
 */
class SpeechPackDownloadManager(context: Context) {
    enum class State { NOT_DOWNLOADED, PENDING, RUNNING, PAUSED, COMPLETE, FAILED }

    data class FileStatus(
        val relativePath: String,
        val state: State,
        val downloadedBytes: Long,
        val totalBytes: Long
    )

    data class Snapshot(
        val packId: String,
        val state: State,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val files: List<FileStatus>
    ) {
        val percent: Int
            get() = if (totalBytes <= 0L) 0 else
                ((downloadedBytes.coerceAtMost(totalBytes) * 100L) / totalBytes).toInt()
    }

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val prefs = appContext.getSharedPreferences("speech_pack_downloads", Context.MODE_PRIVATE)

    init {
        // Cancel only active legacy transfers created before the multi-network download policy.
        // Completed files are preserved; their download records remain intact.
        if (!prefs.getBoolean("multi_network_download_migration_v2", false)) {
            val legacyKeys = prefs.all.keys.filter { it.startsWith("download_id_") }
            val edit = prefs.edit()
            legacyKeys.forEach { key ->
                val id = (prefs.all[key] as? Long) ?: -1L
                if (id > 0L) {
                    val cursor = runCatching { manager.query(DownloadManager.Query().setFilterById(id)) }.getOrNull()
                    val active = cursor?.use {
                        it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) in setOf(
                            DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED
                        )
                    } ?: false
                    if (active) {
                        runCatching { manager.remove(id) }
                        edit.remove(key)
                    }
                }
            }
            edit.putBoolean("multi_network_download_migration_v2", true).apply()
        }
        // Remove the retired PocketSphinx/Hark pack and cancel any queued downloads
        // left by older ChatWork versions. Vosk English is now the only wake engine.
        val retiredPackId = "chatwork-wake-word-pocketsphinx-en"
        val retiredKeys = prefs.all.keys.filter { it.contains(retiredPackId) }
        val retiredDownloadIds = retiredKeys.mapNotNull { key -> (prefs.all[key] as? Long)?.takeIf { it > 0L } }
        if (retiredDownloadIds.isNotEmpty()) runCatching { manager.remove(*retiredDownloadIds.toLongArray()) }
        File(
            appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            "workly-voice-models/$retiredPackId"
        ).deleteRecursively()
        if (retiredKeys.isNotEmpty()) {
            val edit = prefs.edit()
            retiredKeys.forEach(edit::remove)
            edit.apply()
        }
    }

    fun start(pack: SpeechModelCatalog.Pack, allowMobileData: Boolean = true): Snapshot {
        prefs.edit().remove(testedKey(pack.id)).apply()
        pack.files.forEachIndexed { index, modelFile ->
            val target = targetFile(pack, modelFile.relativePath)
            if (isCompleteFile(target, modelFile)) return@forEachIndexed

            val savedId = prefs.getLong(fileKey(pack.id, modelFile.relativePath), -1L)
            if (isActiveDownload(savedId)) return@forEachIndexed

            // Remove a stale/corrupt completed artifact before retrying the same destination.
            if (target.exists()) target.delete()

            val request = DownloadManager.Request(Uri.parse(modelFile.url))
                .setTitle("${pack.title} (${index + 1}/${pack.files.size})")
                .setDescription("Downloading offline speech model")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                // Use Wi-Fi or mobile data so large offline speech packs can use the fastest available connection.
                .setAllowedNetworkTypes(if (allowMobileData) DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE else DownloadManager.Request.NETWORK_WIFI)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(
                    appContext,
                    Environment.DIRECTORY_DOWNLOADS,
                    "workly-voice-models/${pack.id}/${modelFile.relativePath}"
                )
            val id = manager.enqueue(request)
            prefs.edit().putLong(fileKey(pack.id, modelFile.relativePath), id).apply()
        }
        return snapshot(pack)
    }

    fun snapshot(pack: SpeechModelCatalog.Pack): Snapshot {
        val rows = pack.files.map { file ->
            val target = targetFile(pack, file.relativePath)
            if (isCompleteFile(target, file)) {
                return@map FileStatus(file.relativePath, State.COMPLETE, target.length(), target.length())
            }

            val id = prefs.getLong(fileKey(pack.id, file.relativePath), -1L)
            if (id <= 0L) return@map FileStatus(file.relativePath, State.NOT_DOWNLOADED, 0L, file.expectedBytes)

            val cursor = manager.query(DownloadManager.Query().setFilterById(id))
                ?: return@map FileStatus(file.relativePath, State.FAILED, 0L, file.expectedBytes)
            cursor.use {
                if (!it.moveToFirst()) {
                    FileStatus(file.relativePath, State.NOT_DOWNLOADED, 0L, file.expectedBytes)
                } else {
                    val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0L)
                    val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val state = when (status) {
                        DownloadManager.STATUS_PENDING -> State.PENDING
                        DownloadManager.STATUS_RUNNING -> State.RUNNING
                        DownloadManager.STATUS_PAUSED -> State.PAUSED
                        DownloadManager.STATUS_SUCCESSFUL -> if (isCompleteFile(target, file)) State.COMPLETE else State.FAILED
                        else -> State.FAILED
                    }
                    FileStatus(file.relativePath, state, downloaded, if (total > 0L) total else file.expectedBytes)
                }
            }
        }

        val downloaded = rows.sumOf { it.downloadedBytes }
        val state = when {
            rows.all { it.state == State.COMPLETE } -> State.COMPLETE
            rows.any { it.state == State.FAILED } -> State.FAILED
            rows.any { it.state == State.RUNNING } -> State.RUNNING
            rows.any { it.state == State.PENDING } -> State.PENDING
            rows.any { it.state == State.PAUSED } -> State.PAUSED
            else -> State.NOT_DOWNLOADED
        }
        if (state == State.COMPLETE && !prefs.contains(installedAtKey(pack.id))) {
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(java.util.Date())
            prefs.edit().putString(installedAtKey(pack.id), stamp).apply()
        }
        return Snapshot(pack.id, state, downloaded, rows.sumOf { it.totalBytes }, rows)
    }

    /** Stable first-completion timestamp retained locally and synced with worker metadata. */
    fun installedAt(pack: SpeechModelCatalog.Pack): String? {
        val current = snapshot(pack)
        if (current.state != State.COMPLETE) return null
        return prefs.getString(installedAtKey(pack.id), null)
    }

    /** Stops active transfers but deliberately keeps completed model files. */
    fun cancel(pack: SpeechModelCatalog.Pack) {
        pack.files.forEach { file ->
            val id = prefs.getLong(fileKey(pack.id, file.relativePath), -1L)
            if (id > 0L) manager.remove(id)
            prefs.edit().remove(fileKey(pack.id, file.relativePath)).apply()
        }
    }

    /** Explicitly delete saved model files when the user chooses Delete. */
    fun markModelTested(pack: SpeechModelCatalog.Pack, passed: Boolean) {
        prefs.edit().putBoolean(testedKey(pack.id), passed).apply()
    }

    fun isModelTested(pack: SpeechModelCatalog.Pack): Boolean =
        prefs.getBoolean(testedKey(pack.id), false)

    fun delete(pack: SpeechModelCatalog.Pack) {
        cancel(pack)
        pack.files.forEach { file -> targetFile(pack, file.relativePath).delete() }
        prefs.edit().remove(installedAtKey(pack.id)).remove(testedKey(pack.id)).apply()
    }

    fun modelDirectory(pack: SpeechModelCatalog.Pack): File =
        File(
            appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            "workly-voice-models/${pack.id}"
        )

    private fun targetFile(pack: SpeechModelCatalog.Pack, relativePath: String): File =
        File(modelDirectory(pack), relativePath)

    private fun isCompleteFile(file: File, modelFile: SpeechModelCatalog.ModelFile): Boolean {
        if (!file.isFile || file.length() <= 0L || (modelFile.expectedBytes > 0L && file.length() != modelFile.expectedBytes)) return false
        val expectedSha = modelFile.sha256?.takeIf { it.isNotBlank() } ?: return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actualSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return actualSha.equals(expectedSha, ignoreCase = true)
    }

    private fun isActiveDownload(id: Long): Boolean {
        if (id <= 0L) return false
        val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return false
        cursor.use {
            if (!it.moveToFirst()) return false
            return when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> true
                else -> false
            }
        }
    }

    private fun fileKey(packId: String, relativePath: String) = "download_id_${packId}_${relativePath}"
    private fun installedAtKey(packId: String) = "installed_at_${packId}"
    private fun testedKey(packId: String) = "tested_${packId}"
}
