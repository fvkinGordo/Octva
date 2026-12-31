package com.music.bitchord.data.sources.paid.tidal

import com.music.bitchord.data.sources.paid.PaidAccountMeta
import com.music.bitchord.data.sources.paid.PaidHttp
import com.music.bitchord.data.sources.paid.long
import com.music.bitchord.data.sources.paid.text
import java.io.IOException
import java.util.Base64

internal data class TidalDeviceLogin(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val link: String,
    val expiresIn: Long,
    val interval: Long,
)

internal sealed interface TidalDevicePoll {
    data class Ok(val refreshToken: String) : TidalDevicePoll
    data object Pending : TidalDevicePoll
    data object SlowDown : TidalDevicePoll
    data object Expired : TidalDevicePoll
    data object Denied : TidalDevicePoll
    data class Failed(val reason: String) : TidalDevicePoll
}

internal data class TidalSession(
    val accessToken: String,
    val hiresToken: String,
    val country: String,
) {
    fun tokenFor(step: String): String =
        if (step == "HI_RES_LOSSLESS") hiresToken else accessToken
}

/**
 * Tidal OAuth2 device authorization and dual-client token exchange (CD + Hi-Res).
 * Refresh/access tokens are never logged or placed in error messages.
 */
internal object TidalAuth {
    private const val HIRES_ID = "fX2JxdmntZWK0ixT"
    private const val HIRES_SECRET = "1Nn9AfDAjxrgJFJbKNWLeAyKGVGmINuXPPLHVXAvxAg="
    private const val CD_ID = "4N3n6Q1x95LL5K7p"
    private const val CD_SECRET = "oKOXfJW371cX6xaZ0PyhgGNBdNLlBZd4AKKYougMjik="
    private const val AUTH = "https://auth.tidal.com/v1/oauth2"
    private const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
    private const val SESSIONS_URL = "https://api.tidal.com/v1/sessions"
    private const val FORM = "application/x-www-form-urlencoded"
    private const val DEVICE_SCOPE = "r_usr w_usr w_sub"
    private const val REFRESH_SCOPE = "r_usr+w_usr+w_sub"
    const val QUALITY_SUMMARY = "Hi-Res · Lossless · Dolby Atmos"

    @Throws(IOException::class)
    fun beginDevice(): TidalDeviceLogin? {
        val body = form("client_id" to CD_ID, "scope" to DEVICE_SCOPE)
        val response = PaidHttp.post(
            "$AUTH/device_authorization",
            mapOf("Content-Type" to FORM, "Accept" to "application/json"),
            body.toByteArray(Charsets.UTF_8),
        )
        if (response.status !in 200..299) return null
        val json = PaidHttp.parseJsonObject(response.bodyText()) ?: return null
        val device = json.text("deviceCode")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val code = json.text("userCode")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val verifyUri = json.text("verificationUri")?.trim()?.takeIf { it.isNotEmpty() } ?: "link.tidal.com"
        val complete = json.text("verificationUriComplete")?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { if (it.startsWith("http", ignoreCase = true)) it else "https://$it" }
        val link = complete
            ?: if (verifyUri.startsWith("http", ignoreCase = true)) verifyUri else "https://$verifyUri"
        val expires = (json.long("expiresIn") ?: 300L).coerceAtLeast(30L)
        val interval = (json.long("interval") ?: 5L).coerceAtLeast(1L)
        return TidalDeviceLogin(
            deviceCode = device,
            userCode = code,
            verificationUri = verifyUri,
            link = link,
            expiresIn = expires,
            interval = interval,
        )
    }

    @Throws(IOException::class)
    fun pollDevice(deviceCode: String): TidalDevicePoll {
        val body = form(
            "client_id" to CD_ID,
            "device_code" to deviceCode,
            "grant_type" to DEVICE_GRANT,
            "scope" to DEVICE_SCOPE,
        )
        val response = PaidHttp.post(
            "$AUTH/token",
            mapOf(
                "Authorization" to "Basic ${basic(CD_ID, CD_SECRET)}",
                "Content-Type" to FORM,
                "Accept" to "application/json",
            ),
            body.toByteArray(Charsets.UTF_8),
        )
        val json = PaidHttp.parseJsonObject(response.bodyText())
        if (response.status in 200..299) {
            val refresh = json.text("refresh_token")?.trim()?.takeIf { it.isNotEmpty() }
            return if (refresh != null) TidalDevicePoll.Ok(refresh) else TidalDevicePoll.Failed("missing refresh_token")
        }
        return when (val err = json.text("error").orEmpty()) {
            "authorization_pending" -> TidalDevicePoll.Pending
            "slow_down" -> TidalDevicePoll.SlowDown
            "expired_token" -> TidalDevicePoll.Expired
            "access_denied" -> TidalDevicePoll.Denied
            else -> TidalDevicePoll.Failed(err.ifBlank { "HTTP ${response.status}" })
        }
    }

    @Throws(IOException::class)
    fun open(refreshToken: String): TidalSession? {
        val trimmed = refreshToken.trim()
        if (trimmed.isEmpty()) return null
        val cd = exchange(trimmed, CD_ID, CD_SECRET) ?: return null
        val hires = exchange(trimmed, HIRES_ID, HIRES_SECRET) ?: cd
        val sessions = PaidHttp.get(
            SESSIONS_URL,
            mapOf("Authorization" to "Bearer $cd", "Accept" to "application/json"),
        )
        if (sessions.status !in 200..299) return null
        val country = PaidHttp.parseJsonObject(sessions.bodyText()).text("countryCode")
            ?.trim()?.takeIf { it.isNotEmpty() } ?: "US"
        return TidalSession(cd, hires, country)
    }

    @Throws(IOException::class)
    fun verify(refreshToken: String): PaidAccountMeta? {
        val opened = open(refreshToken) ?: return null
        return PaidAccountMeta(
            displayName = "Tidal (${opened.country})",
            plan = "HiFi / Hi-Res",
            country = opened.country,
            qualitySummary = QUALITY_SUMMARY,
        )
    }

    @Throws(IOException::class)
    private fun exchange(refreshToken: String, id: String, secret: String): String? {
        val body = form(
            "client_id" to id,
            "refresh_token" to refreshToken,
            "grant_type" to "refresh_token",
            "scope" to REFRESH_SCOPE,
        )
        val response = PaidHttp.post(
            "$AUTH/token",
            mapOf(
                "Authorization" to "Basic ${basic(id, secret)}",
                "Content-Type" to FORM,
                "Accept" to "application/json",
            ),
            body.toByteArray(Charsets.UTF_8),
        )
        if (response.status !in 200..299) return null
        return PaidHttp.parseJsonObject(response.bodyText()).text("access_token")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun basic(id: String, secret: String): String =
        Base64.getEncoder().encodeToString("$id:$secret".toByteArray(Charsets.UTF_8))

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> "${PaidHttp.percentEncode(k)}=${PaidHttp.percentEncode(v)}" }

    fun decodeBase64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
