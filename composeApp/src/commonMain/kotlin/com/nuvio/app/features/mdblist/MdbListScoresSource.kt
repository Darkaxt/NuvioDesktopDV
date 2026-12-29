package com.nuvio.app.features.mdblist

import kotlinx.coroutines.CancellationException

/** One question about at most 200 titles of one kind: one provider of numbers, all films or all series. */
internal data class MdbListScoresQuestion(
    val idProvider: String,
    val mediaType: String,
    val ids: List<String>,
    val credential: MdbListRatingsCredential,
    /** Posters go without rather than use up the day's requests. */
    val isForPosters: Boolean,
)

/** Answers in the format of MDBList: `POST /{provider}/{type}/` with a list of ids. */
internal fun interface MdbListScoresSource {
    /** The answer with its limit headers. Throws [MdbListSourceClosedException] when it did not even try. */
    suspend fun ask(question: MdbListScoresQuestion): MdbListHttpResponse
}

/** The source has no request to spare for this question now. Not a failure: nothing was sent. */
internal class MdbListSourceClosedException : Exception("No MDBList request to spare")

/** MDBList itself, with its daily limit. */
internal class MdbListDirectSource(
    private val client: MdbListRatingsClient,
    private val quota: MdbListQuota,
    private val accounts: (MdbListRatingsCredential) -> List<String>,
) : MdbListScoresSource {
    override suspend fun ask(question: MdbListScoresQuestion): MdbListHttpResponse {
        val names = accounts(question.credential)
        if (question.isForPosters && !quota.allowsPosters(names)) throw MdbListSourceClosedException()
        client.checkCredential(question.credential)
        var isCounted = false
        try {
            val response = client.postMediaBatch(
                question.mediaType, question.ids, question.credential, question.idProvider,
            )
            isCounted = response.header("x-ratelimit-remaining") != null
            client.checkCredential(question.credential)
            return response
        } catch (error: CancellationException) {
            throw error
        } catch (error: MdbListApiException) {
            if (error.status == 429) isCounted = true
            throw error
        } finally {
            // Without a number nobody knows what is left, so these questions have a limit of their own.
            if (question.isForPosters && !isCounted) {
                names.firstOrNull()?.let(quota::countPosterQuestionWithoutNumber)
            }
        }
    }
}
