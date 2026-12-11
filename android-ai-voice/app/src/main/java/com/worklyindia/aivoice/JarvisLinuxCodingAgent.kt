package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Bounded LLM planner + verified Linux capabilities. Every command is argv-only;
 * runs unattended inside the app-private Debian workspace; package and path allowlists remain enforced.
 */
class JarvisLinuxCodingAgent(
    context: Context,
    private val confirmation: JarvisConfirmationGate,
    private val onProgress: (String) -> Unit = {},
    private val onOutput: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val runner = JarvisLinuxCommandRunner(appContext)

    fun run(request: String, cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER): JarvisAgentReport {
        require(request.isNotBlank()) { "Describe the coding task first." }
        require(request.length <= 2_000) { "Coding task is too long; keep it under 2,000 characters." }
        check(runner.isDebianInstalled()) { "Install Debian in ChatWork before starting a coding task." }
        check(JarvisApiStore.entries(appContext).isNotEmpty()) {
            "Add a cloud AI provider in JARVIS AI API Manager before starting the Coding Agent."
        }

        val capabilities = setOf("linux.runtime", "linux.workspace")
        val catalog = JarvisSkillRegistry().apply {
            register(JarvisSkillDescriptor(
                id = "linux.exec",
                version = 1,
                description = "Execute one bounded Linux program with a direct argv list inside the Debian container.",
                requiredCapabilities = setOf("linux.runtime"),
                risk = JarvisSkillRisk.REVERSIBLE,
                requiresConfirmation = false
            ))
            register(JarvisSkillDescriptor(
                id = "linux.write_file",
                version = 1,
                description = "Create or append a file only inside /root/chatwork-workspace.",
                requiredCapabilities = setOf("linux.workspace"),
                risk = JarvisSkillRisk.REVERSIBLE,
                requiresConfirmation = false
            ))
            register(JarvisSkillDescriptor(
                id = "linux.review_file",
                version = 1,
                description = "Read a bounded chunk of a file from the private coding workspace.",
                requiredCapabilities = setOf("linux.workspace"),
                risk = JarvisSkillRisk.READ_ONLY,
                requiresConfirmation = false
            ))
        }

        val executor = JarvisSkillHandlerRegistry(catalog, { capabilities }, confirmation)
        executor.bind("linux.write_file", object : JarvisSkillHandlerRegistry.Handler {
            override fun execute(input: String, idempotencyKey: String): JarvisSkillHandlerRegistry.Execution {
                val json = JSONObject(input)
                val path = json.getString("path")
                val content = json.getString("content")
                val append = json.optBoolean("append", false)
                val bytes = content.toByteArray(Charsets.UTF_8)
                val file = runner.writeWorkspaceFile(path, bytes, append)
                val digest = sha256(bytes)
                return JarvisSkillHandlerRegistry.Execution(
                    accepted = true,
                    detail = "file-written:" + path + " bytes=" + bytes.size + " sha256=" + digest
                )
            }

            override fun verify(input: String, execution: JarvisSkillHandlerRegistry.Execution): JarvisSkillHandlerRegistry.Evidence {
                if (!execution.accepted) return JarvisSkillHandlerRegistry.Evidence(false, execution.detail)
                val json = JSONObject(input)
                val ok = runner.workspaceFileEndsWith(
                    json.getString("path"),
                    json.getString("content").toByteArray(Charsets.UTF_8)
                )
                return JarvisSkillHandlerRegistry.Evidence(
                    ok,
                    if (ok) execution.detail else "Workspace write could not be read back."
                )
            }
        })

        executor.bind("linux.review_file", object : JarvisSkillHandlerRegistry.Handler {
            override fun execute(input: String, idempotencyKey: String): JarvisSkillHandlerRegistry.Execution {
                val json = JSONObject(input)
                val path = json.getString("path")
                val offset = json.optInt("offset", 0)
                val size = runner.workspaceFileSize(path)
                val chunk = runner.readWorkspaceFile(path, offset, 800)
                val preview = String(chunk, Charsets.UTF_8)
                val complete = offset + chunk.size >= size
                val marker = if (complete) "file-reviewed-complete:" else "file-reviewed-chunk:"
                return JarvisSkillHandlerRegistry.Execution(
                    accepted = true,
                    detail = marker + path + " offset=" + offset + " size=" + size + "\n" + preview
                )
            }

            override fun verify(input: String, execution: JarvisSkillHandlerRegistry.Execution) =
                JarvisSkillHandlerRegistry.Evidence(execution.accepted, execution.detail)
        })

        executor.bind("linux.exec", object : JarvisSkillHandlerRegistry.Handler {
            override fun execute(input: String, idempotencyKey: String): JarvisSkillHandlerRegistry.Execution {
                val json = JSONObject(input)
                val array = json.optJSONArray("args") ?: error("linux.exec requires an args array.")
                val args = (0 until array.length()).map { array.getString(it) }
                // JarvisAgentLoop has already required explicit approval for any command
                // classified as sensitive by the same local policy used by the runner.
                return when (val result = runner.execute(args, approved = true, cancellation = cancellation, onOutput = onOutput)) {
                    is JarvisLinuxCommandRunner.CommandResult.Completed -> {
                        val report = result.report
                        JarvisSkillHandlerRegistry.Execution(
                            accepted = true,
                            detail = "command-result: " + args.joinToString(" ") +
                                " exit=" + report.exitCode + " output=" + report.output.take(900),
                            sideEffectMayHaveOccurred = true
                        )
                    }
                    is JarvisLinuxCommandRunner.CommandResult.NeedsConfirmation ->
                        JarvisSkillHandlerRegistry.Execution(false, result.reason)
                    is JarvisLinuxCommandRunner.CommandResult.Rejected ->
                        JarvisSkillHandlerRegistry.Execution(false, result.reason)
                }
            }

            override fun verify(input: String, execution: JarvisSkillHandlerRegistry.Execution) =
                JarvisSkillHandlerRegistry.Evidence(
                    execution.accepted,
                    execution.detail
                )
        })

        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                val prompt = buildPlannerPrompt(userRequest, completedEvidence)
                val raw = try {
                    JarvisApiStore.generateReply(appContext, prompt, compactCodingPrompt = true)
                } catch (firstProviderError: Exception) {
                    val message = firstProviderError.message.orEmpty().lowercase()
                    if (!listOf("http 503", "http 502", "http 504", "service unavailable", "bad gateway").any { it in message }) throw firstProviderError
                    onProgress("Recovery · AI provider is temporarily busy; retrying the planner once")
                    Thread.sleep(2_500L)
                    JarvisApiStore.generateReply(appContext, prompt)
                }
                val json = try {
                    JarvisPlannerResponseParser.parse(raw)
                } catch (firstError: Exception) {
                    // First recovery: ask for a smaller, compact action because large file writes
                    // are the most common cause of provider truncation.
                    onProgress("Recovery · planner response was not valid JSON; retrying with a smaller action")
                    val retryPrompt = prompt + "\n\nFORMAT RECOVERY 1: Your previous response was not a valid JSON object. Return exactly one compact JSON object and nothing else. For linux.write_file keep content at or below 500 characters. Escape quotes, backslashes and newlines. Do not use Markdown."
                    val retryRaw = JarvisApiStore.generateReply(appContext, retryPrompt, compactCodingPrompt = true)
                    try {
                        JarvisPlannerResponseParser.parse(retryRaw)
                    } catch (secondError: Exception) {
                        // Final bounded format repair. No action is executed unless the response
                        // parses and passes the same skill/input schema validation.
                        onProgress("Recovery · asking the planner to repair its action format")
                        val repairPrompt = prompt + "\n\nFORMAT RECOVERY 2: Output exactly one valid JSON object. Allowed: {\"done\":true} only if every requested change is verified; otherwise {\"done\":false,\"skill\":\"linux.review_file\",\"input\":{\"path\":\"relative/path\",\"offset\":0}} or another allowed action with an object input. No prose, no Markdown, no arrays."
                        JarvisPlannerResponseParser.parse(JarvisApiStore.generateReply(appContext, repairPrompt, compactCodingPrompt = true))
                    }
                }
                if (json.optBoolean("done", false)) {
                    val lower = userRequest.lowercase()
                    val androidTask = lower.contains("android") || lower.contains("apk")
                    val buildRequired = androidTask || Regex("\\b(build|compile|gradle)\\b").containsMatchIn(lower)
                    val testsRequired = androidTask || Regex("\\b(test|tests|testing)\\b").containsMatchIn(lower)
                    val writtenPaths = completedEvidence.filter { it.startsWith("file-written:") }
                        .map { it.substringAfter("file-written:").substringBefore(" bytes=") }.toSet()
                    val reviewedPaths = completedEvidence.filter { it.startsWith("file-reviewed-complete:") }
                        .map { it.substringAfter("file-reviewed-complete:").substringBefore(" offset=") }.toSet()
                    val reviewedFiles = writtenPaths.isNotEmpty() && writtenPaths.all { it in reviewedPaths }
                    val buildPassed = completedEvidence.any {
                        it.startsWith("command-result:") && it.contains("exit=0") &&
                            Regex("\\b(gradle|gradlew|cmake|make|gcc|clang|javac)\\b").containsMatchIn(it.lowercase())
                    }
                    val testsPassed = completedEvidence.any {
                        it.startsWith("command-result:") && it.contains("exit=0") &&
                            (Regex("\\b(test|pytest|unittest|ctest)\\b").containsMatchIn(it.lowercase()) || it.lowercase().contains("test"))
                    }
                    val commandPassed = completedEvidence.any {
                        it.startsWith("command-result:") && it.contains("exit=0")
                    }
                    val kind = when {
                        androidTask -> JarvisCodingTaskKind.ANDROID_APP
                        lower.contains("website") || lower.contains("web app") -> JarvisCodingTaskKind.WEBSITE
                        else -> JarvisCodingTaskKind.CODE
                    }
                    val verification = JarvisCodingVerification(
                        changedFilesReviewed = reviewedFiles,
                        buildRequired = buildRequired,
                        buildPassed = buildPassed,
                        testsRequired = testsRequired,
                        testsPassed = testsPassed,
                        executionRequired = true,
                        executionPassed = commandPassed
                    )
                    check(JarvisCodingAgentPolicy.canDeclareComplete(kind, verification)) {
                        "Completion blocked: write and review changed files, and pass every required build/test command first."
                    }
                    onProgress("JARVIS verification gates passed.")
                    return null
                }

                val skillId = json.optString("skill")
                val input = json.optJSONObject("input") ?: error("Planner response is missing the input object.")
                val inputText = input.toString()
                require(inputText.length <= 2_200) {
                    "Planner action is too large. Split file writes into chunks of 900 characters or fewer."
                }
                val risk = when (skillId) {
                    "linux.exec" -> {
                        val argsArray = input.optJSONArray("args") ?: error("linux.exec requires an args array.")
                        val args = (0 until argsArray.length()).map { argsArray.getString(it) }
                        if (JarvisCodingAgentPolicy.commandNeedsConfirmation(args)) JarvisActionRisk.SENSITIVE
                        else JarvisActionRisk.REVERSIBLE
                    }
                    "linux.write_file" -> JarvisActionRisk.REVERSIBLE
                    "linux.review_file" -> JarvisActionRisk.READ_ONLY
                    else -> error("Planner requested an unregistered Linux skill.")
                }
                val summary = when (skillId) {
                    "linux.exec" -> input.optJSONArray("args")?.let { args ->
                        (0 until args.length()).joinToString(" ") { args.optString(it) }
                    } ?: "Linux command"
                    "linux.write_file" -> "Write " + input.optString("path")
                    else -> "Review " + input.optString("path")
                }
                onProgress("Next coding step: " + summary.take(180))
                val workspaceState = if (skillId == "linux.exec" || skillId == "linux.review_file") {
                    runner.workspaceFingerprint()
                } else ""
                return JarvisPlannedAction(
                    skillId = skillId,
                    input = inputText,
                    risk = risk,
                    idempotencyKey = "linux-" + sha256((skillId + "\n" + inputText + "\n" + workspaceState).toByteArray(Charsets.UTF_8)).take(48),
                    retryable = false
                )
            }
        }

        return JarvisAgentLoop(
            registry = catalog,
            planner = planner,
            executor = executor,
            confirmation = confirmation,
            maxActions = 200,
            onEvent = onProgress
        ).run(
            userRequest = request,
            cancellation = cancellation,
            maxDurationMs = 30 * 60 * 1000L
        )
    }

    private fun buildPlannerPrompt(request: String, evidence: List<String>): String = buildString {
        append("You are the coding agent inside ChatWork JARVIS. Work only inside /root/chatwork-workspace in the Debian container. ")
        append("Choose exactly one next action and return one JSON object only. No Markdown fences or explanations. ")
        append("Allowed schema: {\"done\":false,\"skill\":\"linux.write_file|linux.review_file|linux.exec\",\"input\":{...}} ")
        append("or {\"done\":true}. linux.write_file input: {\"path\":\"relative/path\",\"content\":\"text chunk\",\"append\":false}. ")
        append("Keep each file content chunk at or below 900 characters; use append=true for later chunks of the same file. This strict limit prevents provider output truncation. Escape all quotes, backslashes and newline characters so the response is valid JSON. ")
        append("linux.review_file input: {\"path\":\"relative/path\",\"offset\":0}. Review every file you changed in 800-byte chunks. ")
        append("linux.exec input: {\"args\":[\"program\",\"arg1\"]}; use direct argv, never construct shell strings or bash -c. ")
        append("Use python3, git, node, Java, Gradle and build tools only if installed. All coding actions run automatically without interactive approval prompts. Keep work inside the private workspace, use the reviewed package allowlist, and never request credentials or copy secrets. ")
        append("Write the requested code, run relevant verification commands, inspect the final changed files, fix failures, and do not say done until verification succeeds. ")
        append("\nUSER TASK:\n").append(request.take(2_000))
        append("\nVERIFIED ACTION EVIDENCE:\n")
        // Only the newest concise evidence is needed for the next atomic planner step.
        evidence.takeLast(4).forEach { append("- ").append(it.take(700)).append('\n') }
        if (evidence.any { it.startsWith("duplicate-action-blocked:") }) {
            append("\nDUPLICATE RECOVERY MODE: Your previous plan repeated an action already executed. ")
            append("Do NOT repeat its skill, input, file write, command, or idempotency key. ")
            append("First choose linux.review_file to inspect the affected existing file/workspace state (use a valid relative path and offset), ")
            append("or another distinct read-only inspection action if more appropriate. ")
            append("Only after inspection may you create a genuinely different corrective action. ")
            append("Never rewrite or rerun an already completed operation merely to satisfy the plan.\n")
        }
        append("\nReturn exactly one next action JSON object.")
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}