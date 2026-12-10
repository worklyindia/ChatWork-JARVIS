package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismDownloadPolicyTest {
    @Test fun cleanupExpiryUsesCompletionTimestampNotQueueCreationTimestamp() {
        val cutoff = 1_000_000L
        assertTrue(PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(999_999L, cutoff, false))
        assertTrue(PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(cutoff, cutoff, false))
        assertFalse(PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(cutoff + 1L, cutoff, false))
        assertFalse(PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(0L, cutoff, false))
        assertFalse(PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(-1L, cutoff, false))
        assertFalse(PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(999_999L, cutoff, true))
    }

    @Test fun categoryNamesAreTrimmedBoundedAndDefaulted() {
        assertEquals("General", PrismDownloadPolicy.normalizeCategory("  "))
        assertEquals("Videos", PrismDownloadPolicy.normalizeCategory("  Videos  "))
        assertEquals(40, PrismDownloadPolicy.normalizeCategory("x".repeat(60)).length)
    }

    @Test fun scheduledDelayIsBoundedAndZeroMeansImmediate() {
        assertEquals(0L, PrismDownloadPolicy.scheduledAtFromDelayMinutes(0L, 1234L))
        assertEquals(1234L + 60_000L, PrismDownloadPolicy.scheduledAtFromDelayMinutes(1L, 1234L))
        assertEquals(1234L + 525600L * 60_000L, PrismDownloadPolicy.scheduledAtFromDelayMinutes(525600L, 1234L))
        assertThrows(IllegalArgumentException::class.java) { PrismDownloadPolicy.scheduledAtFromDelayMinutes(-1L, 0L) }
        assertThrows(IllegalArgumentException::class.java) { PrismDownloadPolicy.scheduledAtFromDelayMinutes(525601L, 0L) }
    }

    @Test fun batchPatternsExpandNumericAlphabeticAndMultipleRangesWithinLimit() {
        assertEquals(
            listOf("https://cdn.example/file001.zip", "https://cdn.example/file002.zip", "https://cdn.example/file003.zip"),
            PrismDownloadPolicy.expandBatchPatterns(listOf("https://cdn.example/file[001-003].zip"))
        )
        assertEquals(
            listOf("https://cdn.example/item1-a", "https://cdn.example/item1-b",
                "https://cdn.example/item2-a", "https://cdn.example/item2-b"),
            PrismDownloadPolicy.expandBatchPatterns(listOf("https://cdn.example/item[1-2]-[a-b]"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            PrismDownloadPolicy.expandBatchPatterns(listOf("https://cdn.example/[1-51].zip"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismDownloadPolicy.expandBatchPatterns(listOf("https://cdn.example/[5-1].zip"))
        }
    }

    @Test fun platformDetectorRecognizesCommonMediaHostsAndAvoidsLookalikeDomains() {
        assertEquals("YouTube", PrismPlatformDetector.detect("https://youtu.be/abc123")?.platform)
        assertEquals("Instagram", PrismPlatformDetector.detect("https://www.instagram.com/reel/abc/")?.platform)
        assertEquals("Facebook", PrismPlatformDetector.detect("https://m.facebook.com/watch/")?.platform)
        assertEquals("TikTok", PrismPlatformDetector.detect("https://www.tiktok.com/@user/video/1")?.platform)
        assertEquals("X / Twitter", PrismPlatformDetector.detect("https://x.com/user/status/1")?.platform)
        assertEquals("Reddit", PrismPlatformDetector.detect("https://redd.it/abc")?.platform)
        assertNull(PrismPlatformDetector.detect("https://notyoutube.com/watch"))
        assertNull(PrismPlatformDetector.detect("ftp://youtube.com/video"))
        assertEquals("Direct media file detected", PrismPlatformDetector.describe("https://cdn.example/video.mp4"))
        assertEquals("HLS / DASH stream detected", PrismPlatformDetector.describe("https://cdn.example/live.m3u8"))
    }

    @Test fun onlyAbsoluteHttpAndHttpsUrlsAreAccepted() {
        assertTrue(PrismDownloadPolicy.isSupportedHttpUrl("https://example.com/file.zip"))
        assertTrue(PrismDownloadPolicy.isSupportedHttpUrl("http://127.0.0.1:8080/file"))
        assertFalse(PrismDownloadPolicy.isSupportedHttpUrl("ftp://example.com/file.zip"))
        assertFalse(PrismDownloadPolicy.isSupportedHttpUrl("https:///missing-host"))
        assertFalse(PrismDownloadPolicy.isSupportedHttpUrl("not a url"))
        assertFalse(PrismDownloadPolicy.isSupportedHttpUrl("https://user:pass@example.com/file"))
    }

    @Test fun segmentCheckpointIsNeverTrustedWithoutTheFullPreallocatedFile() {
        assertTrue(PrismDownloadPolicy.canReuseSegmentCheckpoint(true, 4096L, 4096L))
        assertFalse(PrismDownloadPolicy.canReuseSegmentCheckpoint(false, 4096L, 4096L))
        assertFalse(PrismDownloadPolicy.canReuseSegmentCheckpoint(true, 0L, 4096L))
        assertFalse(PrismDownloadPolicy.canReuseSegmentCheckpoint(true, 2048L, 4096L))
        assertFalse(PrismDownloadPolicy.canReuseSegmentCheckpoint(true, 4096L, -1L))
    }

    @Test fun magnetValidationSupportsV1AndV2HashesAndRejectsOversizedLinks() {
        assertTrue(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
        assertTrue(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?xt=urn:btmh:1220" + "a".repeat(64)))
        assertTrue(PrismDownloadPolicy.isSupportedTorrentUrl("https://tracker.example/files/sample.torrent"))
        assertFalse(PrismDownloadPolicy.isSupportedTorrentUrl("https://tracker.example/files/sample.zip"))
        assertFalse(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?xt=urn:btih:x"))
        assertFalse(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?xt=urn:btmh:1220abcdef"))
        assertFalse(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?dn=missing-info-hash"))
        assertFalse(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?xt=urn:btih:x#fragment"))
        assertFalse(PrismDownloadPolicy.isSupportedTorrentUrl("magnet:?xt=urn:btih:" + "a".repeat(5000)))
    }

    @Test fun ftpAndFtpsUrlsRequireHostAndRemotePathWithoutInlineCredentials() {
        assertTrue(PrismDownloadPolicy.isSupportedDownloadUrl("ftp://files.example.com/pub/file.zip"))
        assertTrue(PrismDownloadPolicy.isSupportedDownloadUrl("ftps://files.example.com:990/pub/file.zip"))
        assertFalse(PrismDownloadPolicy.isSupportedDownloadUrl("ftp://files.example.com/"))
        assertFalse(PrismDownloadPolicy.isSupportedDownloadUrl("ftp://user:pass@files.example.com/file.zip"))
        assertFalse(PrismDownloadPolicy.isSupportedDownloadUrl("ftps:///missing-host/file.zip"))
        assertFalse(PrismDownloadPolicy.isSupportedDownloadUrl("sftp://files.example.com/file.zip"))
    }

    @Test fun transientServerStatusesAreRetriedButPermanentErrorsAreNot() {
        listOf(408, 425, 429, 500, 502, 503, 599).forEach {
            assertTrue(PrismDownloadPolicy.isTransientHttpStatus(it))
        }
        listOf(200, 206, 301, 403, 404, 416).forEach {
            assertFalse(PrismDownloadPolicy.isTransientHttpStatus(it))
        }
    }

    @Test fun segmentsCoverFileExactlyWithoutGapsOrOverlap() {
        val ranges = PrismDownloadPolicy.segmentRanges(101L, 4)
        assertEquals(listOf(0L to 25L, 26L to 50L, 51L to 75L, 76L to 100L),
            ranges.map { it.start to it.endInclusive })
        assertEquals(101L, ranges.sumOf { it.length })
    }

    @Test fun connectionCountIsBoundedAndNeverExceedsByteCount() {
        assertEquals(1, PrismDownloadPolicy.segmentRanges(1L, 32).size)
        assertEquals(32, PrismDownloadPolicy.segmentRanges(100L, 100).size)
        assertEquals(1, PrismDownloadPolicy.segmentRanges(100L, 0).size)
    }

    @Test fun contentRangeMustBeWellFormedAndConsistent() {
        assertEquals(PrismDownloadPolicy.ByteRange(10, 19, 100),
            PrismDownloadPolicy.parseContentRange("bytes 10-19/100"))
        assertNull(PrismDownloadPolicy.parseContentRange("bytes 10-100/100"))
        assertNull(PrismDownloadPolicy.parseContentRange("bytes */100"))
        assertNull(PrismDownloadPolicy.parseContentRange("garbage"))
    }

    @Test fun weakEtagsAreNotUsedForIfRange() {
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT",
            PrismDownloadPolicy.strongValidator("W/\"weak\"", "Wed, 21 Oct 2015 07:28:00 GMT"))
        assertEquals("\"strong\"", PrismDownloadPolicy.strongValidator("\"strong\"", "date"))
    }

    @Test fun resumeRequiresTheSameNonEmptyServerValidator() {
        assertTrue(PrismDownloadPolicy.canResume("\"etag-1\"", "\"etag-1\""))
        assertFalse(PrismDownloadPolicy.canResume("\"etag-1\"", "\"etag-2\""))
        assertFalse(PrismDownloadPolicy.canResume(null, "\"etag-1\""))
        assertFalse(PrismDownloadPolicy.canResume("\"etag-1\"", ""))
    }

    @Test fun resumeAlsoRequiresTheSameKnownFileLength() {
        assertTrue(PrismDownloadPolicy.canResume("\"etag\"", "\"etag\"", 4096L, 4096L))
        assertFalse(PrismDownloadPolicy.canResume("\"etag\"", "\"etag\"", 4096L, 8192L))
        assertFalse(PrismDownloadPolicy.canResume("\"etag\"", "\"etag\"", null, 4096L))
        assertFalse(PrismDownloadPolicy.canResume("\"etag\"", "\"etag\"", 4096L, -1L))
    }

    @Test fun huggingFaceRepositoryNamesAndLinksNormalizeSafely() {
        assertEquals("org/model", PrismHuggingFaceResolver.normalizeRepository("org/model"))
        assertEquals(
            "org/model",
            PrismHuggingFaceResolver.normalizeRepository("https://huggingface.co/org/model")
        )
        assertThrows(IllegalArgumentException::class.java) {
            PrismHuggingFaceResolver.normalizeRepository("https://example.com/org/model")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismHuggingFaceResolver.normalizeRepository("org/model/extra")
        }
    }

    @Test fun huggingFacePublicModelUrlsEncodePathAndRejectTraversal() {
        assertEquals(
            "https://huggingface.co/org/model/resolve/main/sub%20folder/model.gguf",
            PrismHuggingFaceResolver.resolveUrl("org/model", "sub folder/model.gguf")
        )
        assertThrows(IllegalArgumentException::class.java) {
            PrismHuggingFaceResolver.resolveUrl("org/model", "../private.bin")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismHuggingFaceResolver.resolveUrl("org/model/extra", "model.gguf")
        }
    }

    @Test fun torrentFileSelectionsAcceptIndexesAndRangesOnly() {
        assertTrue(PrismDownloadPolicy.isValidTorrentFileSelection(""))
        assertTrue(PrismDownloadPolicy.isValidTorrentFileSelection("1,3-5,8"))
        assertFalse(PrismDownloadPolicy.isValidTorrentFileSelection("0,2"))
        assertFalse(PrismDownloadPolicy.isValidTorrentFileSelection("5-2"))
        assertFalse(PrismDownloadPolicy.isValidTorrentFileSelection("1;rm -rf"))
        assertFalse(PrismDownloadPolicy.isValidTorrentFileSelection("1,".repeat(70)))
    }

    @Test fun torrentTrackersAreHttpsHttpOrUdpWithoutCredentials() {
        assertEquals(listOf("https://tracker.example/announce", "udp://tracker.example:80/announce"),
            PrismDownloadPolicy.normalizeTorrentTrackers("https://tracker.example/announce\\nudp://tracker.example:80/announce"))
        assertThrows(IllegalArgumentException::class.java) {
            PrismDownloadPolicy.normalizeTorrentTrackers("file:///etc/passwd")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismDownloadPolicy.normalizeTorrentTrackers("https://user:pass@tracker.example/announce")
        }
    }

    @Test fun adaptiveStreamingManifestsRouteToVideoEngine() {
        assertTrue(PrismDownloadPolicy.isHlsOrDashManifest("https://cdn.example/live/index.m3u8?token=abc"))
        assertTrue(PrismDownloadPolicy.isHlsOrDashManifest("https://cdn.example/movie/manifest.mpd"))
        assertFalse(PrismDownloadPolicy.isHlsOrDashManifest("https://cdn.example/movie.mp4"))
    }

    @Test fun huggingFaceAutoSelectionPrefersModelWeightsOverConfigFiles() {
        val files = listOf(
            PrismHuggingFaceResolver.ModelFile("config.json", 1024L, ""),
            PrismHuggingFaceResolver.ModelFile("tokenizer.json", 2048L, ""),
            PrismHuggingFaceResolver.ModelFile("model-Q4_K_M.gguf", 4_000_000L, "a".repeat(64)),
            PrismHuggingFaceResolver.ModelFile("model-Q8_0.gguf", 8_000_000L, "")
        )
        assertEquals("model-Q4_K_M.gguf", PrismHuggingFaceResolver.chooseBestModelFile(files)?.path)
        assertNull(PrismHuggingFaceResolver.chooseBestModelFile(files.take(2)))
    }

    @Test fun huggingFaceMirrorMustUseAnApprovedHttpsHost() {
        assertEquals(
            "https://hf-mirror.com/org/model/resolve/main/model.gguf",
            PrismHuggingFaceResolver.resolveUrl("org/model", "model.gguf", "https://hf-mirror.com")
        )
        assertThrows(IllegalArgumentException::class.java) {
            PrismHuggingFaceResolver.resolveUrl("org/model", "model.gguf", "http://hf-mirror.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismHuggingFaceResolver.resolveUrl("org/model", "model.gguf", "https://attacker.example")
        }
    }

    @Test fun fileNamesCannotEscapeDestinationDirectory() {
        assertEquals("secret.zip", PrismDownloadPolicy.safeFileName("../../secret.zip"))
        assertEquals("secret.zip", PrismDownloadPolicy.safeFileName("C:\\private\\secret.zip"))
        assertEquals("chatwork-download.bin", PrismDownloadPolicy.safeFileName("   "))
        assertEquals("chatwork-download.bin", PrismDownloadPolicy.safeFileName(".."))
        assertEquals("chatwork-download.bin", PrismDownloadPolicy.safeFileName("."))
    }
}
