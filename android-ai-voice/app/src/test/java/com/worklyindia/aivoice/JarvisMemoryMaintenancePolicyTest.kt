package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisMemoryMaintenancePolicyTest {
    @Test fun onlyStandaloneLowValueUtterancesAreEligibleForCleanup() {
        listOf("hello", "thanks", "okay", "good morning", "hi jarvis")
            .forEach { assertTrue("$it should be classified as low value", isJarvisMemoryClearlyLowValue(it)) }
    }

    @Test fun meaningfulSentencesAreNeverDeletedByPrefixMatching() {
        listOf(
            "Okay, my birthday is 12 May.",
            "Thanks, I went to Ahmedabad today.",
            "Yes, I prefer Gujarati replies.",
            "Open YouTube after my meeting tomorrow.",
            "My Workly project deadline is Friday.",
            "Open YouTube after my meeting tomorrow.",
            "What is the weather today?"
        ).forEach { assertFalse("$it must be preserved", isJarvisMemoryClearlyLowValue(it)) }
    }

    @Test fun datedEpisodesAndLongTermFactsAreProtectedRegardlessOfAge() {
        assertFalse(isJarvisMemoryClearlyLowValue("JARVIS_EPISODE|2026-11-22|User went to Ahmedabad."))
        assertFalse(isJarvisMemoryClearlyLowValue("My birthday is 12 May."))
        assertFalse(isJarvisMemoryClearlyLowValue("I prefer concise answers."))
    }

    @Test fun eventDatesAndPersonalIdentifiersAreNeverCleanupCandidates() {
        listOf(
            "My birthday is 12 May.",
            "Happy birthday, Vishal!",
            "My name is Vishal.",
            "My anniversary is 10/12/2020.",
            "Today I went to Ahmedabad."
        ).forEach { assertFalse("must remain protected: " + it, isJarvisMemoryClearlyLowValue(it)) }
    }

    @Test fun blankAndUnusuallyLongEntriesAreNotAssumedToBeJunk() {
        assertFalse(isJarvisMemoryClearlyLowValue(""))
        assertFalse(isJarvisMemoryClearlyLowValue("hello ".repeat(40)))
    }
}
