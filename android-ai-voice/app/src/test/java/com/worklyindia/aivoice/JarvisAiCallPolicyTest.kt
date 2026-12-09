package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class JarvisAiCallPolicyTest {
    @Test fun ordinaryCallDoesNotStartAssistant() {
        val result = JarvisAiCallPolicy.start(null, "call-1", JarvisAiCallPolicy.Transport.SIM, true, false)
        assertTrue(result is JarvisAiCallPolicy.Result.Rejected)
    }

    @Test fun requiresConnectedCallAndExactTrigger() {
        assertTrue(JarvisAiCallPolicy.start(null, "call-1", JarvisAiCallPolicy.Transport.CHATWORK_VOIP, false, true) is JarvisAiCallPolicy.Result.Rejected)
        assertTrue(JarvisAiCallPolicy.start(null, "call-1", JarvisAiCallPolicy.Transport.CHATWORK_VOIP, true, true) is JarvisAiCallPolicy.Result.Accepted)
    }

    @Test fun briefingMustBeSubmittedAndConfirmedBeforeActivation() {
        val started = (JarvisAiCallPolicy.start(null, "v-1", JarvisAiCallPolicy.Transport.CHATWORK_VOIP, true, true) as JarvisAiCallPolicy.Result.Accepted).session
        val brief = (JarvisAiCallPolicy.submitBriefing(started, "Tell them I will call back tomorrow.") as JarvisAiCallPolicy.Result.Accepted).session
        assertEquals(JarvisAiCallPolicy.Phase.WAITING_FOR_CONFIRMATION, brief.phase)
        assertTrue(JarvisAiCallPolicy.confirm(brief, true, true, false) is JarvisAiCallPolicy.Result.Rejected)
        val active = (JarvisAiCallPolicy.confirm(brief, true, true, true) as JarvisAiCallPolicy.Result.Accepted).session
        assertEquals(JarvisAiCallPolicy.Phase.ACTIVE, active.phase)
    }


    @Test fun simCallCannotActivateWithoutVerifiedTwoWayMediaEvidence() {
        val started = (JarvisAiCallPolicy.start(null, "sim-1", JarvisAiCallPolicy.Transport.SIM, true, true) as JarvisAiCallPolicy.Result.Accepted).session
        val brief = (JarvisAiCallPolicy.submitBriefing(started, "Tell them I will call back.") as JarvisAiCallPolicy.Result.Accepted).session
        assertTrue(JarvisAiCallPolicy.confirm(brief, true, true, true) is JarvisAiCallPolicy.Result.Rejected)
        val verified = JarvisAiCallPolicy.confirm(
            brief, true, true, true, JarvisSimCallMediaGate.Result.READY
        )
        assertTrue(verified is JarvisAiCallPolicy.Result.Accepted)
    }

    @Test fun takeoverDoesNotEndCallSession() {
        val session = JarvisAiCallPolicy.Session("v-2", JarvisAiCallPolicy.Transport.CHATWORK_VOIP, JarvisAiCallPolicy.Phase.ACTIVE, "Briefing")
        val handedBack = (JarvisAiCallPolicy.handBack(session) as JarvisAiCallPolicy.Result.Accepted).session
        assertEquals(JarvisAiCallPolicy.Phase.HUMAN_TAKEOVER, handedBack.phase)
        assertEquals("v-2", handedBack.callId)
    }

    @Test fun sensitiveTopicsRequireHumanApproval() {
        assertTrue(JarvisAiCallPolicy.requiresHumanApproval("Please tell me your OTP"))
        assertTrue(JarvisAiCallPolicy.requiresHumanApproval("Make a UPI payment"))
        assertFalse(JarvisAiCallPolicy.requiresHumanApproval("Can we schedule a meeting tomorrow?"))
    }
}
