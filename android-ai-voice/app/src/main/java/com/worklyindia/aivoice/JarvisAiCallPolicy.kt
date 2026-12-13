package com.worklyindia.aivoice

/**
 * Explicit opt-in state machine for JARVIS-assisted conversations.
 *
 * This policy does not create or capture call audio. A media transport (SIM/VoIP)
 * must independently report a connected call and prove both audio directions.
 */
internal object JarvisAiCallPolicy {
    enum class Transport { SIM, CHATWORK_VOIP }
    enum class Phase { IDLE, WAITING_FOR_BRIEFING, WAITING_FOR_CONFIRMATION, ACTIVE, HUMAN_TAKEOVER }

    data class Session(
        val callId: String,
        val transport: Transport,
        val phase: Phase,
        val briefing: String? = null
    )

    sealed interface Result {
        data class Accepted(val session: Session) : Result
        data class Rejected(val reason: String) : Result
    }

    fun start(
        current: Session?,
        callId: String,
        transport: Transport,
        callConnected: Boolean,
        exactTriggerRecognized: Boolean
    ): Result {
        if (!callConnected) return Result.Rejected("A connected call is required.")
        if (!exactTriggerRecognized) return Result.Rejected("The explicit JARVIS call trigger was not recognized.")
        if (callId.isBlank()) return Result.Rejected("Call identity is missing.")
        if (current?.phase == Phase.ACTIVE || current?.phase == Phase.WAITING_FOR_BRIEFING ||
            current?.phase == Phase.WAITING_FOR_CONFIRMATION) {
            return Result.Rejected("Another JARVIS call session is already active.")
        }
        return Result.Accepted(Session(callId, transport, Phase.WAITING_FOR_BRIEFING))
    }

    fun submitBriefing(session: Session?, briefing: String): Result {
        if (session == null || session.phase != Phase.WAITING_FOR_BRIEFING) {
            return Result.Rejected("JARVIS is not waiting for a call briefing.")
        }
        val clean = briefing.trim()
        if (clean.length < 3) return Result.Rejected("Give JARVIS a clearer call instruction.")
        if (clean.length > 2_000) return Result.Rejected("The call briefing is too long.")
        return Result.Accepted(session.copy(phase = Phase.WAITING_FOR_CONFIRMATION, briefing = clean))
    }

    fun confirm(
        session: Session?,
        userConfirmed: Boolean,
        inboundMediaReady: Boolean,
        outboundMediaReady: Boolean,
        simMediaGateResult: JarvisSimCallMediaGate.Result? = null
    ): Result {
        if (session == null || session.phase != Phase.WAITING_FOR_CONFIRMATION) {
            return Result.Rejected("No call briefing is awaiting confirmation.")
        }
        if (!userConfirmed) return Result.Rejected("The user did not confirm the briefing.")
        if (!inboundMediaReady || !outboundMediaReady) {
            return Result.Rejected("Two-way call audio has not been verified.")
        }
        if (session.transport == Transport.SIM &&
            simMediaGateResult != JarvisSimCallMediaGate.Result.READY) {
            return Result.Rejected("SIM-call audio has not passed the current-device two-way verification.")
        }
        return Result.Accepted(session.copy(phase = Phase.ACTIVE))
    }

    fun handBack(session: Session?): Result {
        if (session == null || session.phase == Phase.IDLE) return Result.Rejected("No JARVIS call session is active.")
        return Result.Accepted(session.copy(phase = Phase.HUMAN_TAKEOVER))
    }

    fun end(session: Session?): Session? = session?.copy(phase = Phase.IDLE, briefing = null)

    /** High-risk or unverified requests must always return control to the human. */
    fun requiresHumanApproval(text: String): Boolean {
        val normalized = text.lowercase()
        val terms = listOf(
            "otp", "one time password", "password", "passcode", "pin",
            "bank account", "banking", "upi", "payment", "transfer money",
            "credit card", "debit card", "medical decision", "legal agreement",
            "sign the contract", "authorize", "authorization"
        )
        return terms.any { normalized.contains(it) }
    }
}
