package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismDashParserTest {
    @Test fun parsesStaticSegmentListWithInitializationAndRelativeUris() {
        val parsed = PrismDashParser.parse(
            """
            <MPD mediaPresentationDuration="PT10S">
              <Period>
                <AdaptationSet mimeType="video/mp4" codecs="avc1.64001f,mp4a.40.2">
                  <Representation id="muxed" bandwidth="1200000">
                    <BaseURL>https://cdn.example.com/movie/</BaseURL>
                    <SegmentList>
                      <Initialization sourceURL="init.mp4"/>
                      <SegmentURL media="seg-1.m4s"/>
                      <SegmentURL media="seg-2.m4s"/>
                    </SegmentList>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
            """.trimIndent(),
            "https://cdn.example.com/manifest.mpd"
        )
        assertEquals("https://cdn.example.com/movie/init.mp4", parsed.initSegment.toString())
        assertEquals(
            listOf("https://cdn.example.com/movie/seg-1.m4s", "https://cdn.example.com/movie/seg-2.m4s"),
            parsed.segments.map { it.toString() }
        )
        assertEquals(".mp4", parsed.extension)
        assertEquals("muxed", parsed.representationId)
    }

    @Test fun expandsStaticSegmentTemplateNumbersAndRepresentationIds() {
        val xml = """
            <MPD mediaPresentationDuration="PT10S">
              <Period>
                <AdaptationSet mimeType="video/mp4" codecs="avc1,mp4a">
                  <Representation id="main" bandwidth="900000">
                    <BaseURL>https://cdn.example.com/v/</BaseURL>
                    <SegmentTemplate timescale="1" duration="4" startNumber="1"
                      initialization="init-DOLLARRepresentationIDDOLLAR.mp4"
                      media="chunk-DOLLARNumber%03dDOLLAR.m4s"/>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent().replace("DOLLAR", 36.toChar().toString())
        val parsed = PrismDashParser.parse(xml, "https://cdn.example.com/manifest.mpd")
        assertEquals("https://cdn.example.com/v/init-main.mp4", parsed.initSegment.toString())
        assertEquals(
            listOf("chunk-001.m4s", "chunk-002.m4s", "chunk-003.m4s"),
            parsed.segments.map { it.path.substringAfterLast('/') }
        )
    }

    @Test fun rejectsDynamicDrmAndSeparateAudioVideoManifests() {
        val dynamic = """<MPD type="dynamic"><Period><AdaptationSet><Representation/></AdaptationSet></Period></MPD>"""
        assertThrows(IllegalArgumentException::class.java) {
            PrismDashParser.parse(dynamic, "https://cdn.example.com/live.mpd")
        }
        val drm = """<MPD><Period><AdaptationSet><ContentProtection schemeIdUri="urn:uuid:x"/><Representation/></AdaptationSet></Period></MPD>"""
        assertThrows(IllegalArgumentException::class.java) {
            PrismDashParser.parse(drm, "https://cdn.example.com/drm.mpd")
        }
        val multi = """<MPD><Period><AdaptationSet><Representation/></AdaptationSet><AdaptationSet><Representation/></AdaptationSet></Period></MPD>"""
        assertThrows(IllegalArgumentException::class.java) {
            PrismDashParser.parse(multi, "https://cdn.example.com/multi.mpd")
        }
    }

    @Test fun rejectsUnboundedSegmentTemplatesAndExpandsSegmentTimeline() {
        val noDuration = """<MPD><Period><AdaptationSet><Representation><SegmentTemplate media="s-DOLLARNumberDOLLAR.m4s"/></Representation></AdaptationSet></Period></MPD>"""
            .replace("DOLLAR", 36.toChar().toString())
        assertThrows(IllegalArgumentException::class.java) {
            PrismDashParser.parse(noDuration, "https://cdn.example.com/a.mpd")
        }
        val timeline = """
            <MPD mediaPresentationDuration="PT6S">
              <Period duration="PT6S">
                <AdaptationSet mimeType="video/mp4" codecs="avc1,mp4a">
                  <Representation id="main" bandwidth="1000000">
                    <BaseURL>https://cdn.example.com/media/</BaseURL>
                    <SegmentTemplate timescale="1000" startNumber="10"
                      initialization="init.mp4" media="chunk-DOLLARNumberDOLLAR-DOLLARTimeDOLLAR.m4s">
                      <SegmentTimeline><S t="0" d="2000" r="2"/></SegmentTimeline>
                    </SegmentTemplate>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent().replace("DOLLAR", 36.toChar().toString())
        val parsed = PrismDashParser.parse(timeline, "https://cdn.example.com/a.mpd")
        assertEquals(listOf("chunk-10-0.m4s", "chunk-11-2000.m4s", "chunk-12-4000.m4s"),
            parsed.segments.map { it.path.substringAfterLast('/') })
        assertEquals("https://cdn.example.com/media/init.mp4", parsed.initSegment.toString())
        val negativeRepeat = """
            <MPD mediaPresentationDuration="PT6S">
              <Period duration="PT6S">
                <AdaptationSet mimeType="video/mp4" codecs="avc1,mp4a">
                  <Representation id="main" bandwidth="1000000">
                    <SegmentTemplate timescale="1000" startNumber="1" media="part-DOLLARTimeDOLLAR.m4s">
                      <SegmentTimeline><S t="0" d="2000" r="-1"/></SegmentTimeline>
                    </SegmentTemplate>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent().replace("DOLLAR", 36.toChar().toString())
        val repeated = PrismDashParser.parse(negativeRepeat, "https://cdn.example.com/a.mpd")
        assertEquals(listOf("part-0.m4s", "part-2000.m4s", "part-4000.m4s"),
            repeated.segments.map { it.path.substringAfterLast('/') })
    }
}
