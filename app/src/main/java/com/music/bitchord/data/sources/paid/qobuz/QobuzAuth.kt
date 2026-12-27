package com.music.bitchord.data.sources.paid.qobuz

import com.music.bitchord.data.sources.paid.PaidAccountMeta
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.PaidHttp
import com.music.bitchord.data.sources.paid.bool
import com.music.bitchord.data.sources.paid.obj
import com.music.bitchord.data.sources.paid.text
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.util.Locale

internal data class QobuzAppCredentials(
    val appId: String,
    val secrets: List<String>,
)

internal data class QobuzAnswer(
    val status: Int,
    val body: JsonObject?,
    val refusal: String,
    val retryAfterSeconds: Int? = null,
)

/**
 * Qobuz API authentication and JSON call plumbing.
 * Never logs or exposes user tokens or app secrets.
 */
object QobuzAuth {

    const val API = "https://www.qobuz.com/api.json/0.2"
    const val APP_ID = "798273057"
    val SECRETS: List<String> = listOf("abb21364945c0583309667d13ca3d93a")

    private val WHITESPACE = Regex("\\s+")

    @Throws(IOException::class)
    fun verify(userToken: String, appPair: String? = null): PaidAccountMeta? {
        val token = userToken.trim()
        if (token.isEmpty()) return null
        val creds = parseAppPair(appPair)
        return accountFor(token, creds.appId)
    }

    @Throws(IOException::class)
    fun verifyStored(): PaidAccountMeta? {
        val token = PaidAccountStore.getSecret(PaidAccountStore.KEY_QOBUZ_USER_TOKEN) ?: return null
        val appPair = PaidAccountStore.getSecret(PaidAccountStore.KEY_QOBUZ_APP_PAIR)
        return verify(token, appPair)
    }

    internal fun parseAppPair(raw: String?): QobuzAppCredentials {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return QobuzAppCredentials(APP_ID, SECRETS)
        val parts = text.split(":", limit = 2)
        val appId = parts.getOrNull(0)?.trim().orEmpty().ifBlank { APP_ID }
        val secret = parts.getOrNull(1)?.trim().orEmpty()
        val secrets = if (secret.isEmpty()) SECRETS else listOf(secret)
        return QobuzAppCredentials(appId, secrets)
    }

    @Throws(IOException::class)
    internal fun accountFor(token: String, appId: String): PaidAccountMeta? {
        val answer = call(appId, "user/get", mapOf("app_id" to appId), token)
        val me = answer.body ?: return null
        val subscription = me.obj("subscription")
        val credential = me.obj("credential")
        val parameters = credential?.obj("parameters")
        val plan = readablePlan(subscription?.text("offer"))
            ?: subscription?.text("label")?.trim()?.takeIf { it.isNotEmpty() }
            ?: parameters?.text("label")?.trim()?.takeIf { it.isNotEmpty() }
            ?: parameters?.text("short_label")?.trim()?.takeIf { it.isNotEmpty() }
            ?: credential?.text("label")?.trim()?.takeIf { it.isNotEmpty() }
        val displayName = me.text("display_name")?.trim().orEmpty()
            .ifBlank { me.text("login")?.trim().orEmpty() }
            .ifBlank {
                me.text("email")?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let(PaidHttp::maskEmail)
                    .orEmpty()
            }
            .ifBlank { null }
        val country = me.text("country_code")?.trim()?.takeIf { it.isNotEmpty() } ?: "US"
        return PaidAccountMeta(
            displayName = displayName,
            plan = plan,
            country = country,
            qualitySummary = qualitySummaryOf(parameters),
        )
    }

    internal fun readablePlan(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return when (value.lowercase(Locale.US)) {
            "studio" -> "Studio"
            "sublime" -> "Sublime"
            "sublime+" -> "Sublime+"
            "sublime_plus", "sublime plus" -> "Sublime+"
            "sublime_annual" -> "Sublime Annual"
            "prestige" -> "Prestige"
            "hifi", "hi-fi", "hi_fi", "hifi_annual" -> "Hi-Fi"
            else -> value.split(Regex("[_\\s]+"))
                .filter { it.isNotEmpty() }
                .joinToString(" ") { word ->
                    word.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
                }
        }
    }

    internal fun qualitySummaryOf(parameters: JsonObject?): String? {
        if (parameters == null) return null
        val hiresStreaming = parameters.bool("hires_streaming")
        val hiresPurchases = parameters.bool("hires_purchases_streaming")
        val lossless = parameters.bool("lossless_streaming")
        val lossy = parameters.bool("lossy_streaming")
        val parts = ArrayList<String>()
        if (hiresStreaming || hiresPurchases) parts += "Hi-Res"
        if (lossless) parts += "Lossless"
        if (lossy && parts.isEmpty()) parts += "MP3 320"
        return parts.joinToString(" · ").takeIf { it.isNotEmpty() }
    }

    @Throws(IOException::class)
    internal fun call(
        appId: String,
        endpoint: String,
        params: Map<String, String>,
        token: String,
    ): QobuzAnswer {
        val query = params.entries.joinToString("&") { (key, value) ->
            "$key=${PaidHttp.percentEncode(value)}"
        }
        val headers = LinkedHashMap<String, String>()
        headers["X-User-Auth-Token"] = token
        if (params.containsKey("app_id")) headers["X-App-Id"] = appId
        val response = PaidHttp.get("$API/$endpoint?$query", headers)
        if (response.status !in 200..299) {
            val compact = response.bodyText().take(160)
                .split(WHITESPACE)
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            return QobuzAnswer(
                status = response.status,
                body = null,
                refusal = compact,
                retryAfterSeconds = response.header("retry-after")?.trim()?.toIntOrNull()?.takeIf { it >= 0 },
            )
        }
        val body = PaidHttp.parseJsonObject(response.bodyText())
        return QobuzAnswer(
            status = response.status,
            body = body,
            refusal = if (body == null) "invalid json" else "",
        )
    }
}
