package com.worklyindia.aivoice

import android.content.Context
import android.os.PowerManager
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Central failure classifier and conservative recovery policy.
 * It repairs reclaimable runtime state, but never replays an uncertain phone
 * action, resends a message, or repeats a non-idempotent external write.
 */
object JarvisSelfHealing {
    enum class Kind {
        MEMORY_PRESSURE, THERMAL_PRESSURE, AUTHENTICATION, QUOTA,
        NETWORK_TRANSIENT, PERMISSION, APP_UNAVAILABLE, INVALID_RESPONSE,
        ACTION_UNVERIFIED, INTERRUPTED, UNKNOWN
    }

    data class Recovery(val kind: Kind, val shouldPause: Boolean, val userMessage: String)

    fun recover(context: Context, failure: Throwable, module: String): Recovery {
        val detail = causalText(failure)
        val kind = when {
            failure is OutOfMemoryError || detail.contains("outofmemory") ||
                detail.contains("failed to allocate") -> Kind.MEMORY_PRESSURE
            detail.contains("thermal") || detail.contains("overheat") -> Kind.THERMAL_PRESSURE
            detail.contains("401") || detail.contains("403") || detail.contains("unauthorized") ||
                detail.contains("invalid api key") || detail.contains("authentication") -> Kind.AUTHENTICATION
            detail.contains("429") || detail.contains("quota") || detail.contains("rate limit") -> Kind.QUOTA
            detail.contains("permission denied") || detail.contains("securityexception") -> Kind.PERMISSION
            detail.contains("activitynotfound") || detail.contains("app not found") ||
                detail.contains("does not provide a launch") -> Kind.APP_UNAVAILABLE
            failure is IOException || failure is SocketTimeoutException ||
                detail.contains("timeout") || detail.contains("connection reset") ||
                detail.contains("temporarily unavailable") -> Kind.NETWORK_TRANSIENT
            detail.contains("json") || detail.contains("schema") ||
                detail.contains("malformed") || detail.contains("parse") -> Kind.INVALID_RESPONSE
            detail.contains("interrupted") || Thread.currentThread().isInterrupted -> Kind.INTERRUPTED
            detail.contains("not verified") || detail.contains("verification failed") -> Kind.ACTION_UNVERIFIED
            else -> Kind.UNKNOWN
        }

        when (kind) {
            Kind.MEMORY_PRESSURE -> {
                runCatching { JarvisSemanticRuntime.close() }
                runCatching { OfflineAiEngine().unload() }
            }
            Kind.THERMAL_PRESSURE -> {
                runCatching { JarvisSemanticRuntime.close() }
                // Do not forcibly unload a model while native generation is in progress.
            }
            else -> Unit
        }
        runCatching { JarvisErrorReporter.report(context, failure, module) }

        val message = when (kind) {
            Kind.MEMORY_PRESSURE -> "JARVIS ne memory pressure detect kiya. Semantic aur local model resources release kar diye; task pause hai. RAM free hone ke baad current screen check karke resume karein."
            Kind.THERMAL_PRESSURE -> "Phone garam hai. Heavy inference pause hai; device cool hone ke baad resume karein."
            Kind.AUTHENTICATION -> "AI/MCP authentication failed. Koi uncertain phone action repeat nahi kiya. API key ya OAuth sign-in check karein."
            Kind.QUOTA -> "AI provider quota/rate limit reached. Task progress saved hai; quota reset ya alternate provider ke baad resume karein."
            Kind.NETWORK_TRANSIENT -> "Network/provider connection failed after recovery attempts. Task safely paused hai; connection restore hone par resume karein."
            Kind.PERMISSION -> "Android permission required or denied. Settings mein required permission manually grant karke resume karein."
            Kind.APP_UNAVAILABLE -> "Requested app/action available nahi mila. Installed app aur correct target check karein; task paused hai."
            Kind.INVALID_RESPONSE -> "AI/MCP response invalid tha. Unsafe action execute nahi hua; task checkpoint saved hai."
            Kind.ACTION_UNVERIFIED -> "Action ka result independently verify nahi hua. Duplicate action se bachne ke liye JARVIS paused hai; screen check karein."
            Kind.INTERRUPTED -> "Task interruption detected. Current step unverified hai; resume se pehle current screen reconcile hogi."
            Kind.UNKNOWN -> "Unexpected JARVIS error. Task progress saved hai aur automatic side-effect retry nahi kiya."
        }
        return Recovery(kind, shouldPause = true, userMessage = message)
    }

    private fun causalText(failure: Throwable): String {
        val parts = ArrayList<String>()
        var current: Throwable? = failure
        var depth = 0
        while (current != null && depth++ < 8) {
            parts += current.javaClass.simpleName
            parts += current.message.orEmpty()
            current = current.cause
        }
        return parts.joinToString(" ").lowercase()
    }
}
