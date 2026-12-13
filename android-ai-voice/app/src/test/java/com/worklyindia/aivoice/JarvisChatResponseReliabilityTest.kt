package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisChatResponseReliabilityTest {
    @Test
    fun everyChatTaskClassUsesSixtySecondReadTimeout() {
        val prompts = listOf(
            "Hello, how are you today?",
            "Please analyze this architecture and explain the implementation plan.",
            "Find the latest Android API changes and cite current sources.",
            "Open WhatsApp and send the message I dictated.",
            "Inspect this screen and explain what is visible."
        )

        prompts.forEach { prompt ->
            assertEquals(
                "Unexpected timeout for prompt: $prompt",
                60_000,
                JarvisAdvancedCorePolicy.brainDecision(prompt).readTimeoutMs
            )
        }
    }

    @Test
    fun substantialRequestsDoNotAcceptOneWordAcknowledgements() {
        val prompt = "Please explain the issue, identify the root cause, fix the code, and verify the Android build."
        assertTrue(JarvisSpeechText.isSuspiciouslyShortReply(prompt, "Sure"))
        assertTrue(JarvisSpeechText.isSuspiciouslyShortReply(prompt, "OK"))
        assertFalse(JarvisSpeechText.isSuspiciouslyShortReply("What is 2 + 2?", "Four"))
        assertFalse(JarvisSpeechText.isSuspiciouslyShortReply(prompt, "I found the issue and fixed the timeout handling."))
    }
    @Test
    fun adaptiveReplyBudgetsAllowLongAnswers() {
        assertTrue(JarvisAdvancedCorePolicy.brainDecision("Hi").maxOutputTokens >= 2_000)
        assertTrue(JarvisAdvancedCorePolicy.brainDecision("Please explain this in detail and analyze the architecture").maxOutputTokens >= 3_000)
    }
}
