package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisSpeechTextTest {
    @Test fun longPromptWithSingleGujaratiCharacterIsRejected() {
        assertTrue(JarvisSpeechText.isSuspiciouslyShortReply(
            "Mujhe aj app darling kah bolana ap meri gf tarh bat karogi ok", "અ"
        ))
    }

    @Test fun longPromptWithSingleDevanagariCharacterIsRejected() {
        assertTrue(JarvisSpeechText.isSuspiciouslyShortReply("Please explain this properly", "य"))
    }

    @Test fun normalReplyIsAccepted() {
        assertFalse(JarvisSpeechText.isSuspiciouslyShortReply("Please explain this properly", "હા, હું સમજાવી શકું છું."))
    }

    @Test fun shortPromptCanHaveShortAcknowledgement() {
        assertFalse(JarvisSpeechText.isSuspiciouslyShortReply("Ha?", "Yes"))
    }

    @Test fun voicePlaybackRemovesMarkdownEmojiAndBracketsButKeepsWords() {
        val actual = JarvisSpeechText.cleanForSpeech("**Hello** (world) 😀 *this* is [ready](https://example.com)")
        assertEquals("Unexpected speech-cleaner output: <$actual>", "Hello world this is ready.", actual)
    }

    @Test fun voicePlaybackRemovesListAndHeadingMarkers() {
        assertEquals(
            "Overview First step Second step",
            JarvisSpeechText.cleanForSpeech("# Overview\n- First step\n2. Second step")
        )
    }

    @Test fun fallbackUsesSelectedConversationLanguage() {
        assertEquals("માફ કરશો, જવાબ અધૂરો મળ્યો. કૃપા કરીને ફરી પૂછો.", JarvisSpeechText.incompleteReplyFallback("gu"))
        assertEquals("माफ़ कीजिए, जवाब अधूरा मिला। कृपया एक बार फिर पूछें।", JarvisSpeechText.incompleteReplyFallback("hi"))
    }
}
