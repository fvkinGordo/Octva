package com.music.bitchord.data.sources.paid.qobuz

import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.proxy.ProxyRouter
import com.music.bitchord.data.sources.CatalogSearchableSource
import com.music.bitchord.data.sources.ModuleSource
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceHealth
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamRequest
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.data.sources.paid.PaidAccountStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Collections
import java.util.Locale

class QobuzSource(
    override val config: SourceConfig,
) : CatalogSearchableSource, SourceRegistry.ConfigBacked {

    override val configId: String get() = config.id
    override val kind: SourceKind get() = SourceKind.QOBUZ
    override val displayName: String get() = config.displayName

    private val client = QobuzClient()
    private val rows = Collections.synchronizedMap(
        object : LinkedHashMap<String, QobuzTrack>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, QobuzTrack>) = size > 256
        },
    )

    private val live: SourceConfig get() = SourceRegistry.config(config.id) ?: config

    override suspend fun health(): SourceHealth = withContext(Dispatchers.IO) {
        if (!PaidAccountStore.isSignedIn(SourceKind.QOBUZ)) {
            return@withContext SourceHealth.Rejected("Cuenta de Qobuz desconectada")
        }
        if (live.awaitsLosslessOutput) {
            return@withContext SourceHealth.Rejected("Requires a wired or lossless Bluetooth output")
        }
        try {
            val meta = QobuzAuth.verifyStored()
                ?: return@withContext SourceHealth.Rejected("Sesión de Qobuz vencida o inválida")
            PaidAccountStore.updateMeta(SourceKind.QOBUZ, meta)
            val detail = listOfNotNull(meta.plan, meta.country).joinToString(" · ").ifBlank { "Qobuz" }
            SourceHealth.Ok(detail)
        } catch (e: IOException) {
            SourceHealth.Unreachable(e.message ?: "Sin conexión a Qobuz")
        }
    }

    override suspend fun search(
        query: String,
        limit: Int,
        waitForAll: Boolean,
        request: StreamRequest?,
        target: TrackMatcher.Target?,
    ): List<Song> = withContext(Dispatchers.IO) {
        if (query.isBlank() || live.awaitsLosslessOutput || !PaidAccountStore.isSignedIn(SourceKind.QOBUZ)) {
            return@withContext emptyList()
        }
        val tracks = try {
            client.search(query, limit)
        } catch (e: Exception) {
            TrackLog.w(TAG, "Qobuz search failed: ${e.message}")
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
                    sourceQuality = ModuleSource.LOSSLESS,
                    sourceHiRes = track.isHiRes,
                )
            }
            .toList()
    }

    override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? =
        stream(trackId, request, stereoOnly = false)

    override suspend fun stream(trackId: String, request: StreamRequest, stereoOnly: Boolean): SourceStream? =
        withContext(Dispatchers.IO) {
            if (live.awaitsLosslessOutput || !PaidAccountStore.isSignedIn(SourceKind.QOBUZ)) {
                return@withContext null
            }
            val maxFormat = when (request) {
                is StreamRequest.Capped -> 6
                StreamRequest.Best -> 6
                StreamRequest.Lossless -> live.pickedQuality?.toIntOrNull() ?: 27
            }
            val resolved = try {
                client.resolveStream(trackId, maxFormat)
            } catch (e: Exception) {
                TrackLog.w(TAG, "Qobuz stream failed for $trackId: ${e.message}")
                null
            } ?: return@withContext null

            ProxyRouter.rememberStreamHost(config.id, resolved.url)
            SourceStream(
                url = resolved.url,
                format = resolved.format,
                belowRequest = resolved.belowRequest,
                durationSec = rows[trackId]?.durationSec,
            )
        }

    private companion object {
        const val TAG = "QobuzSource"
    }
}
