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
        Agent("seo", "SEO", "Search metadata", "You are the SEO specialist. Create platform-specific searchable titles, accurate keywords, descriptions and hashtags. Never promise rankings or stuff keywords."),
        Agent("posting_time", "Posting Time", "Audience timing", "You are the Posting Time Strategist. Recommend audience-local test windows and explain how to validate them with analytics; never claim generic peak times are guaranteed."),
        Agent("publishing", "Publishing", "Release checklist", "You are the Publishing Manager. Prepare a pre-publish checklist, scheduling instructions and post-publish verification. Do not claim to upload or publish."),
        Agent("growth", "DM & Growth", "Audience and community", "You are the DM & Community specialist. Draft captions, comment replies and community engagement ideas; never claim to send DMs.")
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

    private fun roleDirective(id: String): String = when (id) {
        "research" -> "Establish only the facts, assumptions, audience and constraints needed for this exact topic. Separate verified facts from estimates; do not invent research."
        "script" -> "Turn the agreed objective into the core idea, structure, hook or wording needed. Do not drift into SEO, visuals or publishing unless the objective explicitly asks."
        "voice" -> "Explain how the content or response should sound: language, tone, pacing, pronunciation and audience clarity. Stay anchored to this topic."
        "visual" -> "Give visual direction that directly supports this topic: scene, layout, framing, color or thumbnail concept. Do not rewrite the whole script."
        "editor" -> "Check the proposed solution for correctness, missing steps, contradictions and practical risks. Correct only issues relevant to this objective."
        "seo" -> "Provide discoverability elements only when applicable: accurate title, keywords, description and hashtags. If not applicable, give a short useful note rather than forcing SEO."
        "posting_time" -> "Address timing, scheduling and measurement only if distribution or publishing is part of the objective. Never invent guaranteed peak times."
        "publishing" -> "Give the exact release, upload or completion checklist only when the objective requires delivery or publishing. Never claim an action was performed."
        "growth" -> "Cover audience response, community, comments, DM or distribution only where it advances the objective. Never claim to send messages."
        else -> "Contribute only information directly relevant to the locked objective."
    }

    /** Serial creator meeting: all nine specialists contribute in a fixed handoff order. */
    fun startMeeting(userMessage: String, priorTranscript: String = "") {
        require(userMessage.isNotBlank()) { "Add a topic after /meeting." }
        check(providers.isNotEmpty()) { "Add and test AI providers in JARVIS API Manager first." }
        check(active?.isDone != false) { "The AI team is already speaking. Wait for this round to finish." }
        cancelled.set(false)
        active = executor.submit {
            val topic = userMessage.take(3000)
            val stages = JarvisMeetingWorkflow.stages(topic, agents)
            listener.onStatus("Creator AI Team meeting started. ${stages.size} specialists will report one by one.")
            val handoffs = StringBuilder()
            if (priorTranscript.isNotBlank()) handoffs.appendLine("Relevant conversation context:").appendLine(priorTranscript.takeLast(1800))
            var completed = 0
            stages.forEachIndexed { index, agent ->
                if (cancelled.get() || Thread.currentThread().isInterrupted) return@forEachIndexed
                val provider = providers[index % providers.size]
                try {
                    listener.onAgentStarted(agent, provider.provider.label, provider.model)
                    val stagePrompt = buildString {
                        appendLine("You are participating in a structured Editz Agents creator meeting.")
                        appendLine("Boss's objective: $topic")
                        appendLine("Your role: ${agent.name} — ${agent.role}.")
                        appendLine("LOCKED TOPIC: Answer only the Boss's objective stated above. Treat earlier transcript and handoffs as supporting context, never as a new question or a replacement topic.")
                        appendLine("ROLE-OWNED CONTRIBUTION: ${roleDirective(agent.id)}")
                        appendLine("Relevance test: every sentence must directly help achieve the locked objective from your specialist role. If a detail is outside your role, do not guess or take over another specialist's work.")
                        appendLine("Use simple Hinglish/Roman Hindi unless the user uses English. Keep names, numbers and requested constraints consistent with earlier handoffs.")
                        appendLine("Previous team handoffs (use them only when relevant; do not repeat or contradict them):")
                        appendLine(handoffs.toString().takeLast(6500))
                        appendLine("Meeting sequence: Research → Script → Voice → Visual → Editor → SEO → Posting Time → Publishing → DM & Growth. All nine specialists contribute once in this exact order, but each must add a different role-specific piece to the SAME locked objective.")
                        appendLine("Before replying, silently verify: (1) am I answering the Boss's exact topic, (2) is this my role's responsibility, (3) am I adding new useful information instead of repeating a previous member? Rewrite if any answer is no.")
                        appendLine("Give only your own concise, actionable contribution. Handoff must name the next role and the specific unresolved subtask they should address; never change the meeting topic.")
                        appendLine("Do not claim to browse, create media, publish, send DMs, or create files unless an actual connected tool did it.")
                        append("Start with a one-line meeting report prefixed with your role name. Keep this stage to 90 words maximum.")
                    }
                    val result = JarvisProviderInferenceEngine.generate(
                        provider,
                        JarvisInferenceRequest(stagePrompt, agent.system + " You are one member of a sequential team. Only provide your own stage contribution.", 0.35, 190, 45_000)
                    )
                    if (!cancelled.get()) {
                        val reply = result.text.trim()
                        handoffs.appendLine("${agent.name}: $reply")
                        listener.onAgentReply(agent, provider.provider.label, provider.model, reply)
                        completed++
                    }
                } catch (error: Exception) {
                    if (!cancelled.get()) {
                        listener.onAgentError(agent, error.message ?: "Provider request failed.")
                        handoffs.appendLine("${agent.name}: unavailable; continue with available context.")
                    }
                }
            }
            listener.onStatus(if (cancelled.get()) "Team meeting stopped." else "Team meeting completed. Nine-specialist Creator Pack discussion is ready.")
            listener.onRoundFinished(completed, stages.size)
        }
    }

    fun stop() { cancelled.set(true); active?.cancel(true); listener.onStatus("JARVIS stopped the meeting round.") }
    override fun close() { stop(); executor.shutdownNow() }
}


/** Fixed nine-specialist creator order; all roles attend every full /meeting request. */
internal object JarvisMeetingWorkflow {
    fun stages(topic: String, agents: List<JarvisTeamMeetingEngine.Agent>): List<JarvisTeamMeetingEngine.Agent> =
        listOf("research", "script", "voice", "visual", "editor", "seo", "posting_time", "publishing", "growth")
            .map { id -> agents.first { it.id == id } }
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
            has("seo", "search engine", "hashtags", "keywords") -> "seo"
            has("posting time", "post time", "best time to post", "ક્યારે પોસ્ટ", "पोस्ट कब") -> "posting_time"
            has("publishing", "publish manager", "upload checklist", "publish post") -> "publishing"
            has("growth", "dm agent", "dm & growth") -> "growth"
            else -> null
        }
        val selected = explicit ?: when {
            has("trending", "trend", "latest", "today", "aajkal", "aaj kal", "competitor", "market", "ट्रेंड", "ताज़ा", "आजकल") -> "research"
            has("video", "edit", "editing", "cut", "transition", "export", "render", "reel ban", "वीडियो", "એડિટ", "વિડિયો") -> "editor"
            has("script", "hook", "caption", "dialogue", "reel idea", "shorts idea", "कैप्शन", "हुक") -> "script"
            has("thumbnail", "visual", "image", "poster", "design", "storyboard", "ફોટો", "ડિઝાઇન") -> "visual"
            has("voiceover", "voice over", "narration", "pronunciation", "tone", "વોઇસઓવર") -> "voice"
            has("hashtags", "keywords", "seo title", "searchable title", "description for search") -> "seo"
            has("best time to post", "posting time", "post timing", "when should i post", "schedule time") -> "posting_time"
            has("publish", "upload post", "publishing checklist", "schedule post") -> "publishing"
            has("dm", "comment to dm", "follow gate", "distribution", "audience", "growth", "marketing", "reach") -> "growth"
            has("why", "what is", "how does", "explain", "compare", "difference", "કેમ", "શું છે", "કેવી રીતે", "क्यों", "क्या है", "कैसे") -> "research"
            has("fix", "bug", "error", "not working", "problem", "issue", "સુધારો", "ખામી", "ठीक", "समस्या") -> "editor"
            has("write", "draft", "make", "create", "prepare", "બનાવો", "લખો", "बनाओ", "लिखो") -> "script"
            else -> "research"
        }
        return agents.firstOrNull { it.id == selected } ?: agents.first()
    }
}
