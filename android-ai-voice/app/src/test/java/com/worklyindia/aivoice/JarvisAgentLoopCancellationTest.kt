package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisAgentLoopCancellationTest {
    private fun registry(): JarvisSkillRegistry = JarvisSkillRegistry().apply {
        register(JarvisSkillDescriptor(
            id = "phone.open_app",
            version = 1,
            description = "Open an app",
            risk = JarvisSkillRisk.READ_ONLY
        ))
    }

    private class Executor(
        private val onExecute: () -> Unit = {},
        private val onVerify: () -> Unit = {}
    ) : JarvisSkillExecutor {
        var executions = 0
        var verifications = 0
        override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
        override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
            executions++
            onExecute()
            return JarvisActionResult(true, "dispatch accepted")
        }
        override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult): JarvisVerification {
            verifications++
            onVerify()
            return JarvisVerification(true, "foreground package and screen state verified")
        }
    }

    private fun action() = JarvisPlannedAction(
        skillId = "phone.open_app",
        input = "Open YouTube",
        risk = JarvisActionRisk.READ_ONLY,
        idempotencyKey = "open-youtube-1"
    )

    @Test
    fun cancellationBeforeRunPreventsPlannerAndExecution() {
        var plannerCalls = 0
        val executor = Executor()
        val loop = JarvisAgentLoop(
            registry(),
            object : JarvisActionPlanner {
                override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                    plannerCalls++
                    return action()
                }
            },
            executor,
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false }
        )

        val report = loop.run("Open YouTube", JarvisAgentCancellation { true })

        assertEquals(JarvisAgentOutcome.CANCELLED, report.outcome)
        assertEquals(0, plannerCalls)
        assertEquals(0, executor.executions)
    }

    @Test
    fun deadlineReachedWhilePlannerRunsPreventsActionDispatch() {
        var now = 0L
        val executor = Executor()
        val loop = JarvisAgentLoop(
            registry(),
            object : JarvisActionPlanner {
                override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                    now = 2_000_000L
                    return action()
                }
            },
            executor,
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false }
        )

        val report = loop.run("Open YouTube", maxDurationMs = 1L, monotonicNowNanos = { now })

        assertEquals(JarvisAgentOutcome.TIMED_OUT, report.outcome)
        assertEquals(0, executor.executions)
    }

    @Test
    fun cancellationDuringExecutionStillVerifiesPossibleSideEffect() {
        var cancelled = false
        val executor = Executor(onExecute = { cancelled = true })
        val loop = JarvisAgentLoop(
            registry(),
            object : JarvisActionPlanner {
                private var planned = false
                override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                    if (planned) return null
                    planned = true
                    return action()
                }
            },
            executor,
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false }
        )

        val report = loop.run("Open YouTube", JarvisAgentCancellation { cancelled })

        assertEquals(JarvisAgentOutcome.CANCELLED, report.outcome)
        assertEquals(1, executor.executions)
        assertEquals(1, executor.verifications)
        assertTrue(report.detail.contains("cancelled", ignoreCase = true))
    }

    @Test
    fun executesMultiActionChainOnlyAfterEachActionIsVerified() {
        val actions = (1..3).map { index ->
            JarvisPlannedAction(
                skillId = "phone.open_app",
                input = "Step $index",
                risk = JarvisActionRisk.READ_ONLY,
                idempotencyKey = "chain-$index"
            )
        }
        var next = 0
        val observedEvidence = mutableListOf<Int>()
        val executor = object : JarvisSkillExecutor {
            var executed = 0
            var verified = 0
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
                executed++
                return JarvisActionResult(true, input)
            }
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult): JarvisVerification {
                verified++
                return JarvisVerification(true, "verified:$input")
            }
        }
        val loop = JarvisAgentLoop(
            registry(),
            object : JarvisActionPlanner {
                override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                    observedEvidence += completedEvidence.size
                    return actions.getOrNull(next++)
                }
            },
            executor,
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false },
            maxActions = 3
        )

        val report = loop.run("Complete three safe steps")

        assertEquals(JarvisAgentOutcome.COMPLETED, report.outcome)
        assertEquals(3, report.completedActions)
        assertEquals(3, executor.executed)
        assertEquals(3, executor.verified)
        assertEquals(listOf(0, 1, 2, 3), observedEvidence)
    }


    @Test
    fun duplicateActionFeedbackIncludesExactActionAndAllowsDifferentRecoveryStep() {
        val duplicate = action()
        val recovery = duplicate.copy(
            input = "Inspect current YouTube state",
            idempotencyKey = "inspect-youtube-state"
        )
        var plannerCalls = 0
        val observedEvidence = mutableListOf<String>()
        val executor = Executor()
        val loop = JarvisAgentLoop(
            registry(),
            object : JarvisActionPlanner {
                override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                    plannerCalls++
                    observedEvidence.addAll(completedEvidence)
                    return when (plannerCalls) {
                        1 -> duplicate
                        2 -> duplicate
                        3 -> recovery
                        else -> null
                    }
                }
            },
            executor,
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false },
            maxActions = 4
        )

        val report = loop.run("Open YouTube and verify it")

        assertEquals(JarvisAgentOutcome.COMPLETED, report.outcome)
        assertEquals(2, executor.executions)
        assertEquals(2, executor.verifications)
        assertTrue(observedEvidence.any {
            it.contains("duplicate-action-blocked:") &&
                it.contains("idempotencyKey=open-youtube-1") &&
                it.contains("input=Open YouTube")
        })
    }

    @Test(expected = IllegalArgumentException::class)
    fun deadlineCannotExceedOneHour() {
        JarvisAgentLoop(
            registry(),
            object : JarvisActionPlanner { override fun nextAction(userRequest: String, completedEvidence: List<String>) = null },
            Executor(),
            object : JarvisConfirmationGate { override fun isConfirmed(action: JarvisPlannedAction) = false }
        ).run("test", maxDurationMs = 3_600_001L)
    }
}
