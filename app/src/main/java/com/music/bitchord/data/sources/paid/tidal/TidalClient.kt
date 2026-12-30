package com.music.bitchord.data.sources.paid.tidal

import com.music.bitchord.data.NativeStreamRegistry
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.paid.GrowingFileStream
import com.music.bitchord.data.sources.paid.NativeAudio
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.PaidHttp
import com.music.bitchord.data.sources.paid.array
import com.music.bitchord.data.sources.paid.bool
import com.music.bitchord.data.sources.paid.long
import com.music.bitchord.data.sources.paid.obj
import com.music.bitchord.data.sources.paid.stringList
import com.music.bitchord.data.sources.paid.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.Source
import okio.source
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class TidalTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSec: Int?,
    val artworkUrl: String?,
    val isDolbyAtmos: Boolean,
    val isHiRes: Boolean,
    val audioQuality: String?,
    val explicit: Boolean?,
)

internal data class TidalResolvedStream(
    val url: String,
    val format: StreamFormat,
    val belowRequest: Boolean = false,
    val upstreamUrl: String? = null,
)

internal class TidalAuthExpiredException : IOException("Tidal session expired or invalid")

/**
 * Native Tidal API client: dual-token OAuth session with automatic 401 refresh, catalogue search
 * preserving Stereo / Dolby Atmos and Explicit / Clean editions, direct CDN URLs for CD FLAC/AAC,
 * and in-process DASH → native FLAC (with 36-bit `totalSamples`) or raw E-AC-3 JOC assembly
 * served through [NativeStreamRegistry].
 */
internal class TidalClient {

    private val lock = Any()
    private var session: TidalSession? = null
    private var sessionToken: String? = null
    private val noAtmosTracks = ConcurrentHashMap.newKeySet<String>()

    fun reset() {
        synchronized(lock) {
            session = null
            sessionToken = null
        }
        noAtmosTracks.clear()
    }

    @Throws(IOException::class)
    fun ensureSession(force: Boolean = false): TidalSession {
        val token = PaidAccountStore.getSecret(PaidAccountStore.KEY_TIDAL_REFRESH_TOKEN)
            ?: throw TidalAuthExpiredException()
        if (!force) {
            synchronized(lock) {
                val cur = session
                if (cur != null && sessionToken == token) return cur
            }
        }
        val opened = TidalAuth.open(token) ?: run {
            reset()
            throw TidalAuthExpiredException()
        }
        synchronized(lock) {
            session = opened
            sessionToken = token
        }
        return opened
    }

    @Throws(IOException::class)
    fun search(query: String, limit: Int = 20): List<TidalTrack> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        var active = ensureSession()
        val url = "https://api.tidal.com/v1/search/tracks?query=${PaidHttp.percentEncode(q)}" +
            "&limit=$limit&countryCode=${PaidHttp.percentEncode(active.country)}"
        var resp = get(url, active.accessToken)
        if (resp.status == 401) {
            active = ensureSession(force = true)
            resp = get(url, active.accessToken)
        }
        if (resp.status == 401) throw TidalAuthExpiredException()
        if (resp.status !in 200..299) return emptyList()
        val items = PaidHttp.parseJsonObject(resp.bodyText())?.array("items") ?: return emptyList()

        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        val out = ArrayList<TidalTrack>()
        for (el in items) {
            val o = el as? JsonObject ?: continue
            val id = o.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (!seenIds.add(id)) continue
            val artists = o.array("artists")
                ?.mapNotNull { (it as? JsonObject).text("name")?.takeIf { n -> n.isNotBlank() } }
                ?.joinToString(", ")
                .orEmpty()
            val artist = artists.ifBlank { o.obj("artist").text("name").orEmpty() }
            val album = o.obj("album")
            val modes = LinkedHashSet<String>()
            o.stringList("audioModes").forEach { modes += it.uppercase() }
            o.text("audioMode")?.trim()?.takeIf { it.isNotEmpty() }?.let { modes += it.uppercase() }
            val rawQuality = o.text("audioQuality")?.trim()?.takeIf { it.isNotEmpty() }
            val upperQ = rawQuality?.uppercase()
            val atmos = "DOLBY_ATMOS" in modes || upperQ == "DOLBY_ATMOS" || o.bool("atmos")
            val hires = !atmos && (upperQ?.contains("HI_RES") == true || upperQ?.contains("HIRES") == true)
            val explicit = if (o.containsKey("explicit") && o["explicit"] !is JsonNull) o.bool("explicit") else null
            val dur = o.long("duration")?.toInt()
            val title = o.text("title").orEmpty()

            val dedupKey = listOf(
                title.trim().lowercase(),
                artist.trim().lowercase(),
                dur?.toString().orEmpty(),
                upperQ.orEmpty(),
                modes.joinToString(","),
                explicit?.toString().orEmpty(),
            ).joinToString("|")
            if (!seenKeys.add(dedupKey)) continue

            out += TidalTrack(
                id = id,
                title = title,
                artist = artist,
                album = album.text("title")?.takeIf { it.isNotBlank() },
                durationSec = dur,
                artworkUrl = normalizeArtwork(album.text("cover")),
                isDolbyAtmos = atmos,
                isHiRes = hires,
                audioQuality = if (atmos) "DOLBY_ATMOS" else rawQuality,
                explicit = explicit,
            )
        }
        return out
    }

    @Throws(IOException::class)
    fun resolveStream(trackId: String, tier: String, atmosWanted: Boolean): TidalResolvedStream? {
        var active = ensureSession()
        var refreshed = false
        fun refreshOnce(): Boolean {
            if (refreshed) return false
            refreshed = true
            active = ensureSession(force = true)
            return true
        }

        // 1) Dolby Atmos via OpenAPI trackManifests (EAC3_JOC)
        if (atmosWanted && trackId !in noAtmosTracks) {
            var outcome = openApiManifest(active, trackId, listOf("EAC3_JOC"))
            if (outcome.unauthorized && refreshOnce()) {
                outcome = openApiManifest(active, trackId, listOf("EAC3_JOC"))
            }
            if (outcome.unauthorized) {
                reset()
                throw TidalAuthExpiredException()
            }
            val xml = outcome.xml
            if (xml != null) {
                val analysis = TidalDash.analyze(xml, null)
                val rep = TidalDash.best(analysis, TidalDash.CodecKind.EC3)
                if (rep != null) {
                    val url = registerDashManifest(xml)
                    return TidalResolvedStream(
                        url = url,
                        format = StreamFormat(
                            codec = "eac3-joc",
                            kbps = rep.bandwidth?.let { (it / 1000L).toInt() },
                            sampleRateHz = rep.sampleRate ?: 48_000,
                        ),
                        upstreamUrl = rep.initUrl ?: rep.mediaUrls.firstOrNull(),
                    )
                }
            }
            if (outcome.permanent || outcome.noAtmos) {
                if (noAtmosTracks.size >= 512) noAtmosTracks.clear()
                noAtmosTracks += trackId
            }
        }

        // 2) Standard playback ladder
        val steps = ladderFor(tier)
        var fallbackLossy: TidalResolvedStream? = null
        for (step in steps) {
            var attempt = playbackInfo(active, trackId, step)
            if (attempt.status == 401 && refreshOnce()) {
                attempt = playbackInfo(active, trackId, step)
            }
            if (attempt.status == 401) {
                reset()
                throw TidalAuthExpiredException()
            }
            val stream = attempt.stream
            if (stream != null) {
                if (stream.format.isLossless == true) return stream
                if (fallbackLossy == null) fallbackLossy = stream
            }
        }

        // 3) Hi-Res OpenAPI fallback when standard playback didn't yield FLAC
        if (tier == "HI_RES_LOSSLESS" || tier == "LOSSLESS") {
            var outcome = openApiManifest(active, trackId, listOf("FLAC_HIRES", "FLAC"))
            if (outcome.unauthorized && refreshOnce()) {
                outcome = openApiManifest(active, trackId, listOf("FLAC_HIRES", "FLAC"))
            }
            val xml = outcome.xml
            if (xml != null) {
                val analysis = TidalDash.analyze(xml, null)
                val rep = TidalDash.best(analysis, TidalDash.CodecKind.FLAC)
                if (rep != null) {
                    val url = registerDashManifest(xml)
                    val rate = rep.sampleRate ?: TidalDash.DEFAULT_RATE
                    val depth = rep.bitDepth ?: if (rate > 48_000) 24 else 16
                    return TidalResolvedStream(
                        url = url,
                        format = StreamFormat(
                            codec = "flac",
                            sampleRateHz = rate,
                            bitDepth = depth,
                        ),
                        upstreamUrl = rep.initUrl ?: rep.mediaUrls.firstOrNull(),
                    )
                }
            }
        }

        return fallbackLossy?.copy(belowRequest = tier == "HI_RES_LOSSLESS" || tier == "LOSSLESS")
    }

    private data class PlaybackAttempt(val stream: TidalResolvedStream?, val status: Int)

    private fun playbackInfo(active: TidalSession, trackId: String, step: String): PlaybackAttempt {
        val url = "https://api.tidal.com/v1/tracks/$trackId/playbackinfopostpaywall" +
            "?audioquality=$step&playbackmode=STREAM&assetpresentation=FULL" +
            "&countryCode=${PaidHttp.percentEncode(active.country)}"
        val resp = get(url, active.tokenFor(step))
        if (resp.status !in 200..299) return PlaybackAttempt(null, resp.status)
        val body = PaidHttp.parseJsonObject(resp.bodyText()) ?: return PlaybackAttempt(null, resp.status)
        val encoded = body.text("manifest")?.takeIf { it.isNotBlank() } ?: return PlaybackAttempt(null, resp.status)
        val manifest = runCatching { String(TidalAuth.decodeBase64(encoded), Charsets.UTF_8) }.getOrNull()
            ?: return PlaybackAttempt(null, resp.status)
        val mime = body.text("manifestMimeType").orEmpty()
        val granted = body.text("audioQuality")

        if (mime.contains("dash", true) || manifest.trimStart().startsWith("<")) {
            val analysis = TidalDash.analyze(manifest, url) ?: return PlaybackAttempt(null, resp.status)
            val rep = TidalDash.best(analysis) ?: return PlaybackAttempt(null, resp.status)
            val kind = if (rep.codecKind != TidalDash.CodecKind.UNKNOWN) rep.codecKind
            else if (granted.equals("HIGH", true) || granted.equals("LOW", true)) TidalDash.CodecKind.AAC
            else TidalDash.CodecKind.FLAC

            val virtualUrl = registerDashManifest(manifest)
            val upstream = rep.initUrl ?: rep.mediaUrls.firstOrNull()
            return when (kind) {
                TidalDash.CodecKind.FLAC -> {
                    val rate = rep.sampleRate ?: TidalDash.DEFAULT_RATE
                    val depth = rep.bitDepth ?: if (rate > 48_000) 24 else 16
                    PlaybackAttempt(
                        TidalResolvedStream(virtualUrl, StreamFormat(codec = "flac", sampleRateHz = rate, bitDepth = depth), upstreamUrl = upstream),
                        resp.status,
                    )
                }
                TidalDash.CodecKind.EC3 -> {
                    PlaybackAttempt(
                        TidalResolvedStream(virtualUrl, StreamFormat(codec = "eac3-joc", sampleRateHz = rep.sampleRate ?: 48_000), upstreamUrl = upstream),
                        resp.status,
                    )
                }
                else -> {
                    PlaybackAttempt(
                        TidalResolvedStream(
                            virtualUrl,
                            StreamFormat(
                                codec = if (kind == TidalDash.CodecKind.ALAC) "alac" else "aac",
                                kbps = rep.bandwidth?.let { (it / 1000L).toInt() },
                                sampleRateHz = rep.sampleRate ?: 44_100,
                                bitDepth = if (kind == TidalDash.CodecKind.ALAC) rep.bitDepth else null,
                            ),
                            upstreamUrl = upstream,
                        ),
                        resp.status,
                    )
                }
            }
        }

        // Progressive BTS JSON manifest (direct CDN HTTPS URL)
        val parsed = PaidHttp.parseJsonObject(manifest) ?: return PlaybackAttempt(null, resp.status)
        val first = parsed.array("urls")?.firstOrNull()
        val streamUrl = when (first) {
            is JsonObject -> first.text("u")
            is JsonPrimitive -> first.content
            else -> null
        }?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            ?: return PlaybackAttempt(null, resp.status)
        val codecs = parsed.text("codecs").orEmpty()
        val format = if (codecs.contains("flac", true)) {
            StreamFormat(codec = "flac", sampleRateHz = 44_100, bitDepth = 16)
        } else {
            val kbps = when (granted?.uppercase()) {
                "HIGH" -> 320
                "LOW" -> 96
                else -> null
            }
            StreamFormat(codec = "aac", kbps = kbps, sampleRateHz = 44_100, kbpsInferred = kbps != null)
        }
        return PlaybackAttempt(TidalResolvedStream(streamUrl, format), resp.status)
    }

    private data class OpenApiOutcome(
        val xml: String? = null,
        val unauthorized: Boolean = false,
        val permanent: Boolean = false,
        val noAtmos: Boolean = false,
    )

    private fun openApiManifest(active: TidalSession, trackId: String, formats: List<String>): OpenApiOutcome {
        val query = buildString {
            append("manifestType=MPEG_DASH&uriScheme=DATA&usage=PLAYBACK&adaptive=false")
            for (f in formats) append("&formats=").append(PaidHttp.percentEncode(f))
        }
        val url = "https://openapi.tidal.com/v2/trackManifests/${PaidHttp.percentEncode(trackId)}?$query"
        val resp = runCatching {
            PaidHttp.get(
                url,
                mapOf("Authorization" to "Bearer ${active.hiresToken}", "Accept" to "application/vnd.api+json"),
            )
        }.getOrNull() ?: return OpenApiOutcome()
        if (resp.status == 401) return OpenApiOutcome(unauthorized = true)
        if (resp.status !in 200..299) {
            return OpenApiOutcome(permanent = resp.status == 403 || resp.status == 404)
        }
        val attrs = PaidHttp.parseJsonObject(resp.bodyText())?.obj("data")?.obj("attributes")
            ?: return OpenApiOutcome(noAtmos = true)
        if (attrs.text("trackPresentation").equals("PREVIEW", true)) return OpenApiOutcome(noAtmos = true)
        val xml = decodeDataUri(attrs.text("uri")) ?: return OpenApiOutcome(noAtmos = true)
        return OpenApiOutcome(xml = xml)
    }

    private fun decodeDataUri(uri: String?): String? {
        val raw = uri?.trim().orEmpty()
        val comma = raw.indexOf(',')
        if (comma <= 0) return null
        val header = raw.substring(0, comma).lowercase()
        if (!header.startsWith("data:") || !header.contains(";base64")) return null
        val bytes = runCatching { Base64.getDecoder().decode(raw.substring(comma + 1)) }.getOrNull() ?: return null
        if (bytes.isEmpty() || bytes.size > TidalDash.MAX_MANIFEST_BYTES) return null
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
    }

    /**
     * Registers Tidal's native MPEG-DASH MPD manifest in [NativeStreamRegistry] under a `.mpd`
     * virtual URL so Media3's `DashMediaSource` handles playback, exact duration, instant
     * segment-level seeking, Dolby Atmos (`ec-3`), and Hi-Res FLAC (`dfLa`) natively — without
     * assembling a concatenated fMP4/FLAC temp file that loses seekability or duration.
     */
    private fun registerDashManifest(xml: String): String {
        val bytes = xml.toByteArray(Charsets.UTF_8)
        val provider = object : NativeStreamRegistry.StreamProvider {
            override val contentType: String = "application/dash+xml"
            override fun totalLength(): Long = bytes.size.toLong()
            override fun open(startOffset: Long, length: Long): Source {
                val start = startOffset.coerceIn(0L, bytes.size.toLong()).toInt()
                val remaining = bytes.size - start
                val len = if (length < 0L) remaining else length.coerceAtMost(remaining.toLong()).toInt()
                return ByteArrayInputStream(bytes, start, len).source()
            }
        }
        return NativeStreamRegistry.register("mpd", provider)
    }

    /**
     * Assembles a DASH representation into a progressive [GrowingFileStream] registered in
     * [NativeStreamRegistry], so ExoPlayer gets a real seekable `.flac` (with 36-bit
     * `totalSamples` patched into STREAMINFO) or raw `.eac3` elementary stream.
     */
    private fun assembleDashStream(rep: TidalDash.Representation, codec: String): String? {
        if (rep.mediaUrls.isEmpty()) return null
        val (ext, mime) = when (codec) {
            "flac" -> "flac" to "audio/flac"
            // Keep E-AC-3 JOC (Dolby Atmos) inside fMP4 so ExoPlayer reads known duration
            // from `moov`/`mvhd` immediately and decodes Atmos via `c2.dolby.eac3.decoder`.
            else -> "m4a" to "audio/mp4"
        }
        val tempFile = GrowingFileStream.createTempFile(ext)
        val provider = GrowingFileStream(contentType = mime, file = tempFile)
        provider.startProducer { stream ->
            when (codec) {
                "flac" -> produceFlac(rep, tempFile, stream)
                else -> produceFmp4(rep, tempFile, stream)
            }
        }
        if (!provider.awaitHeader(12_000L)) {
            provider.dispose()
            return null
        }
        return NativeStreamRegistry.register(ext, provider)
    }

    private fun produceFlac(rep: TidalDash.Representation, target: java.io.File, stream: GrowingFileStream) {
        val initUrl = rep.initUrl ?: throw IOException("Missing FLAC init segment")
        val init = fetchBytes(initUrl, 16L * 1024 * 1024)
        val rawInfo = NativeAudio.streamInfoFromInit(init) ?: throw IOException("Missing dfLa STREAMINFO")
        val rate = NativeAudio.flacSampleRate(NativeAudio.flacHeader(rawInfo))
        val durationMs = rep.durationMs
        val streamInfo = if (NativeAudio.flacTotalSamples(rawInfo) == 0L && durationMs != null && durationMs > 0 && rate != null) {
            NativeAudio.withFlacTotalSamples(rawInfo, (rate.toLong() * durationMs + 500L) / 1000L)
        } else {
            rawInfo
        }
        val header = NativeAudio.flacHeader(streamInfo)
        val layouts = probeAll(rep.mediaUrls)
        var written = 0L
        FileOutputStream(target).use { out ->
            out.write(header)
            out.flush()
            written += header.size
            if (layouts != null) {
                stream.setExpectedTotal(header.size.toLong() + layouts.sumOf { it.outputBytes })
                stream.onBytesWritten(written)
                for ((i, url) in rep.mediaUrls.withIndex()) {
                    val seg = fetchBytes(url)
                    written += NativeAudio.writePayloads(seg, layouts[i], out)
                    out.flush()
                    stream.onBytesWritten(written)
                }
            } else {
                for (url in rep.mediaUrls) {
                    val seg = fetchBytes(url)
                    for (r in NativeAudio.payloadRanges(seg)) {
                        val len = r.last - r.first + 1
                        out.write(seg, r.first, len)
                        written += len
                    }
                    out.flush()
                    stream.onBytesWritten(written)
                }
            }
        }
        stream.markCompleted(written)
    }

    private fun produceEac3(rep: TidalDash.Representation, target: java.io.File, stream: GrowingFileStream) {
        val layouts = probeAll(rep.mediaUrls)
        var written = 0L
        FileOutputStream(target).use { out ->
            if (layouts != null) {
                stream.setExpectedTotal(layouts.sumOf { it.outputBytes })
                for ((i, url) in rep.mediaUrls.withIndex()) {
                    val seg = fetchBytes(url)
                    written += NativeAudio.writePayloads(seg, layouts[i], out)
                    out.flush()
                    stream.onBytesWritten(written)
                }
            } else {
                for (url in rep.mediaUrls) {
                    val seg = fetchBytes(url)
                    for (r in NativeAudio.payloadRanges(seg)) {
                        val len = r.last - r.first + 1
                        out.write(seg, r.first, len)
                        written += len
                    }
                    out.flush()
                    stream.onBytesWritten(written)
                }
            }
        }
        stream.markCompleted(written)
    }

    private fun produceFmp4(rep: TidalDash.Representation, target: java.io.File, stream: GrowingFileStream) {
        val rawInit = rep.initUrl?.let { fetchBytes(it, 16L * 1024 * 1024) } ?: ByteArray(0)
        val init = NativeAudio.withMp4Duration(rawInit, rep.durationMs)
        val layouts = probeAll(rep.mediaUrls)
        var written = 0L
        FileOutputStream(target).use { out ->
            if (init.isNotEmpty()) {
                out.write(init)
                out.flush()
                written += init.size
            }
            if (layouts != null) {
                stream.setExpectedTotal(init.size.toLong() + layouts.sumOf { it.totalBytes })
                stream.onBytesWritten(written)
            }
            for (url in rep.mediaUrls) {
                val seg = fetchBytes(url)
                out.write(seg)
                out.flush()
                written += seg.size
                stream.onBytesWritten(written)
            }
        }
        stream.markCompleted(written)
    }

    private fun probeAll(urls: List<String>): List<NativeAudio.SegmentLayout>? {
        if (urls.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(minOf(6, urls.size))
        try {
            val futures = pool.invokeAll(urls.map { u -> Callable { probeSegment(u) } }, 10L, TimeUnit.SECONDS)
            val out = ArrayList<NativeAudio.SegmentLayout>(futures.size)
            for (f in futures) {
                val layout = runCatching { if (f.isCancelled) null else f.get() }.getOrNull() ?: return null
                out += layout
            }
            return out
        } catch (_: Exception) {
            return null
        } finally {
            pool.shutdownNow()
        }
    }

    private fun probeSegment(url: String): NativeAudio.SegmentLayout? {
        val resp = runCatching {
            PaidHttp.get(url, mapOf("Range" to "bytes=0-65535"), maxBytes = 96L * 1024)
        }.getOrNull() ?: return null
        val total = when (resp.status) {
            206 -> resp.header("content-range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
            200 -> resp.header("content-length")?.trim()?.toLongOrNull()
            else -> null
        } ?: return null
        if (total <= 0 || total > 96L * 1024 * 1024) return null
        return NativeAudio.layoutFromPrefix(resp.body, total)
    }

    private fun fetchBytes(url: String, maxBytes: Long = 96L * 1024 * 1024): ByteArray {
        PaidHttp.openStream(url).use { resp ->
            if (resp.code !in 200..299) throw IOException("Segment HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty segment body")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            body.byteStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (total > maxBytes) throw IOException("Segment too large")
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        }
    }

    private fun get(url: String, token: String) =
        PaidHttp.get(url, mapOf("Authorization" to "Bearer $token", "Accept" to "application/json"))

    private fun ladderFor(tier: String): List<String> = when (tier.uppercase()) {
        "HI_RES_LOSSLESS" -> listOf("HI_RES_LOSSLESS", "LOSSLESS", "HIGH")
        "LOSSLESS" -> listOf("LOSSLESS", "HIGH")
        "HIGH" -> listOf("HIGH", "LOW")
        "LOW" -> listOf("LOW")
        else -> listOf("HI_RES_LOSSLESS", "LOSSLESS", "HIGH")
    }

    private fun normalizeArtwork(raw: String?): String? {
        val t = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            t.startsWith("//") -> "https:$t"
            t.startsWith("https://", true) -> t
            t.startsWith("http://", true) -> "https://" + t.substring(7)
            TIDAL_COVER_ID.matches(t) -> "https://resources.tidal.com/images/${t.replace('-', '/').replace('_', '/').lowercase()}/640x640.jpg"
            else -> null
        }
    }

    companion object {
        private val TIDAL_COVER_ID = Regex("^[0-9a-fA-F]{8}[-_][0-9a-fA-F]{4}[-_][0-9a-fA-F]{4}[-_][0-9a-fA-F]{4}[-_][0-9a-fA-F]{12}$")
    }
}
