package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismSiteCrawlerTest {
    @Test fun crawlerOnlyQueuesSameHostHtmlPages() {
        val html = """
            <a href="/docs/start.html">Docs</a>
            <a href="/guide?lang=en#top">Guide</a>
            <a href="https://other.example/private.html">External</a>
            <a href="https://example.com:8443/admin.html">Cross port</a>
            <a href="http://example.com/docs.html">Cross scheme</a>
            <a href="javascript:alert(1)">Script</a>
            <a href="/archive.zip">Archive</a>
            <a href="//cdn.example/app.apk">APK</a>
        """.trimIndent()
        val urls = PrismSiteCrawler.extractPageUrls(html, "https://example.com/index.html")
        assertEquals(
            listOf("https://example.com/docs/start.html", "https://example.com/guide?lang=en"),
            urls
        )
    }

    @Test fun crawlerDeduplicatesCanonicalUrlsAndBoundsResults() {
        val html = """
            <a href="/a.html#one">A</a>
            <a href="/a.html#two">A again</a>
            <a href="/b.html">B</a>
        """.trimIndent()
        assertEquals(
            listOf("https://example.com/a.html", "https://example.com/b.html"),
            PrismSiteCrawler.extractPageUrls(html, "https://example.com/")
        )
    }

    @Test fun crawlerRejectsOversizedPagesAndInvalidDepthOrPageLimits() {
        assertThrows(IllegalArgumentException::class.java) {
            PrismSiteCrawler.extractPageUrls("x".repeat(PrismSiteCrawler.MAX_PAGE_BYTES + 1), "https://example.com/")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismSiteCrawler.crawl("https://example.com/", maxPages = 21, maxDepth = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrismSiteCrawler.crawl("https://example.com/", maxPages = 5, maxDepth = 4)
        }
    }
}
