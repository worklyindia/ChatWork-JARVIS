package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismHlsParserTest {
    @Test fun parsesMasterPlaylistAndOrdersVariantsByBandwidth() {
        val parsed = PrismHlsParser.parse(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1920x1080
            high/index.m3u8
            """.trimIndent(),
            "https://cdn.example.com/live/master.m3u8"
        )
        assertTrue(parsed.isMaster)
        assertEquals("https://cdn.example.com/live/high/index.m3u8", parsed.variants.first().uri.toString())
        assertEquals(2400000L, parsed.variants.first().bandwidth)
        assertNull(parsed.variants.first().audioGroup)
    }

    @Test fun parsesFiniteVodPlaylistAndInitializationSegment() {
        val parsed = PrismHlsParser.parse(
            """
            #EXTM3U
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:5.0,
            seg-1.m4s
            #EXTINF:4.5,
            seg-2.m4s
            #EXT-X-ENDLIST
            """.trimIndent(),
            "https://cdn.example.com/video/index.m3u8"
        )
        assertTrue(parsed.isVod)
        assertEquals("https://cdn.example.com/video/init.mp4", parsed.initSegment.toString())
        assertEquals(2, parsed.segments.size)
        assertEquals("https://cdn.example.com/video/seg-2.m4s", parsed.segments.last().toString())
    }

    @Test fun identifiesExternalAudioRenditionsAndRejectsMapByteRanges() {
        val parsed = PrismHlsParser.parse(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO=audio
            video.m3u8
            """.trimIndent(),
            "https://cdn.example.com/master.m3u8"
        )
        assertEquals("audio", parsed.variants.first().audioGroup)
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                """
                #EXTM3U
                #EXT-X-MAP:URI="init.mp4",BYTERANGE="100@0"
                #EXTINF:5,
                seg.m4s
                #EXT-X-ENDLIST
                """.trimIndent(),
                "https://cdn.example.com/live.m3u8"
            )
        }
    }

    @Test fun acceptsIdentityAes128KeysAndByteRangeSegments() {
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                "#EXTM3U\n#EXTINF:5,\nseg.ts",
                "https://cdn.example.com/live.m3u8"
            )
        }
        val encrypted = PrismHlsParser.parse(
            """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:7
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x00000000000000000000000000000007
            #EXTINF:5,
            seg.ts
            #EXT-X-ENDLIST
            """.trimIndent(),
            "https://cdn.example.com/live.m3u8"
        )
        assertEquals("https://cdn.example.com/key.bin", encrypted.segmentKeys.single()!!.uri.toString())
        assertEquals(16, encrypted.segmentKeys.single()!!.iv!!.size)
        assertEquals(7L, encrypted.sequenceNumbers.single())

        val ranged = PrismHlsParser.parse(
            """
            #EXTM3U
            #EXT-X-BYTERANGE:100@0
            #EXTINF:5,
            media.ts
            #EXT-X-BYTERANGE:80
            #EXTINF:5,
            media.ts
            #EXT-X-ENDLIST
            """.trimIndent(),
            "https://cdn.example.com/live.m3u8"
        )
        assertEquals(0L, ranged.segmentRanges[0]!!.offset)
        assertEquals(100L, ranged.segmentRanges[0]!!.length)
        assertEquals(100L, ranged.segmentRanges[1]!!.offset)
        assertEquals(80L, ranged.segmentRanges[1]!!.length)
    }

    @Test fun rejectsUnsupportedHlsEncryptionAndMalformedByteRanges() {
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                """
                #EXTM3U
                #EXT-X-KEY:METHOD=SAMPLE-AES,URI="key.bin"
                #EXTINF:5,
                seg.ts
                #EXT-X-ENDLIST
                """.trimIndent(),
                "https://cdn.example.com/live.m3u8"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                """
                #EXTM3U
                #EXT-X-BYTERANGE:0@0
                #EXTINF:5,
                seg.ts
                #EXT-X-ENDLIST
                """.trimIndent(),
                "https://cdn.example.com/live.m3u8"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                """
                #EXTM3U
                #EXT-X-BYTERANGE:100
                #EXTINF:5,
                seg.ts
                #EXT-X-ENDLIST
                """.trimIndent(),
                "https://cdn.example.com/live.m3u8"
            )
        }
    }

    @Test fun rejectsDiscontinuitySequencesUntilTimelineStitchingIsAvailable() {
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                """
                #EXTM3U
                #EXTINF:5,
                first.ts
                #EXT-X-DISCONTINUITY
                #EXTINF:5,
                second.ts
                #EXT-X-ENDLIST
                """.trimIndent(),
                "https://cdn.example.com/a.m3u8"
            )
        }
    }

    @Test fun rejectsMalformedAndOversizedPlaylists() {
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse("not a playlist", "https://cdn.example.com/a.m3u8")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismHlsParser.parse(
                "#EXTM3U\n" + "x".repeat(PrismHlsParser.MAX_PLAYLIST_CHARS + 1),
                "https://cdn.example.com/a.m3u8"
            )
        }
    }
}
