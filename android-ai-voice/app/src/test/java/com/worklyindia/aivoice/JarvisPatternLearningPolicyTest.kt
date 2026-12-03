package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisPatternLearningPolicyTest {
    @Test
    fun oneSuccessfulSelectionIsNotEnoughToCreateAnAppPreference() {
        assertFalse(shouldSuggestJarvisPattern(successes = 1, failures = 0))
    }

    @Test
    fun repeatedVerifiedSuccessesCanCreateAConfidentSuggestion() {
        assertEquals(0.8f, jarvisPatternConfidence(3, 0), 0.0001f)
        assertTrue(shouldSuggestJarvisPattern(successes = 3, failures = 0))
    }

    @Test
    fun failedAttemptsReduceConfidenceAndBlockSuggestions() {
        assertEquals(0.5f, jarvisPatternConfidence(3, 3), 0.0001f)
        assertFalse(shouldSuggestJarvisPattern(successes = 3, failures = 3))
    }

    @Test
    fun closeAlternativePreventsAmbiguousSuggestion() {
        assertFalse(shouldSuggestJarvisPattern(successes = 4, failures = 0, runnerUpConfidence = 0.8f))
        assertTrue(shouldSuggestJarvisPattern(successes = 5, failures = 0, runnerUpConfidence = 0.7f))
    }
}
