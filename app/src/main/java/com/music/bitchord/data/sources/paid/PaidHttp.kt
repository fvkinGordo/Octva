package com.music.bitchord.data.sources.paid

import com.music.bitchord.data.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Shared HTTP, JSON, URL-encoding, and hashing helpers for native paid services
 * (Tidal, Qobuz, Deezer). Always uses [Http.transportClient] so ambient WebDAV credentials
 * are never attached to third-party APIs.
 */
internal object PaidHttp {

    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class HttpResult(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        fun bodyText(): String = String(body, Charsets.UTF_8)
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Long = 8L * 1024 * 1024): HttpResult {
        val req = Request.Builder().url(url).get().apply {
            for ((k, v) in headers) header(k, v)
        }.build()
        return execute(req, maxBytes)
    }

    @Throws(IOException::class)
    fun post(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
        maxBytes: Long = 8L * 1024 * 1024,
    ): HttpResult {
        val ct = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody(ct?.toMediaTypeOrNull()))
            .apply {
                for ((k, v) in headers) {
                    if (!k.equals("Content-Type", ignoreCase = true)) header(k, v)
                }
            }
            .build()
        return execute(req, maxBytes)
    }

    @Throws(IOException::class)
    fun openStream(url: String, headers: Map<String, String> = emptyMap()): Response {
        val req = Request.Builder().url(url).get().apply {
            for ((k, v) in headers) header(k, v)
        }.build()
        return Http.transportClient.newCall(req).execute()
    }

    private fun execute(req: Request, maxBytes: Long): HttpResult {
        Http.transportClient.newCall(req).execute().use { resp ->
            val hdrs = LinkedHashMap<String, String>()
            for (i in 0 until resp.headers.size) {
                hdrs[resp.headers.name(i).lowercase()] = resp.headers.value(i)
            }
            val bytes = resp.body?.let { b ->
                val src = b.source()
                src.request(maxBytes + 1)
                val avail = minOf(src.buffer.size, maxBytes).toInt()
                if (avail > 0) src.readByteArray(avail.toLong()) else ByteArray(0)
            } ?: ByteArray(0)
            return HttpResult(resp.code, hdrs, bytes)
        }
    }

    fun percentEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun md5Hex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        val hex = CharArray(digest.size * 2)
        val digits = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xff
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0f]
        }
        return String(hex)
    }

    fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        if (at <= 1) return email
        val local = email.substring(0, at)
        val domain = email.substring(at)
        return local.take(2) + "***" + domain
    }

    fun parseJsonObject(text: String): JsonObject? =
        runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
}

internal fun JsonObject?.text(key: String): String? {
    val el = this?.get(key) ?: return null
    if (el is JsonNull) return null
    val p = el as? JsonPrimitive ?: return null
    return p.content
}

internal fun JsonObject?.long(key: String): Long? {
    val el = this?.get(key) as? JsonPrimitive ?: return null
    return el.longOrNull
}

internal fun JsonObject?.double(key: String): Double? {
    val el = this?.get(key) as? JsonPrimitive ?: return null
    return el.doubleOrNull
}

internal fun JsonObject?.bool(key: String): Boolean {
    val el = this?.get(key) as? JsonPrimitive ?: return false
    return el.booleanOrNull == true
}

internal fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

internal fun JsonObject?.array(key: String): JsonArray? = this?.get(key) as? JsonArray

internal fun JsonObject?.stringList(key: String): List<String> =
    array(key)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }.orEmpty()
