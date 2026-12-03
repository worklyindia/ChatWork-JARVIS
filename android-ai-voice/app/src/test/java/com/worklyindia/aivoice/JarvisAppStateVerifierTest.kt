package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarvisAppStateVerifierTest {
    private fun screen(packageName: String, labels: String = "") =
        "Foreground app: $packageName. Last accessibility event package: $packageName.\n$labels"

    @Test
    fun verifiesYouTubeUsingForegroundPackage() {
        assertEquals(
            true,
            JarvisAppStateVerifier.verifyOpenApp("YouTube", screen("com.google.android.youtube"))
        )
    }

    @Test
    fun verifiesWhatsAppBusinessAlias() {
        assertEquals(
            true,
            JarvisAppStateVerifier.verifyOpenApp("WhatsApp", screen("com.whatsapp.w4b"))
        )
    }

    @Test
    fun rejectsWrongForegroundApp() {
        assertEquals(
            false,
            JarvisAppStateVerifier.verifyOpenApp("YouTube", screen("com.android.settings"))
        )
    }

    @Test
    fun verifiesSpecificSettingsPageFromVisibleLabels() {
        assertEquals(
            true,
            JarvisAppStateVerifier.verifySettings(
                "bluetooth",
                screen("com.android.settings", "Bluetooth Connected devices Pair new device")
            )
        )
    }

    @Test
    fun doesNotGuessWhenForegroundPackageIsUnavailable() {
        assertNull(JarvisAppStateVerifier.verifyOpenApp("YouTube", "No active app window is available."))
    }
}
