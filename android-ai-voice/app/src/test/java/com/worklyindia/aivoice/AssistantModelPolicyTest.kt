package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantModelPolicyTest {
    private val gb = 1024L * 1024L * 1024L

    private fun candidate(minimumRam: Long = 512L * 1024L * 1024L) =
        AssistantModelPolicy.Candidate(
            id = "small-local",
            displayName = "Small local model",
            expectedBytes = 900L * 1024L * 1024L,
            minimumAvailableRamBytes = minimumRam,
            minimumFreeStorageBytes = 256L * 1024L * 1024L,
            enabled = true
        )

    @Test
    fun sixGbDeviceUsesAtLeastOnePointFiveGbRuntimeReserve() {
        val budget = AssistantModelPolicy.DeviceBudget(
            availableRamBytes = 2_200L * 1024L * 1024L,
            freeStorageBytes = 8L * gb,
            lowMemory = false,
            physicalRamBytes = 6L * gb,
            thermalStatus = "none"
        )

        val recommendation = AssistantModelPolicy.recommend(
            listOf(candidate(minimumRam = 800L * 1024L * 1024L)),
            budget
        )

        assertNull(recommendation.candidate)
        assertTrue(recommendation.reason.contains("available RAM"))
    }

    @Test
    fun severeThermalPressureBlocksLocalModelAdmission() {
        val budget = AssistantModelPolicy.DeviceBudget(
            availableRamBytes = 5L * gb,
            freeStorageBytes = 20L * gb,
            lowMemory = false,
            physicalRamBytes = 6L * gb,
            thermalStatus = "severe"
        )

        val recommendation = AssistantModelPolicy.recommend(listOf(candidate()), budget)

        assertNull(recommendation.candidate)
        assertTrue(recommendation.reason.contains("cool"))
    }

    @Test
    fun moderateThermalPressureReturnsWarningWithCandidate() {
        val budget = AssistantModelPolicy.DeviceBudget(
            availableRamBytes = 5L * gb,
            freeStorageBytes = 20L * gb,
            lowMemory = false,
            physicalRamBytes = 6L * gb,
            thermalStatus = "moderate"
        )

        val recommendation = AssistantModelPolicy.recommend(listOf(candidate()), budget)

        assertEquals("small-local", recommendation.candidate?.id)
        assertTrue(recommendation.reason.contains("moderate"))
    }
}
