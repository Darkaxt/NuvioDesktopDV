package com.nuvio.app.features.mdblist

/** One question about 1 to 200 titles of one kind: one provider of numbers, all films or all series. */
internal data class MdbListScoresQuestion(
    val titles: List<MdbListTitleRef>,
    val credential: MdbListRatingsCredential,
    /** Posters go without rather than use up the day's requests. */
    val isForPosters: Boolean = false,
    /** The user opened the page of this one title, so its scores should be new. */
    val opened: Boolean = false,
)

internal enum class MdbListTitleState {
    OK,

    /** MDBList has nothing for this number. */
    NONE,

    /** Asked, but not here yet. */
    PENDING,

    /** Cannot be asked now. */
    UNAVAILABLE,
    ;

    val isFinal: Boolean get() = this == OK || this == NONE
}

internal data class MdbListTitleReply(
    val state: MdbListTitleState,
    /** With the time MDBList gave them. Without a final [state] these are older ones, or null. */
    val scores: MdbListTitleScores? = null,
    /** Other numbers of the same title. */
    val otherRefs: List<MdbListTitleRef> = emptyList(),
)

/** Which titles without a final answer may go to the next source. */
internal enum class MdbListNextSource { NEVER, OPENED_ONLY, ALWAYS }

internal data class MdbListScoresReply(
    /** A title that is missing here counts as unavailable. */
    val titles: Map<MdbListTitleRef, MdbListTitleReply>,
    val next: MdbListNextSource,
    /** The source must not be asked again before; until then [next] holds for its titles. */
    val notBeforeEpochMs: Long? = null,
)

/**
 * Where scores come from. The source itself knows how long to wait for an answer, and says with each one
 * what happens next. An exception is a failure after which the next source may be asked.
 */
internal fun interface MdbListScoresSource {
    suspend fun ask(question: MdbListScoresQuestion): MdbListScoresReply
}

/** MDBList itself, with its daily limit. */
internal class MdbListDirectSource(
    private val client: MdbListRatingsClient,
    private val quota: MdbListQuota,
    private val accounts: (MdbListRatingsCredential) -> List<String>,
    private val nowEpochMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : MdbListScoresSource {
    override suspend fun ask(question: MdbListScoresQuestion): MdbListScoresReply {
        val names = accounts(question.credential)
        if (question.isForPosters && !quota.allowsPosters(names)) {
            val unavailable = MdbListTitleReply(MdbListTitleState.UNAVAILABLE)
            return MdbListScoresReply(question.titles.associateWith { unavailable }, MdbListNextSource.ALWAYS)
        }
        client.checkCredential(question.credential)
        val kind = question.titles.first()
        val askedAt = nowEpochMs()
        var isCounted = false
        val body = try {
            val response = client.postMediaBatch(
                kind.mediaType, question.titles.map { it.id }, question.credential, kind.idProvider,
            )
            isCounted = response.header("x-ratelimit-remaining") != null
            response.body
        } catch (error: MdbListApiException) {
            if (error.status == 429) isCounted = true
            throw error
        } finally {
            // Without a number nobody knows what is left, so these questions have a limit of their own.
            if (question.isForPosters && !isCounted) {
                names.firstOrNull()?.let(quota::countPosterQuestionWithoutNumber)
            }
        }
        client.checkCredential(question.credential)
        return MdbListScoresReply(
            parseMdbListTitleAnswers(body).repliesTo(question.titles, askedAt),
            MdbListNextSource.ALWAYS,
        )
    }
}

/** An answer of MDBList itself: a title of [asked] that is missing in it is one MDBList does not know. */
internal fun List<MdbListTitleAnswer>.repliesTo(
    asked: List<MdbListTitleRef>,
    askedAtEpochMs: Long,
): Map<MdbListTitleRef, MdbListTitleReply> {
    val byRef = flatMap { answer -> answer.ids.map { (provider, id) -> (provider to id) to answer } }.toMap()
    return asked.associateWith { ref ->
        val answer = byRef[ref.idProvider to ref.id]
            ?: return@associateWith MdbListTitleReply(
                MdbListTitleState.NONE,
                MdbListTitleScores(givenAtEpochMs = askedAtEpochMs),
            )
        MdbListTitleReply(
            MdbListTitleState.OK,
            MdbListTitleScores(answer.scores, answer.ageRating, askedAtEpochMs),
            answer.ids.map { (provider, id) -> ref.copy(idProvider = provider, id = id) } - ref,
        )
    }
}
