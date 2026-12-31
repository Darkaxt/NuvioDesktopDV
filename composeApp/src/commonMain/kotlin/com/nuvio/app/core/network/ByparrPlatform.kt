package com.nuvio.app.core.network

import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength

internal fun normalizeByparrAddress(input: String): String? {
    val value = input.trim().trimEnd('/').removeSuffix("/v1").trimEnd('/')
    if (!value.startsWith("https://") && !value.startsWith("http://")) return null
    if (value.any { it.isWhitespace() || it.isISOControl() || it in "?#@\\" }) return null
    val parsed = runCatching { Url(value) }.getOrNull() ?: return null
    if (parsed.protocol !in setOf(URLProtocol.HTTP, URLProtocol.HTTPS) || parsed.host.isBlank() ||
        !parsed.user.isNullOrEmpty() || !parsed.password.isNullOrEmpty() || parsed.port !in 1..65535) return null
    return value
}

internal expect object ByparrAddressStorage {
    fun load(): String?
    fun save(address: String?)
}

internal object Byparr {
    private val relayHttp by lazy { createApiHttpClient() }
    val address: String? get() = ByparrAddressStorage.load()?.let(::normalizeByparrAddress)
    fun setAddress(input: String): Boolean {
        val normalized = if (input.isBlank()) null else normalizeByparrAddress(input) ?: return false
        return runCatching { ByparrAddressStorage.save(normalized) }.isSuccess
    }

    val client = ByparrClient({ address }) { url, payload ->
        try {
            relayHttp.prepareRequest(url) {
                method = if (payload == null) HttpMethod.Get else HttpMethod.Post
                header("Accept", "application/json")
                if (payload != null) {
                    header("Content-Type", "application/json")
                    setBody(payload)
                }
                timeout {
                    connectTimeoutMillis = 10_000
                    requestTimeoutMillis = 115_000
                    socketTimeoutMillis = 115_000
                }
            }.execute { response ->
                PublicMetadataResponse(
                    response.status.value, url,
                    readBoundedResponseBody(response.bodyAsChannel(), response.contentLength()),
                )
            }
        } catch (_: HttpRequestTimeoutException) {
            throw ByparrNetworkTimeout()
        } catch (_: ConnectTimeoutException) {
            throw ByparrNetworkTimeout()
        } catch (_: SocketTimeoutException) {
            throw ByparrNetworkTimeout()
        }
    }
}
