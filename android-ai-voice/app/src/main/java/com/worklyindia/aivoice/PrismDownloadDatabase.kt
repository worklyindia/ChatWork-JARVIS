package com.worklyindia.aivoice

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class PrismDownloadRecord(
    val id: String,
    val url: String,
    val name: String,
    val sha256: String,
    val connections: Int,
    val speedLimitKbps: Long,
    val wifiOnly: Boolean,
    val downloadType: String = "file",
    val videoQuality: String = "best",
    val subtitleLanguages: String = "en,hi",
    val downloadSubtitles: Boolean = false,
    val category: String = "General",
    val scheduledAt: Long = 0L,
    val createdAt: Long = 0L,
    val keepInList: Boolean = false
)

internal data class PrismDownloadHistoryRecord(
    val id: String, val url: String, val name: String, val downloadType: String,
    val completedAt: Long, val location: String, val bytes: Long
)

/** Durable SQLite metadata store for the in-app download queue and completion history. */
internal class PrismDownloadDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "chatwork_prism_downloads.db", null, 9) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE downloads (
                id TEXT PRIMARY KEY NOT NULL,
                url TEXT NOT NULL,
                name TEXT NOT NULL,
                sha256 TEXT NOT NULL DEFAULT '',
                connections INTEGER NOT NULL DEFAULT 8,
                speed_limit_kbps INTEGER NOT NULL DEFAULT 0,
                wifi_only INTEGER NOT NULL DEFAULT 1,
                download_type TEXT NOT NULL DEFAULT 'file',
                video_quality TEXT NOT NULL DEFAULT 'best',
                subtitle_languages TEXT NOT NULL DEFAULT 'en,hi',
                download_subtitles INTEGER NOT NULL DEFAULT 0,
                category TEXT NOT NULL DEFAULT 'General',
                scheduled_at INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                keep_in_list INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE download_completions (id TEXT PRIMARY KEY NOT NULL, completed_at INTEGER NOT NULL, location TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE download_history (id TEXT PRIMARY KEY NOT NULL, url TEXT NOT NULL, name TEXT NOT NULL, download_type TEXT NOT NULL DEFAULT 'file', completed_at INTEGER NOT NULL, location TEXT NOT NULL DEFAULT '', bytes INTEGER NOT NULL DEFAULT 0)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN wifi_only INTEGER NOT NULL DEFAULT 1")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN download_type TEXT NOT NULL DEFAULT 'file'")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN video_quality TEXT NOT NULL DEFAULT 'best'")
            db.execSQL("ALTER TABLE downloads ADD COLUMN subtitle_languages TEXT NOT NULL DEFAULT 'en,hi'")
            db.execSQL("ALTER TABLE downloads ADD COLUMN download_subtitles INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN category TEXT NOT NULL DEFAULT 'General'")
            db.execSQL("ALTER TABLE downloads ADD COLUMN scheduled_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN keep_in_list INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 7) {
            db.execSQL("CREATE TABLE download_completions (id TEXT PRIMARY KEY NOT NULL, completed_at INTEGER NOT NULL, location TEXT NOT NULL DEFAULT '')")
        } else if (oldVersion < 8) {
            db.execSQL("ALTER TABLE download_completions ADD COLUMN location TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 9) {
            db.execSQL("CREATE TABLE download_history (id TEXT PRIMARY KEY NOT NULL, url TEXT NOT NULL, name TEXT NOT NULL, download_type TEXT NOT NULL DEFAULT 'file', completed_at INTEGER NOT NULL, location TEXT NOT NULL DEFAULT '', bytes INTEGER NOT NULL DEFAULT 0)")
        }
    }

    fun upsert(record: PrismDownloadRecord) {
        val values = ContentValues().apply {
            put("id", record.id)
            put("url", record.url)
            put("name", record.name)
            put("sha256", record.sha256)
            put("connections", record.connections.coerceIn(1, 32))
            put("speed_limit_kbps", record.speedLimitKbps.coerceIn(0L, 102400L))
            put("wifi_only", if (record.wifiOnly) 1 else 0)
            put("download_type", record.downloadType.takeIf { it in setOf("file", "video", "audio", "playlist") } ?: "file")
            put("video_quality", record.videoQuality.takeIf { it in setOf("best", "8k hdr", "8k (4320p)", "4320p", "2160p", "1440p", "1080p", "720p", "480p", "360p") } ?: "best")
            put("subtitle_languages", record.subtitleLanguages.takeIf { PrismVideoDownloadPolicy.isValidSubtitleLanguages(it) } ?: "en,hi")
            put("download_subtitles", if (record.downloadSubtitles) 1 else 0)
            put("category", record.category.take(40).ifBlank { "General" })
            put("scheduled_at", record.scheduledAt.coerceAtLeast(0L))
            put("created_at", record.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis())
            put("keep_in_list", if (record.keepInList) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("downloads", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadAll(): List<PrismDownloadRecord> {
        val rows = mutableListOf<PrismDownloadRecord>()
        readableDatabase.query(
            "downloads",
            arrayOf("id", "url", "name", "sha256", "connections", "speed_limit_kbps", "wifi_only", "download_type", "video_quality", "subtitle_languages", "download_subtitles", "category", "scheduled_at", "created_at", "keep_in_list"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += PrismDownloadRecord(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getInt(4), cursor.getLong(5), cursor.getInt(6) != 0,
                    cursor.getString(7), cursor.getString(8), cursor.getString(9), cursor.getInt(10) != 0,
                    cursor.getString(11), cursor.getLong(12), cursor.getLong(13), cursor.getInt(14) != 0
                )
            }
        }
        return rows
    }

    fun markCompleted(id: String, completedAtMillis: Long, location: String, bytes: Long = 0L) {
        val row = readableDatabase.query("downloads", arrayOf("url", "name", "download_type"), "id = ?", arrayOf(id), null, null, null).use { cursor ->
            if (cursor.moveToFirst()) Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2)) else Triple("", id, "file")
        }
        val history = ContentValues().apply {
            put("id", id); put("url", row.first); put("name", row.second); put("download_type", row.third)
            put("completed_at", completedAtMillis.coerceAtLeast(1L)); put("location", location); put("bytes", bytes.coerceAtLeast(0L))
        }
        writableDatabase.insertWithOnConflict("download_history", null, history, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL("DELETE FROM download_history WHERE id NOT IN (SELECT id FROM download_history ORDER BY completed_at DESC LIMIT 500)")
        val values = ContentValues().apply {
            put("id", id)
            put("completed_at", completedAtMillis.coerceAtLeast(1L))
            put("location", location)
        }
        writableDatabase.insertWithOnConflict("download_completions", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun completedDownload(id: String): Pair<Long, String>? =
        readableDatabase.query(
            "download_completions", arrayOf("completed_at", "location"), "id = ?", arrayOf(id),
            null, null, null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getString(1) else null
        }

    fun loadHistory(limit: Int = 200): List<PrismDownloadHistoryRecord> {
        val rows = mutableListOf<PrismDownloadHistoryRecord>()
        readableDatabase.query("download_history", arrayOf("id", "url", "name", "download_type", "completed_at", "location", "bytes"),
            null, null, null, null, "completed_at DESC", limit.coerceIn(1, 500).toString()).use { cursor ->
            while (cursor.moveToNext()) rows += PrismDownloadHistoryRecord(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getLong(4), cursor.getString(5), cursor.getLong(6))
        }
        return rows
    }

    fun clearHistory() { writableDatabase.delete("download_history", null, null) }

    fun delete(id: String) {
        writableDatabase.delete("downloads", "id = ?", arrayOf(id))
        writableDatabase.delete("download_completions", "id = ?", arrayOf(id))
    }

    fun replaceAll(records: List<PrismDownloadRecord>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("downloads", null, null)
            val newestFirst = System.currentTimeMillis()
            records.forEachIndexed { index, record ->
                val values = ContentValues().apply {
                    put("id", record.id)
                    put("url", record.url)
                    put("name", record.name)
                    put("sha256", record.sha256)
                    put("connections", record.connections.coerceIn(1, 32))
                    put("speed_limit_kbps", record.speedLimitKbps.coerceIn(0L, 102400L))
                    put("wifi_only", if (record.wifiOnly) 1 else 0)
                    put("download_type", record.downloadType.takeIf { it in setOf("file", "video", "audio", "playlist") } ?: "file")
                    put("video_quality", record.videoQuality.takeIf { it in setOf("best", "8k hdr", "8k (4320p)", "4320p", "2160p", "1440p", "1080p", "720p", "480p", "360p") } ?: "best")
                    put("subtitle_languages", record.subtitleLanguages.takeIf { PrismVideoDownloadPolicy.isValidSubtitleLanguages(it) } ?: "en,hi")
                    put("download_subtitles", if (record.downloadSubtitles) 1 else 0)
                    put("category", record.category.take(40).ifBlank { "General" })
                    put("scheduled_at", record.scheduledAt.coerceAtLeast(0L))
                    put("created_at", record.createdAt.takeIf { it > 0L } ?: (newestFirst - index))
                    put("keep_in_list", if (record.keepInList) 1 else 0)
                }
                db.insertOrThrow("downloads", null, values)
            }
            db.delete("download_completions", "id NOT IN (SELECT id FROM downloads)", null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
