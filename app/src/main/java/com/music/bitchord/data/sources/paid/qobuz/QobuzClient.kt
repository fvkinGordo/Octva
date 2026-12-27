package com.music.bitchord.data.sources.paid.qobuz

import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.PaidHttp
import com.music.bitchord.data.sources.paid.array
import com.music.bitchord.data.sources.paid.bool
import com.music.bitchord.data.sources.paid.double
import com.music.bitchord.data.sources.paid.long
import com.music.bitchord.data.sources.paid.obj
import com.music.bitchord.data.sources.paid.text
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import kotlin.math.roundToInt

internal object QobuzSign {
    fun message(format: Int, trackId: String, ts: Long): String =
        "trackgetFileUrlformat_id${format}intentstreamtrack_id$trackId$ts"

    fun signature(secret: String, format: Int, trackId: String, ts: Long): String =
        PaidHttp.md5Hex(message(format, trackId, ts) + secret)
}

internal data class QobuzTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSec: Int?,
    val artworkUrl: String?,
    val isHiRes: Boolean,
    val bitDepth: Int?,
    val sampleRate: Int?,
)

internal data class QobuzResolvedStream(
    val url: String,
    val format: StreamFormat,
    val belowRequest: Boolean = false,
)

internal class QobuzAuthExpiredException : IOException("Qobuz session expired or invalid")

/**
 * Native Qobuz client: catalog search and signed progressive FLAC CDN URLs (`27 -> 7 -> 6`).
 * Direct HTTPS URLs from Qobuz's CDN — no transcoding or local proxy needed.
 */
internal class QobuzClient {

    private data class Session(
        val userToken: String,
        val appId: String,
        val secrets: List<String>,
    )

    private fun sessionOrThrow(): Session {
        val token = PaidAccountStore.getSecret(PaidAccountStore.KEY_QOBUZ_USER_TOKEN)
            ?: throw QobuzAuthExpiredException()
        val creds = QobuzAuth.parseAppPair(PaidAccountStore.getSecret(PaidAccountStore.KEY_QOBUZ_APP_PAIR))
        return Session(userToken = token, appId = creds.appId, secrets = creds.secrets)
    }

    @Throws(IOException::class)
    fun search(query: String, limit: Int = 20): List<QobuzTrack> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val session = sessionOrThrow()
        val answer = QobuzAuth.call(
            appId = session.appId,
            endpoint = "track/search",
            params = mapOf(
                "query" to q,
                "limit" to limit.toString(),
                "app_id" to session.appId,
            ),
            token = session.userToken,
        )
        if (answer.status == 401) throw QobuzAuthExpiredException()
        val body = answer.body ?: return emptyList()
        val items = body.obj("tracks")?.array("items") ?: return emptyList()
        return items.mapNotNull { candidateOf(it) }
    }

    @Throws(IOException::class)
    fun resolveStream(trackId: String, maxFormatId: Int = 27): QobuzResolvedStream? {
        val session = sessionOrThrow()
        val ladder = when (maxFormatId) {
            6 -> listOf(6)
            7 -> listOf(7, 6)
            else -> listOf(27, 7, 6)
        }
        for (format in ladder) {
            for (secret in session.secrets) {
                val ts = System.currentTimeMillis() / 1000L
                val sig = QobuzSign.signature(secret, format, trackId, ts)
                val answer = QobuzAuth.call(
                    appId = session.appId,
                    endpoint = "track/getFileUrl",
                    params = mapOf(
                        "app_id" to session.appId,
                        "request_ts" to ts.toString(),
                        "request_sig" to sig,
                        "track_id" to trackId,
                        "format_id" to format.toString(),
                        "intent" to "stream",
                    ),
                    token = session.userToken,
                )
                if (answer.status == 401) throw QobuzAuthExpiredException()
                val body = answer.body
                val url = body?.text("url")?.trim()?.takeIf { it.isNotEmpty() }
                if (url != null) {
                    val bits = body.double("bit_depth")?.toInt()?.takeIf { it > 0 } ?: if (format == 6) 16 else 24
                    val rawRate = body.double("sampling_rate")?.takeIf { it > 0.0 } ?: if (format == 6) 44.1 else 96.0
                    val rate = if (rawRate < 1000.0) (rawRate * 1000.0).roundToInt() else rawRate.roundToInt()
                    return QobuzResolvedStream(
                        url = url,
                        format = StreamFormat(
                            codec = "flac",
                            sampleRateHz = rate,
                            bitDepth = bits,
                        ),
                    )
                }
                if (answer.status == 429) return null
            }
        }
        return null
    }

    private fun candidateOf(element: JsonElement): QobuzTrack? {
        val o = element as? JsonObject ?: return null
        val id = o.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val title = o.text("title")?.trim().orEmpty()
        if (title.isEmpty()) return null
        val album = o.obj("album")
        val artist = o.obj("performer")?.text("name")?.takeIf { it.isNotBlank() }
            ?: album?.obj("artist")?.text("name")?.takeIf { it.isNotBlank() }
            ?: ""
        val artwork = pickImage(o.obj("image")) ?: pickImage(album?.obj("image"))
        val bitDepth = o.long("maximum_bit_depth")?.toInt()?.takeIf { it > 0 }
        val hires = o.bool("hires") || o.bool("hires_streamable") || (bitDepth ?: 0) >= 24
        val rawRate = o.double("maximum_sampling_rate") ?: o.double("sampling_rate")
        val sampleRate = rawRate?.takeIf { it > 0.0 }
            ?.let { if (it < 1000.0) (it * 1000.0).roundToInt() else it.roundToInt() }
        val duration = o.long("duration")?.toInt() ?: o.double("duration")?.roundToInt()
        return QobuzTrack(
            id = id,
            title = title,
            artist = artist,
            album = album?.text("title")?.takeIf { it.isNotBlank() },
            durationSec = duration,
            artworkUrl = normalizeArtwork(artwork),
            isHiRes = hires,
            bitDepth = bitDepth,
            sampleRate = sampleRate,
        )
    }

    private fun pickImage(image: JsonObject?): String? {
        if (image == null) return null
        return image.text("large")?.takeIf { it.isNotBlank() }
            ?: image.text("small")?.takeIf { it.isNotBlank() }
            ?: image.text("thumbnail")?.takeIf { it.isNotBlank() }
    }

    private fun normalizeArtwork(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring("http://".length)
            else -> null
        }
    }
}
