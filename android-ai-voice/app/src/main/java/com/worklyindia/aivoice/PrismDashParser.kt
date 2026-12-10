package com.worklyindia.aivoice

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.net.URI
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory

/** Bounded parser for static, single-adaptation-set DASH MPDs. */
internal object PrismDashParser {
    data class Manifest(
        val initSegment: URI?,
        val segments: List<URI>,
        val extension: String,
        val representationId: String,
        val bandwidth: Long
    )

    fun parse(text: String, baseUrl: String): Manifest {
        require(text.length <= MAX_MPD_CHARS) { "DASH MPD exceeds the 4 MB safety limit." }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
        val mpd = document.documentElement
        require(localName(mpd) == "MPD") { "This is not a DASH MPD manifest." }
        require(!mpd.getAttribute("type").equals("dynamic", true)) {
            "Live/dynamic DASH manifests are not supported yet."
        }
        require(mpd.getElementsByTagName("ContentProtection").length == 0 &&
            mpd.getElementsByTagNameNS("*", "ContentProtection").length == 0) {
            "Protected/DRM DASH content is not supported."
        }
        val periods = children(mpd, "Period")
        require(periods.size == 1) { "DASH MPDs with multiple periods are not supported yet." }
        val period = periods.single()
        val adaptations = children(period, "AdaptationSet")
        require(adaptations.size == 1) {
            "This DASH MPD has separate audio/video adaptation sets; muxed DASH selection is not supported yet."
        }
        val adaptation = adaptations.single()
        val representations = children(adaptation, "Representation")
        require(representations.isNotEmpty()) { "DASH MPD contains no representations." }
        val representation = representations.maxByOrNull { it.getAttribute("bandwidth").toLongOrNull() ?: 0L }!!
        val id = representation.getAttribute("id").ifBlank { "default" }
        require(id.matches(Regex("[A-Za-z0-9_.-]{1,128}"))) { "DASH representation ID contains unsupported characters." }
        val bandwidth = representation.getAttribute("bandwidth").toLongOrNull() ?: 0L
        val mime = representation.getAttribute("mimeType").ifBlank { adaptation.getAttribute("mimeType") }
        val codecs = representation.getAttribute("codecs").ifBlank { adaptation.getAttribute("codecs") }
        val extension = when {
            mime.startsWith("audio/", true) -> ".m4a"
            mime.startsWith("video/", true) && codecs.contains("mp4a", true) -> ".mp4"
            mime.startsWith("video/", true) -> throw IllegalArgumentException(
                "This DASH representation appears to be video-only. Choose a muxed audio/video representation."
            )
            else -> ".mp4"
        }

        var resolvedBase = URI(baseUrl)
        resolvedBase = resolveBase(resolvedBase, mpd)
        resolvedBase = resolveBase(resolvedBase, period)
        resolvedBase = resolveBase(resolvedBase, adaptation)
        resolvedBase = resolveBase(resolvedBase, representation)

        val segmentList = children(representation, "SegmentList").firstOrNull()
            ?: children(adaptation, "SegmentList").firstOrNull()
            ?: children(period, "SegmentList").firstOrNull()
            ?: children(mpd, "SegmentList").firstOrNull()
        val segmentTemplate = children(representation, "SegmentTemplate").firstOrNull()
            ?: children(adaptation, "SegmentTemplate").firstOrNull()
            ?: children(period, "SegmentTemplate").firstOrNull()
            ?: children(mpd, "SegmentTemplate").firstOrNull()

        val init: URI?
        val segments: List<URI>
        when {
            segmentList != null -> {
                init = children(segmentList, "Initialization").firstOrNull()?.let { element ->
                    require(element.getAttribute("range").isBlank()) { "DASH initialization byte ranges are not supported." }
                    element.getAttribute("sourceURL").takeIf { it.isNotBlank() }?.let { resolvedBase.resolve(it) }
                }
                val urls = children(segmentList, "SegmentURL")
                require(urls.isNotEmpty() && urls.size <= MAX_SEGMENTS) { "DASH SegmentList is empty or too large." }
                require(urls.all { it.getAttribute("mediaRange").isBlank() }) {
                    "DASH segment byte ranges are not supported yet."
                }
                segments = urls.map { element ->
                    val media = element.getAttribute("media")
                    require(media.isNotBlank()) { "DASH SegmentURL has no media URL." }
                    resolvedBase.resolve(media)
                }
            }
            segmentTemplate != null -> {
                val media = segmentTemplate.getAttribute("media")
                require(media.isNotBlank()) { "DASH SegmentTemplate has no media pattern." }
                val timescale = segmentTemplate.getAttribute("timescale").toLongOrNull() ?: 1L
                require(timescale in 1L..1_000_000_000L) { "DASH timescale must be positive and bounded." }
                require(segmentTemplate.getAttribute("presentationTimeOffset").isBlank() ||
                    segmentTemplate.getAttribute("presentationTimeOffset") == "0") {
                    "DASH presentationTimeOffset is not supported yet."
                }
                val startNumber = segmentTemplate.getAttribute("startNumber").toLongOrNull() ?: 1L
                require(startNumber >= 0L) { "DASH startNumber must not be negative." }
                val periodDuration = period.getAttribute("duration").ifBlank { mpd.getAttribute("mediaPresentationDuration") }
                require(periodDuration.isNotBlank()) { "DASH MPD needs a finite Period duration." }
                val durationMillis = Duration.parse(periodDuration).toMillis()
                require(durationMillis > 0L) { "DASH Period duration must be positive." }
                val initPattern = segmentTemplate.getAttribute("initialization")
                init = initPattern.takeIf { it.isNotBlank() }?.let {
                    resolvedBase.resolve(expandTemplate(it, id, bandwidth, startNumber, 0L))
                }
                val timeline = children(segmentTemplate, "SegmentTimeline").firstOrNull()
                if (timeline != null) {
                    val entries = children(timeline, "S")
                    require(entries.isNotEmpty()) { "DASH SegmentTimeline is empty." }
                    var currentTime = 0L
                    var number = startNumber
                    val expanded = mutableListOf<URI>()
                    val periodTicks = durationMillis.toDouble() * timescale / 1000.0
                    entries.forEachIndexed { entryIndex, entry ->
                        val duration = entry.getAttribute("d").toLongOrNull()
                            ?: throw IllegalArgumentException("DASH SegmentTimeline entry has no duration.")
                        require(duration > 0L) { "DASH SegmentTimeline duration must be positive." }
                        val explicitTime = entry.getAttribute("t").takeIf { it.isNotBlank() }?.toLongOrNull()
                        if (explicitTime != null) {
                            require(explicitTime >= currentTime) { "DASH SegmentTimeline timestamps must be monotonic." }
                            currentTime = explicitTime
                        }
                        val repeats = entry.getAttribute("r").takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
                        val segmentCount = when {
                            repeats >= 0 -> repeats + 1
                            repeats == -1 -> {
                                val nextTime = entries.drop(entryIndex + 1)
                                    .firstNotNullOfOrNull { it.getAttribute("t").takeIf(String::isNotBlank)?.toLongOrNull() }
                                    ?: kotlin.math.ceil(periodTicks).toLong()
                                require(nextTime > currentTime) { "DASH negative repeat has no finite time window." }
                                kotlin.math.ceil((nextTime - currentTime).toDouble() / duration.toDouble()).toInt()
                            }
                            else -> throw IllegalArgumentException("DASH SegmentTimeline repeat value is invalid.")
                        }
                        require(segmentCount in 1..MAX_SEGMENTS && expanded.size + segmentCount <= MAX_SEGMENTS) {
                            "DASH SegmentTimeline exceeds the segment limit."
                        }
                        repeat(segmentCount) {
                            expanded += resolvedBase.resolve(expandTemplate(media, id, bandwidth, number, currentTime))
                            number++
                            currentTime = Math.addExact(currentTime, duration)
                        }
                    }
                    require(currentTime.toDouble() <= periodTicks + timescale.toDouble()) {
                        "DASH SegmentTimeline extends beyond the declared Period duration."
                    }
                    segments = expanded
                } else {
                    val duration = segmentTemplate.getAttribute("duration").toLongOrNull()
                        ?: throw IllegalArgumentException("DASH SegmentTemplate needs duration or SegmentTimeline.")
                    require(duration > 0L) { "DASH segment duration must be positive." }
                    val count = kotlin.math.ceil(durationMillis.toDouble() * timescale / (duration.toDouble() * 1000.0)).toInt()
                    require(count in 1..MAX_SEGMENTS) { "DASH segment count exceeds the safety limit." }
                    segments = (0 until count).map { index ->
                        resolvedBase.resolve(expandTemplate(media, id, bandwidth, startNumber + index, (index * duration)))
                    }
                }
            }
            else -> {
                require(!resolvedBase.path.endsWith(".mpd", true)) {
                    "DASH MPD has no SegmentList, SegmentTemplate, or media BaseURL."
                }
                init = null
                segments = listOf(resolvedBase)
            }
        }
        require(segments.all { it.scheme.equals("http", true) || it.scheme.equals("https", true) }) {
            "DASH manifest contains an unsupported segment URL."
        }
        require(init == null || init.scheme.equals("http", true) || init.scheme.equals("https", true)) {
            "DASH initialization URL uses an unsupported protocol."
        }
        return Manifest(init, segments, extension, id, bandwidth)
    }

    private fun resolveBase(base: URI, parent: Element): URI {
        val child = children(parent, "BaseURL").firstOrNull() ?: return base
        val value = child.textContent.trim()
        require(value.isNotBlank()) { "DASH BaseURL is empty." }
        return base.resolve(value)
    }

    private fun expandTemplate(pattern: String, id: String, bandwidth: Long, number: Long, time: Long): String {
        var value = pattern.replace("$" + "RepresentationID$", id)
            .replace("$" + "Bandwidth$", bandwidth.toString())
            .replace("$" + "Time$", time.toString())
        val token = Regex("""\${'$'}Number(?:%0(\d+)d)?\${'$'}""")
        value = token.replace(value) { match ->
            val width = match.groupValues[1].toIntOrNull()?.coerceIn(1, 12) ?: 0
            if (width > 0) number.toString().padStart(width, '0') else number.toString()
        }
        require(!value.contains('$')) { "DASH template uses an unsupported placeholder." }
        return value
    }

    private fun children(parent: Element, name: String): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = parent.childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node.nodeType == Node.ELEMENT_NODE && localName(node) == name) result += node as Element
        }
        return result
    }

    private fun localName(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

    const val MAX_MPD_CHARS = 4 * 1024 * 1024
    const val MAX_SEGMENTS = 10_000
}
