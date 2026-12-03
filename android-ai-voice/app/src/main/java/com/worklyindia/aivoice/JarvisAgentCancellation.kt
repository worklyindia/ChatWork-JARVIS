package com.worklyindia.aivoice

/**
 * Cooperative cancellation signal for bounded JARVIS agent execution.
 *
 * Adapters should observe this signal during long-running work where possible;
 * the AgentLoop checks it before dispatch and after adapter calls.
 */
fun interface JarvisAgentCancellation {
    fun isCancellationRequested(): Boolean

    companion object {
        val NEVER = JarvisAgentCancellation { false }
    }
}
