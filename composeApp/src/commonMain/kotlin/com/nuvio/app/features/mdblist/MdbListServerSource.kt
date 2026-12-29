package com.nuvio.app.features.mdblist

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.createApiHttpClient
import com.nuvio.app.core.network.readBoundedResponseBody
import com.nuvio.app.features.mdblist.MdbListNextSource.ALWAYS
import com.nuvio.app.features.mdblist.MdbListNextSource.NEVER
import com.nuvio.app.features.mdblist.MdbListNextSource.OPENED_ONLY
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Sends [body] to the scores server; an exception means that there was no connection. */
internal fun interface MdbListServerHttp {
    suspend fun post(url: String, key: String, body: String): MdbListHttpResponse
}

/** Follows no redirects, so the key goes to the address it belongs to and nowhere else. */
internal class MdbListServerNetwork(createClient: () -> HttpClient = ::createApiHttpClient) : MdbListServerHttp {
    private val client by lazy(createClient)

    override suspend fun post(url: String, key: String, body: String): MdbListHttpResponse =
        client.preparePost(url) {
            header("Accept", "application/json")
            header("Content-Type", "application/json")
            header("X-Api-Key", key)
            setBody(body)
        }.execute { response ->
            MdbListHttpResponse(
                response.status.value,
                readBoundedResponseBody(response.bodyAsChannel(), response.contentLength()),
            )
        }
}

internal enum class MdbListServerCheck { CONNECTED, WRONG_KEY, NOT_REACHABLE, NO_MDBLIST_KEY }

/** The user's scores server. It never throws for a fault of the server, but says what may happen next. */
internal class MdbListServerSource(
    private val http: MdbListServerHttp,
    private val nowEpochMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : MdbListScoresSource {
    /** Until when [server] is left alone, and what its titles may do meanwhile. */
    private class Hold(
        val server: MdbListServer,
        val untilEpochMs: Long,
        val next: MdbListNextSource,
        val isOnlyForPosters: Boolean = false,
    )

    private val log = Logger.withTag("MdbListScores")
    private val hold = MutableStateFlow<Hold?>(null)
    private val _refused = MutableStateFlow<MdbListServer?>(null)

    /** The server that said that its key is wrong. */
    val refused: StateFlow<MdbListServer?> = _refused.asStateFlow()

    override fun takesMixedKinds(access: MdbListScoresAccess): Boolean =
        access.server?.let { heldNow(it)?.isOnlyForPosters != false } == true

    override suspend fun ask(question: MdbListScoresQuestion): MdbListScoresReply {
        val server = question.access.server ?: return MdbListScoresReply(emptyMap(), ALWAYS)
        heldNow(server)?.takeIf { !it.isOnlyForPosters || question.isForPosters }?.let {
            return MdbListScoresReply(emptyMap(), it.next)
        }
        var askedAt = nowEpochMs()
        var answer = send(server, question)
        if (answer === Answer.None) {
            // It may have been accepted and still be on its way there, so not at once to MDBList.
            delay(ASK_AGAIN_MS)
            askedAt = nowEpochMs()
            answer = send(server, question)
        }
        return when (answer) {
            is Answer.Scores -> reply(server, question, answer.body, askedAt)
            Answer.WrongKey -> {
                hold.value = Hold(server, Long.MAX_VALUE, ALWAYS)
                _refused.value = server
                log.w { "The scores server refused its key" }
                MdbListScoresReply(emptyMap(), ALWAYS)
            }
            Answer.None, Answer.NotFound, Answer.Failed -> {
                hold.value = Hold(server, nowEpochMs() + NO_CONNECTION_MS, ALWAYS)
                log.w { "No scores from the scores server for ${question.titles.size} titles" }
                MdbListScoresReply(emptyMap(), ALWAYS)
            }
        }
    }

    /** One question for the settings; a server that works again is asked again at once. */
    suspend fun check(server: MdbListServer): MdbListServerCheck {
        val title = MdbListTitleRef("imdb", "movie", "tt0111161")
        val question = MdbListScoresQuestion(listOf(title), MdbListScoresAccess(server))
        return when (val answer = send(server, question)) {
            Answer.WrongKey -> MdbListServerCheck.WRONG_KEY.also { _refused.value = server }
            Answer.NotFound -> MdbListServerCheck.NO_MDBLIST_KEY
            Answer.None, Answer.Failed -> MdbListServerCheck.NOT_REACHABLE
            is Answer.Scores -> {
                release()
                if (answer.body.text("upstream") == "key_refused") {
                    MdbListServerCheck.NO_MDBLIST_KEY
                } else {
                    MdbListServerCheck.CONNECTED
                }
            }
        }
    }

    /** The address or key changed, or the server was found to work. */
    fun release() {
        hold.value = null
        _refused.value = null
    }

    private fun heldNow(server: MdbListServer): Hold? =
        hold.value?.takeIf { it.server == server && nowEpochMs() < it.untilEpochMs }

    private sealed interface Answer {
        class Scores(val body: JsonObject) : Answer
        data object WrongKey : Answer
        data object NotFound : Answer

        /** No connection, or an answer outside the agreement. */
        data object Failed : Answer

        /** Nothing within [ANSWER_MS]. */
        data object None : Answer
    }

    private suspend fun send(server: MdbListServer, question: MdbListScoresQuestion): Answer {
        val body = buildJsonObject {
            put("titles", JsonArray(question.titles.map { JsonPrimitive(it.serverName) }))
            put("opened", question.opened)
        }.toString()
        val response = try {
            withTimeoutOrNull(ANSWER_MS) { http.post("${server.address}/films/scores", server.key, body) }
                ?: return Answer.None
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Its text can name the address.
            return Answer.Failed
        }
        return when (response.status) {
            200 -> {
                val content = runCatching { Json.parseToJsonElement(response.body) }.getOrNull() as? JsonObject
                if (content?.get("titles") is JsonArray) Answer.Scores(content) else Answer.Failed
            }
            401, 403 -> Answer.WrongKey
            404 -> Answer.NotFound
            else -> Answer.Failed
        }
    }

    private fun reply(
        server: MdbListServer,
        question: MdbListScoresQuestion,
        body: JsonObject,
        askedAt: Long,
    ): MdbListScoresReply {
        if (_refused.value == server) release()
        val asked = question.titles.associateBy { it.serverName }
        val titles = (body["titles"] as JsonArray).mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val title = asked[entry.text("title")] ?: return@mapNotNull null
            title to entry.toReply(askedAt)
        }.toMap()
        val upstream = body.text("upstream")
        val mustWait = upstream in listOf("limit", "key_refused", "unreachable")
        val isReserveLeft = question.titles.any { (titles[it]?.state ?: MdbListTitleState.UNAVAILABLE) == MdbListTitleState.UNAVAILABLE }
        val next = if (upstream == "key_refused" || upstream == "unreachable") OPENED_ONLY else NEVER
        if (mustWait || isReserveLeft) {
            val seconds = (body["retry_after"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it > 0 }
            val namedMs = seconds?.let { (it.coerceAtMost(MAX_WAIT_S) * 1_000).toLong() } ?: NO_TIME_NAMED_MS
            // At the limit the server still gives what it has stored, which costs no MDBList request.
            val waitMs = if (upstream == "limit") namedMs.coerceAtMost(LIMIT_WAIT_MS) else namedMs
            hold.value = Hold(server, nowEpochMs() + waitMs, next, isOnlyForPosters = !mustWait)
        }
        return MdbListScoresReply(titles, next)
    }

    companion object {
        const val ANSWER_MS = 5_000L
        const val ASK_AGAIN_MS = 5_000L
        const val NO_CONNECTION_MS = 5 * 60_000L
        const val NO_TIME_NAMED_MS = 60_000L
        const val LIMIT_WAIT_MS = 10 * 60_000L
        private const val MAX_WAIT_S = 24 * 60 * 60.0
    }
}

private val MdbListTitleRef.serverName: String get() = "$idProvider:$mediaType:$id"

private fun JsonObject.text(name: String): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** An entry that is not complete says nothing about its title; above all not that it has no scores or age rating. */
private fun JsonObject.toReply(askedAtEpochMs: Long): MdbListTitleReply {
    val ageSeconds = (get("age") as? JsonPrimitive)?.longOrNull?.takeIf { it in 0..MAX_AGE_S }
    val givenAt = ageSeconds?.let { askedAtEpochMs - it * 1_000 }
    val scores = givenAt?.let { olderOrNewScores(it) }
    return when (text("state")) {
        "ok" -> scores?.let { MdbListTitleReply(MdbListTitleState.OK, it) }
        "none" -> givenAt?.let { MdbListTitleReply(MdbListTitleState.NONE, MdbListTitleScores(givenAtEpochMs = it)) }
        "pending" -> MdbListTitleReply(MdbListTitleState.PENDING, scores)
        else -> MdbListTitleReply(MdbListTitleState.UNAVAILABLE, scores)
    } ?: MdbListTitleReply(MdbListTitleState.UNAVAILABLE)
}

private fun JsonObject.olderOrNewScores(givenAtEpochMs: Long): MdbListTitleScores? {
    val ratings = get("ratings") as? JsonArray ?: return null
    val certification: JsonElement = get("certification") ?: return null
    if (certification !is JsonNull && (certification as? JsonPrimitive)?.isString != true) return null
    val parsed = runCatching { parseMdbListServerRatings(ratings) }.getOrNull() ?: return null
    val ageRating = (certification as JsonPrimitive).contentOrNull?.takeIf(String::isNotBlank)
    return mdbListTitleScores(parsed, ageRating, givenAtEpochMs)
}

private const val MAX_AGE_S = 10L * 365 * 24 * 60 * 60
