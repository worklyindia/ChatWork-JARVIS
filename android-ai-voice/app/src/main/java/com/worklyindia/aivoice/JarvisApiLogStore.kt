package com.worklyindia.aivoice

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.net.URI
import java.util.Calendar

/** Redacts credentials and query-bearing URLs before provider errors are persisted locally. */
internal fun sanitizeJarvisApiLogError(value: String?): String? {
    if (value.isNullOrBlank()) return null
    var safe = value
    safe = safe.replace(Regex("""(?i)(bearer\s+)[A-Za-z0-9._~+/-]+=*"""), "$1[REDACTED]")
    safe = safe.replace(
        Regex("""(?i)(x-api-key|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|authorization|token|secret)\s*[:=]\s*["']?[^\s,"']+"""),
        "$1=[REDACTED]"
    )
    safe = safe.replace(Regex("""(?i)\b(?:sk-ant-|sk-|gsk_|xai-|hf_|AIza)[A-Za-z0-9_./+-]{12,}"""), "[REDACTED]")
    safe = safe.replace(Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)) { match ->
        runCatching {
            val uri = URI(match.value.trimEnd('.', ',', ';', ')', ']'))
            val path = uri.rawPath.orEmpty().replace(Regex("""(?i)(/accounts/)[^/]+"""), "$1{account}")
            (uri.scheme.orEmpty() + "://" + uri.host.orEmpty() + path).take(240)
        }.getOrDefault("[URL REDACTED]")
    }
    return safe.take(260)
}

/** On-device API request history. Never stores prompts, API keys, auth headers or response bodies. */
object JarvisApiLogStore {
    data class Log(
        val id: Long,
        val providerId: String,
        val provider: String,
        val model: String,
        val endpoint: String,
        val method: String,
        val statusCode: Int,
        val responseTimeMs: Long,
        val errorMessage: String?,
        val createdAt: Long,
        val responseSizeBytes: Long
    ) {
        fun rawJson(): String = JSONObject()
            .put("id", id)
            .put("provider_id", providerId)
            .put("provider", provider)
            .put("model", model)
            .put("endpoint", endpoint)
            .put("method", method)
            .put("status_code", statusCode)
            .put("response_time_ms", responseTimeMs)
            .put("error_message", errorMessage ?: JSONObject.NULL)
            .put("created_at", createdAt)
            .put("response_size_bytes", responseSizeBytes)
            .put("storage", "local_device_only")
            .toString(2)
    }

    private class Db(context: Context) : SQLiteOpenHelper(context.applicationContext, "chatwork_api_logs.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE api_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    provider_id TEXT NOT NULL,
                    provider TEXT NOT NULL,
                    model TEXT NOT NULL,
                    endpoint TEXT NOT NULL,
                    method TEXT NOT NULL,
                    status_code INTEGER NOT NULL,
                    response_time_ms INTEGER NOT NULL,
                    error_message TEXT,
                    created_at INTEGER NOT NULL,
                    response_size_bytes INTEGER NOT NULL DEFAULT 0
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX api_logs_created_at_idx ON api_logs(created_at DESC)")
            db.execSQL("CREATE INDEX api_logs_provider_idx ON api_logs(provider_id, created_at DESC)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    @Volatile private var helper: Db? = null
    @Synchronized private fun database(context: Context): SQLiteDatabase =
        (helper ?: Db(context).also { helper = it }).writableDatabase

    fun record(
        context: Context,
        entry: JarvisApiStore.Entry,
        statusCode: Int,
        responseTimeMs: Long,
        errorMessage: String? = null,
        responseSizeBytes: Long = 0L
    ) {
        runCatching {
            val values = ContentValues().apply {
                put("provider_id", entry.provider.id)
                put("provider", entry.provider.label)
                put("model", entry.model.take(180))
                put("endpoint", safeEndpoint(entry.endpoint))
                put("method", "POST")
                put("status_code", statusCode)
                put("response_time_ms", responseTimeMs.coerceAtLeast(0L))
                put("error_message", safeError(errorMessage))
                put("created_at", System.currentTimeMillis())
                put("response_size_bytes", responseSizeBytes.coerceAtLeast(0L))
            }
            val db = database(context)
            db.insert("api_logs", null, values)
            prune(db)
        }
    }

    fun record(
        context: Context,
        entry: JarvisMediaApiStore.Entry,
        statusCode: Int,
        responseTimeMs: Long,
        errorMessage: String? = null,
        responseSizeBytes: Long = 0L
    ) {
        runCatching {
            val values = ContentValues().apply {
                put("provider_id", entry.provider.id)
                put("provider", entry.provider.label)
                put("model", entry.resourceName.ifBlank { entry.resourceId.ifBlank { entry.provider.category.id.uppercase() } }.take(180))
                put("endpoint", safeEndpoint(entry.endpoint))
                put("method", "POST")
                put("status_code", statusCode)
                put("response_time_ms", responseTimeMs.coerceAtLeast(0L))
                put("error_message", safeError(errorMessage))
                put("created_at", System.currentTimeMillis())
                put("response_size_bytes", responseSizeBytes.coerceAtLeast(0L))
            }
            val db = database(context)
            db.insert("api_logs", null, values)
            prune(db)
        }
    }

    private fun prune(db: SQLiteDatabase) {
        // At each read/write, remove only previous-day records and retain every request from today.
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        db.delete("api_logs", "created_at < ?", arrayOf(startOfToday.toString()))
    }

    private fun safeEndpoint(value: String): String = runCatching {
        val uri = URI(value)
        val path = uri.rawPath.orEmpty()
            .replace(Regex("(?i)(/accounts/)[^/]+"), "\$1{account}")
            .take(240)
        (uri.scheme.orEmpty() + "://" + uri.host.orEmpty() + path).take(360)
    }.getOrDefault("configured-provider-endpoint")

    private fun safeError(value: String?): String? = sanitizeJarvisApiLogError(value)

    private fun read(cursor: Cursor): Log = Log(
        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
        providerId = cursor.getString(cursor.getColumnIndexOrThrow("provider_id")),
        provider = cursor.getString(cursor.getColumnIndexOrThrow("provider")),
        model = cursor.getString(cursor.getColumnIndexOrThrow("model")),
        endpoint = cursor.getString(cursor.getColumnIndexOrThrow("endpoint")),
        method = cursor.getString(cursor.getColumnIndexOrThrow("method")),
        statusCode = cursor.getInt(cursor.getColumnIndexOrThrow("status_code")),
        responseTimeMs = cursor.getLong(cursor.getColumnIndexOrThrow("response_time_ms")),
        errorMessage = cursor.getString(cursor.getColumnIndexOrThrow("error_message")),
        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
        responseSizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow("response_size_bytes"))
    )

    fun count(context: Context, since: Long): Int {
        val db = database(context)
        prune(db)
        db.rawQuery("SELECT COUNT(*) FROM api_logs WHERE created_at >= ?", arrayOf(since.toString())).use {
            return if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    fun recent(context: Context, since: Long, limit: Int = 30, offset: Int = 0): List<Log> {
        val db = database(context)
        prune(db)
        db.rawQuery(
            "SELECT * FROM api_logs WHERE created_at >= ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
            arrayOf(since.toString(), limit.coerceIn(1, 500).toString(), offset.coerceAtLeast(0).toString())
        ).use { cursor ->
            val result = ArrayList<Log>()
            while (cursor.moveToNext()) result.add(read(cursor))
            return result
        }
    }

    fun all(context: Context, since: Long): List<Log> {
        val db = database(context)
        prune(db)
        db.rawQuery(
            "SELECT * FROM api_logs WHERE created_at >= ? ORDER BY created_at DESC, id DESC",
            arrayOf(since.toString())
        ).use { cursor ->
            val result = ArrayList<Log>()
            while (cursor.moveToNext()) result.add(read(cursor))
            return result
        }
    }
}
