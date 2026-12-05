package com.worklyindia.aivoice

import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/** Serializes independent configured AI providers into non-overlapping meeting turns. */
class JarvisTeamMeetingEngine(
    private val providers: List<JarvisApiStore.Entry>,
    private val listener: Listener
) : AutoCloseable {
    data class Agent(val id: String, val name: String, val role: String, val system: String)
    interface Listener {
        fun onStatus(message: String)
        fun onAgentStarted(agent: Agent, providerLabel: String, model: String)
        fun onAgentReply(agent: Agent, providerLabel: String, model: String, reply: String)
        fun onAgentError(agent: Agent, message: String)
        fun onRoundFinished(completed: Int, total: Int)
    }
    private val executor = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)
    @Volatile private var active: Future<*>? = null
    val agents = listOf(
        Agent("research", "Research", "Facts and evidence", "You are the Research specialist. Give concise factual context, flag uncertainty, and never invent sources."),
        Agent("script", "Script", "Ideas and structure", "You are the Script specialist. Offer clear ideas and practical wording without repeating others."),
        Agent("voice", "Voice", "Delivery and clarity", "You are the Voice specialist. Assess clarity, tone, audience understanding and spoken delivery."),
        Agent("visual", "Visual", "Visual concepts", "You are the Visual specialist. Suggest concrete visual concepts that support the goal."),
        Agent("editor", "Editor", "Quality and risks", "You are the Editor specialist. Identify gaps, challenge assumptions and suggest precise improvements."),
        Agent("growth", "DM & Growth", "Audience and distribution", "You are the DM & Growth specialist. Focus on audience, distribution and measurable next steps.")
    )
    fun startRound(userMessage: String, priorTranscript: String = "") {
        require(userMessage.isNotBlank()) { "Speak or enter a meeting topic first." }
        check(providers.isNotEmpty()) { "Add and test AI providers in JARVIS API Manager first." }
        check(active?.isDone != false) { "The AI team is already speaking. Wait for this round to finish." }
        cancelled.set(false)
        active = executor.submit {
            val available = agents.mapIndexed { index, agent -> agent to providers[index % providers.size] }
            listener.onStatus("JARVIS is moderating " + available.size + " connected AI participant(s).")
            var completed = 0
            for ((agent, provider) in available) {
                if (cancelled.get() || Thread.currentThread().isInterrupted) break
                listener.onAgentStarted(agent, provider.provider.label, provider.model)
                try {
                    val prompt = buildString {
                        appendLine("Meeting topic / user statement:")
                        appendLine(userMessage.take(3000))
                        if (priorTranscript.isNotBlank()) {
                            appendLine()
                            appendLine("Earlier meeting transcript:")
                            appendLine(priorTranscript.takeLast(5000))
                        }
                        appendLine()
                        append("Give one concise spoken turn as " + agent.name + ", maximum 90 words. Address the user naturally. Do not claim to be human or imitate another participant.")
                    }
                    val result = JarvisProviderInferenceEngine.generate(
                        provider,
                        JarvisInferenceRequest(prompt, agent.system + " JARVIS moderates. Speak only in your assigned turn.", 0.55, 180, 45_000)
                    )
                    if (cancelled.get()) break
                    listener.onAgentReply(agent, provider.provider.label, provider.model, result.text.trim())
                    completed++
                } catch (error: Exception) {
                    if (cancelled.get()) break
                    listener.onAgentError(agent, error.message ?: "Provider request failed.")
                }
            }
            listener.onRoundFinished(completed, available.size)
        }
    }
    fun stop() { cancelled.set(true); active?.cancel(true); listener.onStatus("JARVIS stopped the meeting round.") }
    override fun close() { stop(); executor.shutdownNow() }
}