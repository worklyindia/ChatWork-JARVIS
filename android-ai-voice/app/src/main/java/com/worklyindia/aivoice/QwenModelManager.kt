package com.worklyindia.aivoice

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class QwenModelManager(context: Context) {
    data class Model(
        val id: String, val title: String, val size: Long, val url: String,
        val fileName: String, val minFreeRam: Long, val premium: Boolean = false,
        val repository: String,
        val expectedSha256: String? = null
    ) {
        override fun toString() = title + " · " + (size / 1_000_000) + " MB" + if (premium) " · Premium" else ""
    }
    data class Release(val revision: String, val sha256: String, val size: Long)
    enum class State { NOT_DOWNLOADED, PENDING, RUNNING, PAUSED, FAILED, NEEDS_TEST, READY }
    data class Snapshot(val state: State, val downloaded: Long = 0, val total: Long, val downloadId: Long = -1) {
        val progressPercent get() = if (total > 0) (downloaded * 100 / total).toInt().coerceIn(0,100) else 0
    }
    private val app = context.applicationContext
    private val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val prefs = app.getSharedPreferences("workly_qwen_models", Context.MODE_PRIVATE)
    private val dir get() = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("App storage unavailable"), "workly-ai")
    // Local language models are separate downloadable choices. A model becomes selectable only after its local inference smoke test passes.
    val models = listOf(
        Model(
            "qwen3-4b-q4km",
            "Qwen3-4B Q4_K_M",
            2_500_000_000L,
            "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            "Qwen3-4B-Q4_K_M.gguf",
            512L * 1024 * 1024,
            repository = "Qwen/Qwen3-4B-GGUF"
        )
    )
    fun file(model: Model) = File(dir, model.fileName)
    fun updateFile(model: Model) = File(dir, model.fileName + ".update")
    fun recommendedModel(availableRam: Long): Model =
        models.firstOrNull { isSupported(it, availableRam) } ?: models.first()
    fun requiredAvailableRam(model: Model): Long =
        requiredQwenAvailableRam(model.size, model.minFreeRam)

    fun isSupported(model: Model, availableRam: Long) = availableRam >= requiredAvailableRam(model)

    fun snapshot(model: Model): Snapshot {
        val f=file(model)
        if (valid(f, model)) {
            if (!prefs.contains("installed_at_" + model.id)) {
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(java.util.Date())
                prefs.edit().putString("installed_at_" + model.id, stamp).apply()
            }
            val tested = prefs.getBoolean("tested_" + model.id, false)
            return Snapshot(if (tested) State.READY else State.NEEDS_TEST, f.length(), f.length())
        }
        val id=prefs.getLong("download_" + model.id, -1)
        if (id <= 0) return Snapshot(State.NOT_DOWNLOADED, total=model.size)
        val c=dm.query(DownloadManager.Query().setFilterById(id)) ?: return Snapshot(State.FAILED,total=model.size,downloadId=id)
        c.use {
            if (!it.moveToFirst()) return Snapshot(State.NOT_DOWNLOADED,total=model.size,downloadId=id)
            val status=it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val bytes=it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0)
            val total=it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).takeIf { n -> n>0 } ?: model.size
            val state=when(status) {
                DownloadManager.STATUS_PENDING -> State.PENDING
                DownloadManager.STATUS_RUNNING -> State.RUNNING
                DownloadManager.STATUS_PAUSED -> State.PAUSED
                DownloadManager.STATUS_SUCCESSFUL -> if(valid(f,model)) State.READY else State.FAILED
                else -> State.FAILED
            }
            return Snapshot(state,bytes,total,id)
        }
    }

    fun installedAt(model: Model): String? {
        if (snapshot(model).state !in setOf(State.READY, State.NEEDS_TEST)) return null
        return prefs.getString("installed_at_" + model.id, null)
    }

    @Throws(IOException::class)
    fun startDownload(model: Model, allowMobileData: Boolean = false): Long {
        val s=snapshot(model)
        if(s.state==State.READY || s.state==State.NEEDS_TEST) return -1
        if(s.state==State.RUNNING || s.state==State.PENDING || s.state==State.PAUSED) return s.downloadId
        if(!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create model folder")
        val available=StatFs(dir.absolutePath).availableBytes
        val required=model.size+512L*1024*1024
        if(available<required) throw IOException("Need %.1f GB free storage".format(java.util.Locale.US,required/1e9))
        file(model).delete()
        val request=DownloadManager.Request(Uri.parse(model.url))
            .setTitle("Workly AI · " + model.title)
            .setDescription("Downloading offline AI model")
            .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_MOBILE)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(app,Environment.DIRECTORY_DOWNLOADS,"workly-ai/" + model.fileName)
        val id=dm.enqueue(request)
        prefs.edit().remove("tested_" + model.id).putLong("download_" + model.id,id).apply()
        return id
    }

    fun latestRelease(model: Model): Release {
        val connection = (URL("https://huggingface.co/api/models/" + model.repository + "/revision/main?blobs=true").openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000; readTimeout = 20000; requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Model update check failed (HTTP $code)." }
            val root = JSONObject(raw)
            val revision = root.optString("sha")
            check(revision.matches(Regex("[a-fA-F0-9]{40}"))) { "Model registry returned an invalid revision." }
            val siblings = root.optJSONArray("siblings") ?: error("Model registry did not list model files.")
            var size = -1L
            var checksum = ""
            for (i in 0 until siblings.length()) {
                val item = siblings.optJSONObject(i) ?: continue
                if (item.optString("rfilename") != model.fileName) continue
                size = item.optJSONObject("lfs")?.optLong("size", -1L) ?: item.optLong("size", -1L)
                checksum = item.optJSONObject("lfs")?.optString("oid").orEmpty().removePrefix("sha256:")
                break
            }
            check(size > 0 && checksum.matches(Regex("[a-fA-F0-9]{64}"))) { "Model registry did not provide a verifiable GGUF checksum." }
            return Release(revision, checksum.lowercase(java.util.Locale.ROOT), size)
        } finally { connection.disconnect() }
    }

    /** Runs daily on mobile data only. The existing model file is never overwritten here. */
    @Synchronized
    fun checkAndQueueUpdates(): List<String> {
        val messages = mutableListOf<String>()
        for (model in models) {
            if (snapshot(model).state != State.READY) continue
            try {
                val release = latestRelease(model)
                val revisionKey = "installed_revision_" + model.id
                val installedRevision = prefs.getString(revisionKey, null)
                if (installedRevision.isNullOrBlank()) {
                    // Legacy install: compare the actual local bytes with the registry checksum
                    // so an old model is not mistakenly treated as current.
                    val alreadyCurrent = runCatching { sha256(file(model)) == release.sha256 }.getOrDefault(false)
                    if (alreadyCurrent) {
                        prefs.edit().putString(revisionKey, release.revision).putString("update_note_" + model.id, "Model is up to date. Automatic checks run daily using mobile data.").apply()
                        messages += "${model.title}: current version verified."
                        continue
                    }
                }
                if (release.revision == installedRevision) continue
                if (release.size !in (model.size - 64L * 1024 * 1024)..(model.size + 64L * 1024 * 1024)) {
                    prefs.edit().putString("update_note_" + model.id, "New release size is outside the verified model range. App model catalog update required.").apply()
                    messages += "${model.title}: catalog update required."
                    continue
                }
                val staged = updateFile(model)
                val savedSha = prefs.getString("update_sha_" + model.id, null)
                val savedRevision = prefs.getString("update_revision_" + model.id, null)
                val existingId = prefs.getLong("update_download_" + model.id, -1L)
                var activeDownload = false
                var completedAndValid = false
                if (existingId > 0 && savedRevision == release.revision && savedSha == release.sha256) {
                    val cursor = dm.query(DownloadManager.Query().setFilterById(existingId))
                    cursor?.use {
                        if (it.moveToFirst()) {
                            when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> activeDownload = true
                                DownloadManager.STATUS_SUCCESSFUL -> completedAndValid = staged.isFile &&
                                    staged.length() == release.size && runCatching { sha256(staged) == release.sha256 }.getOrDefault(false)
                            }
                        }
                    }
                }
                // Never delete or touch a staging file while DownloadManager is writing it.
                if (activeDownload || completedAndValid) continue
                if (existingId > 0) dm.remove(existingId)
                if (staged.exists()) staged.delete()
                if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create model update folder.")
                val available = StatFs(dir.absolutePath).availableBytes
                check(available >= release.size + 512L * 1024L * 1024L) { "Not enough free storage for the staged model update." }
                staged.delete()
                val url = "https://huggingface.co/${model.repository}/resolve/${release.revision}/${model.fileName}"
                val request = DownloadManager.Request(Uri.parse(url))
                    .setTitle("JARVIS AI update · " + model.title)
                    .setDescription("Downloading a verified model update over mobile data")
                    .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_MOBILE)
                    .setAllowedOverMetered(true).setAllowedOverRoaming(false)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, "workly-ai/" + model.fileName + ".update")
                val id = dm.enqueue(request)
                prefs.edit().putString("update_revision_" + model.id, release.revision)
                    .putString("update_sha_" + model.id, release.sha256).putLong("update_size_" + model.id, release.size)
                    .putLong("update_download_" + model.id, id).remove("update_tested_" + model.id)
                    .putString("update_note_" + model.id, "Update downloading over mobile data.").apply()
                messages += "${model.title}: update download queued."
            } catch (error: Exception) {
                prefs.edit().putString("update_note_" + model.id, error.message ?: "Update check failed.").apply()
            }
        }
        return messages
    }

    fun updateStatus(model: Model): String {
        val note = prefs.getString("update_note_" + model.id, null)
        val id = prefs.getLong("update_download_" + model.id, -1L)
        if (id > 0) {
            val cursor = dm.query(DownloadManager.Query().setFilterById(id))
            if (cursor != null) cursor.use {
                if (it.moveToFirst()) {
                    when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                        DownloadManager.STATUS_PENDING -> return "AI update queued · waiting for mobile data."
                        DownloadManager.STATUS_RUNNING -> {
                            val done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            return "Downloading AI update · " + if (total > 0) "${(done * 100 / total).coerceIn(0,100)}%" else "in progress"
                        }
                        DownloadManager.STATUS_PAUSED -> return "AI update paused · waiting for mobile data."
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            if (updateFile(model).isFile) return if (prefs.getBoolean("update_tested_" + model.id, false)) "Update tested · ready for your approval." else "Update downloaded · checksum and inference test required."
                            return "Update download failed verification. Your installed model is unchanged."
                        }
                        else -> return "AI update download failed. Your installed model is unchanged."
                    }
                }
            }
        }
        return note ?: "Automatic model updates check daily using mobile data."
    }

    fun verifiedUpdateFile(model: Model): Boolean {
        val staged = updateFile(model)
        val expectedSize = prefs.getLong("update_size_" + model.id, -1L)
        val expectedSha = prefs.getString("update_sha_" + model.id, null) ?: return false
        return staged.isFile && expectedSize > 0 && staged.length() == expectedSize &&
            isGguf(staged) && runCatching { sha256(staged) == expectedSha }.getOrDefault(false)
    }

    fun updateDownloadComplete(model: Model): Boolean {
        val id = prefs.getLong("update_download_" + model.id, -1L)
        if (id <= 0) return false
        val cursor = dm.query(DownloadManager.Query().setFilterById(id)) ?: return false
        return cursor.use {
            it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL && updateFile(model).isFile
        }
    }

    fun updateTested(model: Model): Boolean = prefs.getBoolean("update_tested_" + model.id, false)

    fun markUpdateTested(model: Model, passed: Boolean) {
        prefs.edit().putBoolean("update_tested_" + model.id, passed).apply()
    }

    @Synchronized
    fun installVerifiedUpdate(model: Model) {
        check(!WakeWordAssistantService.isRunning) { "Stop Hey ChatWork before installing a model update." }
        check(!OfflineAiChatActivity.isOpen) { "Close Offline AI Chat and wait for its model to unload before installing an update." }
        check(prefs.getBoolean("update_tested_" + model.id, false)) { "Run the model update test before installation." }
        check(verifiedUpdateFile(model)) { "The downloaded model update failed checksum verification." }
        val current = file(model); val staged = updateFile(model); val backup = File(dir, model.fileName + ".previous")
        val revision = prefs.getString("update_revision_" + model.id, null) ?: error("Update revision metadata is missing.")
        if (backup.exists()) check(backup.delete()) { "Could not clear the previous model backup." }
        if (current.exists()) check(current.renameTo(backup)) { "Could not preserve the current working model." }
        if (!staged.renameTo(current)) {
            if (backup.exists()) backup.renameTo(current)
            error("Could not install the new model. The previous model was restored.")
        }
        prefs.edit().putString("installed_revision_" + model.id, revision)
            .putString("installed_at_" + model.id, java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date()))
            .putBoolean("tested_" + model.id, true).remove("update_download_" + model.id)
            .remove("update_tested_" + model.id).remove("update_note_" + model.id).apply()
        backup.delete()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1024 * 1024).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
    private fun isGguf(file: File): Boolean = try {
        RandomAccessFile(file, "r").use { val b=ByteArray(4); it.readFully(b); b.contentEquals(byteArrayOf(71,71,85,70)) }
    } catch (_: Exception) { false }

    fun verifyChecksum(candidate: File, model: Model): Boolean {
        val expected = model.expectedSha256 ?: return true
        return candidate.isFile && sha256(candidate).equals(expected, ignoreCase = true)
    }

    fun markTested(model: Model, passed: Boolean, result: String? = null) {
        val edit = prefs.edit().putBoolean("tested_" + model.id, passed)
        if (result.isNullOrBlank()) edit.remove("test_result_" + model.id)
        else edit.putString("test_result_" + model.id, result.take(320))
        edit.apply()
        if (passed) {
            prefs.edit().putString("selected_model_id", model.id).apply()
            runCatching { JarvisSettingsStore.setSelectedLocalQwenModel(app, model.id) }
        }
    }

    fun testResult(model: Model): String? =
        prefs.getString("test_result_" + model.id, null)

    /** Save a temporary environmental pause without marking a valid model test as failed. */
    fun markTestDeferred(model: Model, reason: String) {
        prefs.edit().putString("test_result_" + model.id, "Test paused · " + reason.take(280)).apply()
    }

    @Synchronized
    fun cancelAndDelete(model: Model) {
        check(!WakeWordAssistantService.isRunning) { "Stop Hey ChatWork before deleting the local Qwen model." }
        check(!OfflineAiChatActivity.isOpen) { "Close Offline AI Chat before deleting the local Qwen model." }
        val id = prefs.getLong("download_" + model.id, -1L)
        if (id > 0) dm.remove(id)
        val updateId = prefs.getLong("update_download_" + model.id, -1L)
        if (updateId > 0) dm.remove(updateId)
        file(model).delete()
        updateFile(model).delete()
        if (JarvisSettingsStore.selectedLocalQwenModel(app) == model.id) {
            runCatching { JarvisSettingsStore.setSelectedLocalQwenModel(app, null) }
        }
        val edit = prefs.edit()
        if (prefs.getString("selected_model_id", null) == model.id) edit.remove("selected_model_id")
        edit.remove("download_" + model.id).remove("installed_at_" + model.id)
            .remove("tested_" + model.id).remove("test_result_" + model.id).remove("installed_revision_" + model.id)
            .remove("update_download_" + model.id).remove("update_revision_" + model.id)
            .remove("update_sha_" + model.id).remove("update_size_" + model.id)
            .remove("update_tested_" + model.id).remove("update_note_" + model.id).apply()
    }

    /**
     * One-time cleanup of legacy Qwen downloads. Only the four exact legacy filenames
     * are touched; speech models and user files are never scanned or deleted.
     * Defer cleanup while the wake service or Offline AI chat may have a model mapped.
     */
    @Synchronized
    fun removeLegacyModels(): Boolean {
        if (WakeWordAssistantService.isRunning || OfflineAiChatActivity.isOpen) return false
        // Remove the retired Bharat-Tiny-LLM model once. Only its exact app-managed
        // download/update filenames and DownloadManager IDs are touched.
        if (!prefs.getBoolean("bharat_tiny_model_removed_v1", false)) {
            val retiredId = "bharat-tiny-llm-1-5b-q4km"
            val retiredFile = "bharat-tiny-llm-q4_k_m.gguf"
            val retiredDownload = prefs.getLong("download_" + retiredId, -1L)
            val retiredUpdate = prefs.getLong("update_download_" + retiredId, -1L)
            if (retiredDownload > 0) dm.remove(retiredDownload)
            if (retiredUpdate > 0) dm.remove(retiredUpdate)
            listOf(retiredFile, "$retiredFile.update", "$retiredFile.previous").forEach { name ->
                val target = File(dir, name)
                if (target.exists() && !target.delete()) return false
            }
            if (JarvisSettingsStore.selectedLocalQwenModel(app) == retiredId) {
                runCatching { JarvisSettingsStore.setSelectedLocalQwenModel(app, null) }
            }
            val retiredPrefs = prefs.edit()
            listOf("download_", "installed_at_", "tested_", "test_result_", "installed_revision_",
                "update_download_", "update_revision_", "update_sha_", "update_size_",
                "update_tested_", "update_note_").forEach { prefix -> retiredPrefs.remove(prefix + retiredId) }
            if (prefs.getString("selected_model_id", null) == retiredId) retiredPrefs.remove("selected_model_id")
            check(retiredPrefs.putBoolean("bharat_tiny_model_removed_v1", true).commit()) {
                "Could not save retired Bharat-Tiny cleanup state."
            }
        }
        // Remove the retired Gemma E2B model once, including its exact app-managed
        // download/update files and stale selection metadata. Never scan or delete user files.
        if (!prefs.getBoolean("gemma4_model_removed_v1", false)) {
            val retiredId = "gemma4-e2b-qat-q4"
            val retiredFile = "gemma-4-E2B_q4_0-it.gguf"
            val retiredDownload = prefs.getLong("download_" + retiredId, -1L)
            val retiredUpdate = prefs.getLong("update_download_" + retiredId, -1L)
            if (retiredDownload > 0) dm.remove(retiredDownload)
            if (retiredUpdate > 0) dm.remove(retiredUpdate)
            listOf(retiredFile, "$retiredFile.update", "$retiredFile.previous").forEach { name ->
                val target = File(dir, name)
                if (target.exists() && !target.delete()) return false
            }
            if (JarvisSettingsStore.selectedLocalQwenModel(app) == retiredId) {
                runCatching { JarvisSettingsStore.setSelectedLocalQwenModel(app, null) }
            }
            val retiredPrefs = prefs.edit()
            listOf("download_", "installed_at_", "tested_", "test_result_", "installed_revision_",
                "update_download_", "update_revision_", "update_sha_", "update_size_",
                "update_tested_", "update_note_").forEach { prefix -> retiredPrefs.remove(prefix + retiredId) }
            if (prefs.getString("selected_model_id", null) == retiredId) retiredPrefs.remove("selected_model_id")
            check(retiredPrefs.putBoolean("gemma4_model_removed_v1", true).commit()) {
                "Could not save retired Gemma cleanup state."
            }
        }
        if (prefs.getBoolean("legacy_qwen_models_pruned_v1", false)) return true
        val legacy = listOf(
            "0.5b" to "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "1.5b" to "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "3b" to "qwen2.5-3b-instruct-q4_k_m.gguf",
        )
        legacy.forEach { (id, name) ->
            val downloadId = prefs.getLong("download_" + id, -1L)
            if (downloadId > 0) dm.remove(downloadId)
            val updateId = prefs.getLong("update_download_" + id, -1L)
            if (updateId > 0) dm.remove(updateId)
            listOf(name, "$name.update", "$name.previous").forEach { File(dir, it).delete() }
        }
        val leftovers = legacy.any { (_, name) ->
            listOf(name, "$name.update", "$name.previous").any { File(dir, it).exists() }
        }
        if (leftovers) return false
        val legacyIds = legacy.map { it.first }.toSet()
        val edit = prefs.edit()
        legacy.forEach { (id, _) ->
            listOf("download_", "installed_at_", "tested_", "installed_revision_", "update_download_",
                "update_revision_", "update_sha_", "update_size_", "update_tested_", "update_note_")
                .forEach { prefix -> edit.remove(prefix + id) }
        }
        if (prefs.getString("selected_model_id", null)?.let { it in legacyIds } == true) edit.remove("selected_model_id")
        check(edit.putBoolean("legacy_qwen_models_pruned_v1", true).commit()) { "Could not save legacy Qwen cleanup state." }
        if (JarvisSettingsStore.selectedLocalQwenModel(app)?.let { it in legacyIds } == true) {
            runCatching { JarvisSettingsStore.setSelectedLocalQwenModel(app, null) }
        }
        return true
    }

    fun valid(file: File, model: Model): Boolean =
        file.isFile && file.length() in (model.size - 64L * 1024 * 1024)..(model.size + 64L * 1024 * 1024) && isGguf(file)
}
