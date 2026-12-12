package com.worklyindia.aivoice

import java.net.URI

/** Bounded parser for finite, clear HLS VOD playlists. */
internal object PrismHlsParser {
    data class Variant(val uri: URI, val bandwidth: Long, val resolution: String?, val audioGroup: String?)
    data class ByteRange(val offset: Long, val length: Long)
    data class Key(val uri: URI, val iv: ByteArray?)
    data class Playlist(
        val variants: List<Variant>,
        val segments: List<URI>,
        val initSegment: URI?,
        val isVod: Boolean,
        val segmentRanges: List<ByteRange?> = emptyList(),
        val segmentKeys: List<Key?> = emptyList(),
        val sequenceNumbers: List<Long> = emptyList()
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
        val segmentRanges = mutableListOf<ByteRange?>()
        val segmentKeys = mutableListOf<Key?>()
        val sequenceNumbers = mutableListOf<Long>()
        var pendingBandwidth: Long? = null
        var pendingResolution: String? = null
        var pendingAudioGroup: String? = null
        var initSegment: URI? = null
        var endList = false
        var sawDiscontinuity = false
        var currentKey: Key? = null
        var mediaSequence = 0L
        var pendingRange: Pair<Long, Long?>? = null
        var previousRangeUri: URI? = null
        var previousRangeEnd: Long? = null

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
                    require(!attrs.containsKey("BYTERANGE")) { "HLS initialization byte ranges are not supported yet." }
                    initSegment = base.resolve(uri)
                }
                line.startsWith("#EXT-X-KEY:", true) || line.startsWith("#EXT-X-SESSION-KEY:", true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"].orEmpty().uppercase()
                    if (method == "NONE") {
                        currentKey = null
                    } else {
                        require(method == "AES-128") { "Only identity AES-128 HLS encryption is supported." }
                        require(attrs["KEYFORMAT"].isNullOrBlank() || attrs["KEYFORMAT"].equals("identity", true)) {
                            "Non-identity HLS key formats are not supported."
                        }
                        val keyText = attrs["URI"] ?: throw IllegalArgumentException("HLS AES-128 key has no URI.")
                        val keyUri = base.resolve(keyText)
                        require(keyUri.scheme.equals("http", true) || keyUri.scheme.equals("https", true)) {
                            "HLS AES-128 key URL must use HTTP or HTTPS."
                        }
                        currentKey = Key(keyUri, parseIv(attrs["IV"]))
                    }
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", true) -> {
                    mediaSequence = line.substringAfter(':').toLongOrNull()
                        ?: throw IllegalArgumentException("HLS media sequence is invalid.")
                    require(mediaSequence >= 0L) { "HLS media sequence must not be negative." }
                }
                line.startsWith("#EXT-X-BYTERANGE:", true) -> {
                    val match = Regex("""^(\d+)(?:@(\d+))?$""").matchEntire(line.substringAfter(':').trim())
                        ?: throw IllegalArgumentException("HLS byte range is malformed.")
                    val length = match.groupValues[1].toLongOrNull()
                        ?: throw IllegalArgumentException("HLS byte range length is invalid.")
                    val offset = match.groupValues[2].takeIf { it.isNotBlank() }?.toLongOrNull()
                    require(length > 0L && (offset == null || offset >= 0L)) { "HLS byte range must be positive." }
                    pendingRange = length to offset
                }
                line.equals("#EXT-X-DISCONTINUITY", true) -> sawDiscontinuity = true
                line.equals("#EXT-X-ENDLIST", true) -> endList = true
                line.startsWith("#") -> Unit
                pendingBandwidth != null -> {
                    variants += Variant(base.resolve(line), pendingBandwidth!!, pendingResolution, pendingAudioGroup)
                    pendingBandwidth = null
                    pendingResolution = null
                    pendingAudioGroup = null
                }
                else -> {
                    val uri = base.resolve(line)
                    val range = pendingRange?.let { (length, explicitOffset) ->
                        val offset = explicitOffset ?: if (previousRangeUri == uri) previousRangeEnd
                            ?: throw IllegalArgumentException("HLS implicit byte range has no previous segment offset.")
                        else throw IllegalArgumentException("HLS implicit byte range must follow a range on the same resource.")
                        val end = Math.addExact(offset, length)
                        previousRangeUri = uri
                        previousRangeEnd = end
                        ByteRange(offset, length)
                    }
                    if (pendingRange == null) {
                        previousRangeUri = null
                        previousRangeEnd = null
                    }
                    pendingRange = null
                    segments += uri
                    segmentRanges += range
                    segmentKeys += currentKey
                    sequenceNumbers += mediaSequence
                    mediaSequence = Math.addExact(mediaSequence, 1L)
                }
            }
            require(variants.size <= MAX_VARIANTS && segments.size <= MAX_SEGMENTS) {
                "HLS playlist contains too many entries."
            }
        }
        require(!sawDiscontinuity) { "HLS discontinuity sequences need a remuxing pipeline and are not supported by this build." }
        if (variants.isNotEmpty()) return Playlist(variants.sortedByDescending { it.bandwidth }, emptyList(), null, false)
        require(endList) { "Live HLS playlists cannot be downloaded as a completed file." }
        require(segments.isNotEmpty()) { "HLS playlist contains no media segments." }
        require(pendingRange == null) { "HLS playlist ends with an unused byte range." }
        return Playlist(emptyList(), segments, initSegment, true, segmentRanges, segmentKeys, sequenceNumbers)
    }

    private fun parseIv(raw: String?): ByteArray? {
        if (raw.isNullOrBlank()) return null
        val hex = raw.removePrefix("0x").removePrefix("0X")
        require(hex.isNotEmpty() && hex.length <= 32 && hex.all { it in "0123456789abcdefABCDEF" }) {
            "HLS AES-128 IV must be a hexadecimal value of at most 128 bits."
        }
        val padded = hex.padStart(32, '0')
        return ByteArray(16) { index ->
            padded.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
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
