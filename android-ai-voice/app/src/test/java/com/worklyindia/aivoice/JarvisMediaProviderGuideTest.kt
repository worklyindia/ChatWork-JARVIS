package com.worklyindia.aivoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisMediaProviderGuideTest {
    @Test
    fun everyRegisteredMediaProviderHasActionableSetupInstructions() {
        JarvisMediaApiStore.providers.forEach { provider ->
            val guide = JarvisMediaProviderGuide.forProvider(provider.id)
            assertFalse("Missing API key location for ${provider.id}", guide.apiKeyWhere.isBlank())
            assertFalse("Missing resource label for ${provider.id}", guide.resourceLabel.isBlank())
            assertFalse("Missing resource instructions for ${provider.id}", guide.resourceWhere.isBlank())
            assertFalse("Missing resource example for ${provider.id}", guide.examples.isBlank())
            assertFalse("Missing discovery mode for ${provider.id}", guide.automatic.isBlank())
        }
    }

    @Test
    fun sarvamGuideMatchesTheV4OnlyRuntimeAdapter() {
        val guide = JarvisMediaProviderGuide.forProvider("sarvam")
        assertTrue(guide.resourceWhere.contains("Bulbul v4 speaker ID"))
        assertTrue(guide.extra.contains("v4"))
        assertTrue(guide.examples.contains("shubh_enhi_ads"))
    }

    @Test
    fun sttGuideClearlySeparatesModelIdsFromVoiceIds() {
        val guide = JarvisMediaProviderGuide.forProvider("elevenlabs-stt")
        assertTrue(guide.resourceLabel.contains("Scribe model"))
        assertTrue(guide.extra.contains("Voice ID"))
    }
}
