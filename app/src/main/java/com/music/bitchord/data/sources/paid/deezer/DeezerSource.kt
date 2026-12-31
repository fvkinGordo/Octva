package com.music.bitchord.data.sources.paid.deezer

import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.CatalogSearchableSource
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceHealth
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamRequest
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.data.sources.paid.PaidAccountMeta
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.array
import com.music.bitchord.data.sources.paid.long
import com.music.bitchord.data.sources.paid.obj
import com.music.bitchord.data.sources.paid.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.Collections
import java.util.Locale

class DeezerSource(
    override val config: SourceConfig,
) : CatalogSearchableSource, SourceRegistry.ConfigBacked {

    override val configId: String get() = config.id
    override val kind: SourceKind get() = SourceKind.DEEZER
    override val displayName: String get() = config.displayName

    private val lock = Any()
    private var session: DeezerSession? = null
    private var sessionArl: String? = null

    private data class DeezerRow(val id: String, val durationSec: Int?)

    private val rows = Collections.synchronizedMap(
        object : LinkedHashMap<String, DeezerRow>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, DeezerRow>) = size > 256
        },
    )

    private val live: SourceConfig get() = SourceRegistry.config(config.id) ?: config

    private fun ensureSession(force: Boolean = false): DeezerSession? {
        val arl = PaidAccountStore.getSecret(PaidAccountStore.KEY_DEEZER_ARL) ?: return null
        synchronized(lock) {
            if (!force) {
                val cur = session
                if (cur != null && sessionArl == arl) return cur
            }
            session = null
            sessionArl = null
            return when (val opened = DeezerAuth.open(arl)) {
                is DeezerOpen.Ok -> {
                    session = opened.session
                    sessionArl = arl
                    opened.session
                }
                is DeezerOpen.Failed -> null
            }
        }
    }

    override suspend fun health(): SourceHealth = withContext(Dispatchers.IO) {
        if (!PaidAccountStore.isSignedIn(SourceKind.DEEZER)) {
            return@withContext SourceHealth.Rejected("Cuenta de Deezer desconectada")
        }
        if (live.awaitsLosslessOutput) {
            return@withContext SourceHealth.Rejected("Requires a wired or lossless Bluetooth output")
        }
        try {
            val active = ensureSession(force = true)
                ?: return@withContext SourceHealth.Rejected("ARL de Deezer vencido o inválido")
            val quality = when {
                active.canLossless -> "Lossless (FLAC)"
                active.canStream -> "MP3 320"
                else -> null
            }
            PaidAccountStore.updateMeta(
                SourceKind.DEEZER,
                PaidAccountMeta(
                    displayName = active.who.takeIf { it.isNotBlank() },
                    plan = active.plan,
                    country = active.country,
                    qualitySummary = quality,
                ),
            )
            if (!active.canStream) {
                return@withContext SourceHealth.Rejected("Cuenta Deezer Free sin streaming completo")
            }
            SourceHealth.Ok("${active.plan} · ${active.country}")
        } catch (e: IOException) {
            SourceHealth.Unreachable(e.message ?: "Sin conexión a Deezer")
        }
    }

    override suspend fun search(
        query: String,
        limit: Int,
        waitForAll: Boolean,
        request: StreamRequest?,
        target: TrackMatcher.Target?,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (query.isBlank() || live.awaitsLosslessOutput || !PaidAccountStore.isSignedIn(SourceKind.DEEZER)) {
            return@withContext emptyList()
        }
        val body = try {
            ensureSession() ?: return@withContext emptyList()
            DeezerAuth.search(query.trim(), limit) ?: return@withContext emptyList()
        } catch (e: Exception) {
            TrackLog.w(TAG, "Deezer search failed: ${e.message}")
            return@withContext emptyList()
        }
        val data = body.array("data") ?: return@withContext emptyList()
        data.asSequence()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { o ->
                val id = o.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = o.text("title")?.trim().orEmpty()
                if (title.isEmpty()) return@mapNotNull null
                val album = o.obj("album")
                val artist = o.obj("artist").text("name").orEmpty()
                val duration = o.long("duration")?.toInt()
                val artwork = normalizeArtwork(
                    album.text("cover_xl")
                        ?: album.text("cover_big")
                        ?: album.text("cover_medium")
                        ?: album.text("cover_small")
                        ?: album.text("cover"),
                )
                rows[id] = DeezerRow(id, duration)
                Song(
                    videoId = SourceRegistry.trackKey(config.id, id),
                    title = title,
                    artist = artist,
                    albumName = album.text("title")?.takeIf { it.isNotBlank() },
                    thumbnailUrl = artwork,
                    durationText = duration?.let { "${it / 60}:${"%02d".format(Locale.ROOT, it % 60)}" },
                )
            }
            .take(limit)
            .toList()
    }

    override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? =
        stream(trackId, request, stereoOnly = false)

    override suspend fun stream(trackId: String, request: StreamRequest, stereoOnly: Boolean): SourceStream? =
        withContext(Dispatchers.IO) {
            if (live.awaitsLosslessOutput || !PaidAccountStore.isSignedIn(SourceKind.DEEZER)) {
                return@withContext null
            }
            val arl = PaidAccountStore.getSecret(PaidAccountStore.KEY_DEEZER_ARL) ?: return@withContext null
            val active = try {
                ensureSession()
            } catch (e: Exception) {
                TrackLog.w(TAG, "Deezer session failed: ${e.message}")
                null
            } ?: return@withContext null
            if (!active.canStream || active.licenseToken.isBlank()) return@withContext null

            val infoAnswer = try {
                var ans = DeezerAuth.gateway(
                    arl, active.sid, "song.getData",
                    buildJsonObject { put("SNG_ID", trackId) },
                    active.apiToken,
                )
                if (ans.errors.contains("CSRF", ignoreCase = true)) {
                    val refreshed = ensureSession(force = true) ?: return@withContext null
                    ans = DeezerAuth.gateway(
                        arl, refreshed.sid, "song.getData",
                        buildJsonObject { put("SNG_ID", trackId) },
                        refreshed.apiToken,
                    )
                }
                ans
            } catch (e: Exception) {
                TrackLog.w(TAG, "Deezer song.getData failed for $trackId: ${e.message}")
                return@withContext null
            }

            val rawInfo = infoAnswer.result ?: return@withContext null
            val info = rawInfo.obj("FALLBACK")?.takeIf { it.isNotEmpty() } ?: rawInfo
            val trackToken = info.text("TRACK_TOKEN")?.takeIf { it.isNotBlank() } ?: return@withContext null
            val personal = trackId.trim().startsWith("-")
            val ladder = if (personal) listOf("MP3_MISC") else ladderFor(request, live.pickedQuality, active.canLossless)

            for (format in ladder) {
                val licence = try {
                    DeezerAuth.licence(active.licenseToken, trackToken, format)
                } catch (e: Exception) {
                    TrackLog.w(TAG, "Deezer licence failed for $trackId ($format): ${e.message}")
                    continue
                }
                if (licence !is DeezerLicence.Ok) continue
                if (DeezerStripeStream.isPreviewUrl(licence.url)) continue
                val granted = grantedFormat(licence.format) ?: format
                val result = DeezerStripeStream.start(trackId, granted, licence.url) ?: continue
                return@withContext SourceStream(
                    url = result.url,
                    format = result.format,
                    belowRequest = request is StreamRequest.Lossless && result.format.isLossless != true,
                    durationSec = rows[trackId]?.durationSec,
                )
            }
            null
        }

    private fun ladderFor(request: StreamRequest, pickedQuality: String?, canLossless: Boolean): List<String> {
        val base = when (request) {
            StreamRequest.Lossless -> when (pickedQuality) {
                "MP3_128" -> listOf("MP3_128")
                "MP3_320" -> listOf("MP3_320", "MP3_128")
                else -> listOf("FLAC", "MP3_320", "MP3_128")
            }
            StreamRequest.Best -> when (pickedQuality) {
                "MP3_128" -> listOf("MP3_128")
                else -> listOf("MP3_320", "MP3_128")
            }
            is StreamRequest.Capped -> if (request.maxKbps <= 128) listOf("MP3_128") else listOf("MP3_320", "MP3_128")
        }
        return if (canLossless) base else base.filterNot { it == "FLAC" }
    }

    private fun grantedFormat(raw: String?): String? {
        val text = raw?.trim()?.uppercase().orEmpty()
        if (text.isEmpty()) return null
        return when {
            text.contains("FLAC") || text.contains("ALAC") -> "FLAC"
            text.contains("MISC") -> "MP3_MISC"
            Regex("MP3_(\\d+)").matches(text) -> text
            else -> null
        }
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

    private companion object {
        const val TAG = "DeezerSource"
    }
}
