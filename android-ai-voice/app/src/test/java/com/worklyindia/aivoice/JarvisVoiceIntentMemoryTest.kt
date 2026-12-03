package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisVoiceIntentMemoryTest {
    @Test
    fun capturesExplicitNameInEnglishHindiHinglishAndGujarati() {
        assertEquals("Vishal", parseJarvisSpokenName("My name is Vishal"))
        assertEquals("Vishal", parseJarvisSpokenName("Mera naam Vishal hai"))
        assertEquals("Vishalbhai", parseJarvisSpokenName("मेरा नाम Vishalbhai है"))
        assertEquals("Vishalbhai", parseJarvisSpokenName("મારું નામ Vishalbhai છે"))
    }

    @Test
    fun nameQuestionNeverGetsMistakenForANameStatement() {
        assertTrue(isJarvisNameQuestion("मेरा नाम क्या है"))
        assertTrue(isJarvisNameQuestion("મારું નામ શું છે"))
        assertNull(parseJarvisSpokenName("Mera naam kya hai"))
    }

    @Test
    fun rejectsAmbiguousAndEmptyNameStatements() {
        assertNull(parseJarvisSpokenName(""))
        assertNull(parseJarvisSpokenName("Mera naam kya hai"))
        assertFalse(isJarvisNameQuestion("Mera naam Vishal hai"))
    }

    @Test
    fun actionDiagnosticsDistinguishVerifiedFromMerelyReturnedResults() {
        assertEquals(
            "verified_success",
            JarvisConversationDiagnostics.classifyActionResult(
                "Done: YouTube search independently verified on the active screen."
            )
        )
        assertEquals(
            "unverified",
            JarvisConversationDiagnostics.classifyActionResult(
                "YouTube search was opened, but the results screen could not be independently verified."
            )
        )
        assertEquals(
            "paused",
            JarvisConversationDiagnostics.classifyActionResult("JARVIS task paused for your new instruction.")
        )
        assertEquals(
            "failed",
            JarvisConversationDiagnostics.classifyActionResult("I couldn't open YouTube: Android blocked the action.")
        )
    }

    @Test
    fun oneShortYouTubeHindiSongCommandIsRecognizedAsPlayback() {
        assertTrue(isYouTubePlaybackRequest("youtube hindi song play karo"))
        assertTrue(isYouTubePlaybackRequest("યુટ્યુબ હિન્દી ગીત વગાડો"))
        assertFalse(isYouTubePlaybackRequest("youtube hindi songs search karo"))
    }

    @Test
    fun firstYouTubeResultMustBeAnAccessibleClickableNonAdItem() {
        val screen = """
            Foreground app: com.google.android.youtube.
            clickable,TextView: Hindi Songs Jukebox [0,100,900,220]
            clickable,TextView: Sponsored music app [0,240,900,340]
        """.trimIndent()
        assertEquals("Hindi Songs Jukebox", firstYouTubeResultLabel(screen))
        assertNull(firstYouTubeResultLabel("text: Home [0,0,100,40]"))
    }

    @Test
    fun gujaratiYoutubeSearchAndPlayIsRoutedAsPhoneAction() {
        assertTrue(
            MobileActionEngine.isPhoneActionRequest(
                "યુટ્યુબ ઓપન કરો હિન્દી સોન્ંગ સર્ચ કરો ઔર ક્લે કરો"
            )
        )
    }
}
