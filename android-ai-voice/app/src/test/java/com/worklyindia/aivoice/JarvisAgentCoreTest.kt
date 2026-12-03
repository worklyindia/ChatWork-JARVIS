package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisAgentCoreTest {
    @Test fun registryRejectsDuplicateAndUnknownSkills() {
        val registry = JarvisSkillRegistry()
        val skill = JarvisSkillDescriptor("device.open_app", 1, "Open an installed app", setOf("apps.launch"), JarvisSkillRisk.REVERSIBLE)
        registry.register(skill)
        assertTrue(registry.allowed(skill.id, setOf("apps.launch")))
        assertFalse(registry.allowed(skill.id, emptySet()))
        assertNull(registry.find("missing.skill"))
        try { registry.register(skill); fail("duplicate should fail") } catch (_: IllegalArgumentException) { }
    }

    @Test fun sensitiveActionStopsForConfirmation() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("message.send", 1, "Send a message", risk = JarvisSkillRisk.IRREVERSIBLE))
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>) =
                JarvisPlannedAction("message.send", "hello", JarvisActionRisk.IRREVERSIBLE, "send-1")
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String) = error("must not execute")
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) = error("must not verify")
        }
        val loop = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        })
        assertEquals(JarvisAgentOutcome.NEEDS_CONFIRMATION, loop.run("send hello").outcome)
    }

    @Test fun loopRequiresVerificationBeforeCompletion() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("app.open", 1, "Open app", risk = JarvisSkillRisk.REVERSIBLE))
        var planned = false
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("app.open", "YouTube", JarvisActionRisk.REVERSIBLE, "open-youtube")
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String) = JarvisActionResult(true, "launched")
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) = JarvisVerification(true, "YouTube foreground package observed")
        }
        val report = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        }).run("open YouTube")
        assertEquals(JarvisAgentOutcome.COMPLETED, report.outcome)
        assertEquals(1, report.completedActions)
    }

    @Test fun unverifiedActionIsNeverReportedComplete() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("file.delete", 1, "Delete file", risk = JarvisSkillRisk.REVERSIBLE))
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>) =
                JarvisPlannedAction("file.delete", "x", JarvisActionRisk.REVERSIBLE, "delete-x")
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String) = JarvisActionResult(true, "queued")
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) = JarvisVerification(false, "file still exists")
        }
        val report = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = true
        }).run("delete x")
        assertEquals(JarvisAgentOutcome.FAILED, report.outcome)
    }
    @Test fun emptyPlanCannotBeReportedAsCompleted() {
        val registry = JarvisSkillRegistry()
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>) = null
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = false
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String) = error("no action expected")
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) = error("no action expected")
        }
        val report = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        }).run("do something")
        assertEquals(JarvisAgentOutcome.FAILED, report.outcome)
        assertEquals(0, report.completedActions)
    }

    @Test fun retryableReadOnlyActionGetsOneSafeRetry() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("read.status", 1, "Read status", risk = JarvisSkillRisk.READ_ONLY))
        var planned = false
        var attempts = 0
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("read.status", "status", JarvisActionRisk.READ_ONLY, "status-1", retryable = true)
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
                attempts++
                return if (attempts == 1) JarvisActionResult(false, "temporary read failure")
                else JarvisActionResult(true, "status read")
            }
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) =
                JarvisVerification(true, "fresh status received")
        }
        val report = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        }).run("read status")
        assertEquals(JarvisAgentOutcome.COMPLETED, report.outcome)
        assertEquals(2, attempts)
    }

    @Test fun uncertainSideEffectIsNeverRetried() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("read.status", 1, "Read status", risk = JarvisSkillRisk.READ_ONLY))
        var attempts = 0
        val planner = object : JarvisActionPlanner {
            private var planned = false
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("read.status", "status", JarvisActionRisk.READ_ONLY, "status-2", retryable = true)
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
                attempts++
                return JarvisActionResult(false, "uncertain", sideEffectMayHaveOccurred = true)
            }
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) =
                JarvisVerification(false, "not verified")
        }
        val report = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        }).run("read status")
        assertEquals(JarvisAgentOutcome.FAILED, report.outcome)
        assertEquals(1, attempts)
    }


    @Test fun plannerCannotForceRetryWhenRegisteredSkillIsNotReadOnly() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("read.status", 1, "Read status", risk = JarvisSkillRisk.REVERSIBLE))
        var attempts = 0
        val planner = object : JarvisActionPlanner {
            private var planned = false
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("read.status", "status", JarvisActionRisk.READ_ONLY, "status-unsafe-retry", retryable = true)
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
                attempts++
                return JarvisActionResult(false, "failed")
            }
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) =
                JarvisVerification(false, "not verified")
        }
        val report = JarvisAgentLoop(registry, planner, executor, object : JarvisConfirmationGate {
            override fun isConfirmed(action: JarvisPlannedAction) = false
        }).run("read status")
        assertEquals(JarvisAgentOutcome.FAILED, report.outcome)
        assertEquals(1, attempts)
    }


    @Test fun agentLoopEmitsMetadataOnlyTraceEvents() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("app.open", 1, "Open app", risk = JarvisSkillRisk.REVERSIBLE))
        var planned = false
        val events = mutableListOf<JarvisAgentTraceEvent>()
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("app.open", "private app input must not be traced", JarvisActionRisk.REVERSIBLE, "trace-test")
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String) =
                JarvisActionResult(true, "private tool output must not be traced")
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) =
                JarvisVerification(true, "verified")
        }
        val report = JarvisAgentLoop(
            registry, planner, executor,
            object : JarvisConfirmationGate {
                override fun isConfirmed(action: JarvisPlannedAction) = true
            },
            traceSink = JarvisAgentTraceSink { events += it }
        ).run("private user request must not be traced")

        assertEquals(JarvisAgentOutcome.COMPLETED, report.outcome)
        assertEquals(listOf("task_started", "planner_completed", "action_planned", "action_executed", "action_verified", "planner_completed"), events.map { it.kind })
        assertTrue(events.all { it.traceId.isNotBlank() && it.timestampMs > 0L })
        assertFalse(events.toString().contains("private"))
    }

    @Test fun traceSinkFailureDoesNotBreakAgentExecution() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("app.open", 1, "Open app", risk = JarvisSkillRisk.REVERSIBLE))
        var planned = false
        val planner = object : JarvisActionPlanner {
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("app.open", "YouTube", JarvisActionRisk.REVERSIBLE, "trace-failure")
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String) =
                JarvisActionResult(true, "launched")
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) =
                JarvisVerification(true, "foreground package verified")
        }
        val report = JarvisAgentLoop(
            registry, planner, executor,
            object : JarvisConfirmationGate {
                override fun isConfirmed(action: JarvisPlannedAction) = true
            },
            traceSink = JarvisAgentTraceSink { error("trace storage unavailable") }
        ).run("open YouTube")
        assertEquals(JarvisAgentOutcome.COMPLETED, report.outcome)
    }

    @Test fun traceAnalyticsCountOnlyMetadataAndExposeVerificationRate() {
        val summary = summarizeJarvisAgentTraceCounts(
            mapOf(
                ("task_started" to "") to 3,
                ("action_planned" to "REVERSIBLE") to 5,
                ("action_executed" to "accepted") to 4,
                ("action_executed" to "rejected") to 1,
                ("action_verified" to "verified") to 3
            ),
            taskCount = 3,
            durationTotals = mapOf(
                "action_executed" to (4 to 2_000L),
                "action_verified" to (3 to 900L)
            )
        )
        assertEquals(3, summary.taskCount)
        assertEquals(5, summary.plannedActions)
        assertEquals(4, summary.acceptedActions)
        assertEquals(1, summary.rejectedActions)
        assertEquals(3, summary.verifiedActions)
        assertEquals(1, summary.pendingVerificationCount)
        assertEquals(75, summary.verificationRatePercent)
        assertEquals(500L, summary.averageExecutionDurationMs)
        assertEquals(300L, summary.averageVerificationDurationMs)
    }

    @Test fun emptyTraceAnalyticsNeverDivideByZero() {
        val summary = summarizeJarvisAgentTraceCounts(emptyMap(), -1)
        assertEquals(0, summary.taskCount)
        assertEquals(0, summary.pendingVerificationCount)
        assertEquals(0, summary.verificationRatePercent)
        assertEquals(0L, summary.averageExecutionDurationMs)
        assertEquals(0L, summary.averageVerificationDurationMs)
    }

    @Test fun cancellationDuringReadOnlyRetryBackoffPreventsSecondDispatch() {
        val registry = JarvisSkillRegistry()
        registry.register(JarvisSkillDescriptor("read.status", 1, "Read status", risk = JarvisSkillRisk.READ_ONLY))
        var cancelled = false
        var attempts = 0
        val planner = object : JarvisActionPlanner {
            private var planned = false
            override fun nextAction(userRequest: String, completedEvidence: List<String>): JarvisPlannedAction? {
                if (planned) return null
                planned = true
                return JarvisPlannedAction("read.status", "status", JarvisActionRisk.READ_ONLY, "cancel-retry", retryable = true)
            }
        }
        val executor = object : JarvisSkillExecutor {
            override fun hasCapabilities(skill: JarvisSkillDescriptor) = true
            override fun execute(skill: JarvisSkillDescriptor, input: String, idempotencyKey: String): JarvisActionResult {
                attempts++
                cancelled = true
                return JarvisActionResult(false, "temporary read failure")
            }
            override fun verify(skill: JarvisSkillDescriptor, input: String, result: JarvisActionResult) =
                JarvisVerification(false, "must not verify")
        }
        val report = JarvisAgentLoop(
            registry, planner, executor,
            object : JarvisConfirmationGate {
                override fun isConfirmed(action: JarvisPlannedAction) = false
            }
        ).run("read status", cancellation = JarvisAgentCancellation { cancelled })
        assertEquals(JarvisAgentOutcome.CANCELLED, report.outcome)
        assertEquals(1, attempts)
    }
}
