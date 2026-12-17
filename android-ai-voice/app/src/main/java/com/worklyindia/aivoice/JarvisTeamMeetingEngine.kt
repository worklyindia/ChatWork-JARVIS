package com.worklyindia.aivoice

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Locale

/** Serializes independent configured AI providers into non-overlapping meeting turns. */
class JarvisTeamMeetingEngine(
    private val context: Context,
    private val providers: List<JarvisApiStore.Entry>,
    private val voiceGender: String,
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
        Agent("research", "Research", "Verifies facts, sources, trends, competitors, audience and data", "You are the Research specialist. Give concise factual context, flag uncertainty, and never invent sources."),
        Agent("script", "Script", "Creates concepts, hooks, outlines, dialogue, scripts and calls to action", "You are the Script specialist. Offer clear ideas and practical wording without repeating others."),
        Agent("voice", "Voice", "Handles narration, voice-over, language, tone, pronunciation and pacing", "You are the Voice specialist. Assess clarity, tone, audience understanding and spoken delivery."),
        Agent("visual", "Visual", "Plans storyboards, scenes, graphics, images, B-roll, thumbnails and branding", "You are the Visual specialist. Suggest concrete visual concepts that support the goal."),
        Agent("editor", "Editor", "Handles cuts, transitions, captions, audio sync, polish and final quality checks", "You are the Editor specialist. Identify gaps, challenge assumptions and suggest precise improvements."),
        Agent("seo", "SEO", "Creates searchable titles, keywords, descriptions, hashtags and metadata", "You are the SEO specialist. Create platform-specific searchable titles, accurate keywords, descriptions and hashtags. Never promise rankings or stuff keywords."),
        Agent("posting_time", "Posting Time", "Uses audience activity and analytics to recommend IST posting schedules and test windows", "You are the Posting Time Strategist. Recommend audience-local test windows and explain how to validate them with analytics; never claim generic peak times are guaranteed."),
        Agent("publishing", "Publishing", "Checks upload, metadata, visibility, scheduling and live URL after publishing", "You are the Publishing specialist. Prepare a pre-publish checklist, scheduling instructions and post-publish verification. Do not claim to upload or publish."),
        Agent("growth", "DM & Growth", "Handles comments, DMs, community replies, engagement, follow-ups and audience growth", "You are the DM & Community specialist. Draft captions, comment replies and community engagement ideas; never claim to send DMs.")
    )
    fun startRound(userMessage: String, priorTranscript: String = "") {
        require(userMessage.isNotBlank()) { "Speak or enter a meeting topic first." }
        check(providers.isNotEmpty()) { "Add and test AI providers in JARVIS API Manager first." }
        check(active?.isDone != false) { "The AI team is already speaking. Wait for this round to finish." }
        cancelled.set(false)
        active = executor.submit {
            val greeting = JarvisMeetingAgentRouter.greetingReply(userMessage)
            val savedContext = JarvisMeetingHistoryContext.relevant(userMessage, priorTranscript)
            val manager = Agent(
                "manager",
                "Manager",
                "Coordinates the 9 specialists, assigns work, controls speaking order, tracks dependencies and progress, resolves conflicts, and gives the final reviewed summary",
                "You are the JARVIS team Manager. Speak only about team coordination, assigning work, priorities, progress, deadlines, planning and meeting workflow. For specialist subject matter, stay silent and let the correct specialist answer."
            )
            val rosterReply = JarvisMeetingAgentRouter.rosterReply(userMessage)
            val addressedRole = JarvisMeetingAgentRouter.explicitlyAddressedRole(userMessage)
            var selectedId = when {
                greeting != null -> "host"
                rosterReply != null -> "manager"
                addressedRole != null -> addressedRole
                else -> ""
            }
            val managerProvider = providers.first()
            if (greeting == null && rosterReply == null && addressedRole == null && !cancelled.get()) {
                listener.onStatus("Manager is reviewing the request against all nine specialist roles.")
                val roleMap = agents.joinToString("\n") { "- ${it.id}: ${it.role}" } +
                    "\n- manager: team coordination, task assignment, priorities, progress, deadlines and workflow"
                val routingPrompt = buildString {
                    appendLine("You are the JARVIS Manager and routing coordinator.")
                    appendLine("Privately evaluate the user's current request against EVERY role below. Do not answer the user and do not generate a team reply.")
                    appendLine("Available roles:\n$roleMap")
                    appendLine("Choose exactly ONE role ID. Choose manager only when the user asks about team coordination, task ownership, planning, priorities, progress, deadlines or meeting workflow. Otherwise choose the single specialist who owns the actual task. If two separate deliverables are explicitly requested, choose the primary role for this single-turn reply; /meeting is used for multi-role collaboration.")
                    appendLine("Use prior conversation only to resolve references and likely Hindi/Gujarati/Hinglish speech-to-text errors. Do not select a role merely because its name is mentioned.")
                    appendLine("Current user message: ${userMessage.take(3000)}")
                    if (savedContext.isNotBlank()) appendLine("Relevant saved meeting history from this device:\n$savedContext")
                    append("Return ONLY one exact ID from: manager, research, script, voice, visual, editor, seo, posting_time, publishing, growth.")
                }
                selectedId = runCatching {
                    JarvisApiStore.generateWithFallback(
                        context, routingPrompt,
                        manager.system + " You are a silent intent classifier. Never write the user-facing answer.",
                        0.0, 24, 25_000
                    ).second.text.trim().lowercase(Locale.ROOT)
                        .let { raw -> Regex("\\b(manager|research|script|voice|visual|editor|seo|posting_time|publishing|growth)\\b").find(raw)?.groupValues?.get(1) ?: "" }
                }.getOrDefault("")
                if (selectedId !in (agents.map { it.id } + "manager")) {
                    selectedId = JarvisMeetingAgentRouter.selectRelevantIds(userMessage).firstOrNull()
                        ?: JarvisMeetingAgentRouter.select(userMessage, agents).id
                }
            }
            val agent = when {
                greeting != null -> Agent("host", "Host", "Meeting greeting", "Welcome the user and invite the topic.")
                selectedId == "manager" -> manager
                else -> agents.firstOrNull { it.id == selectedId }
                    ?: JarvisMeetingAgentRouter.select(userMessage, agents)
            }
            val provider = if (agent.id == "manager" || agent.id == "host") managerProvider else {
                val agentIndex = agents.indexOfFirst { it.id == agent.id }.coerceAtLeast(0)
                providers[agentIndex % providers.size]
            }
            listener.onStatus(
                when {
                    greeting != null -> "JARVIS Host is welcoming the team."
                    agent.id == "manager" -> "Manager selected: team coordination is the topic."
                    else -> "Manager reviewed all nine roles. Selected speaker: ${agent.name}; other specialists stay silent."
                }
            )
            var completed = 0
            if (!cancelled.get() && !Thread.currentThread().isInterrupted) {
                try {
                    if (greeting != null) {
                        val host = Agent("host", "Host", "Meeting greeting", "Welcome the user.")
                        listener.onAgentStarted(host, provider.provider.label, provider.model)
                        listener.onAgentReply(host, provider.provider.label, provider.model, greeting)
                        completed = 1
                    } else if (agent.id == "manager" && rosterReply != null) {
                        listener.onAgentStarted(agent, provider.provider.label, provider.model)
                        listener.onAgentReply(agent, provider.provider.label, provider.model, rosterReply)
                        completed = 1
                    } else {
                        val prompt = buildString {
                            appendLine("User's current message (answer this message only):")
                            appendLine(userMessage.take(3000))
                            appendLine("Earlier transcript is context only. Do not answer old messages or speak for another specialist.")
                            if (savedContext.isNotBlank()) appendLine("Relevant saved meeting history:\n$savedContext")
                            if (agent.id == "manager") {
                                appendLine("You are speaking because this request is specifically about team coordination.")
                                appendLine("Own only coordination: identify the responsible specialist(s), divide tasks, set priorities, dependencies, deadlines or next steps. Do not perform their specialist deliverables.")
                            } else {
                                appendLine("Manager has selected you as the single owner of this specialist task after reviewing all nine roles.")
                                appendLine("Stay strictly inside your specialist responsibility. Do not take over another role's work.")
                                appendLine("Identity and ownership: You are ${agent.name}. If Boss asks who handles your work, answer in first person using your own role name and responsibility. Example: \"Boss, main Editor hoon. Video editing main karta hoon.\" Each specialist must say their own role, never claim another member's work.")
                            appendLine("Accuracy rule: never invent facts, statistics, sources, quotes, names, deadlines or completed actions. Separate verified information from assumptions. If the current answer depends on live or missing evidence, say it is not verified and state exactly what must be checked. Do not present guesses as facts.")
                            }
                            append("Reply once, directly to the current user message, maximum 100 words. Understand intent from current wording, prior context, Hindi/Gujarati/Hinglish and likely speech-to-text errors. Do not ask what the user wants when a reasonable interpretation is available. Make low-risk assumptions and deliver a result first. Ask at most ONE short question only if an essential fact prevents a useful/correct result. Output only natural spoken sentences: no standalone role/speaker label, markdown, asterisks or decorative symbols. You may naturally identify yourself by your own role in first person when relevant.")
                        }
                        val (actualProvider, result) = JarvisApiStore.generateWithFallback(
                            context, prompt,
                            agent.system + " You are the sole user-facing speaker for this turn. No other agent will reply. " +
                                if (voiceGender == "male" || voiceGender == "boy")
                                    "When speaking Hindi or Gujarati, use masculine first-person self-reference and grammatically masculine verb forms, for example Hindi: main aapka kaam kar raha hoon; Gujarati: hu tamaru kaam kari rahyo chhu. Never use feminine forms for yourself."
                                else
                                    "When speaking Hindi or Gujarati, use feminine first-person self-reference and grammatically feminine verb forms, for example Hindi: main aapka kaam kar rahi hoon; Gujarati: hu tamaru kaam kari rahi chhu. Never use masculine forms for yourself.",
                            0.25, 150, 45_000
                        )
                        listener.onAgentStarted(agent, actualProvider.provider.label, actualProvider.model)
                        if (!cancelled.get()) {
                            val reply = JarvisTeamReplyFormatter.clean(result.text)
                            if (reply.isNotBlank()) {
                                listener.onAgentReply(agent, actualProvider.provider.label, actualProvider.model, reply)
                                completed = 1
                            }
                        }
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
        "manager" -> "Coordinate the team only: assign the correct specialist, sequence dependencies, set priorities and deadlines, and explain progress or next steps. Do not perform any specialist deliverable."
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
            val savedContext = JarvisMeetingHistoryContext.relevant(topic, priorTranscript)
            val greeting = JarvisMeetingAgentRouter.greetingReply(topic)
            if (greeting != null) {
                val host = Agent("host", "Host", "Meeting coordinator", "You are the JARVIS meeting host.")
                val provider = providers.first()
                listener.onStatus("JARVIS Host is welcoming the team.")
                listener.onAgentStarted(host, provider.provider.label, provider.model)
                if (!cancelled.get()) listener.onAgentReply(host, provider.provider.label, provider.model, greeting)
                listener.onStatus("Host is ready. Waiting for the meeting topic.")
                listener.onRoundFinished(if (cancelled.get()) 0 else 1, 1)
                return@submit
            }
            val manager = Agent(
                "manager", "Manager", "Team coordination, task assignment, priorities and progress",
                "You are the JARVIS team Manager. Speak only about team coordination, task assignment, priorities, progress, deadlines, planning and meeting workflow. Do not perform specialist work."
            )
            val managerProvider = providers.first()
            listener.onStatus("Manager is reviewing the topic against all nine specialist responsibilities.")
            val roleMap = agents.joinToString("\\n") { "- ${it.id}: ${it.role}" } +
                "\\n- manager: coordination, task ownership, priorities, deadlines, progress and workflow"
            val managerReviewPrompt = buildString {
                appendLine("You are the JARVIS Manager. Evaluate the topic against all nine specialist roles before assigning work.")
                appendLine("Roles:\\n$roleMap")
                appendLine("Select only roles with a real deliverable in this topic. Return one or more exact role IDs separated by commas. Select manager ONLY if the topic is about coordination, task assignment, planning, priorities, progress, deadlines or meeting workflow; do not select manager for specialist subject questions.")
                appendLine("Topic: $topic")
                if (savedContext.isNotBlank()) appendLine("Relevant saved meeting history from this device:\n$savedContext")
                append("Return only IDs from: manager, research, script, voice, visual, editor, seo, posting_time, publishing, growth.")
            }
            val rosterReply = JarvisMeetingAgentRouter.rosterReply(topic)
            val addressedRole = JarvisMeetingAgentRouter.explicitlyAddressedRole(topic)
            val reviewedIds = when {
                rosterReply != null -> listOf("manager")
                addressedRole != null -> listOf(addressedRole)
                else -> runCatching {
                    val raw = JarvisApiStore.generateWithFallback(
                        context, managerReviewPrompt,
                        manager.system + " You are a silent task router, not a speaker.",
                        0.0, 48, 25_000
                    ).second.text.trim().lowercase(Locale.ROOT)
                    val allowed = setOf("manager", "research", "script", "voice", "visual", "editor", "seo", "posting_time", "publishing", "growth")
                    val ids = raw.split(",").map { it.trim() }
                    if (ids.isNotEmpty() && ids.all { it in allowed }) ids.distinct() else emptyList()
                }.getOrDefault(emptyList())
            }
            val stages = when {
                reviewedIds.contains("manager") -> listOf(manager)
                reviewedIds.any { id -> agents.any { it.id == id } } ->
                    agents.filter { it.id in reviewedIds }
                else -> JarvisMeetingWorkflow.stages(topic, agents)
            }
            if (stages.isEmpty()) {
                val host = Agent("host", "Host", "Meeting coordinator", "You are the JARVIS meeting host.")
                val provider = providers.first()
                listener.onStatus("No specialist matched confidently; Host is asking for clarification.")
                listener.onAgentStarted(host, provider.provider.label, provider.model)
                if (!cancelled.get()) listener.onAgentReply(host, provider.provider.label, provider.model, "Boss, topic clear nahi hua. Aap thoda specific bataiye, kis kaam par discussion chahiye?")
                listener.onRoundFinished(if (cancelled.get()) 0 else 1, 1)
                return@submit
            }
            listener.onStatus("JARVIS selected ${stages.size} role-relevant specialist(s). Unrelated members will stay silent.")
            val handoffs = StringBuilder()
            if (savedContext.isNotBlank()) handoffs.appendLine("Relevant saved meeting history:").appendLine(savedContext)
            var completed = 0
            stages.forEachIndexed { index, agent ->
                if (cancelled.get() || Thread.currentThread().isInterrupted) return@forEachIndexed
                val provider = providers[index % providers.size]
                try {
                    listener.onAgentStarted(agent, provider.provider.label, provider.model)
                    if (agent.id == "manager" && rosterReply != null) {
                        listener.onAgentReply(agent, provider.provider.label, provider.model, rosterReply)
                        handoffs.appendLine("Manager: $rosterReply")
                        completed++
                        return@forEachIndexed
                    }
                    val stagePrompt = buildString {
                        appendLine("You are participating in a structured ChatWork JARVIS team meeting.")
                        appendLine("Boss's objective: $topic")
                        appendLine("Your role: ${agent.name} — ${agent.role}.")
                        appendLine("Speak as yourself in first person. If Boss asks who handles this work, identify your own role naturally, e.g. \"Boss, main Editor hoon. Video editing main karta hoon.\" Every specialist must use their own role name and responsibility, never another member's.")
                        appendLine("LOCKED TOPIC: Answer only the Boss's objective stated above. Treat earlier transcript and handoffs as supporting context, never as a new question or a replacement topic.")
                        appendLine("ROLE-OWNED CONTRIBUTION: ${roleDirective(agent.id)}")
                        appendLine("Relevance test: every sentence must directly help achieve the locked objective from your specialist role. If a detail is outside your role, do not guess or take over another specialist's work.")
                        appendLine("Use simple Hinglish/Roman Hindi unless the user uses English. Keep names, numbers and requested constraints consistent with earlier handoffs.")
                        appendLine("Accuracy rule: never invent facts, statistics, sources, quotes, names, deadlines or completed actions. Separate verified information from assumptions. If a claim depends on live or missing evidence, label it unverified and say what must be checked. Do not present guesses as facts.")
                        appendLine("Previous team handoffs (use them only when relevant; do not repeat or contradict them):")
                        appendLine(handoffs.toString().takeLast(6500))
                        appendLine("Only the specialists selected for this objective may contribute. Unselected specialists must remain completely silent. Do not invent work merely to fill a nine-person sequence.")
                        appendLine("Before replying, silently infer the most likely intent from the wording, recent context, language mix and likely speech-to-text errors. Do not interrupt the user with questions for details that can reasonably be assumed. If minor details are missing, choose sensible low-risk defaults and deliver a complete practical answer. Ask at most ONE concise question only if an essential missing fact prevents a useful/correct result; otherwise state the assumption briefly and proceed. Verify that every sentence answers the locked objective, belongs to your specialist role and adds non-duplicate value.")
                        appendLine("Give your own result-first contribution: lead with the answer/recommendation, then exact actionable steps or a usable example. Avoid generic commentary, repeated summaries and unnecessary questions. Mention or hand off to another role only when the objective contains a real task for that role; never change the meeting topic.")
                        appendLine("Do not claim to browse, create media, publish, send DMs, or create files unless an actual connected tool did it.")
                        append("Write only your own natural spoken answer, maximum 90 words. Do not include your role name, speaker label, 'Team reply', markdown, asterisks, bold markers, or decorative symbols. The app displays the speaker name separately.")
                    }
                    val (actualProvider, result) = JarvisApiStore.generateWithFallback(
                        context, stagePrompt,
                        agent.system + " You are one member of a sequential team. Only provide your own stage contribution.",
                        0.35, 190, 45_000
                    )
                    if (!cancelled.get()) {
                        val reply = JarvisTeamReplyFormatter.clean(result.text)
                        if (reply.isBlank()) return@forEachIndexed
                        handoffs.appendLine("${agent.name}: $reply")
                        listener.onAgentReply(agent, actualProvider.provider.label, actualProvider.model, reply)
                        completed++
                    }
                } catch (error: Exception) {
                    if (!cancelled.get()) {
                        listener.onAgentError(agent, error.message ?: "Provider request failed.")
                        handoffs.appendLine("${agent.name}: unavailable; continue with available context.")
                    }
                }
            }
            // For multi-specialist discussions, Manager performs a final silent
            // consistency/accuracy review and speaks only when a concrete issue
            // or unverified claim needs the Host's attention. A directly named
            // specialist remains the sole speaker for that request.
            var managerReviewCompleted = 0
            if (!cancelled.get() && addressedRole == null && rosterReply == null && stages.size > 1 && completed > 0) {
                val reviewPrompt = buildString {
                    appendLine("You are the ChatWork JARVIS Manager performing the final quality review.")
                    appendLine("Locked Host objective: $topic")
                    appendLine("Review only the specialist handoffs below for contradictions, unsupported factual claims, role drift, missing critical steps and unsafe certainty.")
                    appendLine("You cannot browse or independently verify live facts here. Never invent replacement facts or pretend to verify sources. If a claim has no evidence in the handoffs/context, mark it UNVERIFIED and say exactly what source or check is needed.")
                    appendLine("If there is no material issue, return exactly PASS and nothing else.")
                    appendLine("If there is a material issue, return only a concise Manager correction that names the exact issue and the safe next step. Do not repeat the whole meeting.")
                    appendLine("Specialist handoffs:\n$handoffs")
                    if (savedContext.isNotBlank()) appendLine("Earlier context (reference only): " + savedContext)
                }
                val review = runCatching {
                    JarvisApiStore.generateWithFallback(
                        context, reviewPrompt,
                        manager.system + " You are the final silent quality reviewer. Do not create new deliverables.",
                        0.0, 120, 30_000
                    ).second.text.trim()
                }.getOrNull()
                if (!review.isNullOrBlank() && !review.equals("PASS", ignoreCase = true)) {
                    val managerReply = JarvisTeamReplyFormatter.clean(review)
                    if (managerReply.isNotBlank()) {
                        listener.onAgentStarted(manager, managerProvider.provider.label, managerProvider.model)
                        listener.onAgentReply(manager, managerProvider.provider.label, managerProvider.model, managerReply)
                        completed++
                        managerReviewCompleted = 1
                    }
                }
            }
            listener.onStatus(if (cancelled.get()) "Team meeting stopped." else "Role-relevant team discussion completed. Unrelated specialists stayed silent.")
            listener.onRoundFinished(completed, stages.size + managerReviewCompleted)
        }
    }

    fun stop() { cancelled.set(true); active?.cancel(true); listener.onStatus("JARVIS stopped the meeting round.") }
    override fun close() { stop(); executor.shutdownNow() }
}


/**
 * Role-aware workflow: only roles with a clear, relevant task are invited.
 * A generic/unclear request is handled by Research rather than waking all nine members.
 */
internal object JarvisMeetingWorkflow {
    fun stages(topic: String, agents: List<JarvisTeamMeetingEngine.Agent>): List<JarvisTeamMeetingEngine.Agent> {
        // An explicitly named specialist owns the whole turn, even if the topic
        // also contains keywords that would otherwise match other roles.
        JarvisMeetingAgentRouter.explicitlyAddressedRole(topic)?.let { addressedId ->
            return listOfNotNull(agents.firstOrNull { it.id == addressedId })
        }
        val ids = JarvisMeetingAgentRouter.selectRelevantIds(topic)
        val selected = ids.mapNotNull { id -> agents.firstOrNull { it.id == id } }
        // If deterministic topic matching misses a natural-language request, keep the team helpful:
        // Research handles broad/general questions and uses context rather than asking the user to pick a role.
        return selected.ifEmpty { listOfNotNull(agents.firstOrNull { it.id == "research" }) }
    }
}

/**
 * Deterministic intent router with a separate role-name ownership check and topic scoring.
 * If the host names a specialist anywhere in the request, that named specialist owns the reply;
 * every unmentioned specialist stays silent.
 */
internal object JarvisMeetingAgentRouter {
    private val roleOrder = listOf(
        "research", "script", "voice", "visual", "editor",
        "seo", "posting_time", "publishing", "growth"
    )

    private fun normalize(input: String): String {
        var value = input.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s&'-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        // Common speech-to-text spellings and phonetic variants.
        val corrections = mapOf(
            "editer" to "editor", "edit or" to "editor", "editerr" to "editor",
            "scipt" to "script", "scrip" to "script", "skript" to "script",
            "visuel" to "visual", "vizual" to "visual", "thumbnil" to "thumbnail",
            "hash tag" to "hashtag", "key word" to "keyword",
            "postng" to "posting", "publising" to "publishing",
            "vois" to "voice", "voicover" to "voiceover"
        )
        corrections.forEach { (wrong, right) -> value = value.replace(wrong, right) }
        return value
    }

    fun explicitlyAddressedRole(message: String): String? = directAddress(normalize(message))

    fun rosterReply(message: String): String? {
        val text = normalize(message)
        val asksRoster = listOf(
            "team member", "team members", "members kitne", "kitne member", "kitne members",
            "team list", "list team", "team batao", "kaun kya kaam", "kon kya kaam",
            "who does what", "who is responsible", "roles and responsibilities", "team roles",
            "participants kitne", "how many people", "how many members"
        ).any { text.contains(it) }
        if (!asksRoster) return null
        return "Boss, meeting mein 9 Team Members hain. Main aapka Manager hoon aur sabhi 9 members ko coordinate karta hoon. Aap meeting ke Host hain. Research facts, sources aur trends verify karta hai. Script hooks, ideas aur scripts likhta hai. Voice narration, language, tone aur pronunciation sambhalta hai. Visual storyboards, scenes, graphics, images aur thumbnails plan karta hai. Editor cuts, transitions, captions, audio sync aur final edit check karta hai. SEO titles, keywords, descriptions aur hashtags tayyar karta hai. Posting Time audience analytics ke basis par IST schedule recommend karta hai. Publishing upload, metadata, scheduling aur live-post verification checklist sambhalta hai. DM & Growth comments, DMs aur community engagement sambhalta hai. Aap jis member ko naam se bulaoge, sirf wahi jawab dega; baaki members chup rahenge."
    }

    private fun directAddress(text: String): String? {
        val aliases = listOf(
            "posting time" to "posting_time", "dm and growth" to "growth",
            "manager" to "manager",
            "dm & growth" to "growth", "research" to "research",
            "script" to "script", "voice" to "voice", "visual" to "visual",
            "editor" to "editor", "seo" to "seo", "publishing" to "publishing",
            "growth" to "growth"
        )
        for ((label, id) in aliases) {
            val role = Regex.escape(label)
            val atStart = Regex("^(hey |hello |please |boss[ ,:]*)?$role(?:$|[,!:]|\\s+)")
            val explicitlyCalled = Regex("\\b(?:ask|tell|call|suno|bulao|pucho|poochho|talk to|speak to|let|from)\\s+$role\\b")
            val addressedByName = Regex("\\b$role\\s+(?:ko|se|ji|please|suno|batao|bol|bolo|reply|answer)\\b")
            if (atStart.containsMatchIn(text) || explicitlyCalled.containsMatchIn(text) || addressedByName.containsMatchIn(text)) return id
        }
        return null
    }

    private val terms: Map<String, List<String>> = mapOf(
        "research" to listOf(
            "fact", "facts", "evidence", "statistics", "survey", "source", "data", "research karo", "research on", "research about",
            "compare", "comparison", "difference", "trend", "trending", "latest", "competitor",
            "market", "સંશોધન", "તથ્યો", "માહિતી", "રિસર્ચ", "जानकारी", "तथ्य", "रिसर्च", "तुलना", "ट्रेंड"
        ),
        "script" to listOf(
            "script", "story", "storyline", "hook", "dialogue", "reel idea", "shorts idea",
            "write a", "write this", "draft", "caption", "content idea", "script likho",
            "kahani", "dialogue likho", "likh do", "લખી આપ", "કથા", "સ્ક્રિપ્ટ",
            "લખી આપ", "संवाद", "स्क्रिप्ट", "लिखो", "कैप्शन", "कहानी"
        ),
        "voice" to listOf(
            "voiceover", "voice over", "narration", "pronunciation", "speaking style",
            "voice tone", "tone of voice", "pacing", "dub", "audio delivery",
            "અવાજ", "ઉચ્ચાર", "વોઇસઓવર", "आवाज़", "आवाज़", "उच्चारण", "वॉइसओवर"
        ),
        "visual" to listOf(
            "visual", "thumbnail", "image", "picture", "poster", "graphic", "design",
            "color palette", "layout", "frame", "framing", "storyboard", "scene",
            "દ્રશ્ય", "ચિત્ર", "ફોટો", "ડિઝાઇન", "थंबनेल", "तस्वीर", "पोस्टर", "डिजाइन"
        ),
        "editor" to listOf(
            "video edit", "edit video", "editing", "edit this video", "edit", "video ko edit",
            "video editing", "video kaat", "edit kar", "editing kar", "cut", "cutting", "trim",
            "transition", "timeline", "render", "export", "effects", "color grade", "clip",
            "crop", "merge video", "subtitles", "sync audio", "remove background noise",
            "fix the edit", "check script", "review script", "proofread", "quality check", "editing mistakes",
            "એડિટિંગ", "વિડિયો એડિટ", "વિડિયો કાપ", "ટ્રાન્ઝિશન", "એક્સપોર્ટ", "वीडियो एडिट",
            "वीडियो काट", "कट", "ट्रांजिशन", "एडिटिंग", "रेंडर", "एक्सपोर्ट"
        ),
        "seo" to listOf(
            "seo", "hashtag", "hashtags", "keyword", "keywords", "searchable title",
            "meta title", "meta description", "search ranking", "search optimization",
            "કીવર્ડ", "હેશટેગ", "એસઇઓ", "कीवर्ड", "हैशटैग", "एसईओ"
        ),
        "posting_time" to listOf(
            "posting time", "post time", "best time to post", "when should i post",
            "post schedule", "schedule timing", "audience active", "upload timing",
            "video public", "public karun", "public karu", "kab public", "kis time public",
            "video publish", "publish time", "when to publish", "what time to publish",
            "video kab dalu", "video kab upload karu", "kis time upload", "kab upload karun",
            "ક્યારે પોસ્ટ", "પોસ્ટ કરવાનો સમય", "વિડિયો ક્યારે મૂકવો", "કયા સમયે પબ્લિશ",
            "पोस्ट कब", "पोस्ट करने का समय", "किस समय पोस्ट", "वीडियो कब पब्लिक",
            "किस समय पब्लिक", "कब पब्लिश करूं", "वीडियो कब डालूं", "किस समय अपलोड"
        ),
        "publishing" to listOf(
            "publish", "publishing", "upload post", "upload video", "release checklist",
            "publish checklist", "schedule post", "go live", "post is ready to upload",
            "પ્રકાશિત", "અપલોડ કરો", "પબ્લિશ", "अपलोड", "पब्लिश", "प्रकाशित"
        ),
        "growth" to listOf(
            "dm", "direct message", "comment reply", "reply to comments", "community",
            "audience growth", "grow audience", "reach", "engagement", "marketing",
            "followers", "follow up", "પ્રેક્ષક", "વિકાસ", "કોમેન્ટ", "ફોલોઅર્સ",
            "दर्शक", "ग्रोथ", "कमेंट", "फॉलोअर्स", "मार्केटिंग"
        )
    )

    /** Pure greetings are handled by the Host, not routed to a specialist. */
    fun greetingReply(message: String): String? {
        val text = normalize(message)
        val greetings = setOf(
            "hello", "hello everyone", "hello team", "hi", "hi everyone", "hi team",
            "hey", "hey everyone", "hey team", "good morning", "good morning everyone",
            "good morning team", "good afternoon", "good afternoon everyone", "good afternoon team",
            "good evening", "good evening everyone", "good evening team", "namaste", "kem cho"
        )
        if (text !in greetings) return null
        return "Hello Boss! Team ready hai. Bataiye, aaj kya discuss karna hai?"
    }

    fun selectRelevantIds(message: String): List<String> {
        val text = normalize(message)
        if (greetingReply(message) != null) return emptyList()
        val addressed = directAddress(text)
        if (addressed != null) return listOf(addressed)

        val scores = roleOrder.associateWith { id ->
            terms[id].orEmpty().count { term -> text.contains(term) }
        }
        val max = scores.values.maxOrNull() ?: 0
        if (max == 0) return emptyList()

        // Keep multiple members only when the message clearly contains multiple work areas.
        // This prevents a casual role-name mention from waking an unrelated specialist.
        return roleOrder.filter { id ->
            val score = scores[id] ?: 0
            score > 0 && (score == max || score >= 2)
        }.ifEmpty { listOf(roleOrder.first { scores[it] == max }) }
    }

    fun select(message: String, agents: List<JarvisTeamMeetingEngine.Agent>): JarvisTeamMeetingEngine.Agent {
        val id = selectRelevantIds(message).firstOrNull()
        return id?.let { selected -> agents.firstOrNull { it.id == selected } }
            ?: agents.firstOrNull { it.id == "research" }
            ?: JarvisTeamMeetingEngine.Agent("research", "Research", "General problem solving", "Infer intent from context and provide a practical result.")
    }
}


/** Removes model formatting/speaker labels before the text reaches chat and Android TTS. */
internal object JarvisTeamReplyFormatter {
    fun clean(raw: String): String {
        var value = raw.trim()
        value = value.replace(Regex("""(?is)^\s*(?:\*{1,3}\s*)?(?:team\s+reply|assistant\s+reply|reply)\s*\*{0,3}\s*[:：-]?\s*"""), "")
        value = value.replace(Regex("""(?is)^\s*(?:\*{1,3}\s*)?(?:research|script|voice|visual|editor|seo|posting time|publishing|dm ?& ?growth|host)\s*\*{0,3}\s*[:：-]?\s*"""), "")
        value = value.replace(Regex("""\*{1,3}"""), "")
        value = value.replace(Regex("""(?m)^\s{0,3}#{1,6}\s*"""), "")
        value = value.replace(Regex("""(?m)^\s*[-•]\s*"""), "")
        value = value.replace(Regex("""[ \t]+"""), " ")
        value = value.replace(Regex("""\n{3,}"""), "\n\n")
        return value.trim().removeSurrounding("\"").removeSurrounding("'").trim()
    }
}

/**
 * Retrieves older Host questions and team decisions from the complete local transcript.
 * The full transcript stays in SQLite; only relevant history plus recent turns enters prompts.
 */
internal object JarvisMeetingHistoryContext {
    private val stopWords = setOf(
        "the", "and", "for", "with", "that", "this", "what", "when", "where", "how",
        "hai", "hain", "tha", "thi", "the", "aur", "ka", "ki", "ke", "ko", "se",
        "mein", "main", "mujhe", "batao", "karo", "kar", "aaj", "ab", "ye", "vo",
        "kya", "kaise", "kyu", "kyun", "please", "tell", "about", "need", "want"
    )

    fun relevant(topic: String, transcript: String, maxChars: Int = 6000): String {
        if (transcript.isBlank() || maxChars <= 0) return ""
        val keywords = topic.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
        val lines = transcript.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return ""
        val recentCount = minOf(8, lines.size)
        val older = lines.dropLast(recentCount)
        val matches = older.mapIndexedNotNull { index, line ->
            val normalized = line.lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            val score = keywords.count { keyword -> normalized.contains(keyword) }
            if (score > 0) Triple(index, score, line) else null
        }.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.second }.thenByDescending { it.first })
            .take(10)
            .sortedBy { it.first }
            .map { it.third }
        return (matches + lines.takeLast(recentCount))
            .distinct()
            .takeLast(18)
            .joinToString("\n")
            .takeLast(maxChars)
    }
}
