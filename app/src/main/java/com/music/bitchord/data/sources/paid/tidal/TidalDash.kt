package com.music.bitchord.data.sources.paid.tidal

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.math.BigInteger
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToLong

/**
 * Codec-aware Tidal DASH MPD parser and segment plan expander.
 * Rejects DRM-protected manifests (`<ContentProtection>`) and expands `SegmentTemplate`,
 * `SegmentList`, and `SegmentBase` into absolute upstream init/media URLs + total duration.
 */
internal object TidalDash {
    const val DEFAULT_RATE = 96_000
    const val MAX_MANIFEST_BYTES = 4 * 1024 * 1024
    private const val MAX_SEGMENTS = 4096

    enum class CodecKind { FLAC, ALAC, EC3, AAC, OTHER, UNKNOWN }

    data class Representation(
        val id: String,
        val codec: String,
        val mimeType: String,
        val bandwidth: Long?,
        val sampleRate: Int?,
        val bitDepth: Int?,
        val channels: Int?,
        val codecKind: CodecKind,
        val initUrl: String?,
        val mediaUrls: List<String>,
        val durationMs: Long?,
    )

    data class Analysis(
        val protected: Boolean,
        val representations: List<Representation>,
    )

    private val FLAC_REP_ID = Regex("FLAC(?:_[A-Z0-9]+)*,(\\d+),(\\d{1,2})", RegexOption.IGNORE_CASE)
    private val ISO_DURATION = Regex("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?$")
    private val TEMPLATE_TOKEN = Regex("^([A-Za-z]+)(%0?\\d+d)?$")
    private val ADDRESSING = listOf("SegmentTemplate", "SegmentList", "SegmentBase")

    fun codecKind(codec: String?): CodecKind {
        val c = codec?.trim()?.lowercase().orEmpty()
        if (c.isEmpty()) return CodecKind.UNKNOWN
        return when {
            c.contains("flac") -> CodecKind.FLAC
            c.contains("alac") -> CodecKind.ALAC
            c.contains("ec-3") || c.contains("ec3") || c.contains("eac3") || c.contains("e-ac-3") -> CodecKind.EC3
            c.contains("mp4a") || c.contains("aac") -> CodecKind.AAC
            else -> CodecKind.OTHER
        }
    }

    fun analyze(xml: String, baseUrl: String? = null): Analysis? {
        val doc = parseSecurely(xml) ?: return null
        val root = doc.documentElement ?: return null
        if (hasContentProtection(root)) {
            return Analysis(protected = true, representations = emptyList())
        }
        val mpdDurationMs = parseIsoDurationMs(attr(root, "mediaPresentationDuration"))
        val mpdBase = firstBaseUrl(root, baseUrl)
        val reps = ArrayList<Representation>()

        for (period in childElements(root, "Period")) {
            val periodBase = firstBaseUrl(period, mpdBase)
            val periodDurationMs = parseIsoDurationMs(attr(period, "duration")) ?: mpdDurationMs
            for (adaptation in childElements(period, "AdaptationSet")) {
                val contentType = attr(adaptation, "contentType")
                val adaptMime = attr(adaptation, "mimeType")
                val isAudio = when {
                    contentType.isNotBlank() -> contentType.equals("audio", ignoreCase = true)
                    adaptMime.isNotBlank() -> adaptMime.startsWith("audio/", ignoreCase = true)
                    else -> true
                }
                if (!isAudio) continue
                val adaptBase = firstBaseUrl(adaptation, periodBase)

                for (rep in childElements(adaptation, "Representation")) {
                    val repBase = firstBaseUrl(rep, adaptBase)
                    val plan = extractPlan(listOf(period, adaptation, rep), rep, repBase, periodDurationMs) ?: continue
                    val id = attr(rep, "id")
                    val codec = attr(rep, "codecs").ifBlank { attr(adaptation, "codecs") }
                    val mime = attr(rep, "mimeType").ifBlank { adaptMime }
                    var rate = attr(rep, "audioSamplingRate").ifBlank { attr(adaptation, "audioSamplingRate") }
                        .toIntOrNull()?.takeIf { it in 8000..384000 }
                    var depth = attr(rep, "audioBitDepth").ifBlank { attr(adaptation, "audioBitDepth") }
                        .ifBlank { attr(rep, "bitDepth").ifBlank { attr(adaptation, "bitDepth") } }
                        .toIntOrNull()?.takeIf { it in 8..32 }
                    if (rate == null || depth == null) {
                        FLAC_REP_ID.matchEntire(id)?.let { m ->
                            if (rate == null) rate = m.groupValues[1].toIntOrNull()?.takeIf { it in 8000..384000 }
                            if (depth == null) depth = m.groupValues[2].toIntOrNull()?.takeIf { it in 8..32 }
                        }
                    }
                    val kind = codecKind(codec).let { explicit ->
                        if (explicit != CodecKind.UNKNOWN) explicit
                        else when {
                            mime.contains("flac", true) -> CodecKind.FLAC
                            mime.contains("ec-3", true) || mime.contains("eac3", true) -> CodecKind.EC3
                            else -> CodecKind.UNKNOWN
                        }
                    }
                    reps += Representation(
                        id = id,
                        codec = codec,
                        mimeType = mime,
                        bandwidth = attr(rep, "bandwidth").toLongOrNull()?.takeIf { it > 0 },
                        sampleRate = rate,
                        bitDepth = depth,
                        channels = channelValue(rep) ?: channelValue(adaptation),
                        codecKind = kind,
                        initUrl = plan.initUrl,
                        mediaUrls = plan.mediaUrls,
                        durationMs = plan.durationMs,
                    )
                }
            }
        }
        return Analysis(protected = false, representations = reps)
    }

    fun best(analysis: Analysis?, preferred: CodecKind? = null): Representation? {
        if (analysis == null || analysis.protected) return null
        val pool = if (preferred == null) analysis.representations else analysis.representations.filter { it.codecKind == preferred }
        if (pool.isEmpty()) return null
        return pool.maxWithOrNull(
            compareBy<Representation> { if (it.codecKind == CodecKind.FLAC || it.codecKind == CodecKind.ALAC) 1 else 0 }
                .thenBy { it.bitDepth ?: 0 }
                .thenBy { it.sampleRate ?: 0 }
                .thenBy { it.bandwidth ?: 0L }
                .thenBy { it.channels ?: 0 },
        )
    }

    private data class Plan(val initUrl: String?, val mediaUrls: List<String>, val durationMs: Long?)
    private data class TimelineSeg(val time: Long, val duration: Long)

    private fun extractPlan(scopes: List<Element>, rep: Element, baseUrl: String?, periodDurationMs: Long?): Plan? {
        var kind: String? = null
        for (scope in scopes) {
            for (name in ADDRESSING) {
                if (childElements(scope, name).isNotEmpty()) {
                    kind = name
                    break
                }
            }
        }
        val addressingKind = kind ?: return null
        val chain = scopes.mapNotNull { childElements(it, addressingKind).lastOrNull() }
        if (chain.isEmpty()) return null
        return when (addressingKind) {
            "SegmentTemplate" -> fromTemplate(chain, rep, baseUrl, periodDurationMs)
            "SegmentList" -> fromList(chain, baseUrl, periodDurationMs)
            "SegmentBase" -> fromBase(baseUrl, periodDurationMs)
            else -> null
        }
    }

    private fun fromTemplate(chain: List<Element>, rep: Element, baseUrl: String?, periodDurationMs: Long?): Plan? {
        val timescale = mergedAttr(chain, "timescale")?.toLongOrNull()?.takeIf { it > 0 } ?: 1L
        val startNumber = mergedAttr(chain, "startNumber")?.toLongOrNull() ?: 1L
        val duration = mergedAttr(chain, "duration")?.toLongOrNull()?.takeIf { it > 0 }
        val mediaTemplate = mergedAttr(chain, "media") ?: return null
        val initTemplate = mergedAttr(chain, "initialization")
        val initEl = mergedChild(chain, "Initialization")
        val timelineEl = mergedChild(chain, "SegmentTimeline")
        val repId = attr(rep, "id")
        val bandwidth = attr(rep, "bandwidth").toLongOrNull()?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0

        val segs: List<TimelineSeg> = if (timelineEl != null) {
            expandTimeline(timelineEl, timescale, periodDurationMs) ?: return null
        } else {
            val d = duration ?: return null
            val period = periodDurationMs?.takeIf { it > 0 } ?: return null
            val num = BigInteger.valueOf(period).multiply(BigInteger.valueOf(timescale))
            val den = BigInteger.valueOf(d).multiply(BigInteger.valueOf(1000))
            val count = num.add(den).subtract(BigInteger.ONE).divide(den).toLong()
            if (count <= 0 || count > MAX_SEGMENTS) return null
            (0 until count.toInt()).map { i -> TimelineSeg(i.toLong() * d, d) }
        }
        if (segs.isEmpty() || segs.size > MAX_SEGMENTS) return null

        val initUrl = when {
            initTemplate != null -> resolveUrl(expandTemplate(initTemplate, repId, bandwidth, 0L, 0L) ?: return null, baseUrl)
            initEl != null -> attr(initEl, "sourceURL").takeIf { it.isNotBlank() }?.let { resolveUrl(it, baseUrl) }
            else -> null
        }
        val mediaUrls = ArrayList<String>(segs.size)
        for ((i, seg) in segs.withIndex()) {
            val raw = expandTemplate(mediaTemplate, repId, bandwidth, startNumber + i, seg.time) ?: return null
            val url = resolveUrl(raw, baseUrl) ?: return null
            mediaUrls += url
        }
        val timelineMs = segs.sumOf { it.duration }.let { if (timescale > 0) it * 1000L / timescale else 0L }
        return Plan(initUrl, mediaUrls, timelineMs.takeIf { it > 0 } ?: periodDurationMs)
    }

    private fun fromList(chain: List<Element>, baseUrl: String?, periodDurationMs: Long?): Plan? {
        val timescale = mergedAttr(chain, "timescale")?.toLongOrNull()?.takeIf { it > 0 } ?: 1L
        val duration = mergedAttr(chain, "duration")?.toLongOrNull()?.takeIf { it > 0 }
        val initEl = mergedChild(chain, "Initialization")
        val timelineEl = mergedChild(chain, "SegmentTimeline")
        val host = chain.lastOrNull { childElements(it, "SegmentURL").isNotEmpty() } ?: return null
        val segEls = childElements(host, "SegmentURL")
        if (segEls.isEmpty() || segEls.size > MAX_SEGMENTS) return null
        val initUrl = initEl?.let { attr(it, "sourceURL").takeIf { s -> s.isNotBlank() }?.let { s -> resolveUrl(s, baseUrl) } }
        val mediaUrls = segEls.mapNotNull { el -> attr(el, "media").takeIf { it.isNotBlank() }?.let { resolveUrl(it, baseUrl) } }
        if (mediaUrls.isEmpty()) return null
        val totalMs = timelineEl?.let { expandTimeline(it, timescale, periodDurationMs)?.sumOf { s -> s.duration }?.let { d -> d * 1000L / timescale } }
            ?: duration?.let { (it * mediaUrls.size * 1000L) / timescale }
            ?: periodDurationMs
        return Plan(initUrl, mediaUrls, totalMs)
    }

    private fun fromBase(baseUrl: String?, periodDurationMs: Long?): Plan? {
        val url = baseUrl?.takeIf { it.startsWith("http", true) } ?: return null
        return Plan(null, listOf(url), periodDurationMs)
    }

    private fun expandTimeline(el: Element, timescale: Long, periodDurationMs: Long?): List<TimelineSeg>? {
        val sEls = childElements(el, "S")
        if (sEls.isEmpty()) return null
        val out = ArrayList<TimelineSeg>()
        var currentTime = 0L
        for ((idx, s) in sEls.withIndex()) {
            val d = attr(s, "d").toLongOrNull()?.takeIf { it > 0 } ?: return null
            attr(s, "t").toLongOrNull()?.let { currentTime = it }
            val r = attr(s, "r").toLongOrNull() ?: 0L
            val repeats: Long = if (r >= 0) {
                r + 1L
            } else {
                val nextT = sEls.getOrNull(idx + 1)?.let { attr(it, "t").toLongOrNull() }
                val endT = nextT ?: periodDurationMs?.let { (it * timescale) / 1000L } ?: return null
                val span = endT - currentTime
                if (span <= 0) 1L else (span + d - 1L) / d
            }
            if (repeats <= 0 || out.size + repeats > MAX_SEGMENTS) return null
            repeat(repeats.toInt()) {
                out += TimelineSeg(currentTime, d)
                currentTime += d
            }
        }
        return out
    }

    private fun expandTemplate(template: String, repId: String, bandwidth: Int, number: Long, time: Long): String? {
        val sb = StringBuilder(template.length + 16)
        var i = 0
        while (i < template.length) {
            if (template[i] != '$') {
                sb.append(template[i++])
                continue
            }
            val end = template.indexOf('$', i + 1)
            if (end < 0) return null
            if (end == i + 1) {
                sb.append('$')
                i = end + 1
                continue
            }
            val token = template.substring(i + 1, end)
            val m = TEMPLATE_TOKEN.matchEntire(token) ?: return null
            val name = m.groupValues[1]
            val fmt = m.groupValues[2].ifEmpty { null }
            when (name) {
                "RepresentationID" -> sb.append(repId)
                "Number" -> sb.append(if (fmt != null) String.format(fmt, number) else number.toString())
                "Time" -> sb.append(if (fmt != null) String.format(fmt, time) else time.toString())
                "Bandwidth" -> sb.append(if (fmt != null) String.format(fmt, bandwidth) else bandwidth.toString())
                else -> return null
            }
            i = end + 1
        }
        return sb.toString()
    }

    private fun parseIsoDurationMs(raw: String): Long? {
        if (raw.isBlank()) return null
        val m = ISO_DURATION.matchEntire(raw.trim()) ?: return null
        val days = m.groupValues[1].toLongOrNull() ?: 0L
        val hours = m.groupValues[2].toLongOrNull() ?: 0L
        val mins = m.groupValues[3].toLongOrNull() ?: 0L
        val secs = m.groupValues[4].toDoubleOrNull() ?: 0.0
        val total = (((days * 24 + hours) * 60 + mins) * 60.0 + secs) * 1000.0
        return total.roundToLong().takeIf { it > 0 }
    }

    private fun hasContentProtection(node: Node): Boolean {
        if (node is Element && localName(node) == "ContentProtection") return true
        val children = node.childNodes
        for (i in 0 until children.length) {
            if (hasContentProtection(children.item(i))) return true
        }
        return false
    }

    private fun firstBaseUrl(el: Element, fallback: String?): String? {
        val raw = childElements(el, "BaseURL").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            ?: return fallback
        return resolveUrl(raw, fallback) ?: fallback
    }

    private fun resolveUrl(value: String, base: String?): String? {
        val trimmed = value.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        val root = base?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { URI(root).resolve(trimmed).toString() }.getOrNull()
    }

    private fun mergedAttr(chain: List<Element>, name: String): String? {
        for (i in chain.indices.reversed()) {
            val v = attr(chain[i], name)
            if (v.isNotEmpty()) return v
        }
        return null
    }

    private fun mergedChild(chain: List<Element>, name: String): Element? {
        for (i in chain.indices.reversed()) {
            childElements(chain[i], name).lastOrNull()?.let { return it }
        }
        return null
    }

    private fun childElements(el: Element, name: String): List<Element> {
        val out = ArrayList<Element>()
        val children = el.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (localName(child) == name) out += child
        }
        return out
    }

    private fun channelValue(el: Element): Int? =
        childElements(el, "AudioChannelConfiguration").firstOrNull()
            ?.let { attr(it, "value").toIntOrNull()?.takeIf { c -> c in 1..32 } }

    private fun attr(el: Element, name: String): String = el.getAttribute(name).trim()

    private fun localName(el: Element): String =
        el.localName?.takeIf { it.isNotBlank() } ?: el.tagName.substringAfter(':')

    private fun parseSecurely(xml: String): Document? = try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        factory.isValidating = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching {
            factory.isXIncludeAware = false
            factory.isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.parse(InputSource(StringReader(xml)))
    } catch (_: Exception) {
        null
    }
}
