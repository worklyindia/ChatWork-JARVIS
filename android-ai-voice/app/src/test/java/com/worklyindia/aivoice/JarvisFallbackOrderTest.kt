package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarvisFallbackOrderTest {
    @Test
    fun localModelCanBeFirst() {
        assertEquals(0, resolveLocalFallbackPosition(3, true, 0))
    }

    @Test
    fun localModelCanBeBetweenCloudProviders() {
        assertEquals(2, resolveLocalFallbackPosition(4, true, 2))
    }

    @Test
    fun localModelCanRemainLast() {
        assertEquals(3, resolveLocalFallbackPosition(3, true, 99))
    }

    @Test
    fun localPositionIsClampedAfterProviderRemoval() {
        assertEquals(0, resolveLocalFallbackPosition(0, true, 5))
        assertEquals(0, resolveLocalFallbackPosition(3, true, -5))
    }

    @Test
    fun noSelectedLocalModelDoesNotInsertFallback() {
        assertNull(resolveLocalFallbackPosition(3, false, 0))
    }

    @Test
    fun transientNetworkFailureCanBeRetried() {
        assertEquals(true, isRetryableJarvisProviderFailure("SocketTimeoutException: timed out"))
        assertEquals(true, isRetryableJarvisProviderFailure("HTTP 503: temporarily unavailable"))
    }

    @Test
    fun permanentCredentialAndQuotaFailuresAreNotTransient() {
        assertEquals(false, isRetryableJarvisProviderFailure("HTTP 401: invalid API key"))
        assertEquals(false, isRetryableJarvisProviderFailure("HTTP 429: quota exceeded"))
    }

    @Test
    fun taskDeadlineDoesNotExpireBeforeItsBudget() {
        assertEquals(false, hasJarvisTaskDeadlineExpired(1_000L, 5_000L, 10_000L))
    }

    @Test
    fun taskDeadlineExpiresAtTheBudgetBoundary() {
        assertEquals(true, hasJarvisTaskDeadlineExpired(1_000L, 11_000L, 10_000L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun taskDeadlineRejectsNonPositiveBudget() {
        hasJarvisTaskDeadlineExpired(1_000L, 1_000L, 0L)
    }

    @Test
    fun whatsappVoiceCallIsNotClassifiedAsMessageIntent() {
        assertEquals(true, isWhatsAppCallIntentRequest("WhatsApp voice call Ramesh"))
        assertEquals(true, isWhatsAppCallIntentRequest("WhatsApp par Ramesh ko call karo"))
        assertEquals(true, isWhatsAppCallIntentRequest("व्हाट्सएप पर रमेश को कॉल करो"))
        assertEquals(true, isWhatsAppCallIntentRequest("વોટ્સએપ પર રમેશને ફોન કરો"))
    }

    @Test
    fun whatsappCallStaysOnThePhoneActionPath() {
        assertEquals(true, MobileActionEngine.isPhoneActionRequest("WhatsApp par Ramesh ko voice call karo"))
    }

    @Test
    fun youtubeVideoSearchStaysOnThePhoneActionPath() {
        assertEquals(true, MobileActionEngine.isPhoneActionRequest("YouTube par latest AI video search karo"))
    }

    @Test
    fun cellularCallWithoutWhatsAppIsNotAWhatsAppCallIntent() {
        assertEquals(false, isWhatsAppCallIntentRequest("Ramesh ko normal phone call karo"))
    }

    @Test
    fun whatsappTextMessageIsNotClassifiedAsCallIntent() {
        assertEquals(false, isWhatsAppCallIntentRequest("WhatsApp par Ramesh ko hello message bhejo"))
    }

    @Test
    fun interruptedRunningStepReturnsToPendingForScreenRecheck() {
        assertEquals(
            JarvisAgentTaskManager.StepState.PENDING,
            recoverJarvisStepState(JarvisAgentTaskManager.StepState.RUNNING)
        )
    }

    @Test
    fun completedAndSkippedStepsRemainTerminalOnRecovery() {
        assertEquals(
            JarvisAgentTaskManager.StepState.SUCCEEDED,
            recoverJarvisStepState(JarvisAgentTaskManager.StepState.SUCCEEDED)
        )
        assertEquals(
            JarvisAgentTaskManager.StepState.SKIPPED,
            recoverJarvisStepState(JarvisAgentTaskManager.StepState.SKIPPED)
        )
    }

    @Test
    fun taskCannotCompleteWhileAnyStepIsPendingRunningOrFailed() {
        assertEquals(false, canCompleteJarvisTask(listOf(
            JarvisAgentTaskManager.StepState.SUCCEEDED,
            JarvisAgentTaskManager.StepState.PENDING
        )))
        assertEquals(false, canCompleteJarvisTask(listOf(
            JarvisAgentTaskManager.StepState.RUNNING
        )))
        assertEquals(false, canCompleteJarvisTask(listOf(
            JarvisAgentTaskManager.StepState.FAILED
        )))
    }

    @Test
    fun taskCompletesOnlyWhenAllStepsSucceededOrWereSkipped() {
        assertEquals(true, canCompleteJarvisTask(listOf(
            JarvisAgentTaskManager.StepState.SUCCEEDED,
            JarvisAgentTaskManager.StepState.SKIPPED
        )))
    }

    @Test
    fun nextRunnableStepSkipsCompletedSteps() {
        assertEquals(2, nextRunnableJarvisStep(listOf(
            JarvisAgentTaskManager.StepState.SUCCEEDED,
            JarvisAgentTaskManager.StepState.SKIPPED,
            JarvisAgentTaskManager.StepState.PENDING
        )))
        assertEquals(-1, nextRunnableJarvisStep(listOf(
            JarvisAgentTaskManager.StepState.SUCCEEDED
        )))
    }

    @Test
    fun documentChunkingProducesBoundedOverlappingChunks() {
        val text = (1..40).joinToString(" ") { "Paragraph$it contains useful job information." }
        val chunks = JarvisKnowledgeRetrieval.chunkDocument("jobs.txt", text, 220)
        assertEquals(true, chunks.size > 1)
        assertEquals(true, chunks.all { it.text.length <= 220 && it.text.isNotBlank() })
    }

    @Test
    fun localRagRanksRelevantDocumentChunksAheadOfUnrelatedContent() {
        val chunks = listOf(
            JarvisKnowledgeChunk("jobs.pdf", 1, "The job posting requires Kotlin Android development experience."),
            JarvisKnowledgeChunk("travel.txt", 1, "A travel guide describes beaches and hotel bookings.")
        )
        val ranked = JarvisKnowledgeRetrieval.rank("Android job requirements", chunks, 2)
        assertEquals("jobs.pdf", ranked.first().chunk.source)
        assertEquals(1, ranked.first().chunk.index)
    }

    @Test
    fun localRagExpandsHindiAndGujaratiJobSearchAliases() {
        val chunks = listOf(
            JarvisKnowledgeChunk("career.txt", 1, "Workly lists job vacancies and employment opportunities."),
            JarvisKnowledgeChunk("food.txt", 1, "Recipes for dinner and breakfast.")
        )
        assertEquals("career.txt", JarvisKnowledgeRetrieval.rank("नौकरी", chunks, 1).first().chunk.source)
        assertEquals("career.txt", JarvisKnowledgeRetrieval.rank("નોકરી", chunks, 1).first().chunk.source)
    }

    @Test
    fun localRagDoesNotReturnUnrelatedChunks() {
        val chunks = listOf(JarvisKnowledgeChunk("notes.txt", 1, "A recipe for tomato soup and pasta."))
        assertEquals(0, JarvisKnowledgeRetrieval.rank("Android accessibility service", chunks).size)
    }

    @Test
    fun localRagReturnsNoContextForEmptyQuery() {
        assertEquals(0, JarvisKnowledgeRetrieval.rank(" ", listOf(
            JarvisKnowledgeChunk("notes.txt", 1, "Some stored text.")
        )).size)
    }

    @Test
    fun qwenBudgetIncludesModelSizeAndRuntimeHeadroom() {
        assertEquals(
            3_573_741_824L,
            requiredQwenAvailableRam(2_500_000_000L, 512L * 1024L * 1024L)
        )
    }

    @Test
    fun qwenBudgetHonorsLargerCatalogMinimum() {
        assertEquals(
            5L * 1024L * 1024L * 1024L,
            requiredQwenAvailableRam(2_500_000_000L, 5L * 1024L * 1024L * 1024L)
        )
    }

    @Test
    fun qwenBudgetSaturatesInsteadOfOverflowing() {
        assertEquals(Long.MAX_VALUE, requiredQwenAvailableRam(Long.MAX_VALUE, 0L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun qwenBudgetRejectsNegativeModelSize() {
        requiredQwenAvailableRam(-1L, 0L)
    }
}
