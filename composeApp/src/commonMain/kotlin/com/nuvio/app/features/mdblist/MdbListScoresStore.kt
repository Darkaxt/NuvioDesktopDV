package com.nuvio.app.features.mdblist

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class MdbListScoresState(
    /** Counts the accounts and profiles in use one after the other; scores belong to one of them. */
    val session: Int = 0,
    val scores: Map<MdbListTitleRef, MdbListTitleScores> = emptyMap(),
    /** The question of the filter bar; posters never show theirs. */
    val isLoading: Boolean = false,
    val failed: Boolean = false,
)

/**
 * The scores and age ratings of titles, for posters and the filter bar (docs/POSTER_SCORES_SPEC.md).
 * A session is one profile with one credential: its end cancels its questions and drops their answers.
 */
internal class MdbListScoresStore(
    /** Asked in this order; each says with its answer whether the next one may be asked. */
    private val sources: List<MdbListScoresSource>,
    private val disk: MdbListScoresDisk,
    private val scope: CoroutineScope,
    private val credential: () -> MdbListRatingsCredential?,
    /** The name the scores of a credential are kept under on the device. */
    private val accountName: (MdbListRatingsCredential) -> String?,
    private val nowEpochMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private class Want(val visible: List<MdbListTitleRef>, val loadedAround: List<MdbListTitleRef>)

    private class Session(
        val credential: MdbListRatingsCredential,
        val account: String,
        val scope: CoroutineScope,
    ) {
        /** One question at a time: the next one knows the titles and the daily limit of the last answer. */
        val questions = Mutex()
        lateinit var loaded: Job
        val visible = LinkedHashSet<MdbListTitleRef>()
        val loadedAround = LinkedHashSet<MdbListTitleRef>()
        var isScheduled = false
        var pausedUntil = 0L
        var pauseMs = FIRST_PAUSE_MS

        /** The last word of the sources that must not be asked for a while. */
        val held = mutableMapOf<MdbListScoresSource, MdbListScoresReply>()
    }

    /** [UNANSWERED]: some titles have no answer now, though nothing broke. */
    private enum class Outcome { ANSWERED, UNANSWERED, FAILED }

    private val log = Logger.withTag("MdbListScores")
    private val lock = SynchronizedObject()
    private var session: Session? = null
    private val wants = Channel<Want>(Channel.UNLIMITED)
    private val _state = MutableStateFlow(MdbListScoresState())
    private val _scores = MutableStateFlow<Map<MdbListTitleRef, MdbListTitleScores>>(emptyMap())

    val state: StateFlow<MdbListScoresState> = _state.asStateFlow()
    val scores: StateFlow<Map<MdbListTitleRef, MdbListTitleScores>> = _scores.asStateFlow()

    init {
        scope.launch { for (want in wants) take(want) }
    }

    /**
     * Posters of [visible] titles came on the screen; [loadedAround] are the loaded titles of their row or
     * list, in its order. Only hands the lists over, so they must not change afterwards.
     */
    fun want(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>) {
        if (visible.isNotEmpty()) wants.trySend(Want(visible, loadedAround))
    }

    /** The filter bar needs [titles]. After a failure nothing is asked again until [retry]. */
    fun request(titles: List<MdbListTitleRef>) {
        val session = session() ?: return
        synchronized(lock) {
            val current = _state.value
            if (titles.isEmpty() || session !== this.session || current.isLoading || current.failed) return
            publish(current.copy(isLoading = true))
        }
        session.scope.launch {
            session.loaded.join()
            val failed = session.questions.withLock { askForFilter(session, titles) }
            synchronized(lock) {
                if (session === this@MdbListScoresStore.session) {
                    publish(_state.value.copy(isLoading = false, failed = failed))
                }
            }
        }
    }

    /** True when titles are left without a fresh answer; the filter bar would ask for them again at once. */
    private suspend fun askForFilter(session: Session, titles: List<MdbListTitleRef>): Boolean {
        titles.distinct().filter(::isNeeded).groupBy { it.copy(id = "") }.values
            .flatMap { it.chunked(MAX_BATCH_SIZE) }
            .forEach { batch ->
                if (ask(session, MdbListScoresQuestion(batch, session.credential)) == Outcome.FAILED) return true
            }
        return titles.any(::isNeeded)
    }

    fun retry() = synchronized(lock) { publish(_state.value.copy(failed = false)) }

    /** An answer the title page got by itself, for a question of [askedAtEpochMs] about [asked]. */
    fun accept(
        credential: MdbListRatingsCredential,
        asked: List<MdbListTitleRef>,
        answers: List<MdbListTitleAnswer>,
        askedAtEpochMs: Long,
    ) {
        val session = session()?.takeIf { it.credential == credential } ?: return
        record(session, answers.repliesTo(asked, askedAtEpochMs))
    }

    /** Follows a change of profile, key or account that nobody asked a question after yet. */
    fun sync() {
        scope.launch { session() }
    }

    /** Ends the open questions and forgets the answers in memory; those on the device stay. */
    fun clear() = synchronized(lock) { end() }

    /** Forgets the scores on the device too. */
    fun wipe() {
        clear()
        disk.clear()
    }

    private fun session(): Session? = synchronized(lock) {
        val currentCredential = credential()
        val account = currentCredential?.let(accountName)
        session?.let { if (it.credential == currentCredential && it.account == account) return@synchronized it }
        end()
        if (currentCredential == null || account == null) return@synchronized null
        val job = SupervisorJob(scope.coroutineContext[Job])
        Session(currentCredential, account, CoroutineScope(scope.coroutineContext + job)).also { created ->
            session = created
            created.loaded = created.scope.launch {
                val stored = disk.load(created.account)
                change(created) { stored.withAnswers(it, nowEpochMs()) }
            }
        }
    }

    private fun end() {
        val ended = session ?: return
        session = null
        ended.scope.cancel()
        publish(MdbListScoresState(session = _state.value.session + 1))
    }

    private fun publish(state: MdbListScoresState) {
        _state.value = state
        _scores.value = state.scores
    }

    /** False when [session] has ended; nothing of it may be shown or stored any more. */
    private fun change(
        session: Session,
        scores: (Map<MdbListTitleRef, MdbListTitleScores>) -> Map<MdbListTitleRef, MdbListTitleScores>,
    ): Boolean = synchronized(lock) {
        if (session !== this.session) return@synchronized false
        publish(_state.value.copy(scores = scores(_state.value.scores)))
        true
    }

    private fun isNeeded(title: MdbListTitleRef): Boolean =
        _state.value.scores[title]?.isFresh(nowEpochMs()) != true

    private fun take(want: Want) {
        val session = session() ?: return
        val missing = want.visible.filter(::isNeeded)
        if (missing.isEmpty()) return
        // The titles that follow on the screen first, then those before them.
        val start = want.loadedAround.indexOf(missing.first()).coerceAtLeast(0)
        val around = want.loadedAround.drop(start) + want.loadedAround.take(start)
        synchronized(lock) {
            if (session !== this.session) return
            session.visible += missing
            around.filterTo(session.loadedAround, ::isNeeded)
            if (session.isScheduled) return
            session.isScheduled = true
        }
        session.scope.launch {
            delay(JOIN_MS)
            session.loaded.join()
            session.questions.withLock { askForPosters(session) }
        }
    }

    private suspend fun askForPosters(session: Session) {
        val (visible, around) = synchronized(lock) {
            session.isScheduled = false
            val taken = session.visible.filter(::isNeeded) to session.loadedAround.filter(::isNeeded)
            session.visible.clear()
            session.loadedAround.clear()
            taken
        }
        val aroundByKind = around.groupBy { it.copy(id = "") }
        visible.groupBy { it.copy(id = "") }.forEach { (kind, titles) ->
            val questions = (titles.size + MAX_BATCH_SIZE - 1) / MAX_BATCH_SIZE
            (titles + aroundByKind[kind].orEmpty()).distinct().take(questions * MAX_BATCH_SIZE)
                .chunked(MAX_BATCH_SIZE)
                .forEach { batch ->
                    if (nowEpochMs() < session.pausedUntil) return
                    when (ask(session, MdbListScoresQuestion(batch, session.credential, isForPosters = true))) {
                        Outcome.ANSWERED -> session.pauseMs = FIRST_PAUSE_MS
                        Outcome.UNANSWERED -> Unit
                        Outcome.FAILED -> {
                            session.pausedUntil = nowEpochMs() + session.pauseMs
                            session.pauseMs = (session.pauseMs * 2).coerceAtMost(MAX_PAUSE_MS)
                        }
                    }
                }
        }
    }

    /** Asks the sources in their order, as far as each one lets its open titles go to the next. */
    private suspend fun ask(session: Session, question: MdbListScoresQuestion): Outcome {
        var open = question.titles
        var hasFailed = false
        for (source in sources) {
            val held = session.held[source]?.takeIf { nowEpochMs() < (it.notBeforeEpochMs ?: 0) }
            val reply = held ?: try {
                source.ask(question.copy(titles = open))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log.w { "A scores request failed for ${open.size} titles" }
                hasFailed = true
                continue
            }
            if (held == null) {
                currentCoroutineContext().ensureActive()
                // The profile or account may have changed without a question since.
                if (session() !== session) throw CancellationException("MDBList account changed")
                if (reply.notBeforeEpochMs != null) session.held[source] = reply.copy(titles = emptyMap())
                record(session, reply.titles)
                open = open.filterNot { reply.titles[it]?.state?.isFinal == true }
                if (open.isEmpty()) return Outcome.ANSWERED
            }
            val mayGoOn = when (reply.next) {
                MdbListNextSource.NEVER -> false
                MdbListNextSource.OPENED_ONLY -> question.opened
                MdbListNextSource.ALWAYS -> true
            }
            if (!mayGoOn) break
        }
        return if (hasFailed) Outcome.FAILED else Outcome.UNANSWERED
    }

    private fun record(session: Session, replies: Map<MdbListTitleRef, MdbListTitleReply>) {
        var all = emptyMap<MdbListTitleRef, MdbListTitleScores>()
        val isCurrent = change(session) { known ->
            val found = LinkedHashMap<MdbListTitleRef, MdbListTitleScores>()
            replies.forEach { (ref, reply) ->
                // Pending or unavailable without older scores says nothing about the title.
                val scores = reply.scores ?: return@forEach
                // The same title can be known by its other number, from another list.
                reply.otherRefs.forEach { if (it in known && it !in replies) found[it] = scores }
                found[ref] = scores
            }
            known.withAnswers(found, nowEpochMs()).also { all = it }
        }
        if (isCurrent) {
            disk.save(session.account, all, nowEpochMs()) { synchronized(lock) { session === this.session } }
        }
    }

    companion object {
        const val MAX_BATCH_SIZE = 200
        const val JOIN_MS = 300L
        const val FIRST_PAUSE_MS = 60_000L
        const val MAX_PAUSE_MS = 60 * 60_000L
    }
}
