package com.music.bitchord.data.sources.paid.tidal

import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.proxy.ProxyRouter
import com.music.bitchord.data.sources.CatalogSearchableSource
import com.music.bitchord.data.sources.DeviceCodecs
import com.music.bitchord.data.sources.ModuleSource
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceHealth
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamRequest
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.data.sources.paid.PaidAccountMeta
import com.music.bitchord.data.sources.paid.PaidAccountStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Collections
import java.util.Locale

class TidalSource(
    override val config: SourceConfig,
) : CatalogSearchableSource, SourceRegistry.ConfigBacked {

    override val configId: String get() = config.id
    override val kind: SourceKind get() = SourceKind.TIDAL
    override val displayName: String get() = config.displayName

    private val client = TidalClient()
    private val rows = Collections.synchronizedMap(
        object : LinkedHashMap<String, TidalTrack>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, TidalTrack>) = size > 256
        },
    )

    private val live: SourceConfig get() = SourceRegistry.config(config.id) ?: config

    override suspend fun health(): SourceHealth = withContext(Dispatchers.IO) {
        if (!PaidAccountStore.isSignedIn(SourceKind.TIDAL)) {
            return@withContext SourceHealth.Rejected("Cuenta de Tidal desconectada")
        }
        if (live.awaitsLosslessOutput) {
            return@withContext SourceHealth.Rejected("Requires a wired or lossless Bluetooth output")
        }
        try {
            val session = client.ensureSession(force = true)
            PaidAccountStore.updateMeta(
                SourceKind.TIDAL,
                PaidAccountMeta(
                    displayName = "Tidal (${session.country})",
                    plan = "HiFi / Hi-Res",
                    country = session.country,
                    qualitySummary = TidalAuth.QUALITY_SUMMARY,
                ),
            )
            SourceHealth.Ok("Tidal · ${session.country}")
        } catch (_: TidalAuthExpiredException) {
            SourceHealth.Rejected("Sesión de Tidal vencida o inválida")
        } catch (e: IOException) {
            SourceHealth.Unreachable(e.message ?: "Sin conexión a Tidal")
        }
    }

    override suspend fun search(
        query: String,
        limit: Int,
        waitForAll: Boolean,
        request: StreamRequest?,
        target: TrackMatcher.Target?,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (query.isBlank() || live.awaitsLosslessOutput || !PaidAccountStore.isSignedIn(SourceKind.TIDAL)) {
            return@withContext emptyList()
        }
        val tracks = try {
            client.search(query, limit)
        } catch (e: Exception) {
            TrackLog.w(TAG, "Tidal search failed: ${e.message}")
            return@withContext emptyList()
        }
        tracks.asSequence()
            .filter { it.id.isNotBlank() && it.title.isNotBlank() }
            .take(limit)
            .map { track ->
                rows[track.id] = track
                Song(
                    videoId = SourceRegistry.trackKey(config.id, track.id),
                    title = track.title,
                    artist = track.artist,
                    albumName = track.album,
                    thumbnailUrl = track.artworkUrl,
                    durationText = track.durationSec?.let { "${it / 60}:${"%02d".format(Locale.ROOT, it % 60)}" },
                    sourceQuality = if (track.isDolbyAtmos) {
                        ModuleSource.DOLBY
                    } else {
                        ModuleSource.qualityTier("${track.audioQuality.orEmpty()} flac")
                    },
                    sourceHiRes = track.isHiRes,
                )
            }
            .toList()
    }

    override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? =
        stream(trackId, request, stereoOnly = false)

    override suspend fun stream(trackId: String, request: StreamRequest, stereoOnly: Boolean): SourceStream? =
        withContext(Dispatchers.IO) {
            if (live.awaitsLosslessOutput || !PaidAccountStore.isSignedIn(SourceKind.TIDAL)) {
                return@withContext null
            }
            val tier = tierFor(request, live.pickedQuality)
            val atmosWanted = !stereoOnly && DeviceCodecs.atmosWanted && (tier == "HI_RES_LOSSLESS" || tier == "LOSSLESS")
            val resolved = try {
                client.resolveStream(trackId, tier, atmosWanted)
            } catch (e: Exception) {
                TrackLog.w(TAG, "Tidal stream failed for $trackId: ${e.message}")
                null
            } ?: return@withContext null

            ProxyRouter.rememberStreamHost(config.id, resolved.upstreamUrl ?: resolved.url)
            SourceStream(
                url = resolved.url,
                format = resolved.format,
                belowRequest = resolved.belowRequest,
                durationSec = rows[trackId]?.durationSec,
            )
        }

    private fun tierFor(request: StreamRequest, pickedQuality: String?): String = when (request) {
        StreamRequest.Lossless -> pickedQuality?.takeIf { it.isNotBlank() } ?: "HI_RES_LOSSLESS"
        StreamRequest.Best -> when (pickedQuality) {
            "LOW" -> "LOW"
            else -> "HIGH"
        }
        is StreamRequest.Capped -> if (request.maxKbps <= 128) "LOW" else "HIGH"
    }

    private companion object {
        const val TAG = "TidalSource"
    }
}
