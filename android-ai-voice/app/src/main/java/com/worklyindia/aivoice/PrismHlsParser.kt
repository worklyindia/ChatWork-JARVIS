package com.worklyindia.aivoice

import java.net.URI

/** Bounded parser for finite, clear HLS VOD playlists. */
internal object PrismHlsParser {
    data class Variant(val uri: URI, val bandwidth: Long, val resolution: String?, val audioGroup: String?)
    data class Playlist(
        val variants: List<Variant>,
        val segments: List<URI>,
        val initSegment: URI?,
        val isVod: Boolean
    ) {
        val isMaster: Boolean get() = variants.isNotEmpty()
    }

    fun parse(text: String, baseUrl: String): Playlist {
        require(text.length <= MAX_PLAYLIST_CHARS) { "HLS playlist exceeds the 4 MB safety limit." }
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        require(lines.firstOrNull() == "#EXTM3U") { "This is not a valid HLS playlist." }
        val base = URI(baseUrl)
        val variants = mutableListOf<Variant>()
        val segments = mutableListOf<URI>()
        var pendingBandwidth: Long? = null
        var pendingResolution: String? = null
        var pendingAudioGroup: String? = null
        var initSegment: URI? = null
        var endList = false
        var sawByteRange = false
        var sawDiscontinuity = false

        for (line in lines.drop(1)) {
            when {
                line.startsWith("#EXT-X-STREAM-INF:", true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    pendingBandwidth = attrs["BANDWIDTH"]?.toLongOrNull()
                        ?: throw IllegalArgumentException("HLS variant has no valid BANDWIDTH.")
                    pendingResolution = attrs["RESOLUTION"]
                    pendingAudioGroup = attrs["AUDIO"]
                }
                line.startsWith("#EXT-X-MAP:", true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val uri = attrs["URI"] ?: throw IllegalArgumentException("HLS init segment has no URI.")
                    require(!attrs.containsKey("BYTERANGE")) { "HLS byte-range init segments are not supported yet." }
                    initSegment = base.resolve(uri)
                }
                line.startsWith("#EXT-X-KEY:", true) || line.startsWith("#EXT-X-SESSION-KEY:", true) -> {
                    val method = parseAttributes(line.substringAfter(':'))["METHOD"].orEmpty()
                    require(method.equals("NONE", true)) {
                        "Encrypted HLS is not supported by this Android downloader yet."
                    }
                }
                line.startsWith("#EXT-X-BYTERANGE:", true) -> sawByteRange = true
                line.equals("#EXT-X-DISCONTINUITY", true) -> sawDiscontinuity = true
                line.equals("#EXT-X-ENDLIST", true) -> endList = true
                line.startsWith("#") -> Unit
                pendingBandwidth != null -> {
                    variants += Variant(base.resolve(line), pendingBandwidth!!, pendingResolution, pendingAudioGroup)
                    pendingBandwidth = null
                    pendingResolution = null
                    pendingAudioGroup = null
                }
                else -> segments += base.resolve(line)
            }
            require(variants.size <= MAX_VARIANTS && segments.size <= MAX_SEGMENTS) {
                "HLS playlist contains too many entries."
            }
        }
        require(!sawByteRange) { "HLS byte-range segments are not supported yet." }
        require(!sawDiscontinuity) { "HLS discontinuity sequences are not supported yet." }
        if (variants.isNotEmpty()) return Playlist(variants.sortedByDescending { it.bandwidth }, emptyList(), null, false)
        require(endList) { "Live HLS playlists cannot be downloaded as a completed file." }
        require(segments.isNotEmpty()) { "HLS playlist contains no media segments." }
        return Playlist(emptyList(), segments, initSegment, true)
    }

    private fun parseAttributes(source: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val regex = Regex("""([A-Z0-9-]+)=("([^"]*)"|([^,]*))""", RegexOption.IGNORE_CASE)
        regex.findAll(source).forEach { match ->
            result[match.groupValues[1].uppercase()] =
                if (match.groupValues[3].isNotEmpty()) match.groupValues[3] else match.groupValues[4]
        }
        return result
    }

    const val MAX_PLAYLIST_CHARS = 4 * 1024 * 1024
    const val MAX_VARIANTS = 64
    const val MAX_SEGMENTS = 10_000
}
