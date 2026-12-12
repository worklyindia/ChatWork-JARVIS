package com.worklyindia.aivoice

/**
 * Bounded plan/execute/verify coordinator.
 *
 * Platform adapters supply planning, permission checks, execution and verification.
 * The loop itself has no Android or network privileges and never treats an
 * executor's "started" response as proof of completion.
 */
enum class JarvisActionRisk { READ_ONLY, REVERSIBLE, SENSITIVE, IRREVERSIBLE }
enum class JarvisAgentOutcome { COMPLETED, NEEDS_CONFIRMATION, BLOCKED, FAILED, CANCELLED, TIMED_OUT, MAX_STEPS_REACHED }

data class JarvisPlannedAction(
    val skillId: String,
    val input: String,
    val risk: JarvisActionRisk,
    val idempotencyKey: String,
    /** Explicitly safe to retry only for read-only operations. */
    val retryable: Boolean = false
)

data class JarvisActionResult(
    val accepted: Boolean,
    val detail: String,
    val sideEffectMayHaveOccurred: Boolean = false
)

data class JarvisVerification(
    val verified: Boolean,
    val evidence: String
)

data class JarvisAgentReport(
    val outcome: JarvisAgentOutcome,
    val completedActions: Int,
    val detail: String
)

interface JarvisActionPlanner {
    fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction?
}

interface JarvisSkillExecutor {
    fun hasCapabilities(skill: JarvisSkillDescriptor): Boolean
    fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult
    fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult): JarvisVerification
}

interface JarvisConfirmationGate {
    fun isConfirmed(action: JarvisPlannedAction): Boolean
}

class JarvisAgentLoop(
    private val registry: JarvisSkillCatalog,
    private val planner: JarvisActionPlanner,
    private val executor: JarvisSkillExecutor,
    private val confirmation: JarvisConfirmationGate,
    private val maxActions: Int = 8,
    private val traceSink: JarvisAgentTraceSink = JarvisAgentTraceSink.NONE,
    private val onEvent: (String) -> Unit = {}
) {
    init {
        require(maxActions in 1..200) { "Agent loop must be bounded to 1..200 actions." }
    }

    /**
     * Runs a bounded plan/execute/verify cycle. Cancellation is checked before
     * dispatch and after blocking adapter calls. Network adapters should also
     * observe the signal internally; this loop cannot forcibly stop arbitrary I/O.
     */
    fun run(
        userRequest: String,
        cancellation: JarvisAgentCancellation = JarvisAgentCancellation.NEVER,
        maxDurationMs: Long = 10 * 60 * 1000L,
        monotonicNowNanos: () -> Long = System::nanoTime
    ): JarvisAgentReport {
        require(maxDurationMs in 1L..3_600_000L) { "AgentLoop deadline must be between 1 ms and 60 minutes." }
        JarvisAdvancedCorePolicy.validateGoal(userRequest)?.let {
            return JarvisAgentReport(JarvisAgentOutcome.BLOCKED, 0, it)
        }
        val startedAtNanos = monotonicNowNanos()
        val maxDurationNanos = maxDurationMs * 1_000_000L
        var completed = 0
        fun stoppedReport(): JarvisAgentReport? {
            if (cancellation.isCancellationRequested()) {
                return JarvisAgentReport(JarvisAgentOutcome.CANCELLED, completed, "Task cancelled; no further actions will be dispatched.")
            }
            if (monotonicNowNanos() - startedAtNanos >= maxDurationNanos) {
                return JarvisAgentReport(JarvisAgentOutcome.TIMED_OUT, completed, "Task deadline reached; no further actions will be dispatched.")
            }
            return null
        }
        val traceId = java.util.UUID.randomUUID().toString()
        fun trace(kind: String, skillId: String = "", status: String = "", durationMs: Long = 0L) {
            // Trace failures must never change task execution. Only bounded metadata is recorded;
            // prompts, action arguments, screen text and provider responses are never included.
            runCatching { traceSink.record(JarvisAgentTraceEvent(traceId, kind, skillId, status, System.currentTimeMillis(), durationMs.coerceIn(0L, 3_600_000L))) }
        }
        trace("task_started")
        runCatching { onEvent("Task started · planning the request") }
        val evidence = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()
        var consecutiveDuplicateActions = 0
        // Any failed/uncertain step keeps completion closed until a later action
        // successfully verifies the recovery state.
        var recoveryPending = false

        repeat(maxActions) {
            stoppedReport()?.let { return it }
            val planningStartedAt = System.nanoTime()
            runCatching { onEvent("Planning · AI is preparing the next verified step") }
            val plannerFuture = java.util.concurrent.FutureTask<JarvisPlannedAction?> {
                planner.nextAction(userRequest, evidence.toList())
            }
            Thread(plannerFuture, "jarvis-agent-planner").apply {
                isDaemon = true
                start()
            }
            val plannerDeadline = minOf(
                startedAtNanos + maxDurationNanos,
                System.nanoTime() + 90_000_000_000L
            )
            var action: JarvisPlannedAction? = null
            var lastPlannerHeartbeatAt = System.nanoTime()
            while (true) {
                stoppedReport()?.let {
                    plannerFuture.cancel(true)
                    return it
                }
                val nowNanos = System.nanoTime()
                if (nowNanos >= plannerDeadline) {
                    plannerFuture.cancel(true)
                    return JarvisAgentReport(
                        JarvisAgentOutcome.TIMED_OUT,
                        completed,
                        "AI planner timed out after 90 seconds. The task is saved as incomplete; retry after checking the provider connection."
                    )
                }
                if (nowNanos - lastPlannerHeartbeatAt >= 10_000_000_000L) {
                    val elapsedSeconds = ((nowNanos - planningStartedAt) / 1_000_000_000L).coerceAtLeast(1L)
                    runCatching { onEvent("Planning · waiting for AI provider response (${elapsedSeconds}s)") }
                    lastPlannerHeartbeatAt = nowNanos
                }
                try {
                    action = plannerFuture.get(250L, java.util.concurrent.TimeUnit.MILLISECONDS)
                    break
                } catch (_: java.util.concurrent.TimeoutException) {
                    // Re-check cancellation and the task deadline while the provider is working.
                } catch (interrupted: InterruptedException) {
                    plannerFuture.cancel(true)
                    Thread.currentThread().interrupt()
                    return JarvisAgentReport(JarvisAgentOutcome.CANCELLED, completed, "Planner wait interrupted; no further actions will be dispatched.")
                } catch (error: java.util.concurrent.ExecutionException) {
                    val cause = error.cause ?: error
                    return JarvisAgentReport(JarvisAgentOutcome.FAILED, completed, "Planner failed: ${cause.message?.take(240) ?: cause.javaClass.simpleName}")
                }
            }
            trace("planner_completed", durationMs = ((System.nanoTime() - planningStartedAt) / 1_000_000L).coerceAtLeast(0L))
            stoppedReport()?.let { return it }
            if (action == null) return when {
                recoveryPending -> JarvisAgentReport(JarvisAgentOutcome.FAILED, completed, "Planner stopped while a failed or uncertain action still needs verified recovery. Task is not complete.")
                completed > 0 -> JarvisAgentReport(JarvisAgentOutcome.COMPLETED, completed, "Plan finished; all executed actions were verified.")
                else -> JarvisAgentReport(JarvisAgentOutcome.FAILED, 0, "Planner produced no executable actions; task was not started.")
            }
            trace("action_planned", action.skillId, action.risk.name)
            if (action.skillId.isBlank() || action.input.length > 4_000 ||
                action.idempotencyKey.isBlank() || action.idempotencyKey.length > 160 ||
                action.idempotencyKey.any { it.isISOControl() }) {
                return JarvisAgentReport(JarvisAgentOutcome.BLOCKED, completed, "Planner produced an invalid action.")
            }
            if (!seenKeys.add(action.idempotencyKey)) {
                consecutiveDuplicateActions++
                recoveryPending = true
                // Never dispatch a duplicate side effect. Give the planner bounded feedback so it
                // can choose a different verification/recovery step instead of ending the task
                // immediately with BLOCKED. Repeated planner loops still terminate at maxActions.
                val inputFingerprint = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(action.input.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                evidence += "duplicate-action-blocked: skill=" + action.skillId +
                    " idempotencyKey=" + action.idempotencyKey +
                    " inputSha256=" + inputFingerprint +
                    " input=" + action.input.take(1_000) +
                    ". This exact action was already dispatched earlier in this task and MUST NOT be repeated. " +
                    "Do not return the same skill/input or idempotency key. Choose a different registered READ_ONLY " +
                    "inspection/verification action first; inspect existing state and only then plan a safe next step."
                trace("duplicate_action_blocked", action.skillId, "replan")
                if (consecutiveDuplicateActions >= 2) {
                    return JarvisAgentReport(
                        JarvisAgentOutcome.FAILED,
                        completed,
                        "Planner repeated the same action twice. Duplicate execution was blocked to protect your files. Task remains incomplete; inspect the workspace and retry with a different next step."
                    )
                }
                runCatching { onEvent("Recovery · duplicate ${action.skillId} blocked; replanning without repeating the side effect") }
                return@repeat
            }
            consecutiveDuplicateActions = 0
            val skill = registry.find(action.skillId)
                ?: return JarvisAgentReport(JarvisAgentOutcome.BLOCKED, completed, "Skill is not registered: ${action.skillId}")
            if (!executor.hasCapabilities(skill)) {
                return JarvisAgentReport(JarvisAgentOutcome.BLOCKED, completed, "Required capability is unavailable.")
            }
            runCatching { onEvent("Action ready · ${skill.id}") }
            val sensitive = action.risk == JarvisActionRisk.SENSITIVE || action.risk == JarvisActionRisk.IRREVERSIBLE ||
                skill.requiresConfirmation || skill.risk == JarvisSkillRisk.SENSITIVE || skill.risk == JarvisSkillRisk.IRREVERSIBLE
            if (sensitive && !confirmation.isConfirmed(action)) {
                return JarvisAgentReport(JarvisAgentOutcome.NEEDS_CONFIRMATION, completed, "User confirmation is required before this action.")
            }

            stoppedReport()?.let { return it }
            val safeReadOnly = action.risk == JarvisActionRisk.READ_ONLY &&
                skill.risk == JarvisSkillRisk.READ_ONLY && !skill.requiresConfirmation
            val maxAttempts = if (JarvisAdvancedCorePolicy.mayRetryAfterFailure(safeReadOnly, action.retryable, sideEffectMayHaveOccurred = false)) 2 else 1
            var result: JarvisActionResult? = null
            var lastError: Exception? = null
            for (attempt in 1..maxAttempts) {
                try {
                    stoppedReport()?.let { return it }
                    runCatching { onEvent("Running · ${skill.id}") }
                    val executionStartedAt = System.nanoTime()
                    val candidate = executor.execute(skill, action.input, action.idempotencyKey)
                    trace("action_executed", skill.id, if (candidate.accepted) "accepted" else "rejected",
                        ((System.nanoTime() - executionStartedAt) / 1_000_000L).coerceAtLeast(0L))
                    result = candidate
                    lastError = null
                    if (candidate.accepted || candidate.sideEffectMayHaveOccurred) break
                } catch (error: Exception) {
                    lastError = error
                    // Retrying is safe only because the planner explicitly marked
                    // this action read-only and retryable.
                }
                if (attempt < maxAttempts) {
                    var remainingDelayMs = 180L * attempt
                    while (remainingDelayMs > 0L) {
                        stoppedReport()?.let { return it }
                        val sliceMs = minOf(25L, remainingDelayMs)
                        try {
                            Thread.sleep(sliceMs)
                        } catch (interrupted: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return JarvisAgentReport(
                                JarvisAgentOutcome.CANCELLED,
                                completed,
                                "Retry wait interrupted; no further action was dispatched."
                            )
                        }
                        remainingDelayMs -= sliceMs
                    }
                }
            }
            if (result == null) {
                recoveryPending = true
                val errorName = lastError?.javaClass?.simpleName ?: "unknown error"
                val errorDetail = lastError?.message?.take(180).orEmpty()
                // Do not blindly replay an action after an exception: the operation may
                // have partially changed state. Persist bounded failure evidence and let
                // the planner choose a read-only inspection or a different recovery step.
                evidence += "action-exception: ${action.skillId} failed with ${errorName}: ${errorDetail}. " +
                    "The side-effect state is unknown. Do not repeat this action. First inspect the workspace or current state with a read-only action, then plan a safe recovery and verify it."
                trace("action_exception", skill.id, errorName)
                runCatching { onEvent("Recovery · ${skill.id} raised ${errorName}; checking state before any retry") }
                return@repeat
            }
            if (!result.accepted) {
                recoveryPending = true
                val suffix = if (result.sideEffectMayHaveOccurred) {
                    " Side effect is uncertain; do not repeat it. Inspect current state before recovery."
                } else {
                    " Action was not accepted; choose a different safe action."
                }
                evidence += "action-rejected: ${skill.id}: ${result.detail.take(240)}.$suffix"
                runCatching { onEvent("Recovery · ${skill.id} was not accepted; replanning from the returned evidence") }
                return@repeat
            }
            runCatching { onEvent("Verifying · ${skill.id}") }
            val verificationStartedAt = System.nanoTime()
            val verified = try {
                executor.verify(skill, action.input, result)
            } catch (error: Exception) {
                recoveryPending = true
                evidence += "verification-exception: ${skill.id} verification raised ${error.javaClass.simpleName}: ${error.message?.take(160).orEmpty()}. The action may already have changed state. Inspect before any recovery; never repeat it blindly."
                runCatching { onEvent("Recovery · verification raised ${error.javaClass.simpleName}; inspecting the result before continuing") }
                return@repeat
            }
            if (!verified.verified) {
                recoveryPending = true
                evidence += "verification-failed: ${skill.id}: ${verified.evidence.take(240)}. The action may already have changed state. Inspect current state and choose a safe recovery; do not repeat blindly."
                runCatching { onEvent("Recovery · ${skill.id} did not verify; planning a safe correction") }
                return@repeat
            }
            trace("action_verified", skill.id, "verified", ((System.nanoTime() - verificationStartedAt) / 1_000_000L).coerceAtLeast(0L))
            completed++
            // A subsequent verified action is the recovery proof requested by the planner.
            recoveryPending = false
            runCatching { onEvent("Verified · ${skill.id} · $completed action(s) complete") }
            evidence += verified.evidence.take(1_200)
            stoppedReport()?.let { return it }
        }
        stoppedReport()?.let { return it }
        val remainingAction = try {
            planner.nextAction(userRequest, evidence.toList())
        } catch (error: Exception) {
            return JarvisAgentReport(JarvisAgentOutcome.FAILED, completed, "Planner failed during final budget check: ${error.message?.take(240) ?: error.javaClass.simpleName}")
        }
        return if (remainingAction == null && !recoveryPending && completed > 0) {
            JarvisAgentReport(JarvisAgentOutcome.COMPLETED, completed, "Plan finished; all executed actions were verified.")
        } else if (remainingAction == null && recoveryPending) {
            JarvisAgentReport(JarvisAgentOutcome.FAILED, completed, "Action budget ended with an unresolved failed or uncertain step. Task is not complete.")
        } else if (remainingAction == null) {
            JarvisAgentReport(JarvisAgentOutcome.FAILED, 0, "Planner produced no verified work; task is not complete.")
        } else {
            JarvisAgentReport(JarvisAgentOutcome.MAX_STEPS_REACHED, completed, "Action budget reached; task is not declared complete.")
        }
    }
}
