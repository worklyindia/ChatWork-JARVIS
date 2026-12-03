package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarvisMoodContinuityTest {
    @Test fun sadUserGetsGentleSupportMood() {
        assertEquals(JarvisMoodContinuity.Mood.SAD_SUPPORT, JarvisMoodContinuity.classify("I feel sad and lonely", "I'm here to listen"))
    }

    @Test fun angerFromUserIsMetWithCalmNotEscalation() {
        assertEquals(JarvisMoodContinuity.Mood.CALM, JarvisMoodContinuity.classify("I am angry", "Let's fix it calmly"))
    }

    @Test fun explicitlyPlayfulAngerUsesMockAnnoyedMood() {
        assertEquals(JarvisMoodContinuity.Mood.PLAYFUL_ANGRY, JarvisMoodContinuity.classify("act angry, just joking", "Oh really?"))
    }

    @Test fun laughterAndGoodNewsUseExpressiveMoods() {
        assertEquals(JarvisMoodContinuity.Mood.PLAYFUL, JarvisMoodContinuity.classify("haha that was funny", "ha ha"))
        assertEquals(JarvisMoodContinuity.Mood.HAPPY, JarvisMoodContinuity.classify("I am happy", "That's great"))
    }

    @Test fun ordinaryTurnDoesNotInventAMood() {
        assertNull(JarvisMoodContinuity.classify("Open YouTube", "Opening YouTube"))
    }
}
