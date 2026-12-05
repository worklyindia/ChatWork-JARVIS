package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** Coordinates specialist teams and records real execution outcomes. */
object JarvisAgentTeamManager {
    data class Team(val id: String, val title: String, val manager: String, val purpose: String)
    data class Task(
        val id: String, val goal: String, val team: String, val manager: String,
        val status: String, val progress: Int, val steps: List<String>,
        val completedSteps: Set<Int>, val report: String, val createdAt: Long, val updatedAt: Long
    )
    private data class Outcome(val status: String, val report: String, val progress: Int = 0, val completed: Set<Int> = emptySet())

    val teams = listOf(
        Team("mobile", "Mobile Control Team", "Mobile Manager", "Android apps, navigation, visible controls and supported phone settings"),
        Team("research", "Research Team", "Research Manager", "Live Google Search research and source-grounded comparisons; requires Gemini API configuration"),
        Team("writing", "Communication Team", "Communication Manager", "Writing, translation, summaries and natural conversation"),
        Team("memory", "Memory Team", "Memory Manager", "User-approved memory and conversation context"),
        Team("schedule", "Planning Team", "Planning Manager", "Reminders, calendar planning and task organization"),
        Team("developer", "Developer Team", "Technical Manager", "Code review, debugging and build diagnostics"),
        Team("general", "General Assistance Team", "Operations Manager", "Cross-team task coordination")
    )

    private const val PREFS = "jarvis_agent_team_manager"
    private const val KEY_TASKS = "tasks"
    private const val MAX_TASKS = 40

    fun teamsFor(goal: String): List<Team> {
        val s = goal.lowercase(Locale.ROOT)
        val selected = mutableListOf<Team>()
        fun add(id: String, words: List<String>) {
            if (words.any { s.contains(it) }) teams.firstOrNull { it.id == id }?.let { if (it !in selected) selected.add(it) }
        }
        add("mobile", listOf("phone", "mobile", "app", "open", "launch", "start", "tap", "scroll", "wifi", "wi-fi", "bluetooth", "screen", "kholo", "khol", "chalao", "फोन", "मोबाइल", "ऐप", "खोल"))
        add("research", listOf("research", "search", "find", "look up", "compare", "source", "latest", "current", "today", "recent", "new update", "as of now", "this week", "news", "weather", "mausam", "abhi ka", "aaj ka", "taaza", "taza", "मौसम", "खबर", "आज का", "आज की", "ताज़ा", "नवीनतम", "वर्तमान", "આજનું", "નવીનતમ", "હાલનું", "google pe", "internet pe", "web search", "khojo", "dhundo", "pata karo", "खोज", "ढूंढ", "तुलना"))
        add("writing", listOf("write", "draft", "translate", "summary", "email", "message", "post", "likh", "banao", "anuvad", "लिख", "अनुवाद", "सारांश"))
        add("memory", listOf("remember", "memory", "yaad rakh", "yaad rakhna", "याद रख"))
        add("schedule", listOf("remind", "reminder", "calendar", "schedule", "alarm", "yaad dilana", "yaad karwana", "याद दिला", "रिमाइंडर", "कैलेंडर", "अलार्म"))
        add("developer", listOf("code", "github", "build", "apk", "bug", "error", "debug", "developer", "fix", "thik karo", "sudhar", "कोड", "बिल्ड", "एरर", "समस्या ठीक"))
        return selected.ifEmpty { listOf(teams.first { it.id == "general" }) }
    }

    fun teamFor(goal: String): Team = teamsFor(goal).first()

    fun createFromVoice(context: Context, spoken: String, config: JarvisSettingsStore.Config): String? {
        val request = spoken.trim()
        val lower = request.lowercase(Locale.ROOT)
        val explicitAgentRequest = lower.startsWith("agent ") || lower.startsWith("agent,") ||
            lower.startsWith("agent team") || lower.startsWith("team ") ||
            lower.startsWith("manager ") || lower.startsWith("jarvis agent")
        // Planning is opt-in. Ordinary conversation and short phone commands
        // must not enter the slow specialist-team workflow.
        val explicitPlanRequest = listOf(
            "plan banao", "plan bana do", "plan bana", "team work", "team ko do",
            "team se karvao", "team se karwao", "agent plan", "kaam ka plan",
            "योजना बनाओ", "प्लान बनाओ"
        ).any { lower.contains(it) }
        // Automatically route freshness-sensitive questions to the Research Team.
        val freshResearchRequest = listOf(
            "latest", "current", "today", "recent", "new update", "as of now", "right now",
            "this week", "abhi ka", "aaj ka", "taaza", "taza",
            "आज का", "आज की", "ताज़ा", "ताजा", "नवीनतम", "वर्तमान",
            "આજનું", "આજના", "નવીનતમ", "હાલનું"
        ).any { lower.contains(it) }
        if (!explicitAgentRequest && !explicitPlanRequest && !freshResearchRequest) return null
        val goal = if (explicitAgentRequest) request.replace(
            Regex("(?i)^(jarvis\\s+)?(agent\\s+team|agent|team|manager)\\s*[:,-]?\\s*"), ""
        ).trim() else request
        if (goal.isBlank()) return "Haan, Agent Team Manager ready hai. Bataiye kaunsa kaam karna hai?"
        val query = goal.lowercase(Locale.ROOT)
        if (listOf("status", "progress", "kitna kaam", "kaam kitna", "kya kar rahe", "kaun kaam", "task report", "team report", "status report", "pending tasks", "task update", "team status", "show tasks", "list tasks", "what are you doing").any { query.contains(it) }) {
            return statusReport(context)
        }
        if (listOf("show teams", "list teams", "team list", "teams batao", "kaun kaun si team").any { query.contains(it) }) {
            return "JARVIS teams: " + teams.joinToString(". ") { "${it.title}, manager ${it.manager}" }
        }
        if (listOf("cancel task", "stop task", "task rok", "kaam rok").any { query.contains(it) }) {
            val active = tasks(context).firstOrNull { it.status in setOf("PLANNING", "IN_PROGRESS", "AWAITING_VERIFICATION", "AWAITING_APPROVAL") }
                ?: return "Abhi koi active Agent task nahi hai."
            updateStatus(context, active.id, "CANCELLED", "Task cancelled by the user's voice command.")
            return "Theek hai. Latest active task cancel kar diya: ${active.goal}"
        }
        return createTask(context, goal, config)
    }

    fun statusReport(context: Context): String {
        val recent = tasks(context).take(6)
        if (recent.isEmpty()) return "Abhi Agent Team Manager mein koi task nahi hai. Aap bol sakte hain, Agent, mera kaam shuru karo."
        val active = recent.count { it.status !in setOf("COMPLETED", "CANCELLED", "FAILED") }
        val lines = recent.take(4).joinToString(". ") { task ->
            val state = when (task.status) {
                "COMPLETED" -> "complete"
                "AWAITING_VERIFICATION" -> "action done, verification pending"
                "NEEDS_USER" -> "aapki input pending"
                "FAILED" -> "failed"
                "CANCELLED" -> "cancelled"
                "IN_PROGRESS", "PLANNING" -> "working"
                else -> task.status.lowercase(Locale.ROOT).replace('_', ' ')
            }
            "${task.team}: ${task.goal.take(100)} — ${state}, ${task.progress}% checklist progress"
        }
        return "Total recent tasks: ${recent.size}. Active tasks: $active. Latest updates: $lines. Detailed report JARVIS Agent Team Manager mein hai."
    }

    /** Shared execution entry point for voice commands and dashboard-created tasks. */
    fun createTask(context: Context, goalText: String, config: JarvisSettingsStore.Config): String {
        val goal = goalText.trim().take(500)
        if (goal.isBlank()) return "Please tell me what work to assign."
        val assigned = teamsFor(goal)
        // Editz Agents-inspired specialist roles are selected as focused review lenses
        // inside the existing JARVIS manager; they do not spawn duplicate runtimes.
        val specialistRoles = JarvisSpecialistProfiles.forGoal(goal)
        val specialistContext = JarvisSpecialistProfiles.promptContext(goal)
        val specialistHandoffContext = JarvisSpecialistSkillHandoff.promptContext(JarvisSpecialistProfiles.forGoal(goal).map { it.id }.toSet())
        val teamLabel = assigned.joinToString(" + ") { it.title }
        val manager = if (assigned.size > 1) "Operations Manager" else assigned.first().manager
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val initial = Task(id, goal, teamLabel, manager, "PLANNING", 0, emptyList(), emptySet(),
            "Manager assigned ${assigned.size} specialist team(s) and ${specialistRoles.size} focused role(s): ${specialistRoles.joinToString { it.title }}. Preparing an execution checklist.", now, now)
        save(context, listOf(initial) + tasks(context))
        return try {
            val localContext = listOf(
                JarvisVoiceMemory.context(context, goal),
                JarvisKnowledgeRetrieval.context(context, goal),
                JarvisPersonalLearning.context(context),
                JarvisSelfImprovement.context(context)
            ).filter { it.isNotBlank() }.joinToString("\n").take(5_000)
            val planPrompt = """
You are JARVIS Operations Manager. Coordinate the named specialist teams:
${assigned.joinToString("\n") { "- ${it.title}: ${it.purpose}" }}
Apply these task-specific specialist review roles (inspired by Editz Agents). They are coordinated lenses, not separate background processes:
${specialistContext}
Native specialist-to-skill handoff contracts (dispatch only through existing allow-listed handlers; never execute arbitrary model-generated code):
${specialistHandoffContext}
Saved JARVIS roles and user-defined rules (follow user rules unless they conflict with mandatory safety/system constraints):
${JarvisRoleRules.promptContext(context)}
Relevant local memory and learning context (include personal memories only when the user's AI-context consent is enabled):
$localContext
Live Android capability and permission snapshot (sampled now; do not assume unavailable capabilities):
${JarvisMobileCapabilitySnapshot.read(context)}
User task: $goal
Run a compact specialist review: each selected role checks only its domain, the Operations Manager resolves conflicts using observed evidence, and the Safety & Verification Reviewer checks risk and completion criteria.
Create at most 3 short, practical, independently checkable steps. Use the same language as the user.
Do not claim anything has been executed. Identify any step needing permission, missing input, live web source or external account.
Return only a numbered checklist, one step per line. No emojis or Markdown decoration.
""".trimIndent()
            // Do not spend an extra cloud request planning an already explicit phone command.
            // MobileActionEngine owns its live-screen action plan and verifies each step itself.
            val directPhoneTask = "mobile" in assigned.map { it.id } && MobileActionEngine.isPhoneActionRequest(goal)
            val steps = if (directPhoneTask) {
                listOf("Execute the user's explicit phone command and verify the visible result")
            } else {
                val draftPlan = JarvisSettingsStore.generateReply(context, planPrompt, config)
                draftPlan.lineSequence()
                    .map { it.trim().replace(Regex("^[0-9]+[.)]\\s*"), "").trim() }
                    .filter { it.isNotBlank() }
                    .take(3)
                    .toList()
            }
            if (steps.isEmpty()) {
                updateStatus(context, id, "NEEDS_REVIEW", "The manager could not prepare a valid reviewed plan. No task action was claimed.")
                return "JARVIS plan review did not return a usable checklist. No work was marked complete; please retry once."
            }
            val planned = initial.copy(status = "IN_PROGRESS", steps = steps,
                report = "Plan prepared and self-reviewed. Non-essential ambiguity will use conservative defaults; only essential blockers will be escalated.", updatedAt = System.currentTimeMillis())
            saveTask(context, planned)
            val outcome = executeSpecialists(context, goal, assigned, config, steps)
            val auditedReport = "Specialist review roles: " + specialistRoles.joinToString { it.title } +
                "\n" + outcome.report
            val updated = planned.copy(status = outcome.status, progress = outcome.progress,
                completedSteps = outcome.completed, report = auditedReport.take(1800), updatedAt = System.currentTimeMillis())
            saveTask(context, updated)
            val statusLine = when (outcome.status) {
                "COMPLETED" -> "Kaam complete ho gaya."
                "AWAITING_VERIFICATION" -> "Action chalaya gaya hai; result verify karna baaki hai."
                "NEEDS_USER" -> "Is kaam ke liye aapki additional information ya permission chahiye."
                "FAILED" -> "Kaam complete nahi ho saka."
                else -> "Task abhi progress mein hai."
            }
            "$statusLine $teamLabel. ${outcome.report.take(500)} Agent Team Manager mein poori report dekh sakte hain."
        } catch (error: Exception) {
            val recovery = JarvisSelfHealing.recover(context, error, "agent_team_manager")
            val message = recovery.userMessage
            updateStatus(context, id, "NEEDS_USER", "Task safely paused for review. $message")
            "Agent Manager ka task safely pause kar diya. $message"
        }
    }

    private fun executeSpecialists(
        context: Context, goal: String, assigned: List<Team>,
        config: JarvisSettingsStore.Config, steps: List<String>
    ): Outcome {
        val ids = assigned.map { it.id }.toSet()
        if ("mobile" in ids) {
            // A direct phone command is already the requested deliverable.
            // Do not create a separate draft and then hand the same task back as unfinished.
            val isDirectPhoneTask = MobileActionEngine.isPhoneActionRequest(goal)
            val draft = if ("writing" in ids && !isDirectPhoneTask) runCatching {
                JarvisSettingsStore.generateReply(context, """
                    You are JARVIS Communication Manager. Prepare the requested message or text for this task: $goal
                    Return only the draft in the user's language. Do not send it or claim it was delivered.
                """.trimIndent(), config)
            }.getOrNull() else null
            val research = if ("research" in ids && !isDirectPhoneTask) {
                runCatching {
                    JarvisSettingsStore.generateResearchReply(context, """
                        You are JARVIS Research Manager. Research this task using live Google Search.
                        Task: $goal
                        Prefer authoritative, current sources. Summarize key findings, distinguish facts from uncertainty, and include the returned source links. Never invent citations.
                    """.trimIndent(), config)
                }.getOrElse { error ->
                    JarvisErrorReporter.report(context, error, "agent_team_research")
                    return Outcome("NEEDS_USER", "Research Team could not complete live search: ${error.message ?: error.javaClass.simpleName}")
                }
            } else null
            val result = MobileActionEngine.execute(context, goal, config)
            val phoneResult = result ?: "Mobile Manager could not identify a supported phone action."
            if (draft != null || research != null) {
                val handoff = listOfNotNull(research?.let { "Research Team: $it" }, draft?.let { "Communication Team draft: $it" }, "Mobile Team: $phoneResult")
                    .joinToString("\n\n")
                return Outcome("NEEDS_USER", "$handoff. Any message, post or external action still needs your explicit confirmation.")
            }
            return if (result == null) {
                Outcome("NEEDS_USER", "Mobile Manager ko supported action nahi mila. Sirf essential blocker ya unclear target par user input chahiye.")
            } else if (JarvisConversationDiagnostics.isVerifiedActionResult(result)) {
                Outcome("COMPLETED", "Mobile Manager ne requested phone task execute karke result verify kiya: $result", 100, steps.indices.toSet())
            } else if (result.startsWith("Done:", true) && !result.contains("couldn't", true) && !result.contains("failed", true)) {
                Outcome("AWAITING_VERIFICATION", "Mobile Manager action successful raha, lekin final screen evidence abhi confirm nahi hua: $result")
            } else Outcome("NEEDS_USER", "Mobile Manager blocker: $result")
        }
        if ("memory" in ids) {
            val result = JarvisVoiceMemory.handle(context, goal)
            return if (result != null) Outcome("COMPLETED", "Memory Manager: $result", 100, steps.indices.toSet())
            else Outcome("NEEDS_USER", "Memory Manager needs a clear instruction such as remember that, show my memories, or forget.")
        }
        if ("schedule" in ids) return createReminder(context, goal, steps)

        val specialistTeams = assigned.filter { it.id in setOf("research", "writing", "developer") }
        val workingTeams = if (specialistTeams.isEmpty()) assigned else specialistTeams
        // One consolidated inference request replaces concurrent specialist calls plus a separate review call.
        // This protects free-tier RPM/TPM quotas and avoids queued requests timing out on-device.
        val research = if ("research" in ids) {
            JarvisSettingsStore.generateResearchReply(context, """
                Research this task using live Google Search. Task: $goal
                Prefer authoritative, current sources. Return concise findings and exact source links returned by search.
                Never invent citations, links, prices or dates.
            """.trimIndent(), config)
        } else null
        val specialistInstructions = workingTeams.joinToString("\n") { team ->
            when (team.id) {
                "developer" -> "- Technical Manager: diagnose accurately; give practical steps and code/configuration drafts when relevant. Never claim repository, build, file or device access unless confirmed."
                "writing" -> "- Communication Manager: produce the requested finished writing deliverable in the user's language and tone. Do not claim it was sent, posted or delivered."
                "research" -> "- Research Manager: use only supplied live research findings, distinguish verified facts from uncertainty, and preserve source links."
                else -> "- " + team.title + ": provide practical, task-specific help."
            }
        }
        val researchHandoff = research?.let { "Verified live research handoff:\n" + it.take(6500) }.orEmpty()
        val specialistContext = JarvisSpecialistProfiles.promptContext(goal)
        val specialistHandoffContext = JarvisSpecialistSkillHandoff.promptContext(JarvisSpecialistProfiles.forGoal(goal).map { it.id }.toSet())
        val localContext = listOf(
            JarvisVoiceMemory.context(context, goal),
            JarvisKnowledgeRetrieval.context(context, goal),
            JarvisPersonalLearning.context(context),
            JarvisSelfImprovement.context(context)
        ).filter { it.isNotBlank() }.joinToString("\n").take(5_000)
        val specialistPrompt = """
            You are JARVIS Operations Manager coordinating these specialist teams:
            $specialistInstructions
            Apply these selected specialist review roles (Editz Agents-inspired) without inventing unavailable tools or independent agent execution:
            $specialistContext
            Native specialist-to-skill handoff contracts (use only existing native handlers; every Android action is dispatched as android.<validated_action_type> by MobileActionEngine and verified before proceeding):
            $specialistHandoffContext
            Original user task: $goal
            Relevant local memory and learning context (personal memories are included only with explicit AI-context consent):
            $localContext
            $researchHandoff
            Use a short meeting-style review: Operations Manager frames the goal; each selected role contributes only its specialist checks; Safety & Verification reviews risks and evidence; Operations Manager resolves conflicts and delivers one consensus result.
            This is a single coordinated inference, not a claim that independent background agents ran.
            Produce one consolidated, useful result in the user's language. Do the actual requested reasoning, not a plan to do it later.
            Keep it concise but complete. State real limitations or required user input. Do not invent completed actions, tool access, citations or verification.
        """.trimIndent()
        val finalOutput = JarvisSettingsStore.generateReply(context, specialistPrompt, config)
        return when {
            "developer" in ids -> Outcome("NEEDS_USER", "Technical Manager report (draft only; repository/build access is not available inside the phone app): $finalOutput")
            "schedule" in ids -> Outcome("NEEDS_USER", "Planning Manager report (no reminder/calendar event was created): $finalOutput")
            "research" in ids -> Outcome("COMPLETED", "Research Manager report (live Google Search grounding used; source links are included where returned): $finalOutput", 100, steps.indices.toSet())
            else -> Outcome("COMPLETED", "Specialist deliverable prepared: $finalOutput", 100, steps.indices.toSet())
        }
    }

    /** Creates an on-device reminder only when the user supplied an unambiguous future time. */
    private fun createReminder(context: Context, goal: String, steps: List<String>): Outcome {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return Outcome("NEEDS_USER", "Planning Manager needs notification permission. Open JARVIS Assistant Tools and allow notifications, then ask again.")
        }
        val timeMatch = Regex("(?i)\\b(1[0-2]|0?[1-9])(?::([0-5][0-9]))?\\s*(am|pm)\\b").find(goal)
            ?: return Outcome("NEEDS_USER", "Planning Manager needs an exact time with AM or PM. Example: Agent, remind me tomorrow at 7:30 PM to call home.")
        val hour12 = timeMatch.groupValues[1].toInt()
        val minute = timeMatch.groupValues[2].ifBlank { "0" }.toInt()
        val pm = timeMatch.groupValues[3].equals("pm", true)
        val hour = (hour12 % 12) + if (pm) 12 else 0
        val calendar = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, minute)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            val lower = goal.lowercase(Locale.ROOT)
            if (listOf("day after tomorrow", "parso", "परसों").any { lower.contains(it) }) add(java.util.Calendar.DAY_OF_YEAR, 2)
            else if (listOf("tomorrow", "kal", "કાલે", "कल").any { lower.contains(it) }) add(java.util.Calendar.DAY_OF_YEAR, 1)
            else if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        val title = goal.replace(timeMatch.value, "")
            .replace(Regex("(?i)\\b(agent|remind me|reminder|set a reminder|set reminder|tomorrow|today|kal|कल|કાલે|to|at)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim().trim(',', '.', '!', '?')
            .ifBlank { "JARVIS reminder" }.take(100)
        val repeat = when {
            goal.contains("every day", true) || goal.contains("daily", true) -> "daily"
            goal.contains("every week", true) || goal.contains("weekly", true) -> "weekly"
            else -> "none"
        }
        return runCatching {
            val prefs = context.getSharedPreferences("chatwork_assistant_tools", Context.MODE_PRIVATE)
            val intent = android.content.Intent(context, ChatWorkReminderReceiver::class.java)
                .putExtra("title", title).putExtra("id", id)
            val pending = android.app.PendingIntent.getBroadcast(
                context, id, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            alarm.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, calendar.timeInMillis, pending)
            val ids = prefs.getStringSet("reminder_ids", emptySet()).orEmpty().toMutableSet().apply { add(id.toString()) }
            check(prefs.edit().putString("reminder_title_$id", title).putString("reminder_repeat_$id", repeat)
                .putLong("reminder_at_$id", calendar.timeInMillis).putStringSet("reminder_ids", ids).commit())
            Outcome("COMPLETED", "Planning Manager scheduled a local phone reminder: $title at " +
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(calendar.timeInMillis)) +
                if (repeat == "none") "." else ", repeating $repeat.", 100, steps.indices.toSet())
        }.getOrElse { Outcome("FAILED", "Planning Manager could not schedule the reminder: ${it.message ?: it.javaClass.simpleName}") }
    }

    fun tasks(context: Context): List<Task> {
        val array = runCatching { JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TASKS, "[]")) }.getOrNull() ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            runCatching {
                Task(o.getString("id"), o.getString("goal"), o.getString("team"), o.getString("manager"),
                    o.getString("status"), o.optInt("progress"), o.optJSONArray("steps").toStringList(),
                    o.optJSONArray("completed").toIntSet(), o.optString("report"), o.optLong("createdAt"), o.optLong("updatedAt"))
            }.getOrNull()
        }
    }

    fun approve(context: Context, id: String): Task? = update(context, id) {
        if (it.status != "AWAITING_APPROVAL" && it.status != "NEEDS_REVIEW") it
        else it.copy(status = "IN_PROGRESS", report = "Plan approved. Checklist is active; completion still requires actual execution and verification.", updatedAt = System.currentTimeMillis())
    }

    fun markNextStepDone(context: Context, id: String): Task? = update(context, id) {
        val next = it.steps.indices.firstOrNull { index -> index !in it.completedSteps }
        if (next == null) it else {
            val completed = it.completedSteps + next
            val progress = if (it.steps.isEmpty()) 0 else completed.size * 100 / it.steps.size
            it.copy(completedSteps = completed, progress = progress,
                status = if (progress == 100) "READY_FOR_VERIFICATION" else "IN_PROGRESS",
                report = "Checklist step ${next + 1} marked checked by the user. This is not automatic device verification.",
                updatedAt = System.currentTimeMillis())
        }
    }

    fun verifyComplete(context: Context, id: String): Task? = update(context, id) {
        if (it.progress != 100) it else it.copy(status = "COMPLETED",
            report = it.report + "\nUser confirmed the result after checking it.", updatedAt = System.currentTimeMillis())
    }

    fun confirmActionResult(context: Context, id: String): Task? = update(context, id) {
        if (it.status != "AWAITING_VERIFICATION") it
        else it.copy(status = "COMPLETED", progress = 100,
            report = it.report + "\nUser confirmed the action result on the phone.", updatedAt = System.currentTimeMillis())
    }

    fun updateStatus(context: Context, id: String, status: String, report: String): Task? = update(context, id) {
        it.copy(status = status, report = report.take(1800), updatedAt = System.currentTimeMillis())
    }

    private fun update(context: Context, id: String, transform: (Task) -> Task): Task? {
        var changed: Task? = null
        val updated = tasks(context).map { task -> if (task.id == id) transform(task).also { changed = it } else task }
        if (changed != null) {
            if (changed?.status == "COMPLETED") save(context, updated.filterNot { it.id == id })
            else save(context, updated)
        }
        return changed
    }

    fun saveTask(context: Context, task: Task) {
        if (task.status == "COMPLETED") { deleteTask(context, task.id); return }
        save(context, listOf(task) + tasks(context).filterNot { it.id == task.id })
    }

    /** Remove a task manually or immediately after verified completion. */
    fun deleteTask(context: Context, id: String) {
        save(context, tasks(context).filterNot { it.id == id })
    }

    private fun save(context: Context, list: List<Task>) {
        val array = JSONArray()
        list.take(MAX_TASKS).forEach { t ->
            val steps = JSONArray(); t.steps.forEach { steps.put(it) }
            val completed = JSONArray(); t.completedSteps.sorted().forEach { completed.put(it) }
            array.put(JSONObject().put("id", t.id).put("goal", t.goal).put("team", t.team)
                .put("manager", t.manager).put("status", t.status).put("progress", t.progress)
                .put("steps", steps).put("completed", completed).put("report", t.report)
                .put("createdAt", t.createdAt).put("updatedAt", t.updatedAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TASKS, array.toString()).apply()
    }

    private fun JSONArray?.toStringList(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }

    private fun JSONArray?.toIntSet(): Set<Int> =
        if (this == null) emptySet() else (0 until length()).mapNotNull { optInt(it, -1).takeIf { n -> n >= 0 } }.toSet()
}
