package com.worklyindia.aivoice

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Canonical device-local JARVIS personal memory store.
 * SQLite owns the original memory text; E5 is only a rebuildable search index.
 */
class JarvisPersonalMemoryStore(context: Context) {
    data class Memory(val id: String, val content: String, val createdAt: Long, val updatedAt: Long)

    private val app = context.applicationContext
    private val file: File = app.getDatabasePath("jarvis_personal_memory.db")
    private val lock = Any()

    init {
        file.parentFile?.mkdirs()
        open().use { db ->
            db.execSQL("""CREATE TABLE IF NOT EXISTS memories (
                id TEXT PRIMARY KEY NOT NULL,
                content TEXT NOT NULL,
                normalized TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_jarvis_memory_updated ON memories(updated_at DESC)")
            db.execSQL("""CREATE TABLE IF NOT EXISTS memory_meta (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            )""".trimIndent())
            db.execSQL("""CREATE TABLE IF NOT EXISTS archived_memories (
                id TEXT PRIMARY KEY NOT NULL,
                content TEXT NOT NULL,
                normalized TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                archived_at INTEGER NOT NULL,
                archive_reason TEXT NOT NULL
            )""".trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_jarvis_archive_updated ON archived_memories(updated_at DESC)")
        }
        migrateLegacyPreferences()
        runDailyMaintenance()
    }

    data class Health(
        val activeMemories: Int,
        val databaseBytes: Long,
        val oldestMemoryAt: Long?,
        val newestMemoryAt: Long?,
        val lastCleanupAt: Long?
    )

    data class MaintenanceReport(
        val archivedLowValue: Int,
        val activeMemories: Int,
        val databaseBytes: Long,
        val ranAt: Long
    )

    /** Run at most once per day when the local memory store is opened. */
    fun runDailyMaintenance(nowMillis: Long = System.currentTimeMillis()): MaintenanceReport =
        synchronized(lock) {
            val lastRun = open().use { db ->
                db.rawQuery("SELECT value FROM memory_meta WHERE key='last_low_value_cleanup_at'", null).use {
                    if (it.moveToFirst()) it.getString(0).toLongOrNull() ?: 0L else 0L
                }
            }
            val shouldRun = lastRun == 0L ||
                nowMillis - lastRun >= 24L * 60L * 60L * 1000L || lastRun > nowMillis
            val deleted = if (shouldRun) {
                val removed = cleanupLowValueMemories(nowMillis)
                open().use { db ->
                    db.execSQL(
                        "INSERT OR REPLACE INTO memory_meta(key,value) VALUES('last_low_value_cleanup_at',?)",
                        arrayOf(nowMillis.toString())
                    )
                }
                removed
            } else 0
            val snapshot = health()
            MaintenanceReport(deleted, snapshot.activeMemories, snapshot.databaseBytes, nowMillis)
        }

    /** Read-only storage health; memory text is never exposed by this summary. */
    fun health(): Health = synchronized(lock) {
        open().use { db ->
            var count = 0
            var oldest: Long? = null
            var newest: Long? = null
            db.rawQuery("SELECT COUNT(*),MIN(created_at),MAX(updated_at) FROM memories", null).use {
                if (it.moveToFirst()) {
                    count = it.getInt(0)
                    if (!it.isNull(1)) oldest = it.getLong(1)
                    if (!it.isNull(2)) newest = it.getLong(2)
                }
            }
            val last = db.rawQuery("SELECT value FROM memory_meta WHERE key='last_low_value_cleanup_at'", null).use {
                if (it.moveToFirst()) it.getString(0).toLongOrNull() else null
            }
            Health(count, file.length(), oldest, newest, last)
        }
    }

    /**
     * Conservative local cleanup. Only archives clearly transient/filler memories
     * older than the retention window. Dated episodes and durable personal facts
     * are never removed merely because they are old.
     */
    fun cleanupLowValueMemories(nowMillis: Long = System.currentTimeMillis(), minAgeDays: Int = 60): Int =
        synchronized(lock) {
            require(minAgeDays >= 30) { "Cleanup retention must be at least 30 days." }
            val cutoff = nowMillis - minAgeDays.toLong() * 24L * 60L * 60L * 1000L
            open().use { db ->
                val stale = mutableListOf<String>()
                db.rawQuery(
                    "SELECT id,content FROM memories WHERE updated_at < ?",
                    arrayOf(cutoff.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0)
                        val content = cursor.getString(1)
                        if (isJarvisMemoryClearlyLowValue(content)) stale += id
                    }
                }
                db.beginTransaction()
                try {
                    var archived = 0
                    stale.forEach { id ->
                        // Keep the complete original record recoverable before removing it
                        // from the active set. Ambiguous or useful facts never reach this list.
                        db.execSQL(
                            """INSERT OR IGNORE INTO archived_memories
                               (id,content,normalized,created_at,updated_at,archived_at,archive_reason)
                               SELECT id,content,normalized,created_at,updated_at,?,'aged_standalone_filler'
                               FROM memories WHERE id=?""".trimIndent(),
                            arrayOf<Any>(nowMillis, id)
                        )
                        if (db.delete("memories", "id=? AND EXISTS (SELECT 1 FROM archived_memories WHERE archived_memories.id=?)", arrayOf(id, id)) > 0) {
                            archived++
                        }
                    }
                    db.setTransactionSuccessful()
                    archived
                } finally {
                    db.endTransaction()
                }
            }
        }



    fun all(): List<Memory> = synchronized(lock) {
        val result = mutableListOf<Memory>()
        open().use { db ->
            db.rawQuery("SELECT id,content,created_at,updated_at FROM memories ORDER BY updated_at ASC", null).use { c ->
                while (c.moveToNext()) result += Memory(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3))
            }
        }
        result
    }

    /** Active plus archived memories, so recall/search can still find archived records. */
    fun allItems(): List<String> = synchronized(lock) {
        val result = mutableListOf<String>()
        open().use { db ->
            db.rawQuery(
                """SELECT content FROM (
                       SELECT content,created_at,updated_at FROM memories
                       UNION ALL
                       SELECT content,created_at,updated_at FROM archived_memories
                   ) ORDER BY created_at ASC,updated_at ASC""".trimIndent(),
                null
            ).use { c -> while (c.moveToNext()) result += c.getString(0) }
        }
        result
    }

    /** Restore a previously archived memory by its exact original text. */
    fun restoreArchived(content: String): Boolean = synchronized(lock) {
        val normalized = normalize(content)
        open().use { db ->
            db.beginTransaction()
            try {
                val restored = db.rawQuery(
                    "SELECT id,content,normalized,created_at,updated_at FROM archived_memories WHERE normalized=? LIMIT 1",
                    arrayOf(normalized)
                ).use { c ->
                    if (c.moveToFirst()) Memory(c.getString(0), c.getString(1), c.getLong(3), c.getLong(4)) else null
                } ?: return@synchronized false
                db.execSQL(
                    "INSERT OR IGNORE INTO memories(id,content,normalized,created_at,updated_at) VALUES(?,?,?,?,?)",
                    arrayOf<Any>(restored.id, restored.content, normalized, restored.createdAt, restored.updatedAt)
                )
                val activeExists = db.rawQuery("SELECT 1 FROM memories WHERE normalized=? LIMIT 1", arrayOf(normalized)).use { it.moveToFirst() }
                if (activeExists) db.delete("archived_memories", "normalized=?", arrayOf(normalized))
                db.setTransactionSuccessful()
                activeExists
            } finally { db.endTransaction() }
        }
    }

    /** Number of recoverable archived records. */
    fun archivedCount(): Int = synchronized(lock) {
        open().use { db ->
            db.rawQuery("SELECT COUNT(*) FROM archived_memories", null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
        }
    }

    fun profileName(): String? = synchronized(lock) {
        open().use { db ->
            db.rawQuery("SELECT value FROM memory_meta WHERE key='profile_name'", null).use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }
    }

    fun setProfileName(name: String): Boolean = synchronized(lock) {
        val safe = name.trim().takeIf { it.length in 2..60 } ?: return@synchronized false
        open().use { db ->
            db.execSQL("INSERT OR REPLACE INTO memory_meta(key,value) VALUES('profile_name',?)", arrayOf(safe))
        }
        true
    }

    fun removeProfileName(): Boolean = synchronized(lock) {
        open().use { it.delete("memory_meta", "key='profile_name'", null) > 0 }
    }

    fun upsert(content: String): Boolean = synchronized(lock) {
        val safe = content.trim().takeIf { it.isNotEmpty() && it.length <= 500 } ?: return@synchronized false
        if (!JarvisAdvancedCorePolicy.isMemoryContentAllowed(safe)) return@synchronized false
        val now = System.currentTimeMillis()
        val normalized = normalize(safe)
        open().use { db ->
            db.beginTransaction()
            try {
                val existingId = db.rawQuery("SELECT id FROM memories WHERE normalized=? LIMIT 1", arrayOf(normalized)).use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
                if (existingId == null) {
                    val count = db.rawQuery("SELECT COUNT(*) FROM memories", null).use {
                        if (it.moveToFirst()) it.getInt(0) else 0
                    }
                    // Never evict an older personal fact to make room for a new one.
                    if (count >= MAX_MEMORIES) return@synchronized false
                    db.execSQL("INSERT INTO memories(id,content,normalized,created_at,updated_at) VALUES(?,?,?,?,?)",
                        arrayOf<Any?>(UUID.randomUUID().toString(), safe, normalized, now, now))
                } else {
                    db.execSQL("UPDATE memories SET content=?,updated_at=? WHERE id=?", arrayOf<Any?>(safe, now, existingId))
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        true
    }

    fun replaceExact(oldValue: String, newValue: String): Boolean = synchronized(lock) {
        val safe = newValue.trim().takeIf { it.isNotEmpty() && it.length <= 500 } ?: return@synchronized false
        if (!JarvisAdvancedCorePolicy.isMemoryContentAllowed(safe)) return@synchronized false
        open().use { db ->
            db.beginTransaction()
            try {
                val oldNorm = normalize(oldValue)
                val newNorm = normalize(safe)
                val oldId = db.rawQuery("SELECT id FROM memories WHERE normalized=? LIMIT 1", arrayOf(oldNorm)).use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
                val duplicateId = db.rawQuery("SELECT id FROM memories WHERE normalized=? LIMIT 1", arrayOf(newNorm)).use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
                if (oldId == null) {
                    if (duplicateId == null) {
                        val count = db.rawQuery("SELECT COUNT(*) FROM memories", null).use {
                            if (it.moveToFirst()) it.getInt(0) else 0
                        }
                        if (count >= MAX_MEMORIES) return@synchronized false
                        db.execSQL("INSERT INTO memories(id,content,normalized,created_at,updated_at) VALUES(?,?,?,?,?)",
                            arrayOf<Any?>(UUID.randomUUID().toString(), safe, newNorm, System.currentTimeMillis(), System.currentTimeMillis()))
                    }
                } else if (duplicateId != null && duplicateId != oldId) {
                    db.delete("memories", "id=?", arrayOf(oldId))
                } else {
                    db.execSQL("UPDATE memories SET content=?,normalized=?,updated_at=? WHERE id=?",
                        arrayOf<Any?>(safe, newNorm, System.currentTimeMillis(), oldId))
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        true
    }

    fun deleteExact(target: String): Boolean = synchronized(lock) {
        open().use { it.delete("memories", "normalized=?", arrayOf(normalize(target))) > 0 }
    }

    fun deleteContaining(target: String): Boolean = synchronized(lock) {
        val needle = target.trim().lowercase(Locale.ROOT)
        if (needle.isBlank()) return@synchronized false
        open().use { db ->
            val id = db.rawQuery("SELECT id,content FROM memories ORDER BY updated_at DESC", null).use { c ->
                var match: String? = null
                while (c.moveToNext() && match == null) {
                    if (c.getString(1).contains(needle, true)) match = c.getString(0)
                }
                match
            }
            id?.let { db.delete("memories", "id=?", arrayOf(it)) > 0 } ?: false
        }
    }

    fun deleteLast(): Boolean = synchronized(lock) {
        open().use { db ->
            db.rawQuery("SELECT id FROM memories ORDER BY updated_at DESC LIMIT 1", null).use { c ->
                if (c.moveToFirst()) db.delete("memories", "id=?", arrayOf(c.getString(0))) > 0 else false
            }
        }
    }

    fun clearAll() = synchronized(lock) {
        open().use { db ->
            db.beginTransaction()
            try {
                db.delete("memories", null, null)
                db.delete("memory_meta", null, null)
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }

    private fun migrateLegacyPreferences() = synchronized(lock) {
        val prefs = app.getSharedPreferences("chatwork_user_memory", Context.MODE_PRIVATE)
        open().use { db ->
            val done = db.rawQuery("SELECT 1 FROM memory_meta WHERE key='legacy_sharedprefs_migrated_v1'", null).use { it.moveToFirst() }
            if (done) return@synchronized
            db.beginTransaction()
            try {
                val legacy = prefs.getString("items", "").orEmpty().lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                val now = System.currentTimeMillis()
                legacy.forEach { value ->
                    if (value.length <= 500 && JarvisAdvancedCorePolicy.isMemoryContentAllowed(value)) {
                        db.execSQL("INSERT OR IGNORE INTO memories(id,content,normalized,created_at,updated_at) VALUES(?,?,?,?,?)",
                            arrayOf<Any?>(UUID.randomUUID().toString(), value, normalize(value), now, now))
                    }
                }
                prefs.getString("profile_name", null)?.takeIf { it.isNotBlank() }?.let {
                    db.execSQL("INSERT OR IGNORE INTO memory_meta(key,value) VALUES('profile_name',?)", arrayOf(it))
                }
                db.execSQL("INSERT OR REPLACE INTO memory_meta(key,value) VALUES('legacy_sharedprefs_migrated_v1','true')")
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        // Remove the old copies only after the SQLite transaction committed.
        check(prefs.edit().remove("items").remove("last_saved").remove("profile_name").commit()) {
            "SQLite memory migration completed, but legacy preference cleanup failed."
        }
    }

    companion object {
        private const val MAX_MEMORIES = 10_000
    }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private fun open(): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null)
}

internal fun isJarvisMemoryClearlyLowValue(content: String): Boolean {
    val value = content.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
    if (value.isBlank() || value.length > 100) return false

    // Fail closed: personal identifiers, dates, event language, relationships,
    // preferences, projects and any sentence-like content are never cleanup candidates.
    if (Regex("""[0-9]""").containsMatchIn(value)) return false
    val protectedSignals = listOf(
        "birthday", "happy birthday", "born", "date", "year", "month", "family",
        "wife", "husband", "son", "daughter", "brother", "sister", "friend",
        "prefer", "પસંદ", "મને ગમે", "i like", "i love", "goal", "project",
        "meeting", "appointment", "deadline", "remind", "અમદાવાદ", "ahmedabad",
        "workly", "chatwork", "my name", "my ", "i am", "i'm",
        "i went", "i visited", "i travelled", "today", "tomorrow", "yesterday",
        "मैं", "मेरा", "मेरी", "મારું", "મારી", "હું", "આજે", "કાલે"
    )
    if (protectedSignals.any(value::contains)) return false

    // Exact standalone filler only. No broad semantic or prefix-based deletion.
    val exactJunk = setOf(
        "hello", "hi", "hi jarvis", "hey jarvis", "good morning", "good afternoon",
        "good evening", "good night", "thank you", "thanks", "ok", "okay",
        "yes", "no", "haan", "ha", "nahi", "હા", "ના", "धन्यवाद",
        "who are you", "how are you"
    )
    return value.trimEnd('.', '!', '?', '।').trim() in exactJunk
}
