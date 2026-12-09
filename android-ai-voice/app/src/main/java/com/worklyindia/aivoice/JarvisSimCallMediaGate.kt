package com.worklyindia.aivoice

/**
 * Fail-closed gate for experimental SIM-call AI audio.
 *
 * This class does not capture or inject call audio. The SIM audio probe must
 * produce independently verified evidence for both directions before the
 * existing JARVIS call policy is allowed to activate autonomous replies.
 */
internal object JarvisSimCallMediaGate {
    enum class Direction { CALLER_TO_JARVIS, JARVIS_TO_CALLER }
    enum class Route { SPEAKERPHONE_ACOUSTIC, SHIZUKU_PRIVILEGED }
    enum class Result { READY, MISSING_INBOUND, MISSING_OUTBOUND, STALE_EVIDENCE, ROUTE_MISMATCH }

    data class Evidence(
        val direction: Direction,
        val route: Route,
        val deviceFingerprint: String,
        val androidSdk: Int,
        val verifiedAtEpochMillis: Long,
        val passed: Boolean
    )

    private const val MAX_EVIDENCE_AGE_MILLIS = 7L * 24L * 60L * 60L * 1000L

    fun evaluate(
        evidence: List<Evidence>,
        currentDeviceFingerprint: String,
        currentAndroidSdk: Int,
        nowEpochMillis: Long
    ): Result {
        val valid = evidence.filter {
            it.passed &&
                it.deviceFingerprint == currentDeviceFingerprint &&
                it.androidSdk == currentAndroidSdk &&
                it.verifiedAtEpochMillis <= nowEpochMillis &&
                nowEpochMillis - it.verifiedAtEpochMillis <= MAX_EVIDENCE_AGE_MILLIS
        }
        val inbound = valid.filter { it.direction == Direction.CALLER_TO_JARVIS }
        val outbound = valid.filter { it.direction == Direction.JARVIS_TO_CALLER }
        if (inbound.isEmpty()) {
            return if (evidence.any {
                    it.direction == Direction.CALLER_TO_JARVIS &&
                        it.passed &&
                        it.deviceFingerprint == currentDeviceFingerprint &&
                        it.androidSdk == currentAndroidSdk &&
                        it.verifiedAtEpochMillis <= nowEpochMillis &&
                        nowEpochMillis - it.verifiedAtEpochMillis > MAX_EVIDENCE_AGE_MILLIS
                }) Result.STALE_EVIDENCE else Result.MISSING_INBOUND
        }
        if (outbound.isEmpty()) {
            return if (evidence.any {
                    it.direction == Direction.JARVIS_TO_CALLER &&
                        it.passed &&
                        it.deviceFingerprint == currentDeviceFingerprint &&
                        it.androidSdk == currentAndroidSdk &&
                        it.verifiedAtEpochMillis <= nowEpochMillis &&
                        nowEpochMillis - it.verifiedAtEpochMillis > MAX_EVIDENCE_AGE_MILLIS
                }) Result.STALE_EVIDENCE else Result.MISSING_OUTBOUND
        }
        if (inbound.none { inEvidence ->
                outbound.any { outEvidence -> outEvidence.route == inEvidence.route }
            }) return Result.ROUTE_MISMATCH
        return Result.READY
    }

    /** Only READY may be mapped to the two-way-media booleans in JarvisAiCallPolicy.confirm. */
    fun canEnableAutonomousReplies(result: Result): Boolean = result == Result.READY
}
