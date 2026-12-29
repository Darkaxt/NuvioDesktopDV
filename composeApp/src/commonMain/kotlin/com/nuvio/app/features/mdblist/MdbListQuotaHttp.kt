package com.nuvio.app.features.mdblist

import com.nuvio.app.core.network.API_RESPONSE_MAX_BYTES
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import io.ktor.http.Url

/** Shows every answer of an MDBList account to [quota], and asks for no ratings while it says stop. */
internal class MdbListQuotaEngine(
    private val engine: MdbListHttpEngine,
    private val quota: MdbListQuota,
) : MdbListHttpEngine {
    override suspend fun execute(request: MdbListHttpRequest): MdbListHttpResponse {
        val userId = request.limitKey.substringAfter("user:", "").toLongOrNull()
        val accounts = listOfNotNull(
            userId?.let(MdbListQuota::userAccount),
            request.accessToken?.let(MdbListQuota::tokenAccount),
        )
        if (ratingsPath.containsMatchIn(request.path)) quota.checkNotStopped(accounts)
        val askedIn = quota.generation
        val response = engine.execute(request)
        accounts.firstOrNull()?.let { quota.observe(it, response.status, askedIn, response::header) }
        return response
    }

    private companion object {
        val ratingsPath = Regex("^/(?:imdb|tmdb)/")
    }
}

/** The requests of [MdbListRatingsClient] with an API key; unlike httpPostJson it sees the headers. */
internal class MdbListKeyHttp(
    private val quota: MdbListQuota,
    private val request: suspend (url: String, body: String) -> RawHttpResponse = { url, body ->
        val headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json")
        httpRequestRaw("POST", url, headers, body, maxResponseBodyBytes = API_RESPONSE_MAX_BYTES)
    },
) {
    suspend fun post(url: String, body: String): MdbListHttpResponse {
        val account = MdbListQuota.keyAccount(requireNotNull(Url(url).parameters["apikey"]))
        quota.checkNotStopped(listOf(account))
        val askedIn = quota.generation
        val response = request(url, body).let { MdbListHttpResponse(it.status, it.body, it.headers) }
        quota.observe(account, response.status, askedIn, response::header)
        if (response.status !in 200..299) throw MdbListApiException(response.status)
        return response
    }
}

private fun MdbListQuota.checkNotStopped(accounts: List<String>) {
    stoppedUntil(accounts)?.let { throw MdbListApiException(429, "rate_limited", it) }
}
