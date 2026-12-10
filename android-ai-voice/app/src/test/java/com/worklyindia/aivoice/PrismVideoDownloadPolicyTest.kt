package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismVideoDownloadPolicyTest {
    @Test fun mapsQualityChoicesToBoundedYtDlpFormatSelectors() {
        assertEquals("bestvideo*+bestaudio/best", PrismVideoDownloadPolicy.formatSelector("best"))
        assertEquals("bv*[height<=1080]+ba/b[height<=1080]", PrismVideoDownloadPolicy.formatSelector("1080p"))
        assertEquals("bv*[height<=720]+ba/b[height<=720]", PrismVideoDownloadPolicy.formatSelector("720p"))
        assertThrows(IllegalArgumentException::class.java) {
            PrismVideoDownloadPolicy.formatSelector("worst")
        }
    }

    @Test fun validatesAndNormalizesSubtitleLanguageCodes() {
        assertTrue(PrismVideoDownloadPolicy.isValidSubtitleLanguages("en,hi,gu"))
        assertEquals("en,hi", PrismVideoDownloadPolicy.normalizeSubtitleLanguages("EN,Hi"))
        assertFalse(PrismVideoDownloadPolicy.isValidSubtitleLanguages("en;rm -rf"))
        assertFalse(PrismVideoDownloadPolicy.isValidSubtitleLanguages("en,"))
        assertFalse(PrismVideoDownloadPolicy.isValidSubtitleLanguages("x".repeat(65)))
    }
}
