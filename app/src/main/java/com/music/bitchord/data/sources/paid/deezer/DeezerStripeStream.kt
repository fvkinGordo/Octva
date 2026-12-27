package com.music.bitchord.data.sources.paid.deezer

import com.music.bitchord.data.NativeStreamRegistry
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.paid.GrowingFileStream
import com.music.bitchord.data.sources.paid.NativeAudio
import com.music.bitchord.data.sources.paid.PaidHttp
import java.io.FileOutputStream
import java.io.IOException

/**
 * Streams a Deezer `BF_CBC_STRIPE`-encrypted track into a [GrowingFileStream] registered in
 * [NativeStreamRegistry], decrypting each 6144-byte stripe on the fly so ExoPlayer can start
 * playback immediately after the first stripe lands.
 *
 * Strictly rejects 30-second preview URLs and sniffs the real decrypted header (`fLaC` vs
 * `ID3`/MPEG sync) so a claimed FLAC that actually arrived as MP3 is reported accurately.
 */
internal object DeezerStripeStream {

    private const val CHUNK_BYTES = 8 * 1024 * 1024
    private const val MAX_FILE_BYTES = 512L * 1024 * 1024
    private const val STRIPE_BYTES = 6144
    private const val STRIPE_KEY_TEXT = "g4el58wc0zvf9na1"

    data class StreamResult(
        val url: String,
        val format: StreamFormat,
    )

    fun isPreviewUrl(url: String): Boolean = url.contains("preview", ignoreCase = true)

    fun needsDecrypt(url: String): Boolean = url.contains("/media/") || url.contains("/mobile/")

    fun blowfishKey(trackId: String): ByteArray {
        val hex = PaidHttp.md5Hex(trackId)
        return ByteArray(16) { i ->
            (hex[i].code xor hex[i + 16].code xor STRIPE_KEY_TEXT[i].code).toByte()
        }
    }

    fun start(trackId: String, grantedFormat: String, upstreamUrl: String): StreamResult? {
        if (isPreviewUrl(upstreamUrl)) return null
        val schedule = if (needsDecrypt(upstreamUrl)) Blowfish.Schedule(blowfishKey(trackId)) else null
        val isLikelyFlac = grantedFormat == "FLAC"
        val ext = if (isLikelyFlac) "flac" else "mp3"
        val initialMime = if (isLikelyFlac) "audio/flac" else "audio/mpeg"
        val tempFile = GrowingFileStream.createTempFile(ext)
        val provider = GrowingFileStream(contentType = initialMime, file = tempFile)

        val headerLock = Object()
        val sniffedHeaderRef = java.util.concurrent.atomic.AtomicReference<ByteArray?>(null)

        provider.startProducer { stream ->
            var totalWritten = 0L
            val headers = mapOf("User-Agent" to DeezerAuth.USER_AGENT)
            FileOutputStream(tempFile).use { out ->
                val carry = ByteArray(STRIPE_BYTES)
                var carryLen = 0
                val headerBuf = ByteArray(64)
                var headerLen = 0
                var headerPublished = false

                fun flushStripe(len: Int) {
                    if (schedule != null) {
                        Blowfish.decryptStripe(carry, schedule, len)
                    }
                    if (headerLen < headerBuf.size) {
                        val take = minOf(headerBuf.size - headerLen, len)
                        System.arraycopy(carry, 0, headerBuf, headerLen, take)
                        headerLen += take
                    }
                    out.write(carry, 0, len)
                    out.flush()
                    totalWritten += len
                    stream.onBytesWritten(totalWritten)
                    carryLen = 0
                    if (!headerPublished && headerLen >= 32) {
                        headerPublished = true
                        synchronized(headerLock) {
                            sniffedHeaderRef.set(headerBuf.copyOf(headerLen))
                            headerLock.notifyAll()
                        }
                    }
                }

                fun consumeResponse(resp: okhttp3.Response, limit: Int): Int {
                    val body = resp.body ?: return 0
                    val buf = ByteArray(64 * 1024)
                    var readTotal = 0
                    body.byteStream().use { input ->
                        while (readTotal < limit) {
                            if (Thread.currentThread().isInterrupted) throw IOException("Interrupted")
                            val want = minOf(buf.size, limit - readTotal)
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            if (n == 0) continue
                            var off = 0
                            var rem = n
                            while (rem > 0) {
                                val take = minOf(rem, STRIPE_BYTES - carryLen)
                                System.arraycopy(buf, off, carry, carryLen, take)
                                carryLen += take
                                off += take
                                rem -= take
                                if (carryLen == STRIPE_BYTES) flushStripe(carryLen)
                            }
                            readTotal += n
                        }
                    }
                    return readTotal
                }

                PaidHttp.openStream(upstreamUrl, headers + ("Range" to "bytes=0-${CHUNK_BYTES - 1}")).use { first ->
                    val status = first.code
                    if (status != 200 && status != 206) {
                        throw IOException("Deezer CDN HTTP $status")
                    }
                    if (status == 206) {
                        val total = parseTotalBytes(first.header("Content-Range"))
                            ?: throw IOException("Deezer CDN missing Content-Range")
                        if (total > MAX_FILE_BYTES) throw IOException("Deezer file too large")
                        stream.setExpectedTotal(total)
                        val expectedFirst = minOf(CHUNK_BYTES.toLong(), total).toInt()
                        val got = consumeResponse(first, expectedFirst)
                        if (got < expectedFirst) throw IOException("Deezer short initial chunk")

                        var offset = got.toLong()
                        while (offset < total) {
                            val end = minOf(total - 1, offset + CHUNK_BYTES - 1L)
                            val expected = (end - offset + 1).toInt()
                            PaidHttp.openStream(upstreamUrl, headers + ("Range" to "bytes=$offset-$end")).use { part ->
                                if (part.code != 206) throw IOException("Deezer chunk HTTP ${part.code}")
                                val n = consumeResponse(part, expected)
                                if (n < expected) throw IOException("Deezer short chunk at $offset")
                                offset += n
                            }
                        }
                    } else {
                        val declared = first.header("Content-Length")?.toLongOrNull()
                        if (declared != null && declared > MAX_FILE_BYTES) throw IOException("Deezer file too large")
                        if (declared != null && declared > 0L) stream.setExpectedTotal(declared)
                        consumeResponse(first, Int.MAX_VALUE)
                    }
                }
                if (carryLen > 0) flushStripe(carryLen)
                if (!headerPublished) {
                    synchronized(headerLock) {
                        sniffedHeaderRef.set(headerBuf.copyOf(headerLen))
                        headerLock.notifyAll()
                    }
                }
            }
            stream.markCompleted(totalWritten)
        }

        if (!provider.awaitHeader(timeoutMs = 15_000L)) {
            provider.dispose()
            return null
        }

        // Wait briefly for the first decrypted stripe header so we sniff the true codec.
        val deadline = System.currentTimeMillis() + 5_000L
        synchronized(headerLock) {
            while (sniffedHeaderRef.get() == null && System.currentTimeMillis() < deadline) {
                headerLock.wait(100L)
            }
        }
        val header = sniffedHeaderRef.get() ?: ByteArray(0)
        val actual = describe(grantedFormat, header)
        val url = NativeStreamRegistry.register(
            extension = if (actual.isLossless == true) "flac" else "mp3",
            provider = provider,
        )
        return StreamResult(url = url, format = actual)
    }

    private fun parseTotalBytes(contentRange: String?): Long? {
        val text = contentRange?.trim().orEmpty()
        if (!text.startsWith("bytes ", ignoreCase = true)) return null
        return text.substringAfter('/', "").trim().toLongOrNull()?.takeIf { it > 0 }
    }

    private fun describe(grantedFormat: String, header: ByteArray): StreamFormat {
        return when (NativeAudio.sniff(header)) {
            "flac" -> StreamFormat(
                codec = "flac",
                sampleRateHz = NativeAudio.flacSampleRate(header) ?: 44100,
                bitDepth = NativeAudio.flacBitDepth(header) ?: 16,
            )
            "mp3" -> {
                val kbps = if (grantedFormat == "MP3_128") 128 else 320
                StreamFormat(
                    codec = "mp3",
                    kbps = kbps,
                    sampleRateHz = 44100,
                )
            }
            else -> when (grantedFormat) {
                "FLAC" -> StreamFormat(
                    codec = "flac",
                    sampleRateHz = 44100,
                    bitDepth = 16,
                )
                "MP3_128" -> StreamFormat(
                    codec = "mp3",
                    kbps = 128,
                    sampleRateHz = 44100,
                )
                else -> StreamFormat(
                    codec = "mp3",
                    kbps = 320,
                    sampleRateHz = 44100,
                )
            }
        }
    }
}
