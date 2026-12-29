package com.nuvio.app.features.mdblist

import com.nuvio.app.features.addons.RawHttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class MdbListTestScoresStorage : MdbListScoresStorage {
    val files = mutableMapOf<String, String>()
    override fun read(name: String): String? = files[name]
    override fun write(name: String, value: String) { files[name] = value }
    override fun clear() = files.clear()
}

/** MDBList for one account: every question costs one request of the day, whatever device sent it. */
internal class MdbListTestServer(var now: () -> Long) {
    class Question(val kind: String, val ids: List<String>, val key: String)

    val questions = mutableListOf<Question>()
    var remaining = 1_000L
    var sendsHeaders = true
    var status = 200
    var extraHeaders = emptyMap<String, String>()
    var beforeAnswer: suspend (Question) -> Unit = {}
    var score: (id: String) -> Int = { 80 }
    var body: ((Question) -> String)? = null

    fun resetSeconds(): Long = (now() / DAY + 1) * DAY / 1_000

    fun headers(): Map<String, String> = extraHeaders + if (!sendsHeaders) emptyMap() else mapOf(
        "x-ratelimit-limit" to "1000",
        "x-ratelimit-remaining" to "$remaining",
        "x-ratelimit-reset" to "${resetSeconds()}",
    )

    suspend fun answer(url: String, body: String): RawHttpResponse {
        val question = Question(
            url.substringAfter("mdblist.com/").substringBefore("/?"),
            Json.parseToJsonElement(body).jsonObject.getValue("ids").jsonArray.map { it.jsonPrimitive.content },
            url.substringAfter("apikey="),
        )
        questions += question
        if (remaining > 0) remaining--
        val scores = question.ids.associateWith(score)
        val headers = headers()
        beforeAnswer(question)
        val payload = this.body?.invoke(question) ?: scores.entries.joinToString(",", "[", "]") { (id, value) ->
            """{"ids":{"${question.kind.substringBefore('/')}":"$id"},"certification":"PG-13",
                "ratings":[{"source":"trakt","value":$value}]}"""
        }
        return RawHttpResponse(status, "", "", payload, headers)
    }

    companion object {
        const val DAY = 24 * 60 * 60_000L
    }
}

/** One device; [restarted] is the same device after the app was closed. */
internal class MdbListTestDevice(
    private val scope: CoroutineScope,
    private val server: MdbListTestServer,
    private val clock: () -> Long,
    val storage: MdbListTestScoresStorage = MdbListTestScoresStorage(),
    var key: String? = "key-one",
    maxTitles: Int = 5_000,
) {
    private val harness = MdbListTestHarness()
    val quota = MdbListQuota(storage, clock)
    private val http = MdbListKeyHttp(quota) { _, url, body -> server.answer(url, body) }
    private val client = MdbListRatingsClient(harness.api, harness.store, getText = http::get, post = http::post)
    val direct = MdbListDirectSource(client, quota, harness.store::quotaAccounts, clock)
    val store = store(listOf(direct), maxTitles)

    fun store(sources: List<MdbListScoresSource>, maxTitles: Int = 5_000) = MdbListScoresStore(
        sources = sources,
        disk = MdbListScoresDisk(storage, maxTitles),
        scope = scope,
        credential = { key?.let { MdbListRatingsCredential.ApiKey(it) } },
        accountName = { harness.store.quotaAccounts(it).firstOrNull() },
        nowEpochMs = clock,
    )

    fun restarted() = MdbListTestDevice(scope, server, clock, storage, key)
}

internal fun imdbTitles(range: IntRange, type: String = "movie") = range.map { MdbListTitleRef("imdb", type, "tt$it") }
internal fun tmdbTitles(range: IntRange, type: String = "movie") = range.map { MdbListTitleRef("tmdb", type, "$it") }
