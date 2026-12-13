package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismSiteGrabberTest {
    @Test fun extractsOnlySupportedDownloadLinksAndResolvesRelativePaths() {
        val html = """
            <html><body>
              <a href="/files/model.gguf">Model <b>weights</b></a>
              <a href="https://cdn.example/archive.zip?mirror=1&amp;v=2">Archive</a>
              <a href="javascript:alert(1)">Script</a>
              <a href="mailto:hello@example.com">Mail</a>
              <a href="/about">About</a>
              <a href="//cdn.example/app.apk">APK</a>
            </body></html>
        """.trimIndent()
        val links = PrismSiteGrabber.extractLinks(html, "https://example.com/models/index.html")
        assertEquals(
            listOf(
                "https://example.com/files/model.gguf",
                "https://cdn.example/archive.zip?mirror=1&v=2",
                "https://cdn.example/app.apk"
            ),
            links.map { it.url }
        )
        assertEquals("Model weights", links.first().label)
    }

    @Test fun deduplicatesLinksAndHonorsResultLimit() {
        val html = """<a href="/a.zip">A</a><a href="/a.zip">A duplicate</a><a href="/b.zip">B</a>"""
        assertEquals(1, PrismSiteGrabber.extractLinks(html, "https://example.com/", 1).size)
        assertEquals(2, PrismSiteGrabber.extractLinks(html, "https://example.com/").size)
    }

    @Test fun rejectsUnsafePageSchemesAndOversizedDocuments() {
        assertThrows(IllegalArgumentException::class.java) {
            PrismSiteGrabber.extractLinks("<a href='/a.zip'>A</a>", "file:///tmp/page.html")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismSiteGrabber.extractLinks("x".repeat(PrismSiteGrabber.MAX_HTML_CHARS + 1), "https://example.com/")
        }
    }
}
