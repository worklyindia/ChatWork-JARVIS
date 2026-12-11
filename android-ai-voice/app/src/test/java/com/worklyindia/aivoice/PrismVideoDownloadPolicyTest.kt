package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismVideoDownloadPolicyTest {
    @Test fun removesCopyPasteWhitespaceFromSocialVideoUrls() {
        assertEquals(
            "https://www.instagram.com/reel/DgxKpbOhniy/?hvrq=MTlseWx5ZzI0ZmM1OA==",
            PrismDownloadPolicy.normalizeVideoUrl("  https://www.instagram.com/reel /DgxKpbOhniy/?hvrq=MTlseWx5ZzI0ZmM1OA==  ")
        )
        assertEquals(
            "https://youtu.be/mAeuytWrcEk?si=XrSY7qpk_9rBV93K",
            PrismDownloadPolicy.normalizeVideoUrl("https://youtu.be/mAeuytWrcEk?si= XrSY7qpk_9rBV93K")
        )
        assertTrue(
            PrismDownloadPolicy.isSupportedHttpUrl(
                PrismDownloadPolicy.normalizeVideoUrl("https://www.instagram.com/reel /DgxKpbOhniy/")
            )
        )
    }

    @Test fun mapsQualityChoicesToBoundedYtDlpFormatSelectors() {
        assertEquals("bestvideo*+bestaudio/best", PrismVideoDownloadPolicy.formatSelector("best"))
        assertEquals("bv*[height<=4320]+ba/b[height<=4320]", PrismVideoDownloadPolicy.formatSelector("4320p"))
        assertEquals("bv*[height<=4320]+ba/b[height<=4320]", PrismVideoDownloadPolicy.formatSelector("8k (4320p)"))
        assertEquals("bv*[height<=4320][dynamic_range*=HDR]+ba/b[height<=4320]", PrismVideoDownloadPolicy.formatSelector("8k hdr"))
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
