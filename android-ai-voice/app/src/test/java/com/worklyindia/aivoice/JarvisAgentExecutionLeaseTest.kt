package com.worklyindia.aivoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisAgentExecutionLeaseTest {
    @Test
    fun activeLeaseBlocksSecondWorker() {
        assertFalse(
            JarvisAgentExecutionLease.isLeaseAvailable(
                existingToken = "active-token",
                expiresAtMs = 20_000L,
                storedBootCount = 4,
                nowMs = 10_000L,
                currentBootCount = 4
            )
        )
    }

    @Test
    fun expiredLeaseCanBeReplaced() {
        assertTrue(
            JarvisAgentExecutionLease.isLeaseAvailable(
                existingToken = "stale-token",
                expiresAtMs = 9_999L,
                storedBootCount = 4,
                nowMs = 10_000L,
                currentBootCount = 4
            )
        )
    }

    @Test
    fun rebootInvalidatesOldLeaseEvenBeforeExpiry() {
        assertTrue(
            JarvisAgentExecutionLease.isLeaseAvailable(
                existingToken = "pre-reboot-token",
                expiresAtMs = 90_000L,
                storedBootCount = 4,
                nowMs = 10_000L,
                currentBootCount = 5
            )
        )
    }

    @Test
    fun missingLeaseIsAvailable() {
        assertTrue(
            JarvisAgentExecutionLease.isLeaseAvailable(
                existingToken = null,
                expiresAtMs = 0L,
                storedBootCount = -1,
                nowMs = 10_000L,
                currentBootCount = 4
            )
        )
    }
}
