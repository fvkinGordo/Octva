package com.music.bitchord.data.sources.paid

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.addon.AddonQualityOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Non-secret metadata shown in Settings / SourcesScreen for a connected paid account. */
@Serializable
data class PaidAccountMeta(
    val displayName: String? = null,
    val plan: String? = null,
    val country: String? = null,
    val qualitySummary: String? = null,
)

/**
 * Encrypted credential and metadata store for native paid streaming accounts
 * ([SourceKind.TIDAL], [SourceKind.QOBUZ], [SourceKind.DEEZER]).
 *
 * Uses [EncryptedPrefs] (`bitchord_paid_accounts`), excluded from Android cloud backups and
 * device transfers. Signing in automatically creates/enables the corresponding [SourceConfig]
 * in [SourceRegistry] with `rank = 0`; signing out clears the secret and removes the source.
 */
object PaidAccountStore {

    const val KEY_TIDAL_REFRESH_TOKEN = "tidal.refresh_token"
    const val KEY_QOBUZ_USER_TOKEN = "qobuz.user_token"
    const val KEY_QOBUZ_APP_PAIR = "qobuz.app_pair"
    const val KEY_DEEZER_ARL = "deezer.arl"

    private const val META_PREFIX = "meta."

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _accounts = MutableStateFlow<Map<SourceKind, PaidAccountMeta>>(emptyMap())
    val accounts: StateFlow<Map<SourceKind, PaidAccountMeta>> = _accounts.asStateFlow()

    fun init(context: Context) {
        GrowingFileStream.init(context.cacheDir)
        prefs = EncryptedPrefs.open(context, "bitchord_paid_accounts", "bitchord_paid_accounts_plain")
        refreshState()
    }

    fun getSecret(key: String): String? = prefs?.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun setSecret(key: String, value: String?) {
        val store = prefs ?: return
        val trimmed = value?.trim()
        store.edit().apply {
            if (trimmed.isNullOrEmpty()) remove(key) else putString(key, trimmed)
        }.apply()
    }

    fun isSignedIn(kind: SourceKind): Boolean = when (kind) {
        SourceKind.TIDAL -> getSecret(KEY_TIDAL_REFRESH_TOKEN) != null
        SourceKind.QOBUZ -> getSecret(KEY_QOBUZ_USER_TOKEN) != null
        SourceKind.DEEZER -> getSecret(KEY_DEEZER_ARL) != null
        else -> false
    }

    fun meta(kind: SourceKind): PaidAccountMeta? = _accounts.value[kind]

    fun signInTidal(refreshToken: String, meta: PaidAccountMeta) {
        setSecret(KEY_TIDAL_REFRESH_TOKEN, refreshToken)
        saveMeta(SourceKind.TIDAL, meta)
        ensureSourceRegistered(SourceKind.TIDAL)
    }

    fun signInQobuz(userToken: String, appPair: String?, meta: PaidAccountMeta) {
        setSecret(KEY_QOBUZ_USER_TOKEN, userToken)
        setSecret(KEY_QOBUZ_APP_PAIR, appPair)
        saveMeta(SourceKind.QOBUZ, meta)
        ensureSourceRegistered(SourceKind.QOBUZ)
    }

    fun signInDeezer(arl: String, meta: PaidAccountMeta) {
        setSecret(KEY_DEEZER_ARL, arl)
        saveMeta(SourceKind.DEEZER, meta)
        ensureSourceRegistered(SourceKind.DEEZER)
    }

    fun updateMeta(kind: SourceKind, meta: PaidAccountMeta) {
        if (!isSignedIn(kind)) return
        saveMeta(kind, meta)
    }

    fun signOut(kind: SourceKind) {
        when (kind) {
            SourceKind.TIDAL -> setSecret(KEY_TIDAL_REFRESH_TOKEN, null)
            SourceKind.QOBUZ -> {
                setSecret(KEY_QOBUZ_USER_TOKEN, null)
                setSecret(KEY_QOBUZ_APP_PAIR, null)
            }
            SourceKind.DEEZER -> setSecret(KEY_DEEZER_ARL, null)
            else -> return
        }
        prefs?.edit()?.remove(META_PREFIX + kind.name)?.apply()
        refreshState()
        // Remove the SourceConfig entry from SourceRegistry so it disappears from source order.
        SourceRegistry.configs.value
            .filter { it.kind == kind }
            .forEach { SourceRegistry.remove(it.id) }
    }

    fun qualityOptionsFor(kind: SourceKind): List<AddonQualityOption> = when (kind) {
        SourceKind.TIDAL -> listOf(
            AddonQualityOption(value = "HI_RES_LOSSLESS", label = "Hi-Res FLAC"),
            AddonQualityOption(value = "LOSSLESS", label = "CD Lossless"),
            AddonQualityOption(value = "HIGH", label = "High (320 kbps)"),
            AddonQualityOption(value = "LOW", label = "Data Saver (96 kbps)"),
        )
        SourceKind.QOBUZ -> listOf(
            AddonQualityOption(value = "27", label = "Hi-Res 24-bit / 192 kHz"),
            AddonQualityOption(value = "7", label = "Hi-Res 24-bit / 96 kHz"),
            AddonQualityOption(value = "6", label = "CD Lossless (16-bit)"),
        )
        SourceKind.DEEZER -> listOf(
            AddonQualityOption(value = "FLAC", label = "CD Lossless (FLAC)"),
            AddonQualityOption(value = "MP3_320", label = "High (320 kbps)"),
            AddonQualityOption(value = "MP3_128", label = "Data Saver (128 kbps)"),
        )
        else -> emptyList()
    }

    private fun ensureSourceRegistered(kind: SourceKind) {
        val options = qualityOptionsFor(kind)
        val existing = SourceRegistry.configs.value.firstOrNull { it.kind == kind }
        if (existing != null) {
            SourceRegistry.update(
                existing.copy(
                    enabled = true,
                    qualityOptions = options,
                    pickedQuality = existing.pickedQuality ?: options.firstOrNull()?.value,
                ),
            )
        } else {
            SourceRegistry.add(
                SourceConfig(
                    kind = kind,
                    label = kind.label,
                    enabled = true,
                    allowDownloads = true,
                    qualityOptions = options,
                    pickedQuality = options.firstOrNull()?.value,
                ),
            )
        }
    }

    private fun saveMeta(kind: SourceKind, meta: PaidAccountMeta) {
        prefs?.edit()?.putString(META_PREFIX + kind.name, json.encodeToString(PaidAccountMeta.serializer(), meta))?.apply()
        refreshState()
    }

    private fun refreshState() {
        val store = prefs ?: return
        val map = LinkedHashMap<SourceKind, PaidAccountMeta>()
        for (kind in listOf(SourceKind.TIDAL, SourceKind.QOBUZ, SourceKind.DEEZER)) {
            if (!isSignedIn(kind)) continue
            val raw = store.getString(META_PREFIX + kind.name, null)
            val decoded = raw?.let {
                runCatching { json.decodeFromString(PaidAccountMeta.serializer(), it) }.getOrNull()
            } ?: PaidAccountMeta()
            map[kind] = decoded
        }
        _accounts.value = map
    }
}
