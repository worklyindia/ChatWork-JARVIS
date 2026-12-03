package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Test

class JarvisActionEvidenceVerifierTest {
    @Test
    fun verifiesExactWhatsAppMessageOnlyOnWhatsAppScreen() {
        val screen = "Foreground app: com.whatsapp. Last accessibility event package: com.whatsapp. Recipient Ashvin Bhai. Hello from JARVIS."
        assertEquals(true, JarvisActionEvidenceVerifier.verifyWhatsAppMessage("Ashvin Bhai", "Hello from JARVIS", screen))
        assertEquals(false, JarvisActionEvidenceVerifier.verifyWhatsAppMessage(
            "Ashvin Bhai", "Hello from JARVIS",
            screen.replace("com.whatsapp", "com.google.android.youtube")
        ))
    }

    @Test
    fun youtubeSearchRequiresQueryAndResultsEvidence() {
        val screen = "Foreground app: com.google.android.youtube. Last accessibility event package: com.google.android.youtube. Search results for lo-fi beats. Videos."
        assertEquals(true, JarvisActionEvidenceVerifier.verifyYouTubeSearch("lo-fi beats", screen))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyYouTubeSearch(
            "lo-fi beats",
            screen.replace("Search results for lo-fi beats. Videos.", "Home.")
        ))
    }

    @Test
    fun dialerRequiresVisibleNumberAndCorrectApp() {
        val screen = "Foreground app: com.google.android.dialer. Last accessibility event package: com.google.android.dialer. Number 9876543210."
        assertEquals(true, JarvisActionEvidenceVerifier.verifyDialerNumber("9876543210", screen))
        assertEquals(false, JarvisActionEvidenceVerifier.verifyDialerNumber(
            "9876543210", screen.replace("com.google.android.dialer", "com.whatsapp")
        ))
    }

    @Test
    fun callStateIsTriStateAndRequiresActiveCallControls() {
        val active = "Foreground app: com.google.android.dialer. Last accessibility event package: com.google.android.dialer. End call. Mute. Speaker."
        assertEquals(true, JarvisActionEvidenceVerifier.verifyCallInProgress(active))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyCallInProgress(
            active.replace("End call. Mute. Speaker.", "Recent calls.")
        ))
    }

    @Test
    fun verifiesWhatsAppCallOnlyWhenInCallControlsAreVisible() {
        val active = "Foreground app: com.whatsapp. Last accessibility event package: com.whatsapp. End call. Mute. Speaker."
        assertEquals(true, JarvisActionEvidenceVerifier.verifyCallInProgress(active))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyCallInProgress(
            active.replace("End call. Mute. Speaker.", "Chat. Voice call. Video call.")
        ))
    }

    @Test
    fun textEntryRequiresExactVisibleValue() {
        val screen = "Foreground app: com.google.android.youtube. Last accessibility event package: com.google.android.youtube. Search lo-fi beats."
        assertEquals(true, JarvisActionEvidenceVerifier.verifyTypedText("lo-fi beats", screen))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyTypedText("jazz", screen))
    }

    @Test
    fun hindiYouTubeSongRequestsWithCommonSpeechRecognitionErrorsRouteToPhoneActions() {
        assertEquals(true, MobileActionEngine.isPhoneActionRequest(
            "कोई अच्छा सा हिंदी सोंग बचा सकते है युतुबे में"
        ))
        assertEquals(true, MobileActionEngine.isPhoneActionRequest(
            "युतुबे ओपन करो और हिंदी सोंग चलाओ"
        ))
        assertEquals(true, MobileActionEngine.isPhoneActionRequest(
            "YouTube par Hindi song baja do"
        ))
    }

    @Test
    fun ordinaryConversationAboutMusicDoesNotBecomePhoneActionWithoutAppTarget() {
        assertEquals(false, MobileActionEngine.isPhoneActionRequest(
            "मुझे हिंदी गाने पसंद हैं"
        ))
    }

    @Test
    fun systemLevelVerificationRequiresExactAndroidReadBack() {
        assertEquals(true, JarvisActionEvidenceVerifier.verifyIntegerState(7, 7))
        assertEquals(false, JarvisActionEvidenceVerifier.verifyIntegerState(7, 6))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyIntegerState(7, null))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyIntegerState(-1, 7))
    }

    @Test
    fun clipboardVerificationRequiresExactReadBack() {
        assertEquals(true, JarvisActionEvidenceVerifier.verifyClipboardText("hello", "hello"))
        assertEquals(false, JarvisActionEvidenceVerifier.verifyClipboardText("hello", "hello!"))
        assertEquals(null, JarvisActionEvidenceVerifier.verifyClipboardText("hello", null))
    }

    @Test
    fun successfulSystemDispatchesAreNotMisclassifiedAsFailures() {
        assertEquals(true, isMobileActionDispatchAccepted("uninstall_app", "Opened Android's uninstall confirmation for com.example.app."))
        assertEquals(true, isMobileActionDispatchAccepted("play_store_search", "Opened Google Play search for Maps."))
        assertEquals(true, isMobileActionDispatchAccepted("copy_text", "Copied the exact requested text to clipboard."))
        assertEquals(true, isMobileActionDispatchAccepted("open_app", "Opened Chrome, but independent foreground verification is unavailable."))
        assertEquals(false, isMobileActionDispatchAccepted("copy_text", "Clipboard access failed."))
    }

}
