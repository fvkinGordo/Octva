package com.music.bitchord.data.sources.paid.deezer

import com.music.bitchord.data.sources.paid.PaidAccountMeta
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.PaidHttp
import com.music.bitchord.data.sources.paid.array
import com.music.bitchord.data.sources.paid.bool
import com.music.bitchord.data.sources.paid.long
import com.music.bitchord.data.sources.paid.obj
import com.music.bitchord.data.sources.paid.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

internal data class DeezerSession(
    val apiToken: String,
    val plan: String,
    val licenseToken: String,
    val canLossless: Boolean,
    val canStream: Boolean,
    val country: String,
    val who: String,
    val sid: String,
)

internal sealed interface DeezerOpen {
    data class Ok(val session: DeezerSession) : DeezerOpen
    data class Failed(val reason: String, val signedOut: Boolean = false) : DeezerOpen
}

internal data class DeezerGatewayAnswer(
    val status: Int,
    val result: JsonObject?,
    val errors: String,
) {
    val httpOk: Boolean get() = status in 200..299
}

internal sealed interface DeezerLicence {
    data class Ok(val url: String, val format: String?) : DeezerLicence
    data class Refused(val reason: String) : DeezerLicence
    data class Failed(val reason: String) : DeezerLicence
}

/**
 * Deezer ARL session, gateway (`gw-light.php`), public catalog search, and `media.deezer.com`
 * licence negotiation. Never logs or exposes ARL or licence tokens.
 */
object DeezerAuth {

    internal const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    private const val GW_LIGHT = "https://www.deezer.com/ajax/gw-light.php"
    private const val MEDIA_URL = "https://media.deezer.com/v1/get_url"
    private const val SEARCH_URL = "https://api.deezer.com/search"

    @Throws(IOException::class)
    fun verify(arl: String): PaidAccountMeta? {
        val trimmed = arl.trim()
        if (trimmed.isEmpty()) return null
        val session = when (val opened = open(trimmed)) {
            is DeezerOpen.Ok -> opened.session
            is DeezerOpen.Failed -> return null
        }
        val quality = when {
            session.canLossless -> "Lossless (FLAC)"
            session.canStream -> "MP3 320"
            else -> null
        }
        return PaidAccountMeta(
            displayName = session.who.takeIf { it.isNotBlank() },
            plan = session.plan,
            country = session.country,
            qualitySummary = quality,
        )
    }

    @Throws(IOException::class)
    fun verifyStored(): PaidAccountMeta? {
        val arl = PaidAccountStore.getSecret(PaidAccountStore.KEY_DEEZER_ARL) ?: return null
        return verify(arl)
    }

    @Throws(IOException::class)
    internal fun open(arl: String): DeezerOpen {
        val trimmed = arl.trim()
        if (trimmed.isEmpty()) return DeezerOpen.Failed("Sin sesión de Deezer.", signedOut = true)
        val answer = gateway(trimmed, null, "deezer.getUserData", null, null)
        if (answer.status == 401 || answer.status == 403) {
            return DeezerOpen.Failed("Sesión de Deezer rechazada (HTTP ${answer.status}).", signedOut = true)
        }
        if (!answer.httpOk) {
            return DeezerOpen.Failed("No se pudo conectar a Deezer (HTTP ${answer.status}).")
        }
        val user = answer.result ?: return DeezerOpen.Failed("Sesión de Deezer rechazada.", signedOut = true)
        val token = user.text("checkForm")?.takeIf { it.isNotBlank() }
            ?: return DeezerOpen.Failed("No se pudo verificar la sesión de Deezer.", signedOut = true)
        val sid = user.text("SESSION_ID").orEmpty()
        val profile = user.obj("USER")
        val who = profile.text("BLOG_NAME")?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(profile.text("FIRSTNAME"), profile.text("LASTNAME"))
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .takeIf { it.isNotBlank() }
            ?: ""
        val userId = profile.long("USER_ID") ?: 0L
        if (userId == 0L) {
            return DeezerOpen.Failed("El ARL de Deezer venció o es de invitado.", signedOut = true)
        }
        val options = profile.obj("OPTIONS")
        return DeezerOpen.Ok(
            DeezerSession(
                apiToken = token,
                plan = user.text("OFFER_NAME").orEmpty().replace("Deezer ", "").ifBlank { "Deezer" },
                licenseToken = options.text("license_token").orEmpty(),
                canLossless = options.bool("web_lossless") || options.bool("mobile_lossless"),
                canStream = options.bool("web_streaming") || options.bool("mobile_streaming") ||
                    options.bool("web_hq") || options.bool("mobile_hq"),
                country = user.text("COUNTRY")?.takeIf { it.isNotBlank() } ?: "US",
                who = who,
                sid = sid,
            ),
        )
    }

    @Throws(IOException::class)
    internal fun gateway(
        arl: String,
        sid: String?,
        method: String,
        args: JsonObject?,
        token: String?,
    ): DeezerGatewayAnswer {
        val url = "$GW_LIGHT?api_version=1.0&api_token=${PaidHttp.percentEncode(token ?: "null")}" +
            "&input=3&method=$method"
        val cookie = buildString {
            append("arl=").append(arl)
            if (!sid.isNullOrBlank()) append("; sid=").append(sid)
        }
        val body = (args ?: buildJsonObject { }).toString().toByteArray(Charsets.UTF_8)
        val headers = mapOf(
            "Content-Type" to "application/json",
            "User-Agent" to USER_AGENT,
            "Cookie" to cookie,
            "Origin" to "https://www.deezer.com",
            "Referer" to "https://www.deezer.com/",
        )
        val response = PaidHttp.post(url, headers, body)
        if (response.status !in 200..299) {
            return DeezerGatewayAnswer(response.status, null, "")
        }
        val json = PaidHttp.parseJsonObject(response.bodyText())
            ?: return DeezerGatewayAnswer(response.status, null, "")
        val errors = errorText(json)
        if (errors.isNotEmpty()) {
            return DeezerGatewayAnswer(response.status, null, errors)
        }
        return DeezerGatewayAnswer(response.status, json["results"] as? JsonObject, "")
    }

    @Throws(IOException::class)
    internal fun search(query: String, limit: Int): JsonObject? {
        val url = "$SEARCH_URL?q=${PaidHttp.percentEncode(query)}&limit=$limit"
        val response = PaidHttp.get(url, mapOf("User-Agent" to USER_AGENT))
        if (response.status !in 200..299) return null
        return PaidHttp.parseJsonObject(response.bodyText())
    }

    @Throws(IOException::class)
    internal fun licence(
        licenseToken: String,
        trackToken: String,
        format: String,
    ): DeezerLicence {
        val body = buildJsonObject {
            put("license_token", licenseToken)
            put(
                "media",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "FULL")
                            put(
                                "formats",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("cipher", "BF_CBC_STRIPE")
                                            put("format", format)
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put("track_tokens", buildJsonArray { add(JsonPrimitive(trackToken)) })
        }
        val headers = mapOf(
            "Content-Type" to "application/json",
            "User-Agent" to USER_AGENT,
            "Origin" to "https://www.deezer.com",
            "Referer" to "https://www.deezer.com/",
        )
        val response = PaidHttp.post(MEDIA_URL, headers, body.toString().toByteArray(Charsets.UTF_8))
        if (response.status !in 200..299) {
            return DeezerLicence.Failed("media api HTTP ${response.status}")
        }
        val json = PaidHttp.parseJsonObject(response.bodyText()) ?: return DeezerLicence.Refused("refused")
        val errorText = json.array("errors")?.firstOrNull()?.let { error ->
            val o = error as? JsonObject ?: return@let null
            listOfNotNull(o.text("message"), o.text("code"))
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { null }
        }
        val data = json.array("data")?.firstOrNull() as? JsonObject
        val mediaList = data?.array("media")?.mapNotNull { it as? JsonObject }.orEmpty()
        for (media in mediaList) {
            for (source in media.array("sources")?.mapNotNull { it as? JsonObject }.orEmpty()) {
                val candidate = source.text("url")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val granted = source.text("format")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: media.text("format")?.trim()?.takeIf { it.isNotEmpty() }
                return DeezerLicence.Ok(candidate, granted)
            }
        }
        return DeezerLicence.Refused(errorText ?: "refused")
    }

    private fun errorText(body: JsonObject): String {
        val error = body["error"] ?: return ""
        val values: List<String> = when (error) {
            is JsonObject -> error.values.map { valueText(it) }.filter { it.isNotBlank() }
            is JsonArray -> error.map { valueText(it) }.filter { it.isNotBlank() }
            else -> emptyList()
        }
        return values.joinToString("; ")
    }

    private fun valueText(element: JsonElement): String = when (element) {
        is JsonPrimitive -> if (element.isString) element.content else element.toString()
        else -> element.toString()
    }
}
