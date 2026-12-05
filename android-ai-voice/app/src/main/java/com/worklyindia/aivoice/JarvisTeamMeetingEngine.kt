package com.worklyindia.aivoice

import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Locale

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
            val agent = JarvisMeetingAgentRouter.select(userMessage, agents)
            val agentIndex = agents.indexOfFirst { it.id == agent.id }.coerceAtLeast(0)
            val provider = providers[agentIndex % providers.size]
            listener.onStatus("JARVIS selected one speaker: ${agent.name}.")
            var completed = 0
            if (!cancelled.get() && !Thread.currentThread().isInterrupted) {
                try {
                    val prompt = buildString {
                        appendLine("User's current message (answer this message only):")
                        appendLine(userMessage.take(3000))
                        appendLine("Earlier transcript is context only. Do not answer old messages or speak for another specialist.")
                        if (priorTranscript.isNotBlank()) appendLine(priorTranscript.takeLast(1800))
                        append("You are the ONLY selected speaker for this turn: ${agent.name}. Reply once, directly to the current user message, maximum 70 words. Do not answer another specialist's topic.")
                    }
                    val result = JarvisProviderInferenceEngine.generate(
                        provider,
                        JarvisInferenceRequest(prompt, agent.system + " You are the sole speaker for this user turn. No other agent will reply.", 0.35, 130, 45_000)
                    )
                    if (!cancelled.get()) {
                        listener.onAgentReply(agent, provider.provider.label, provider.model, result.text.trim())
                        completed = 1
                    }
                } catch (error: Exception) {
                    if (!cancelled.get()) listener.onAgentError(agent, error.message ?: "Provider request failed.")
                }
            }
            listener.onRoundFinished(completed, 1)
        }
    }
    fun stop() { cancelled.set(true); active?.cancel(true); listener.onStatus("JARVIS stopped the meeting round.") }
    override fun close() { stop(); executor.shutdownNow() }
}

/** Deterministic single-speaker routing: one user turn maps to exactly one specialist. */
internal object JarvisMeetingAgentRouter {
    fun select(message: String, agents: List<JarvisTeamMeetingEngine.Agent>): JarvisTeamMeetingEngine.Agent {
        val text = message.lowercase(Locale.ROOT)
        fun has(vararg terms: String) = terms.any { text.contains(it) }
        val explicit = when {
            has("research", "રિસર્ચ", "रिसर्च") -> "research"
            has("script", "સ્ક્રિપ્ટ", "स्क्रिप्ट") -> "script"
            has("voice", "વોઇસ", "आवाज़", "आवाज़") -> "voice"
            has("visual", "thumbnail", "વિઝ્યુઅલ", "विजुअल") -> "visual"
            has("editor", "એડિટર", "एडिटर") -> "editor"
            has("growth", "dm agent", "dm & growth") -> "growth"
            else -> null
        }
        val selected = explicit ?: when {
            has("trending", "trend", "latest", "today", "aajkal", "aaj kal", "competitor", "market", "ट्रेंड", "ताज़ा", "आजकल") -> "research"
            has("video", "edit", "editing", "cut", "transition", "export", "render", "reel ban", "वीडियो", "એડિટ", "વિડિયો") -> "editor"
            has("script", "hook", "caption", "dialogue", "reel idea", "shorts idea", "कैप्शन", "हुक") -> "script"
            has("thumbnail", "visual", "image", "poster", "design", "storyboard", "ફોટો", "ડિઝાઇન") -> "visual"
            has("voiceover", "voice over", "narration", "pronunciation", "tone", "વોઇસઓવર") -> "voice"
            has("dm", "comment to dm", "follow gate", "distribution", "audience", "growth", "marketing", "reach") -> "growth"
            else -> "script"
        }
        return agents.firstOrNull { it.id == selected } ?: agents.first()
    }
}
