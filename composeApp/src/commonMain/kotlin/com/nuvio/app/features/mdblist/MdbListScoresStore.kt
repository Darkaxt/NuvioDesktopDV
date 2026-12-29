package com.nuvio.app.features.mdblist

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal data class MdbListScoresState(
    /** Counts the accounts and profiles in use one after the other; scores belong to one of them. */
    val session: Int = 0,
    val scores: Map<MdbListTitleRef, MdbListTitleScores> = emptyMap(),
    /** The question of the filter bar; posters never show theirs. */
    val isLoading: Boolean = false,
    val failed: Boolean = false,
)

/**
 * The scores and age ratings of titles, for posters, the filter bar, the hero and the title page
 * (docs/POSTER_SCORES_SPEC.md). A session is one profile with one server and credential: its end cancels its
 * questions and drops their answers.
 */
internal class MdbListScoresStore(
    /** Asked in this order; each says with its answer whether the next one may be asked. */
    private val sources: List<MdbListScoresSource>,
    private val disk: MdbListScoresDisk,
    private val scope: CoroutineScope,
    private val access: () -> MdbListScoresAccess?,
    /** The name the scores of an access are kept under on the device. */
    private val accountName: (MdbListScoresAccess) -> String?,
    private val nowEpochMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private class Want(val visible: List<MdbListTitleRef>, val loadedAround: List<MdbListTitleRef>)

    /** How long posters leave a source alone that failed. */
    private class Pause(val untilEpochMs: Long, val lengthMs: Long)

    private class Session(
        val access: MdbListScoresAccess,
        val account: String,
        val scope: CoroutineScope,
    ) {
        /** One question at a time: the next one knows the titles and the daily limit of the last answer. */
        val questions = Mutex()
        lateinit var loaded: Job
        val visible = LinkedHashSet<MdbListTitleRef>()
        val loadedAround = LinkedHashSet<MdbListTitleRef>()
        var isScheduled = false
        val pauses = mutableMapOf<MdbListScoresSource, Pause>()

        /** Titles that [answer] was called for, and the question they will share. */
        val single = LinkedHashSet<MdbListTitleRef>()
        var singleJob: Job? = null

        /** When a title page was opened with an answer, and its question while it is open. */
        val openedAt = mutableMapOf<MdbListTitleRef, Long>()
        val opening = mutableMapOf<MdbListTitleRef, Job>()

        /** Pending titles that will be asked again by themselves, and by nobody else until then. */
        val waiting = MutableStateFlow<Set<MdbListTitleRef>>(emptySet())
        var filterTitles: Set<MdbListTitleRef> = emptySet()
    }

    private class Result(
        /** Something broke and titles are left without an answer. */
        val hasFailed: Boolean,
        val pending: List<MdbListTitleRef>,
        val hasAnswers: Boolean,
    )

    private val log = Logger.withTag("MdbListScores")
    private val lock = SynchronizedObject()
    private var session: Session? = null
    private val wants = Channel<Want>(Channel.UNLIMITED)
    private val _state = MutableStateFlow(MdbListScoresState())
    private val _scores = MutableStateFlow<Map<MdbListTitleRef, MdbListTitleScores>>(emptyMap())

    /** How often each title is on the screen now, and how many lists show a filter bar. */
    private val onScreen = mutableMapOf<MdbListTitleRef, Int>()
    private val filterBars = MutableStateFlow(0)

    val state: StateFlow<MdbListScoresState> = _state.asStateFlow()
    val scores: StateFlow<Map<MdbListTitleRef, MdbListTitleScores>> = _scores.asStateFlow()

    init {
        scope.launch { for (want in wants) take(want) }
    }

    /**
     * Posters of [visible] titles came on the screen and stay there until this is cancelled; [loadedAround] are
     * the loaded titles of their row or list, in its order. Only hands the lists over, so they must not change.
     */
    suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing {
        synchronized(lock) { visible.forEach { onScreen[it] = (onScreen[it] ?: 0) + 1 } }
        try {
            want(visible, loadedAround)
            awaitCancellation()
        } finally {
            synchronized(lock) {
                visible.forEach { title ->
                    val left = (onScreen[title] ?: 1) - 1
                    if (left > 0) onScreen[title] = left else onScreen.remove(title)
                }
            }
        }
    }

    /** As [show], for a view that is over at once. */
    fun want(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>) {
        if (visible.isNotEmpty()) wants.trySend(Want(visible, loadedAround))
    }

    /** A list with a filter bar is on the screen until this is cancelled; pending titles are asked again meanwhile. */
    suspend fun showFilterBar(): Nothing {
        filterBars.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            filterBars.update { it - 1 }
        }
    }

    /** The filter bar needs [titles]. After a failure nothing is asked again until [retry]. */
    fun request(titles: List<MdbListTitleRef>) {
        val session = session() ?: return
        synchronized(lock) {
            val current = _state.value
            if (titles.isEmpty() || session !== this.session || current.isLoading || current.failed) return
            publish(current.copy(isLoading = true))
            session.filterTitles = titles.toSet()
        }
        session.scope.launch {
            session.loaded.join()
            val failed = askForFilter(session, titles)
            synchronized(lock) {
                if (session === this@MdbListScoresStore.session) {
                    session.filterTitles = emptySet()
                    publish(_state.value.copy(isLoading = false, failed = failed))
                }
            }
        }
    }

    /** True when titles are left without a fresh answer; the filter bar would ask for them again at once. */
    private suspend fun askForFilter(session: Session, titles: List<MdbListTitleRef>): Boolean {
        val hasFailed = session.questions.withLock {
            batches(session, titles.distinct().filter { isNeeded(session, it) }).any { batch ->
                askOnce(session, MdbListScoresQuestion(batch, session.access)).hasFailed
            }
        }
        if (hasFailed) return true
        val wasLeft = combine(session.waiting, filterBars) { waiting, bars ->
            if (titles.none(waiting::contains)) false else true.takeIf { bars == 0 }
        }.first { it != null }
        // A list that was left asks again when it is opened the next time.
        return wasLeft == false && titles.any(::isStale)
    }

    fun retry() = synchronized(lock) { publish(_state.value.copy(failed = false)) }

    /**
     * The scores of one title, for its own page ([opened]) or a place that shows it alone; older ones when no
     * new ones came in time. An opened title is asked anew when its answer is older than an hour, though not again
     * on the way back to its page.
     */
    suspend fun answer(title: MdbListTitleRef, opened: Boolean): MdbListTitleScores? {
        val session = session() ?: return null
        session.loaded.join()
        val question = if (opened) open(session, title) else askAlone(session, title)
        withTimeoutOrNull(ANSWER_WAIT_MS) { question?.join() }
        return synchronized(lock) { _state.value.scores[title].takeIf { session === this.session } }
    }

    private fun open(session: Session, title: MdbListTitleRef): Job? = synchronized(lock) {
        session.opening[title]?.let { return@synchronized it }
        val now = nowEpochMs()
        val last = maxOf(_state.value.scores[title]?.givenAtEpochMs ?: 0, session.openedAt[title] ?: 0)
        if (now - last in 0 until OPENED_AGAIN_MS) return@synchronized null
        session.scope.launch {
            // Beside the questions of the posters, which can take long; they leave this title out meanwhile.
            session.waiting.update { it + title }
            val result = askOnce(session, MdbListScoresQuestion(listOf(title), session.access, opened = true))
            synchronized(lock) {
                if (title !in result.pending) session.waiting.update { it - title }
                if (result.hasAnswers) session.openedAt[title] = nowEpochMs()
                session.opening.remove(title)
            }
        }.also { session.opening[title] = it }
    }

    private fun askAlone(session: Session, title: MdbListTitleRef): Job? = synchronized(lock) {
        if (!isNeeded(session, title)) return@synchronized null
        session.single += title
        session.singleJob ?: session.scope.launch {
            delay(JOIN_MS)
            session.questions.withLock {
                val titles = synchronized(lock) {
                    session.singleJob = null
                    session.single.filter { isNeeded(session, it) }.also { session.single.clear() }
                }
                batches(session, titles).forEach { askOnce(session, MdbListScoresQuestion(it, session.access)) }
            }
        }.also { session.singleJob = it }
    }

    /** Follows a change of profile, server, key or account that nobody asked a question after yet. */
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
        val currentAccess = access()
        val account = currentAccess?.let(accountName)
        session?.let { if (it.access == currentAccess && it.account == account) return@synchronized it }
        end()
        if (currentAccess == null || account == null) return@synchronized null
        val job = SupervisorJob(scope.coroutineContext[Job])
        Session(currentAccess, account, CoroutineScope(scope.coroutineContext + job)).also { created ->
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

    private fun isStale(title: MdbListTitleRef): Boolean =
        _state.value.scores[title]?.isFresh(nowEpochMs()) != true

    private fun isNeeded(session: Session, title: MdbListTitleRef): Boolean =
        isStale(title) && title !in session.waiting.value

    private fun take(want: Want) {
        val session = session() ?: return
        val missing = want.visible.filter { isNeeded(session, it) }
        if (missing.isEmpty()) return
        // The titles that follow on the screen first, then those before them.
        val start = want.loadedAround.indexOf(missing.first()).coerceAtLeast(0)
        val around = want.loadedAround.drop(start) + want.loadedAround.take(start)
        synchronized(lock) {
            if (session !== this.session) return
            session.visible += missing
            around.filterTo(session.loadedAround) { isNeeded(session, it) }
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
            val taken = session.visible.filter { isNeeded(session, it) } to
                session.loadedAround.filter { isNeeded(session, it) }
            session.visible.clear()
            session.loadedAround.clear()
            taken
        }
        batches(session, visible, around).forEach { batch ->
            askOnce(session, MdbListScoresQuestion(batch, session.access, isForPosters = true))
        }
    }

    /** Questions about [titles], filled up with titles of [around]; one per kind unless a source takes them mixed. */
    private fun batches(
        session: Session,
        titles: List<MdbListTitleRef>,
        around: List<MdbListTitleRef> = emptyList(),
    ): List<List<MdbListTitleRef>> {
        val isMixed = sources.any { it.takesMixedKinds(session.access) }
        fun group(title: MdbListTitleRef): Any = if (isMixed) Unit else title.kind
        val aroundByGroup = around.groupBy(::group)
        return titles.groupBy(::group).flatMap { (group, members) ->
            val questions = (members.size + MAX_BATCH_SIZE - 1) / MAX_BATCH_SIZE
            (members + aroundByGroup[group].orEmpty()).distinct().take(questions * MAX_BATCH_SIZE)
                .chunked(MAX_BATCH_SIZE)
        }
    }

    /** Asks now, and again by itself about pending titles as long as they are on the screen. */
    private suspend fun askOnce(session: Session, question: MdbListScoresQuestion): Result =
        ask(session, question).also { repeatLater(session, question, it.pending, step = 0) }

    private fun repeatLater(session: Session, question: MdbListScoresQuestion, pending: List<MdbListTitleRef>, step: Int) {
        val titles = if (step < REPEAT_MS.size) pending.filter { isOnScreen(session, it) } else emptyList()
        session.waiting.update { it - pending.toSet() + titles }
        if (titles.isEmpty()) return
        session.scope.launch {
            delay(REPEAT_MS[step])
            val shown = titles.filter { isOnScreen(session, it) && (question.opened || isStale(it)) }
            session.waiting.update { it - (titles - shown.toSet()).toSet() }
            if (shown.isEmpty()) return@launch
            val again = question.copy(titles = shown)
            val result = if (question.opened) ask(session, again) else session.questions.withLock { ask(session, again) }
            session.waiting.update { it - (shown - result.pending.toSet()).toSet() }
            repeatLater(session, question, result.pending, step + 1)
        }
    }

    private fun isOnScreen(session: Session, title: MdbListTitleRef): Boolean = synchronized(lock) {
        title in onScreen || filterBars.value > 0 && title in session.filterTitles
    }

    /** Asks the sources in their order, as far as each one lets its open titles go to the next. */
    private suspend fun ask(session: Session, question: MdbListScoresQuestion): Result {
        var open = question.titles
        var hasFailed = false
        var hasAnswers = false
        val pending = mutableListOf<MdbListTitleRef>()
        for (source in sources) {
            val parts = if (source.takesMixedKinds(session.access)) listOf(open) else open.groupBy { it.kind }.values
            val left = mutableListOf<MdbListTitleRef>()
            for (part in parts) {
                val pause = synchronized(lock) { session.pauses[source] }
                if (question.isForPosters && pause != null && nowEpochMs() < pause.untilEpochMs) {
                    hasFailed = true
                    left += part
                    continue
                }
                val reply = try {
                    source.ask(question.copy(titles = part))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    log.w { "A scores request failed for ${part.size} titles" }
                    hasFailed = true
                    left += part
                    if (question.isForPosters) {
                        val length = pause?.let { (it.lengthMs * 2).coerceAtMost(MAX_PAUSE_MS) } ?: FIRST_PAUSE_MS
                        synchronized(lock) { session.pauses[source] = Pause(nowEpochMs() + length, length) }
                    }
                    continue
                }
                currentCoroutineContext().ensureActive()
                // The profile, server or account may have changed without a question since.
                if (session() !== session) throw CancellationException("The source of the scores changed")
                if (reply.titles.values.any { it.state.isFinal }) {
                    hasAnswers = true
                    synchronized(lock) { session.pauses.remove(source) }
                }
                record(session, reply.titles)
                part.forEach { title ->
                    val state = reply.titles[title]?.state
                    when {
                        state?.isFinal == true -> Unit
                        state == MdbListTitleState.PENDING -> pending += title
                        reply.next == MdbListNextSource.ALWAYS ||
                            reply.next == MdbListNextSource.OPENED_ONLY && question.opened -> left += title
                    }
                }
            }
            open = left
            if (open.isEmpty()) break
        }
        return Result(hasFailed && open.isNotEmpty(), pending, hasAnswers || pending.isNotEmpty())
    }

    private fun record(session: Session, replies: Map<MdbListTitleRef, MdbListTitleReply>) {
        if (replies.values.all { it.scores == null }) return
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
        const val OPENED_AGAIN_MS = 60 * 60_000L

        /** A little less than the five seconds a page waits for its extras. */
        const val ANSWER_WAIT_MS = 4_500L

        /** The waits before a pending title is asked for again; then its next view asks. */
        val REPEAT_MS = listOf(3_000L, 10_000L, 30_000L)
    }
}
