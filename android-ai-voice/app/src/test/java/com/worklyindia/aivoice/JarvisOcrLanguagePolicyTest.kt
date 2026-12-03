package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Test

class JarvisOcrLanguagePolicyTest {
    @Test
    fun selectsGujaratiLocalOcr() {
        assertEquals(
            JarvisOcrLanguagePolicy.Engine.GUJARATI_TESSERACT,
            JarvisOcrLanguagePolicy.engineFor("gu-IN")
        )
    }

    @Test
    fun selectsHindiDevanagariOcr() {
        assertEquals(
            JarvisOcrLanguagePolicy.Engine.DEVANAGARI_MLKIT,
            JarvisOcrLanguagePolicy.engineFor("hi-IN")
        )
    }

    @Test
    fun defaultsToLatinOcrForOtherLanguages() {
        assertEquals(
            JarvisOcrLanguagePolicy.Engine.LATIN_MLKIT,
            JarvisOcrLanguagePolicy.engineFor("en-US")
        )
        assertEquals(
            JarvisOcrLanguagePolicy.Engine.LATIN_MLKIT,
            JarvisOcrLanguagePolicy.engineFor(null)
        )
    }
}
