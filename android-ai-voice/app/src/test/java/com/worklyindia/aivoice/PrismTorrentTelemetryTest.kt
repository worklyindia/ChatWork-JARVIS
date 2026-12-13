package com.worklyindia.aivoice

import org.junit.Assert.*
import org.junit.Test

class PrismTorrentTelemetryTest {
    @Test fun parsesAria2PeersSeedersAndTransferRates() {
        val parsed = PrismTorrentTelemetry.parse(
            "[#abc 12.3MiB/100MiB(12%) CN:10 SD:2 DL:1.5MiB UL:256KiB]"
        )
        assertEquals(10L, parsed["torrent_peers"])
        assertEquals(2L, parsed["torrent_seeders"])
        assertEquals(1_572_864L, parsed["torrent_download_speed"])
        assertEquals(262_144L, parsed["torrent_upload_speed"])
        assertEquals(12L, parsed["torrent_percent"])
    }

    @Test fun acceptsSpacingAndReturnsEmptyWhenTelemetryIsUnavailable() {
        val parsed = PrismTorrentTelemetry.parse("[#abc 2MiB/10MiB(20%) CN: 4 SD: 1 DL: 512 KB UL: 0 B]")
        assertEquals(4L, parsed["torrent_peers"])
        assertEquals(1L, parsed["torrent_seeders"])
        assertEquals(512_000L, parsed["torrent_download_speed"])
        assertEquals(0L, parsed["torrent_upload_speed"])
        assertTrue(PrismTorrentTelemetry.parse("aria2 starting").isEmpty())
    }
}
