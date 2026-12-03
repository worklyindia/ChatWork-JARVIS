package com.worklyindia.aivoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisScreenInspectionIntentTest {
    @Test
    fun detectsEnglishScreenInspectionRequests() {
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("What is on my screen?"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("Please look at this screen"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("Can you see my screen?"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("Kya tum meri screen dekh sakte ho?"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("Screen dekh kar batao"))
    }

    @Test
    fun detectsHindiAndHinglishScreenInspectionRequests() {
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("Screen par kya hai"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("मेरी स्क्रीन देखो"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("स्क्रीन पर क्या दिख रहा है"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("क्या तुम मेरी स्क्रीन देख सकते हो"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("स्क्रीन देखकर बताओ"))
    }

    @Test
    fun detectsGujaratiScreenInspectionRequests() {
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("મારી સ્ક્રીન જુઓ"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("સ્ક્રીન પર શું છે"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("શું તમે મારી સ્ક્રીન જોઈ શકો છો"))
        assertTrue(JarvisScreenInspectionIntent.isInspectionRequest("મારી સ્ક્રીન જોઈને કહો"))
    }

    @Test
    fun doesNotCaptureScreenForOrdinaryChatOrScreenPowerCommands() {
        assertFalse(JarvisScreenInspectionIntent.isInspectionRequest("Tell me a joke"))
        assertFalse(JarvisScreenInspectionIntent.isInspectionRequest("Turn off the screen"))
        assertFalse(JarvisScreenInspectionIntent.isInspectionRequest("How do I change screen brightness?"))
    }
}
