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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal data class MdbListScoresState(
    /** Counts the accounts and profiles in use one after the other; scores belong to one of them. */
    val session: Int = 0,
    val scores: Map<MdbListTitleRef, MdbListTitleScores> = emptyMap(),
    /** The lists that wait for scores, or did so in vain; posters never show theirs. */
    val lists: Map<MdbListScoresStore.FilterBar, MdbListListState> = emptyMap(),
)

/** [failed] are those of its titles that are not asked about again until its Retry. */
internal data class MdbListListState(val isLoading: Boolean, val failed: Set<MdbListTitleRef>) {
    /** Whether only Retry helps the list with [titles]; ones that it did not ask about yet have not failed. */
    fun hasFailed(titles: List<MdbListTitleRef>): Boolean = !isLoading && titles.all { it in failed }
}

/**
 * The scores and age ratings of titles, for posters, the filter bar, the hero and the title page
 * (docs/POSTER_SCORES_SPEC.md, "One owner per title"). A session is one profile with one server and credential:
 * its end cancels its questions and drops its wishes and answers.
 *
 * In a session a title is in at most one of [Session.wanted], waiting to be sent, and [Session.waiting], accepted by
 * the server and asked about again later; and in at most one question that is [Session.running]. Whoever wants a
 * title that is running joins that question. What may be sent is decided when it is sent, by [nextQuestion].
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
    /** Who wants a title, the most modest first: what was refused to a poster may still be given to the others. */
    private enum class Need { POSTER, PLAIN, OPENED }

    private class Wish(
        var need: Need,
        /** False during the short wait that joins several rows. */
        var isReady: Boolean = false,
        /** The server took the title on, so MDBList is not asked about it too. */
        val isAccepted: Boolean = false,
        /** How often it was asked about again since. */
        val repeats: Int = 0,
    )

    /** Posters that came on the screen, until they were asked about; [around] is asked along with them. */
    private class Row(var around: List<MdbListTitleRef>, var isReady: Boolean = false)

    /** How long posters leave a source alone that failed. */
    private class Pause(val untilEpochMs: Long, val lengthMs: Long)

    /** A question that was sent; [wishes] are those of its titles. */
    private class Sent(val question: MdbListScoresQuestion, val need: Need, val wishes: Map<MdbListTitleRef, Wish>)

    private class Session(
        val access: MdbListScoresAccess,
        val account: String,
        val scope: CoroutineScope,
    ) {
        /** One question of posters and lists at a time: the next one knows the daily limit of the last answer. */
        val questions = Mutex()
        lateinit var loaded: Job
        val wanted = LinkedHashMap<MdbListTitleRef, Wish>()
        val running = mutableMapOf<MdbListTitleRef, Sent>()
        val waiting = mutableMapOf<MdbListTitleRef, Wish>()
        val rows = LinkedHashSet<Row>()

        /** How often each title is on the screen now, or in the list of an open filter bar. */
        val shown = mutableMapOf<MdbListTitleRef, Int>()
        var isScheduled = false
        val pauses = mutableMapOf<MdbListScoresSource, Pause>()

        /** The newest demand of each list, unless it was met. */
        val demands = mutableMapOf<FilterBar, Demand>()

        /** The titles that each list asked about in vain, until its Retry or its end. */
        val failures = mutableMapOf<FilterBar, Set<MdbListTitleRef>>()

        /** When a title page got its final answer. */
        val openedAt = mutableMapOf<MdbListTitleRef, Long>()

        /** Counts the changes of the above, for those who wait for one. */
        val changes = MutableStateFlow(0)

        fun show(titles: Collection<MdbListTitleRef>) = titles.forEach { shown[it] = (shown[it] ?: 0) + 1 }

        fun hide(titles: Collection<MdbListTitleRef>) = titles.forEach { title ->
            val left = (shown[title] ?: 1) - 1
            if (left > 0) shown[title] = left else shown.remove(title)
        }
    }

    /** The [titles] a list waits for; those of [asked] have failed, or were asked about since it needs them without a break. */
    private class Demand(val titles: Set<MdbListTitleRef>, var asked: Set<MdbListTitleRef>, var isRunning: Boolean)

    /** One list with a filter bar. The titles of its last [request] count as shown until [showFilterBar] ends. */
    class FilterBar {
        internal var isClosed = false
        internal var leave: () -> Unit = {}
    }

    private val log = Logger.withTag("MdbListScores")
    private val lock = SynchronizedObject()
    private var session: Session? = null

    /** A view came while there was no session, and waits for the next one. */
    private var isSessionAwaited = false
    private val _state = MutableStateFlow(MdbListScoresState())
    private val _scores = MutableStateFlow<Map<MdbListTitleRef, MdbListTitleScores>>(emptyMap())

    val state: StateFlow<MdbListScoresState> = _state.asStateFlow()
    val scores: StateFlow<Map<MdbListTitleRef, MdbListTitleScores>> = _scores.asStateFlow()

    /**
     * Posters of [visible] titles came on the screen and stay there until this is cancelled; [loadedAround] are
     * the loaded titles of their row or list, in its order. The lists must not change. Call it off the interface
     * thread, and again when the session changes: it belongs to the one it was called in.
     */
    suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing {
        var row: Row? = null
        val session = inSession { session ->
            session.show(visible)
            val missing = visible.filter { want(session, it, Need.POSTER) }
            if (missing.isNotEmpty()) {
                // The titles that follow on the screen first, then those before them.
                val start = loadedAround.indexOf(missing.first()).coerceAtLeast(0)
                row = Row(loadedAround.drop(start) + loadedAround.take(start)).also { session.rows += it }
                schedule(session)
            }
        }
        try {
            awaitCancellation()
        } finally {
            synchronized(lock) {
                session?.hide(visible)
                row?.let { session?.rows?.remove(it) }
            }
        }
    }

    /** The list of [bar] is on the screen until this is cancelled. */
    suspend fun showFilterBar(bar: FilterBar): Nothing {
        try {
            awaitCancellation()
        } finally {
            synchronized(lock) {
                bar.isClosed = true
                bar.leave()
                session?.failures?.remove(bar)
                publishLists()
            }
        }
    }

    /**
     * The list of [bar] needs [titles] from now on, and those of its last request no more; none when it is not sorted or
     * filtered by scores. Titles that failed are not asked about again until [retry], the others are.
     */
    fun request(titles: List<MdbListTitleRef>, bar: FilterBar) {
        if (titles.isNotEmpty()) {
            inSession { session -> if (!bar.isClosed) demand(session, bar, titles.toSet()) }
        } else {
            synchronized(lock) {
                bar.leave()
                publishLists()
            }
        }
    }

    private fun demand(session: Session, bar: FilterBar, titles: Set<MdbListTitleRef>) {
        val before = session.demands[bar]
        if (before?.titles == titles) return
        session.show(titles)
        bar.leave()
        bar.leave = {
            bar.leave = {}
            session.hide(titles)
            session.demands.remove(bar)
            session.changes.value++
        }
        val failed = session.failures[bar].orEmpty().filter { it in titles && isStale(it) }.toSet()
        val asked = before?.asked.orEmpty() intersect titles
        val demand = Demand(titles, asked + failed, isRunning = failed.size < titles.size)
        session.demands[bar] = demand
        if (demand.isRunning) session.scope.launch { answerFilterBar(session, bar, demand) }
        publishLists()
    }

    /** Ends without a word when [demand] is not the one of [bar] any more. */
    private suspend fun answerFilterBar(session: Session, bar: FilterBar, demand: Demand) {
        fun isOver() = session !== this.session || session.demands[bar] !== demand
        session.loaded.join()
        synchronized(lock) {
            if (isOver()) return
            (demand.titles - demand.asked).forEach { want(session, it, Need.PLAIN) }
            demand.asked = demand.titles
            schedule(session)
        }
        session.changes.first {
            synchronized(lock) { isOver() || demand.titles.none { isAsked(session, it) || it in session.waiting } }
        }
        synchronized(lock) {
            if (isOver()) return
            val failed = demand.titles.filter(::isStale)
            if (failed.isEmpty()) session.demands.remove(bar) else session.failures[bar] = session.failures[bar].orEmpty() + failed
            demand.isRunning = false
            publishLists()
        }
    }

    private fun publishLists() {
        val session = session ?: return
        val lists = session.demands.mapValues { (bar, demand) ->
            MdbListListState(demand.isRunning, session.failures[bar].orEmpty() intersect demand.titles)
        }
        publish(_state.value.copy(lists = lists))
    }

    /** The next [request] of [bar] asks about its failed titles too. */
    fun retry(bar: FilterBar) = synchronized(lock) {
        session?.failures?.remove(bar)
        session?.demands?.remove(bar)
        publishLists()
    }

    /**
     * The scores of one title, for its own page ([opened]) or a place that shows it alone; older ones when no
     * new ones came in time. An opened title is asked anew when its answer is older than an hour, though not again
     * on the way back to its page. The title counts as shown while this runs; a page that stays open calls [show] too.
     */
    suspend fun answer(title: MdbListTitleRef, opened: Boolean): MdbListTitleScores? {
        val session = inSession {} ?: return null
        session.loaded.join()
        val shown = listOf(title)
        synchronized(lock) {
            if (session !== this.session) return null
            session.show(shown)
            want(session, title, if (opened) Need.OPENED else Need.PLAIN)
            sendOpened(session)
            if (title in session.wanted) schedule(session)
        }
        try {
            withTimeoutOrNull(ANSWER_WAIT_MS) {
                session.changes.first { synchronized(lock) { session !== this@MdbListScoresStore.session || !isAsked(session, title) } }
            }
        } finally {
            synchronized(lock) { session.hide(shown) }
        }
        return synchronized(lock) { _state.value.scores[title].takeIf { session === this.session } }
    }

    /** Follows a change of profile, server, key or account that nobody asked a question after yet. */
    fun sync() {
        scope.launch { session() }
    }

    /** Ends the open questions and forgets the answers in memory; those on the device stay. */
    fun clear() = synchronized(lock) { end() }

    /** Forgets the scores on the device too. */
    fun wipe() = disk.clear(::clear)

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
            if (isSessionAwaited) {
                isSessionAwaited = false
                publish(MdbListScoresState(session = _state.value.session + 1))
            }
        }
    }

    /** Runs [block] for a view in the session of this moment; without one, the next session calls the views again. */
    private fun inSession(block: (Session) -> Unit): Session? = synchronized(lock) {
        session().also { if (it == null) isSessionAwaited = true else block(it) }
    }

    private fun end() {
        val ended = session ?: return
        session = null
        ended.scope.cancel()
        ended.changes.value++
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

    private fun isMissing(session: Session, title: MdbListTitleRef, need: Need): Boolean {
        if (need != Need.OPENED) return isStale(title)
        val last = maxOf(_state.value.scores[title]?.givenAtEpochMs ?: 0, session.openedAt[title] ?: 0)
        return nowEpochMs() - last !in 0 until OPENED_AGAIN_MS
    }

    private fun isAsked(session: Session, title: MdbListTitleRef) = title in session.wanted || title in session.running

    // The functions from here to finish() change the state of a title, with the lock held.

    /** False when there is nothing to ask: the title has its answer, or is asked about for as good a reason. */
    private fun want(session: Session, title: MdbListTitleRef, need: Need): Boolean {
        if (!isMissing(session, title, need)) return false
        session.running[title]?.let { if (it.need >= need) return false }
        session.waiting[title]?.let { waiting ->
            if (need != Need.OPENED || waiting.need == Need.OPENED) {
                waiting.need = maxOf(waiting.need, need)
                return false
            }
            // A page does not wait for the next repeat; the title stays with the server.
            session.waiting.remove(title)
            session.wanted[title] = Wish(need, isAccepted = true)
            return true
        }
        val known = session.wanted.getOrPut(title) { Wish(need) }
        known.need = maxOf(known.need, need)
        return true
    }

    /** Sends what is wanted after a short wait that joins several rows. */
    private fun schedule(session: Session) {
        if (session.isScheduled) return
        session.isScheduled = true
        session.scope.launch {
            delay(JOIN_MS)
            session.loaded.join()
            synchronized(lock) {
                session.isScheduled = false
                session.wanted.values.forEach { it.isReady = true }
                session.rows.forEach { it.isReady = true }
            }
            sendAll(session)
        }
    }

    private suspend fun sendAll(session: Session) = session.questions.withLock {
        while (true) send(session, synchronized(lock) { nextQuestion(session) } ?: break)
    }

    /** Opened titles go beside the questions of the posters, which can take long. */
    private fun sendOpened(session: Session) {
        val titles = session.wanted.filter { (title, wish) -> wish.need == Need.OPENED && title !in session.running }.keys
        titles.forEach { title ->
            val sent = claim(session, listOf(title), Need.OPENED) ?: return@forEach
            session.scope.launch { send(session, sent) }
        }
    }

    /** The next question of posters and lists, about titles that are wanted, shown and not asked about at this moment. */
    private fun nextQuestion(session: Session): Sent? {
        // The profile, server or account may have changed without a question since.
        if (session() !== session) return null
        val isMixed = sources.any { it.takesMixedKinds(session.access) }
        fun group(title: MdbListTitleRef): Any = if (isMixed) Unit else title.kind
        while (true) {
            dropWishes(session)
            val ready = session.wanted.filter { (title, wish) ->
                wish.isReady && wish.need != Need.OPENED && title !in session.running
            }
            val need = ready.values.maxOfOrNull { it.need }
            if (need == null) {
                session.rows.removeAll { it.isReady }
                return null
            }
            val group = group(ready.entries.first { it.value.need == need }.key)
            val titles = ready.filter { (title, wish) -> wish.need == need && group(title) == group }.keys.toMutableSet()
            if (need == Need.POSTER) {
                session.rows.filter { it.isReady }.flatMap { it.around }.filterTo(titles) { title ->
                    group(title) == group && isStale(title) && title !in session.running && title !in session.waiting &&
                        (session.wanted[title]?.need ?: need) == need
                }
            }
            claim(session, titles.take(MAX_BATCH_SIZE), need)?.let { return it }
        }
    }

    /** Titles that are not shown any more or got their answer meanwhile are not wanted. */
    private fun dropWishes(session: Session) {
        val dropped = session.wanted.filter { (title, wish) ->
            title !in session.shown || title !in session.running && !isMissing(session, title, wish.need)
        }.keys
        if (dropped.isEmpty()) return
        session.wanted -= dropped
        session.changes.value++
    }

    /** From here on [titles] are running; null when none of them is wanted any more. */
    private fun claim(session: Session, titles: List<MdbListTitleRef>, need: Need): Sent? {
        if (need == Need.OPENED) dropWishes(session)
        val wishes = titles.filter { need != Need.OPENED || it in session.wanted }
            .associateWith { session.wanted.remove(it) ?: Wish(need) }
        if (wishes.isEmpty() || session() !== session) return null
        val question = MdbListScoresQuestion(
            wishes.keys.toList(), session.access, isForPosters = need == Need.POSTER, opened = need == Need.OPENED,
        )
        return Sent(question, need, wishes).also { sent -> wishes.keys.forEach { session.running[it] = sent } }
    }

    private suspend fun send(session: Session, sent: Sent) {
        val states = ask(session, sent)
        synchronized(lock) { finish(session, sent, states) }
    }

    /** Every title of [sent] is answered, asked about again later, or free for a view that wants it more. */
    private fun finish(session: Session, sent: Sent, states: Map<MdbListTitleRef, MdbListTitleState>) {
        val again = mutableMapOf<MdbListTitleRef, Wish>()
        sent.wishes.forEach { (title, wish) ->
            session.running.remove(title)
            val joined = session.wanted.remove(title)
            val state = states[title]
            if (state?.isFinal == true && sent.need == Need.OPENED) session.openedAt[title] = nowEpochMs()
            val isPending = state == MdbListTitleState.PENDING
            // From here on only a new view may ask anew, not a row that came before.
            if (isPending) session.rows.forEach { it.around -= title }
            if (isPending && wish.repeats < REPEAT_MS.size) {
                val need = maxOf(sent.need, joined?.need ?: sent.need)
                if (title in session.shown) again[title] = Wish(need, isAccepted = true, repeats = wish.repeats + 1)
            } else if (joined != null && joined.need > sent.need && isMissing(session, title, joined.need)) {
                session.wanted[title] = Wish(joined.need, joined.isReady, isAccepted = wish.isAccepted || isPending)
            }
        }
        repeatLater(session, again)
        sendOpened(session)
        session.changes.value++
    }

    private fun repeatLater(session: Session, wishes: Map<MdbListTitleRef, Wish>) {
        session.waiting += wishes
        wishes.entries.groupBy({ it.value.repeats }, { it.key }).forEach { (repeats, titles) ->
            session.scope.launch {
                delay(REPEAT_MS[repeats - 1])
                synchronized(lock) {
                    // Those that a page took over meanwhile are not here any more.
                    titles.filter { session.waiting[it] === wishes[it] }.forEach { title ->
                        session.waiting.remove(title)?.let { wish ->
                            wish.isReady = true
                            session.wanted[title] = wish
                        }
                    }
                    dropWishes(session)
                    sendOpened(session)
                    session.changes.value++
                }
                sendAll(session)
            }
        }
    }

    /** Asks the sources in their order, as far as each one lets its open titles go to the next. */
    private suspend fun ask(session: Session, sent: Sent): Map<MdbListTitleRef, MdbListTitleState> {
        val question = sent.question
        var open = question.titles
        val states = mutableMapOf<MdbListTitleRef, MdbListTitleState>()
        for ((index, source) in sources.withIndex()) {
            val parts = if (source.takesMixedKinds(session.access)) listOf(open) else open.groupBy { it.kind }.values
            val left = mutableListOf<MdbListTitleRef>()
            for (part in parts) {
                val asked = question.copy(titles = part) { synchronized(lock) { part.any { it in session.shown } } }
                if (index > 0 && !mayGoOn(asked, index)) continue
                val reply = askSource(session, source, asked)
                record(session, reply.titles)
                part.forEach { title ->
                    reply.titles[title]?.let { states[title] = it.state }
                    val isOpen = states[title].let { it == null || it == MdbListTitleState.UNAVAILABLE }
                    if (isOpen && reply.next.allows(question) && sent.wishes[title]?.isAccepted != true) left += title
                }
            }
            open = left
            if (open.isEmpty()) break
        }
        return states
    }

    /** Asked anew before each question to a later source, as the first answer can have taken long. */
    private fun mayGoOn(question: MdbListScoresQuestion, index: Int): Boolean =
        question.isStillWanted() && sources.take(index).all { it.nextNow(question)?.allows(question) != false }

    private fun MdbListNextSource.allows(question: MdbListScoresQuestion): Boolean =
        this == MdbListNextSource.ALWAYS || this == MdbListNextSource.OPENED_ONLY && question.opened

    private suspend fun askSource(
        session: Session,
        source: MdbListScoresSource,
        question: MdbListScoresQuestion,
    ): MdbListScoresReply {
        val failed = MdbListScoresReply(emptyMap(), MdbListNextSource.ALWAYS)
        val pause = synchronized(lock) { session.pauses[source] }
        if (question.isForPosters && pause != null && nowEpochMs() < pause.untilEpochMs) return failed
        ensureCurrent(session)
        val reply = try {
            source.ask(question)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.w { "A scores request failed for ${question.titles.size} titles" }
            if (question.isForPosters) {
                val length = pause?.let { (it.lengthMs * 2).coerceAtMost(MAX_PAUSE_MS) } ?: FIRST_PAUSE_MS
                synchronized(lock) { session.pauses[source] = Pause(nowEpochMs() + length, length) }
            }
            return failed
        }
        currentCoroutineContext().ensureActive()
        ensureCurrent(session)
        if (reply.titles.values.any { it.state.isFinal }) synchronized(lock) { session.pauses.remove(source) }
        return reply
    }

    /** The profile, server or account may have changed without a question since. */
    private fun ensureCurrent(session: Session) {
        if (session() !== session) throw CancellationException("The source of the scores changed")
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
