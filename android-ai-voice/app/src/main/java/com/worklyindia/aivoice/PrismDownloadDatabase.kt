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
    val downloadType: String = "file"
)

/** Durable SQLite metadata store for the in-app download queue. */
internal class PrismDownloadDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "chatwork_prism_downloads.db", null, 3) {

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
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN wifi_only INTEGER NOT NULL DEFAULT 1")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN download_type TEXT NOT NULL DEFAULT 'file'")
        }
    }

    fun loadAll(): List<PrismDownloadRecord> {
        val rows = mutableListOf<PrismDownloadRecord>()
        readableDatabase.query(
            "downloads",
            arrayOf("id", "url", "name", "sha256", "connections", "speed_limit_kbps", "wifi_only", "download_type"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += PrismDownloadRecord(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getInt(4), cursor.getLong(5), cursor.getInt(6) != 0,
                    cursor.getString(7)
                )
            }
        }
        return rows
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
                    put("download_type", record.downloadType.takeIf { it in setOf("file", "video", "audio") } ?: "file")
                    put("created_at", newestFirst - index)
                }
                db.insertOrThrow("downloads", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
