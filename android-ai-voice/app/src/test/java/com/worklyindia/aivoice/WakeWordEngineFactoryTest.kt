package com.worklyindia.aivoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordEngineFactoryTest {
    @Test
    fun onlyExactConfiguredWakePhraseMatches() {
        assertTrue(WakeWordEngineFactory.matchesWakePhrase("JARVIS", "JARVIS"))
        assertTrue(WakeWordEngineFactory.matchesWakePhrase("  Hey Jarvis!  ", "hey jarvis"))
        assertFalse(WakeWordEngineFactory.matchesWakePhrase("Hello Jarvis", "JARVIS"))
        assertFalse(WakeWordEngineFactory.matchesWakePhrase("Jarvis open WhatsApp", "JARVIS"))
        assertFalse(WakeWordEngineFactory.matchesWakePhrase("I was talking to someone near Jarvis", "JARVIS"))
    }
}
