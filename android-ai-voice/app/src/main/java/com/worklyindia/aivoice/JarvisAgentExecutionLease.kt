package com.worklyindia.aivoice

import android.content.Context
import android.provider.Settings
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.UUID

/**
 * Cross-process execution lease for the single foreground phone agent.
 *
 * The lock file serializes every read/modify/write, while lease state itself is
 * stored in a private file. SharedPreferences is deliberately not used here:
 * its per-process cache can be stale even when callers coordinate with a file
 * lock, which can otherwise permit two Android processes to acquire a lease.
 */
object JarvisAgentExecutionLease {
    private const val STATE_FILE = "jarvis-agent-execution.properties"
    private const val LOCK_FILE = "jarvis-agent-execution.lock"
    private const val KEY_TOKEN = "token"
    private const val KEY_OWNER = "owner"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_BOOT_COUNT = "boot_count"
    private val lock = Any()

    class Lease internal constructor(
        private val context: Context,
        private val token: String,
        private val leaseDurationMs: Long
    ) {
        /** Extend only the lease owned by this token and only within the same boot. */
        fun renew(): Boolean = synchronized(lock) {
            withCrossProcessLock(context) {
                val state = readState(context)
                if (state.getProperty(KEY_TOKEN) != token ||
                    state.getProperty(KEY_BOOT_COUNT)?.toIntOrNull() != currentBootCount(context)
                ) return@withCrossProcessLock false
                state.setProperty(KEY_EXPIRES_AT, (System.currentTimeMillis() + leaseDurationMs).toString())
                writeState(context, state)
            }
        }

        fun release() {
            synchronized(lock) {
                withCrossProcessLock(context) {
                    val state = readState(context)
                    if (state.getProperty(KEY_TOKEN) == token) {
                        state.clear()
                        writeState(context, state)
                    }
                }
            }
        }
    }

    /** Pure lease-expiry decision, also used by JVM tests. */
    internal fun isLeaseAvailable(
        existingToken: String?,
        expiresAtMs: Long,
        storedBootCount: Int,
        nowMs: Long,
        currentBootCount: Int
    ): Boolean = existingToken.isNullOrBlank() || expiresAtMs <= nowMs ||
        storedBootCount != currentBootCount

    fun acquire(
        context: Context,
        owner: String,
        leaseDurationMs: Long = 11 * 60 * 1000L
    ): Lease? {
        require(owner.isNotBlank() && owner.length <= 160)
        require(leaseDurationMs in 1_000L..15 * 60 * 1000L)
        synchronized(lock) {
            val app = context.applicationContext
            return withCrossProcessLock(app) {
                val state = readState(app)
                val now = System.currentTimeMillis()
                val bootCount = currentBootCount(app)
                if (!isLeaseAvailable(
                        state.getProperty(KEY_TOKEN),
                        state.getProperty(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L,
                        state.getProperty(KEY_BOOT_COUNT)?.toIntOrNull() ?: -1,
                        now,
                        bootCount
                    )
                ) return@withCrossProcessLock null

                val token = UUID.randomUUID().toString()
                state.setProperty(KEY_TOKEN, token)
                state.setProperty(KEY_OWNER, owner.take(160))
                state.setProperty(KEY_EXPIRES_AT, (now + leaseDurationMs).toString())
                state.setProperty(KEY_BOOT_COUNT, bootCount.toString())
                if (writeState(app, state)) Lease(app, token, leaseDurationMs) else null
            }
        }
    }

    /** All state reads and writes occur while holding the same OS-level file lock. */
    private fun <T> withCrossProcessLock(context: Context, block: () -> T): T {
        val lockFile = File(context.filesDir, LOCK_FILE)
        RandomAccessFile(lockFile, "rw").use { file ->
            file.channel.lock().use { return block() }
        }
    }

    private fun readState(context: Context): Properties {
        val properties = Properties()
        val stateFile = File(context.filesDir, STATE_FILE)
        if (stateFile.isFile) {
            stateFile.inputStream().buffered().use(properties::load)
        }
        return properties
    }

    /** Write to a sibling temp file, then atomically replace the visible lease state. */
    private fun writeState(context: Context, properties: Properties): Boolean = runCatching {
        val stateFile = File(context.filesDir, STATE_FILE)
        val temporary = File(context.filesDir, "$STATE_FILE.${UUID.randomUUID()}.tmp")
        try {
            temporary.outputStream().buffered().use { output ->
                properties.store(output, "JARVIS execution lease")
            }
            try {
                Files.move(
                    temporary.toPath(),
                    stateFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                Files.move(
                    temporary.toPath(),
                    stateFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }.getOrDefault(false)

    private fun currentBootCount(context: Context): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)
}
