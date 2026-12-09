package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisSimCallMediaGateTest {
    private val device = "realme/RMX3999"
    private val now = 1_800_000_000_000L

    private fun proof(direction: JarvisSimCallMediaGate.Direction,
                      route: JarvisSimCallMediaGate.Route = JarvisSimCallMediaGate.Route.SPEAKERPHONE_ACOUSTIC,
                      passed: Boolean = true,
                      at: Long = now) = JarvisSimCallMediaGate.Evidence(
        direction, route, device, 36, at, passed
    )

    @Test fun inboundOnlyCannotEnableAiReplies() {
        val result = JarvisSimCallMediaGate.evaluate(
            listOf(proof(JarvisSimCallMediaGate.Direction.CALLER_TO_JARVIS)), device, 36, now
        )
        assertEquals(JarvisSimCallMediaGate.Result.MISSING_OUTBOUND, result)
        assertFalse(JarvisSimCallMediaGate.canEnableAutonomousReplies(result))
    }

    @Test fun outboundOnlyCannotEnableAiReplies() {
        val result = JarvisSimCallMediaGate.evaluate(
            listOf(proof(JarvisSimCallMediaGate.Direction.JARVIS_TO_CALLER)), device, 36, now
        )
        assertEquals(JarvisSimCallMediaGate.Result.MISSING_INBOUND, result)
    }

    @Test fun bothDirectionsOnSameRouteAreRequired() {
        val result = JarvisSimCallMediaGate.evaluate(
            listOf(
                proof(JarvisSimCallMediaGate.Direction.CALLER_TO_JARVIS),
                proof(JarvisSimCallMediaGate.Direction.JARVIS_TO_CALLER)
            ), device, 36, now
        )
        assertEquals(JarvisSimCallMediaGate.Result.READY, result)
        assertTrue(JarvisSimCallMediaGate.canEnableAutonomousReplies(result))
    }

    @Test fun mismatchedRoutesAreRejected() {
        val result = JarvisSimCallMediaGate.evaluate(
            listOf(
                proof(JarvisSimCallMediaGate.Direction.CALLER_TO_JARVIS),
                proof(JarvisSimCallMediaGate.Direction.JARVIS_TO_CALLER,
                    JarvisSimCallMediaGate.Route.SHIZUKU_PRIVILEGED)
            ), device, 36, now
        )
        assertEquals(JarvisSimCallMediaGate.Result.ROUTE_MISMATCH, result)
    }

    @Test fun evidenceFromAnotherDeviceOrOldBuildIsNotAccepted() {
        val wrongDevice = proof(JarvisSimCallMediaGate.Direction.CALLER_TO_JARVIS)
            .copy(deviceFingerprint = "other/device")
        val result = JarvisSimCallMediaGate.evaluate(
            listOf(wrongDevice, proof(JarvisSimCallMediaGate.Direction.JARVIS_TO_CALLER)),
            device, 36, now
        )
        assertEquals(JarvisSimCallMediaGate.Result.MISSING_INBOUND, result)
    }

    @Test fun staleEvidenceIsRejected() {
        val old = now - 8L * 24L * 60L * 60L * 1000L
        val result = JarvisSimCallMediaGate.evaluate(
            listOf(
                proof(JarvisSimCallMediaGate.Direction.CALLER_TO_JARVIS, at = old),
                proof(JarvisSimCallMediaGate.Direction.JARVIS_TO_CALLER, at = old)
            ), device, 36, now
        )
        assertEquals(JarvisSimCallMediaGate.Result.STALE_EVIDENCE, result)
    }
}
