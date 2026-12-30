package com.nuvio.app.core.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking

/**
 * Lets an answer of the account server be saved only for the account it was asked for. After a sign-out the
 * profile number alone says nothing, as the next account starts with profile 1 too.
 *
 * What works for an account takes a [ticket] before it asks and saves within [write]. The clean-up of a sign-out runs
 * in [cleanUp]: it ends all tickets, so that a later save is refused at once, and waits for the saves that have begun.
 * Saves don't wait for each other: a store that needs that has its own lock. A pull can find that its session has
 * ended and run the clean-up itself, and the clean-up must not wait for a pull. Nothing in [write] may wait for the
 * main thread, which can be the one that signs out.
 */
internal object AccountWrites {
    /** The saves of one thread, which may be nested. [account] is [NO_ACCOUNT] once one of them ran the clean-up. */
    private data class Writer(val account: Long, val depth: Int)

    private data class State(
        val account: Long = 0L,
        val cleanUps: Int = 0,
        val writers: Map<Long, Writer> = emptyMap(),
    ) {
        /** A save that has begun goes on for its account, also with what it calls. */
        fun ticket(thread: Long): Long = writers[thread]?.account ?: if (cleanUps > 0) NO_ACCOUNT else account

        fun begin(thread: Long): State {
            val writer = Writer(ticket(thread), (writers[thread]?.depth ?: 0) + 1)
            return copy(writers = writers + (thread to writer))
        }

        fun end(thread: Long): State {
            val writer = writers.getValue(thread)
            return copy(
                writers = if (writer.depth == 1) writers - thread else writers + (thread to writer.copy(depth = writer.depth - 1)),
            )
        }

        val saving: Boolean get() = writers.values.any { it.account != NO_ACCOUNT }
    }

    private val state = MutableStateFlow(State())

    /** While a clean-up runs the account counts as gone, so a ticket taken then is worth nothing. */
    fun ticket(): Long = state.value.ticket(currentThreadId())

    fun isCurrent(ticket: Long): Boolean = ticket != NO_ACCOUNT && ticket == ticket()

    /** Runs [block] and gives its result, or gives null without running it if the account has gone since [ticket]. */
    fun <T : Any> write(ticket: Long, block: () -> T?): T? {
        val thread = currentThreadId()
        while (true) {
            val now = state.value
            if (ticket == NO_ACCOUNT || ticket != now.ticket(thread)) return null
            if (state.compareAndSet(now, now.begin(thread))) break
        }
        try {
            return block()
        } finally {
            state.update { it.end(thread) }
        }
    }

    /** For a [block] that finds out itself, by what the clean-up clears, whether its account is still there. */
    fun <T : Any> write(block: () -> T?): T? = write(ticket(), block)

    fun cleanUp(wipe: () -> Unit) {
        val thread = currentThreadId()
        state.update { now ->
            // A save that runs the clean-up itself is over: neither this one nor another clean-up waits for it.
            val own = now.writers[thread]?.let { mapOf(thread to it.copy(account = NO_ACCOUNT)) }.orEmpty()
            now.copy(account = now.account + 1L, cleanUps = now.cleanUps + 1, writers = now.writers + own)
        }
        try {
            if (state.value.saving) runBlocking { state.first { !it.saving } }
            wipe()
        } finally {
            state.update { it.copy(cleanUps = it.cleanUps - 1) }
        }
    }

    /**
     * Runs [end], which signs out the account of [ticket] with a [cleanUp] in it. That account counts as gone from the
     * check on. Gives null without running [end] if it has gone already or something else is ending it just now.
     */
    suspend fun <T : Any> endAccount(ticket: Long, end: suspend () -> T): T? {
        while (true) {
            val now = state.value
            if (now.cleanUps > 0 || ticket != now.account) return null
            if (state.compareAndSet(now, now.copy(account = now.account + 1L, cleanUps = 1))) break
        }
        try {
            return end()
        } finally {
            state.update { it.copy(cleanUps = it.cleanUps - 1) }
        }
    }

    /** The ticket of the account there is once no clean-up runs. */
    suspend fun awaitTicket(): Long = state.first { it.cleanUps == 0 }.account

    private const val NO_ACCOUNT = -1L
}

internal expect fun currentThreadId(): Long
