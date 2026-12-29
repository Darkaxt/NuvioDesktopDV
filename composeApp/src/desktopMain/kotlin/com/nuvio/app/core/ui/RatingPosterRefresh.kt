@file:OptIn(ExperimentalCoilApi::class)

package com.nuvio.app.core.ui

import coil3.ComponentRegistry
import coil3.Extras
import coil3.ImageLoader
import coil3.Uri
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.getExtra
import coil3.intercept.Interceptor
import coil3.network.CacheStrategy
import coil3.network.HttpException
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.request.CachePolicy
import coil3.request.ImageResult
import coil3.request.Options
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8

/** How long a stored rating poster waits for the service before it is shown as it is. */
private val AnswerLimit = 3.seconds

/** How long a poster is left alone after a failed request. A good answer lasts exactly as long as it says. */
private val RetryPause = 5.minutes

/** For a service that names no time limit; the limit RPDB gives posters whose scores still move. */
private val UnstatedLimit = 2.hours
private val LongestLimit = 365.days

private const val RememberedPosters = 4096

/** Set on requests for cards that are not on screen yet: they never refresh a stored poster. */
internal val NuvioPrefetchKey = Extras.Key(default = false)

/**
 * Rating services print scores on their posters, so a stored one goes out of date. These components ask the
 * service again once its own time limit has passed, and show the stored poster when no good answer comes in
 * time. Pictures from any other address pass through untouched. Add this before the general network fetcher.
 */
internal fun ComponentRegistry.Builder.addRatingPosterRefresh(
    networkClient: () -> NetworkClient,
    now: () -> Long = System::currentTimeMillis,
    answerLimit: Duration = AnswerLimit,
) {
    val checks = RatingPosterChecks(now)
    add(RatingPosterMemoryInterceptor(checks))
    add(RatingPosterFetcherFactory(networkClient, checks, answerLimit))
}

/** What this run of the app knows about each rating poster, by address. */
private class RatingPosterChecks(private val now: () -> Long) {
    private class Check(val validUntil: Long, val failed: Boolean)

    private val checks = object : LinkedHashMap<String, Check>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Check>?) = size > RememberedPosters
    }

    /** False when the poster is past its limit or unknown: the disk copy then decides. */
    fun memoryCopyIsValid(url: String): Boolean = synchronized(checks) {
        checks[url]?.let { now() < it.validUntil } == true
    }

    fun failedRecently(url: String): Boolean = synchronized(checks) {
        checks[url]?.let { it.failed && now() < it.validUntil } == true
    }

    fun failed(url: String) {
        val check = Check(now() + RetryPause.inWholeMilliseconds, failed = true)
        synchronized(checks) { checks[url] = check }
    }

    /** A good answer from the service replaces whatever was known, even when its limit has already passed. */
    fun answered(url: String, response: NetworkResponse) {
        val check = Check(response.validUntil(), failed = false)
        synchronized(checks) { checks[url] = check }
    }

    /** Remembers the limit of a stored [response]; false when it has passed. */
    fun acceptIfFresh(url: String, response: NetworkResponse): Boolean {
        val time = now()
        val validUntil = response.validUntil()
        // An answer "from the future" was stored under a wrong system clock.
        if (time >= validUntil || response.responseMillis > time) return false
        synchronized(checks) { checks[url] = Check(validUntil, failed = false) }
        return true
    }
}

private fun NetworkResponse.validUntil(): Long =
    responseMillis + headers.freshFor(responseMillis).inWholeMilliseconds

private val MaxAge = Regex("""(?:^|[,\s])max-age\s*=\s*"?(\d+)""")

private fun NetworkHeaders.freshFor(receivedMillis: Long): Duration {
    val cacheControl = getAll("Cache-Control").joinToString(",").lowercase()
    val stated = when {
        "no-store" in cacheControl || "no-cache" in cacheControl -> Duration.ZERO
        else -> MaxAge.find(cacheControl)?.let { (it.groupValues[1].toLongOrNull() ?: Long.MAX_VALUE).seconds }
            ?: this["Expires"]?.let { expires ->
                val served = this["Date"].httpDateMillis() ?: receivedMillis
                ((expires.httpDateMillis() ?: served) - served).milliseconds
            }
            ?: UnstatedLimit
    }
    // Shared caches in front of the services report how much of the limit was used up on the way.
    val used = this["Age"]?.trim()?.toLongOrNull()?.seconds ?: Duration.ZERO
    return (stated.coerceAtMost(LongestLimit) - used).coerceAtLeast(Duration.ZERO)
}

private fun String?.httpDateMillis(): Long? = this?.let {
    runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
}

/** Keeps a poster in memory from being shown past its limit: such a request goes on to the disk copy. */
private class RatingPosterMemoryInterceptor(private val checks: RatingPosterChecks) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data.toString()
        if (!request.memoryCachePolicy.readEnabled ||
            !CustomPosterUrlResolver.isRatingPosterUrl(url) ||
            checks.memoryCopyIsValid(url)
        ) {
            return chain.proceed()
        }
        val policy = if (request.memoryCachePolicy.writeEnabled) CachePolicy.WRITE_ONLY else CachePolicy.DISABLED
        return chain.withRequest(request.newBuilder().memoryCachePolicy(policy).build()).proceed()
    }
}

private class RatingPosterFetcherFactory(
    networkClient: () -> NetworkClient,
    private val checks: RatingPosterChecks,
    private val answerLimit: Duration,
) : Fetcher.Factory<Uri> {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val current = NetworkFetcher.Factory(
        networkClient = { WholeAnswerNetworkClient(networkClient()) },
        cacheStrategy = { RatingPosterCacheStrategy(checks) },
    )
    private val stored = NetworkFetcher.Factory(
        networkClient = networkClient,
        cacheStrategy = { CacheStrategy.DEFAULT },
    )

    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        val url = data.toString()
        if (!CustomPosterUrlResolver.isRatingPosterUrl(url)) return null
        val currentFetcher = current.create(data, options, imageLoader) ?: return null
        val storedFetcher = stored.create(data, options, imageLoader) ?: return null
        return RatingPosterFetcher(url, options, imageLoader, currentFetcher, storedFetcher, checks, scope, answerLimit)
    }
}

private class RatingPosterFetcher(
    private val url: String,
    private val options: Options,
    private val imageLoader: ImageLoader,
    private val current: Fetcher,
    private val stored: Fetcher,
    private val checks: RatingPosterChecks,
    private val scope: CoroutineScope,
    private val answerLimit: Duration,
) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        if (!hasStoredCopy()) return fetchCurrent()
        val result = try {
            fetchCurrentInTime()
        } catch (e: Exception) {
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            null
        }
        if (result == null) {
            checks.failed(url)
            return stored.fetch()
        }
        return result
    }

    private suspend fun fetchCurrent(): FetchResult? {
        val result = current.fetch()
        if (result is SourceFetchResult && result.dataSource == DataSource.NETWORK) forgetMemoryCopies()
        return result
    }

    /**
     * Null when the time is up. The request runs on its own, because a blocked socket read does not end with
     * its coroutine; whatever still arrives after that is closed, or its open file would block later updates.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun fetchCurrentInTime(): FetchResult? {
        val answer = CompletableDeferred<FetchResult?>()
        val job = scope.launch {
            try {
                val result = fetchCurrent()
                if (!answer.complete(result)) result.close()
            } catch (e: Throwable) {
                answer.completeExceptionally(e)
            }
        }
        var taken = false
        try {
            val result = withTimeoutOrNull(answerLimit) { answer.await() }
                // An entry that can't be opened is being replaced by the new poster at this moment.
                ?: if (hasStoredCopy()) null else answer.await()
            taken = result != null
            return result
        } finally {
            if (!taken) {
                job.cancel()
                answer.cancel()
                if (!answer.isCancelled) answer.getCompleted().close()
            }
        }
    }

    private fun hasStoredCopy(): Boolean =
        options.diskCachePolicy.readEnabled &&
            imageLoader.diskCache?.openSnapshot(options.diskCacheKey ?: url)?.use { true } == true

    /** Copies in other sizes still show the old scores. */
    private fun forgetMemoryCopies() {
        val memoryCache = imageLoader.memoryCache ?: return
        memoryCache.keys.filter { url in it.key }.forEach(memoryCache::remove)
    }
}

private fun FetchResult?.close() {
    if (this is SourceFetchResult) runCatching { source.close() }
}

private class RatingPosterCacheStrategy(private val checks: RatingPosterChecks) : CacheStrategy {
    override suspend fun read(
        cacheResponse: NetworkResponse,
        networkRequest: NetworkRequest,
        options: Options,
    ): CacheStrategy.ReadResult {
        val url = networkRequest.url
        if (checks.acceptIfFresh(url, cacheResponse) ||
            checks.failedRecently(url) ||
            (options.getExtra(NuvioPrefetchKey) && cacheResponse.isPicture)
        ) {
            return CacheStrategy.ReadResult(cacheResponse)
        }
        if (!cacheResponse.isPicture) return CacheStrategy.ReadResult(networkRequest)
        val headers = networkRequest.headers.newBuilder()
        cacheResponse.headers["ETag"]?.let { headers["If-None-Match"] = it }
        cacheResponse.headers["Last-Modified"]?.let { headers["If-Modified-Since"] = it }
        return CacheStrategy.ReadResult(networkRequest.copy(headers = headers.build()))
    }

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult {
        // Coil stores a 404 over the picture. Throwing keeps the picture and closes its file; "don't write"
        // would leave the file open, and the poster could not be updated until the next start.
        if (cacheResponse?.isPicture == true && !networkResponse.isPicture) throw HttpException(networkResponse)
        val result = CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
        result.response?.let {
            if (it.isPicture) checks.answered(networkRequest.url, it) else checks.failed(networkRequest.url)
        }
        return result
    }

    /** 304 is what Coil stores after "not modified", with the picture left in place. */
    private val NetworkResponse.isPicture: Boolean
        get() = code in 200..299 || code == 304
}

/**
 * Hands an answer on once it is complete, so the stored poster stays readable during a slow download. A good
 * status with anything but a picture (an error text, a web page, nothing) counts as a failed request, so it is
 * never stored.
 */
private class WholeAnswerNetworkClient(private val client: NetworkClient) : NetworkClient {
    override suspend fun <T> executeRequest(
        request: NetworkRequest,
        block: suspend (response: NetworkResponse) -> T,
    ): T = client.executeRequest(request) { response ->
        val whole = Buffer()
        response.body?.writeTo(whole)
        currentCoroutineContext().ensureActive()
        if (response.code in 200..299 && !whole.startsWithPicture()) {
            throw IOException("The rating service answered without a picture")
        }
        block(response.copy(body = response.body?.let { NetworkResponseBody(whole) }))
    }
}

private val PictureSignatures = listOf("ffd8ff", "89504e470d0a1a0a", "47494638").map { it.decodeHex() }
private val HeifBrands = setOf("avif", "avis", "heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1")

/** JPEG, PNG, GIF, WebP, AVIF or HEIF. */
private fun Buffer.startsWithPicture(): Boolean =
    PictureSignatures.any { rangeEquals(0, it) } ||
        rangeEquals(0, "RIFF".encodeUtf8()) && rangeEquals(8, "WEBP".encodeUtf8()) ||
        rangeEquals(4, "ftyp".encodeUtf8()) && size >= 12 && snapshot(12).substring(8).utf8() in HeifBrands
