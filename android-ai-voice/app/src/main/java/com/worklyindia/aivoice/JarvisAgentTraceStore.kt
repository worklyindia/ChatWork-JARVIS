package com.worklyindia.aivoice

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Minimal OpenJarvis-inspired trace primitive for Android.
 *
 * Stores only execution metadata in an app-private SQLite database. It never
 * stores user prompts, action arguments, screen contents, messages, credentials,
 * model output or audio. Recording is opt-in and disabled by default.
 */
data class JarvisAgentTraceEvent(
    val traceId: String,
    val kind: String,
    val skillId: String,
    val status: String,
    val timestampMs: Long,
    val durationMs: Long = 0L
)

data class JarvisAgentTraceSummary(
    val taskCount: Int,
    val plannedActions: Int,
    val acceptedActions: Int,
    val rejectedActions: Int,
    val verifiedActions: Int,
    val averageExecutionDurationMs: Long = 0L,
    val averageVerificationDurationMs: Long = 0L
) {
    val pendingVerificationCount: Int get() = (acceptedActions - verifiedActions).coerceAtLeast(0)
    val verificationRatePercent: Int
        get() = if (acceptedActions == 0) 0 else (verifiedActions * 100 / acceptedActions).coerceIn(0, 100)
}

/** Pure metadata aggregation; it cannot access prompts, screen text or action inputs. */
internal fun summarizeJarvisAgentTraceCounts(
    counts: Map<Pair<String, String>, Int>,
    taskCount: Int,
    durationTotals: Map<String, Pair<Int, Long>> = emptyMap()
): JarvisAgentTraceSummary {
    fun count(kind: String, status: String? = null): Int =
        counts.filter { (key, _) -> key.first == kind && (status == null || key.second == status) }
            .values.sum().coerceAtLeast(0)
    return JarvisAgentTraceSummary(
        taskCount = taskCount.coerceAtLeast(0),
        plannedActions = count("action_planned"),
        acceptedActions = count("action_executed", "accepted"),
        rejectedActions = count("action_executed", "rejected"),
        verifiedActions = count("action_verified"),
        averageExecutionDurationMs = durationTotals["action_executed"]?.let { if (it.first > 0) it.second / it.first else 0L } ?: 0L,
        averageVerificationDurationMs = durationTotals["action_verified"]?.let { if (it.first > 0) it.second / it.first else 0L } ?: 0L
    )
}

fun interface JarvisAgentTraceSink {
    fun record(event: JarvisAgentTraceEvent)

    companion object {
        val NONE = JarvisAgentTraceSink { }
    }
}

class JarvisAgentTraceStore(
    context: Context,
    private val isEnabled: () -> Boolean
) : SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION),
    JarvisAgentTraceSink {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE agent_trace (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                trace_id TEXT NOT NULL,
                kind TEXT NOT NULL,
                skill_id TEXT NOT NULL,
                status TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                duration_ms INTEGER NOT NULL DEFAULT 0
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX idx_agent_trace_time ON agent_trace(timestamp_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE agent_trace ADD COLUMN duration_ms INTEGER NOT NULL DEFAULT 0")
    }

    override fun record(event: JarvisAgentTraceEvent) {
        if (!runCatching(isEnabled).getOrDefault(false)) return
        if (event.traceId.length !in 1..64 ||
            event.kind.length !in 1..40 ||
            event.skillId.length > 80 ||
            event.status.length > 40 ||
            event.timestampMs <= 0L
        ) return

        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.execSQL(
                    "INSERT INTO agent_trace(trace_id,kind,skill_id,status,timestamp_ms,duration_ms) VALUES(?,?,?,?,?,?)",
                    arrayOf<Any?>(event.traceId, event.kind, event.skillId, event.status, event.timestampMs, event.durationMs.coerceIn(0L, 3_600_000L))
                )
                // Keep a strict local bound; old trace metadata is pruned first.
                db.execSQL(
                    "DELETE FROM agent_trace WHERE id NOT IN " +
                        "(SELECT id FROM agent_trace ORDER BY timestamp_ms DESC, id DESC LIMIT ?)",
                    arrayOf(MAX_EVENTS)
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /** Aggregate execution quality using metadata only; never reads user content. */
    fun summary(): JarvisAgentTraceSummary {
        val db = readableDatabase
        val grouped = linkedMapOf<Pair<String, String>, Int>()
        db.rawQuery(
            "SELECT kind, status, COUNT(*) FROM agent_trace GROUP BY kind, status",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                grouped[cursor.getString(0) to cursor.getString(1)] = cursor.getInt(2)
            }
        }
        val tasks = db.rawQuery(
            "SELECT COUNT(DISTINCT trace_id) FROM agent_trace WHERE kind='task_started'",
            null
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val durations = linkedMapOf<String, Pair<Int, Long>>()
        db.rawQuery(
            "SELECT kind, COUNT(*), COALESCE(SUM(duration_ms),0) FROM agent_trace WHERE duration_ms > 0 GROUP BY kind",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) durations[cursor.getString(0)] = cursor.getInt(1) to cursor.getLong(2)
        }
        return summarizeJarvisAgentTraceCounts(grouped, tasks, durations)
    }

    fun clear() {
        writableDatabase.delete("agent_trace", null, null)
    }

    fun count(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM agent_trace", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    private companion object {
        const val DATABASE_NAME = "jarvis_agent_traces.db"
        const val DATABASE_VERSION = 2
        const val MAX_EVENTS = 1_000
    }
}
