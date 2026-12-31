package com.nuvio.app.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal data class PublicMetadataResponse(
    val status: Int,
    val url: String,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

internal fun interface ByparrHttp {
    suspend fun request(url: String, payload: String?): PublicMetadataResponse
}

/** A device-local, opt-in relay for anonymous public metadata GETs, not an app-wide proxy. */
internal class ByparrClient(
    private val address: () -> String?,
    private val http: ByparrHttp,
) {
    suspend fun checkReady(): ByparrReadiness {
        val base = address()?.let(::normalizeByparrAddress) ?: return ByparrReadiness.NOT_CONFIGURED
        return try {
            withTimeoutOrNull(15_000) {
                val result = http.request("$base/ready", null)
                if (result.status !in 200..299) return@withTimeoutOrNull ByparrReadiness.WRONG_SERVICE
                val answer = runCatching { Json.parseToJsonElement(result.body) as? JsonObject }.getOrNull()
                if (answer?.string("status") == "ok" && answer["browser"] is JsonObject) ByparrReadiness.READY
                else ByparrReadiness.WRONG_SERVICE
            } ?: ByparrReadiness.TIMED_OUT
        } catch (e: CancellationException) {
            throw e
        } catch (_: ByparrNetworkTimeout) {
            ByparrReadiness.TIMED_OUT
        } catch (_: Exception) {
            ByparrReadiness.UNREACHABLE
        }
    }

    /** Keep ordinary direct responses, including 403, 429 and server errors. Only a confirmed challenge
     * may retry through the relay unless the caller identifies incomplete successful HTML. The relay follows
     * redirects, so callers requiring no redirects opt out. */
    suspend fun get(
        url: String,
        followRedirects: Boolean = true,
        requiresBrowserRender: (PublicMetadataResponse) -> Boolean = { false },
        direct: suspend () -> PublicMetadataResponse,
    ): PublicMetadataResponse {
        val response = direct()
        if (!followRedirects || address().isNullOrBlank()) return response
        if (!isPublicMetadataUrl(url) || !isPublicMetadataUrl(response.url)) return response
        if (!response.isChallenge() && !(response.status in 200..299 && requiresBrowserRender(response))) return response
        return render(url)
    }

    /** Explicit browser rendering is for a known public metadata page whose direct HTML is incomplete.
     * Callers must never use this to retry other HTTP failures. No application headers, cookies or secrets
     * are forwarded, and the service receives only the validated public URL. */
    suspend fun render(url: String): PublicMetadataResponse {
        require(isPublicMetadataUrl(url)) { "Unsupported public metadata URL" }
        val base = address()?.let(::normalizeByparrAddress) ?: throw ByparrFailure("Byparr is not configured")
        val payload = buildJsonObject {
            put("cmd", "request.get")
            put("url", url)
            put("maxTimeout", 60_000)
        }.toString()
        return try {
            withTimeoutOrNull(115_000) {
                val result = http.request("$base/v1", payload)
                if (result.status !in 200..299) throw ByparrFailure("Byparr HTTP ${result.status}")
                decodeByparrResponse(url, result.body)
            } ?: throw ByparrFailure("Byparr timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (_: ByparrNetworkTimeout) {
            throw ByparrFailure("Byparr timed out")
        } catch (e: ByparrFailure) {
            throw e
        } catch (_: Exception) {
            // Errors from a network engine or the relay can contain the private service address.
            throw ByparrFailure("Byparr unavailable or invalid response")
        }
    }
}

/** Only application-defined categories; no private endpoint or remote diagnostic text. */
internal enum class ByparrReadiness { READY, NOT_CONFIGURED, TIMED_OUT, UNREACHABLE, WRONG_SERVICE }

internal class ByparrNetworkTimeout : IllegalStateException("Byparr timed out")

internal class ByparrFailure(message: String) : IllegalStateException(message)

private fun PublicMetadataResponse.isChallenge(): Boolean = status in setOf(403, 503) &&
    headers.any { (key, value) -> key.equals("cf-mitigated", true) && value.trim().equals("challenge", true) }

// Only the public metadata pages supported by this integration; not arbitrary addons, media servers,
// images, authenticated APIs, URLs with credentials, or query strings carrying keys/tokens.
private val publicMetadataUrls = listOf(
    Regex("https://(?:www\\.)?imdb\\.com/title/tt[0-9]+(?:/reviews)?/?"),
    Regex("https://(?:www\\.)?rottentomatoes\\.com/(?:m|tv)/[a-z0-9_-]+(?:/reviews/all-audience)?/?"),
    Regex("https://myanimelist\\.net/anime/[0-9]+/[a-zA-Z0-9_-]+/reviews/?(?:\\?p=[1-9][0-9]*)?"),
)

internal fun isPublicMetadataUrl(url: String): Boolean = publicMetadataUrls.any { it.matches(url) }

internal fun decodeByparrResponse(requestUrl: String, text: String): PublicMetadataResponse {
    val answer = Json.parseToJsonElement(text) as? JsonObject ?: throw ByparrFailure("Invalid Byparr response")
    val solution = answer["solution"] as? JsonObject
    val status = (solution?.get("status") as? JsonPrimitive)?.intOrNull
    val body = solution?.string("response")
    val finalUrl = solution?.string("url")
    if (answer.string("status") != "ok" || status == null || (status !in 200..299 && status != 429) ||
        finalUrl == null || !isPublicMetadataUrl(finalUrl)) {
        throw ByparrFailure("Byparr did not return an available public page")
    }
    // Do not mistake a final page on another supported provider or title for this request's page.
    if (requestUrl.substringBefore('?').trimEnd('/').removePrefix("https://www.").removePrefix("https://") !=
        finalUrl.substringBefore('?').trimEnd('/').removePrefix("https://www.").removePrefix("https://")) {
        // MAL's canonical route replaces /x/ with the anime's slug.
        val mal = Regex("https://myanimelist\\.net/anime/([0-9]+)/[^/]+/reviews/?").matchEntire(requestUrl.substringBefore('?'))
        val finalMal = Regex("https://myanimelist\\.net/anime/([0-9]+)/[^/]+/reviews/?").matchEntire(finalUrl.substringBefore('?'))
        if (mal == null || finalMal == null || mal.groupValues[1] != finalMal.groupValues[1]) {
            throw ByparrFailure("Byparr returned a different metadata page")
        }
    }
    if (requestUrl.substringAfter('?', "") != finalUrl.substringAfter('?', "")) throw ByparrFailure("Byparr returned a different metadata page")
    val headers = solution["headers"] as? JsonObject
    if (headers?.entries?.any { (key, value) -> key.equals("cf-mitigated", true) && (value as? JsonPrimitive)?.contentOrNull.equals("challenge", true) } == true) {
        throw ByparrFailure("Public metadata page unavailable")
    }
    // Only the provider's validated rate-limit timing is passed back; relay HTTP failures are separate.
    if (status == 429) {
        val retry = headers?.entries?.firstOrNull { it.key.equals("retry-after", true) }
            ?.value?.let { (it as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull() }
            ?.takeIf { it > 0 }
        return PublicMetadataResponse(status, finalUrl, "", retry?.let { mapOf("Retry-After" to it.toString()) }.orEmpty())
    }
    if (body.isNullOrBlank()) throw ByparrFailure("Byparr returned an empty document")
    val type = solution.string("contentType") ?: headers?.entries?.firstOrNull { it.key.equals("content-type", true) }
        ?.value?.let { (it as? JsonPrimitive)?.contentOrNull } ?: "text/html"
    if (!type.substringBefore(';').trim().equals("text/html", true) && !type.substringBefore(';').trim().equals("application/xhtml+xml", true)) {
        throw ByparrFailure("Unexpected Byparr content type")
    }
    if (body.encodeToByteArray().size > 4 * 1024 * 1024) throw ByparrFailure("Byparr page exceeds size limit")
    // No cookie, content encoding or authenticated response header is replayed into the app.
    return PublicMetadataResponse(status, finalUrl, body, mapOf("content-type" to type))
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
