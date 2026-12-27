package com.music.bitchord.data

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * In-process virtual HTTPS stream host (`https://native.bitchord.internal/stream/<token>.<ext>`).
 *
 * Intercepted at the very front of [Http]'s `baseClient`, so ExoPlayer, ChunkedDataSource,
 * StreamLengthProbe and Downloader can read assembled DASH/FLAC/E-AC-3 or Blowfish-decrypted
 * Deezer streams using ordinary HTTP GET/HEAD/Range calls with zero loopback server, zero
 * sockets, and zero background ForegroundService.
 */
object NativeStreamRegistry {

    const val HOST = "native.bitchord.internal"
    private const val STREAM_PREFIX = "/stream/"
    private const val MAX_ENTRIES = 16
    private const val TTL_MS = 30L * 60L * 1000L

    /** One virtual stream registered under a token. */
    interface StreamProvider {
        val contentType: String

        /** Total byte length when known (enables Range/seek and Content-Length), or -1L if unknown. */
        fun totalLength(): Long

        /**
         * Opens a blocking Okio [Source] starting at [startOffset] and reading up to [length] bytes
         * (`length == -1L` means read until EOF).
         */
        @Throws(IOException::class)
        fun open(startOffset: Long, length: Long): Source

        /** Releases any temporary files or background jobs when evicted. */
        fun dispose() {}
    }

    private data class Entry(
        val token: String,
        val provider: StreamProvider,
        val createdAtMs: Long = System.currentTimeMillis(),
        @Volatile var lastAccessMs: Long = System.currentTimeMillis(),
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    /** Registers [provider] and returns its virtual HTTPS URL. */
    fun register(extension: String, provider: StreamProvider): String {
        prune()
        val cleanExt = extension.trim().trimStart('.').ifBlank { "bin" }
        val token = UUID.randomUUID().toString().replace("-", "")
        entries[token] = Entry(token = token, provider = provider)
        return "https://$HOST$STREAM_PREFIX$token.$cleanExt"
    }

    fun unregister(token: String) {
        entries.remove(token)?.provider?.let { runCatching { it.dispose() } }
    }

    fun clear() {
        val snapshot = entries.keys.toList()
        for (k in snapshot) unregister(k)
    }

    private fun prune() {
        val now = System.currentTimeMillis()
        for ((k, v) in entries.entries) {
            if (now - v.lastAccessMs > TTL_MS) {
                unregister(k)
            }
        }
        if (entries.size >= MAX_ENTRIES) {
            val oldest = entries.values.sortedBy { it.lastAccessMs }.take(entries.size - MAX_ENTRIES + 1)
            for (e in oldest) unregister(e.token)
        }
    }

    private fun tokenFromPath(path: String): String? {
        if (!path.startsWith(STREAM_PREFIX)) return null
        val tail = path.removePrefix(STREAM_PREFIX)
        val dot = tail.indexOf('.')
        val token = if (dot >= 0) tail.substring(0, dot) else tail
        return token.takeIf { it.isNotBlank() }
    }

    private data class ByteRange(val start: Long, val endInclusive: Long)

    private fun parseRange(header: String?, total: Long): ByteRange? {
        val raw = header?.trim().orEmpty()
        if (!raw.startsWith("bytes=", ignoreCase = true) || total <= 0L) return null
        val spec = raw.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()
        return if (startStr.isEmpty()) {
            // Suffix range: bytes=-N
            val suffix = endStr.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val start = (total - suffix).coerceAtLeast(0L)
            ByteRange(start, total - 1L)
        } else {
            val start = startStr.toLongOrNull()?.takeIf { it >= 0L } ?: return null
            if (start >= total) return null
            val end = if (endStr.isEmpty()) total - 1L else endStr.toLongOrNull()?.coerceAtMost(total - 1L) ?: return null
            if (end < start) return null
            ByteRange(start, end)
        }
    }

    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (!request.url.host.equals(HOST, ignoreCase = true)) {
            return@Interceptor chain.proceed(request)
        }

        val token = tokenFromPath(request.url.encodedPath)
        val entry = token?.let { entries[it] }
        if (entry == null) {
            return@Interceptor Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(404)
                .message("Not Found")
                .body(ResponseBody.create(null, ByteArray(0)))
                .build()
        }
        entry.lastAccessMs = System.currentTimeMillis()
        val provider = entry.provider
        val mediaType = provider.contentType.toMediaTypeOrNull()
        val total = provider.totalLength()
        val rangeHeader = request.header("Range")

        if (request.method.equals("HEAD", ignoreCase = true)) {
            val builder = Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Accept-Ranges", "bytes")
                .header("Content-Type", provider.contentType)
                .body(ResponseBody.create(mediaType, ByteArray(0)))
            if (total >= 0L) builder.header("Content-Length", total.toString())
            return@Interceptor builder.build()
        }

        if (rangeHeader != null && total > 0L) {
            val range = parseRange(rangeHeader, total)
            if (range == null) {
                return@Interceptor Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(416)
                    .message("Range Not Satisfiable")
                    .header("Content-Range", "bytes */$total")
                    .body(ResponseBody.create(null, ByteArray(0)))
                    .build()
            }
            val length = range.endInclusive - range.start + 1L
            val src = provider.open(range.start, length).buffer()
            val body = object : ResponseBody() {
                override fun contentType() = mediaType
                override fun contentLength() = length
                override fun source(): BufferedSource = src
            }
            return@Interceptor Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(206)
                .message("Partial Content")
                .header("Accept-Ranges", "bytes")
                .header("Content-Type", provider.contentType)
                .header("Content-Length", length.toString())
                .header("Content-Range", "bytes ${range.start}-${range.endInclusive}/$total")
                .body(body)
                .build()
        }

        val src = provider.open(0L, total).buffer()
        val body = object : ResponseBody() {
            override fun contentType() = mediaType
            override fun contentLength() = total
            override fun source(): BufferedSource = src
        }
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Accept-Ranges", "bytes")
            .header("Content-Type", provider.contentType)
            .body(body)
        if (total >= 0L) builder.header("Content-Length", total.toString())
        builder.build()
    }
}
