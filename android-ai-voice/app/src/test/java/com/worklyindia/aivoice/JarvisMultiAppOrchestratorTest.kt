package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisMultiAppOrchestratorTest {
    @Test
    fun executesSequentialAppsOnlyAfterEachStepIsVerified() {
        val events = mutableListOf<String>()
        val orchestrator = JarvisMultiAppOrchestrator(
            executor = object : JarvisMultiAppOrchestrator.StepExecutor {
                override fun execute(step: JarvisMultiAppOrchestrator.Step): Boolean {
                    events += "execute:${step.id}"
                    return true
                }
            },
            verifier = object : JarvisMultiAppOrchestrator.StepVerifier {
                override fun verify(step: JarvisMultiAppOrchestrator.Step): Boolean {
                    events += "verify:${step.id}"
                    return true
                }
            },
            confirmer = object : JarvisMultiAppOrchestrator.RiskConfirmer {
                override fun confirm(step: JarvisMultiAppOrchestrator.Step) = true
            }
        )
        val results = orchestrator.run(
            listOf(
                JarvisMultiAppOrchestrator.Step("one", "Open WhatsApp", "com.whatsapp"),
                JarvisMultiAppOrchestrator.Step("two", "Open YouTube", "com.google.android.youtube")
            )
        )
        assertEquals(
            listOf("execute:one", "verify:one", "execute:two", "verify:two"),
            events
        )
        assertEquals(2, results.size)
        assertTrue(results.all { it.status == JarvisMultiAppOrchestrator.Status.COMPLETED })
    }

    @Test
    fun stopsImmediatelyWhenAResultCannotBeVerified() {
        val events = mutableListOf<String>()
        val orchestrator = JarvisMultiAppOrchestrator(
            executor = object : JarvisMultiAppOrchestrator.StepExecutor {
                override fun execute(step: JarvisMultiAppOrchestrator.Step): Boolean {
                    events += "execute:${step.id}"
                    return true
                }
            },
            verifier = object : JarvisMultiAppOrchestrator.StepVerifier {
                override fun verify(step: JarvisMultiAppOrchestrator.Step): Boolean {
                    events += "verify:${step.id}"
                    return false
                }
            },
            confirmer = object : JarvisMultiAppOrchestrator.RiskConfirmer {
                override fun confirm(step: JarvisMultiAppOrchestrator.Step) = true
            }
        )
        val results = orchestrator.run(
            listOf(
                JarvisMultiAppOrchestrator.Step("one", "Send a message", "com.whatsapp"),
                JarvisMultiAppOrchestrator.Step("two", "Play a video", "com.google.android.youtube")
            )
        )
        assertEquals(listOf("execute:one", "verify:one"), events)
        assertEquals(JarvisMultiAppOrchestrator.Status.FAILED, results.single().status)
    }

    @Test
    fun confirmationDenialPreventsSensitiveStepAndAllLaterSteps() {
        val executed = mutableListOf<String>()
        val orchestrator = JarvisMultiAppOrchestrator(
            executor = object : JarvisMultiAppOrchestrator.StepExecutor {
                override fun execute(step: JarvisMultiAppOrchestrator.Step): Boolean {
                    executed += step.id
                    return true
                }
            },
            verifier = object : JarvisMultiAppOrchestrator.StepVerifier {
                override fun verify(step: JarvisMultiAppOrchestrator.Step) = true
            },
            confirmer = object : JarvisMultiAppOrchestrator.RiskConfirmer {
                override fun confirm(step: JarvisMultiAppOrchestrator.Step) = false
            }
        )
        val results = orchestrator.run(
            listOf(
                JarvisMultiAppOrchestrator.Step("sensitive", "Send message", "com.whatsapp", true),
                JarvisMultiAppOrchestrator.Step("later", "Open YouTube", "com.google.android.youtube")
            )
        )
        assertTrue(executed.isEmpty())
        assertEquals(JarvisMultiAppOrchestrator.Status.NEEDS_CONFIRMATION, results.single().status)
    }

    @Test
    fun cancellationStopsBeforeNextAction() {
        val executed = mutableListOf<String>()
        val orchestrator = JarvisMultiAppOrchestrator(
            executor = object : JarvisMultiAppOrchestrator.StepExecutor {
                override fun execute(step: JarvisMultiAppOrchestrator.Step): Boolean {
                    executed += step.id
                    return true
                }
            },
            verifier = object : JarvisMultiAppOrchestrator.StepVerifier {
                override fun verify(step: JarvisMultiAppOrchestrator.Step) = true
            },
            confirmer = object : JarvisMultiAppOrchestrator.RiskConfirmer {
                override fun confirm(step: JarvisMultiAppOrchestrator.Step) = true
            }
        )
        val results = orchestrator.run(
            listOf(
                JarvisMultiAppOrchestrator.Step("one", "Open WhatsApp", "com.whatsapp"),
                JarvisMultiAppOrchestrator.Step("two", "Open YouTube", "com.google.android.youtube")
            ),
            isCancelled = { executed.size == 1 }
        )
        assertEquals(listOf("one"), executed)
        assertEquals(JarvisMultiAppOrchestrator.Status.COMPLETED, results.first().status)
        assertEquals(JarvisMultiAppOrchestrator.Status.CANCELLED, results.last().status)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateStepIds() {
        val orchestrator = JarvisMultiAppOrchestrator(
            executor = object : JarvisMultiAppOrchestrator.StepExecutor {
                override fun execute(step: JarvisMultiAppOrchestrator.Step) = true
            },
            verifier = object : JarvisMultiAppOrchestrator.StepVerifier {
                override fun verify(step: JarvisMultiAppOrchestrator.Step) = true
            },
            confirmer = object : JarvisMultiAppOrchestrator.RiskConfirmer {
                override fun confirm(step: JarvisMultiAppOrchestrator.Step) = true
            }
        )
        orchestrator.run(
            listOf(
                JarvisMultiAppOrchestrator.Step("duplicate", "First", "com.whatsapp"),
                JarvisMultiAppOrchestrator.Step("duplicate", "Second", "com.google.android.youtube")
            )
        )
    }
}
