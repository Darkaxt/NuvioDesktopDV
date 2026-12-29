package com.nuvio.app.core.sync

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Lets an answer of the account server be saved only for the account it was asked for. After a sign-out the
 * profile number alone says nothing, as the next account starts with profile 1 too.
 *
 * A pull takes a [ticket] before it asks and saves within [write]. The clean-up of a sign-out runs in [cleanUp],
 * which waits for a save that has begun and ends all tickets, so a later one changes nothing. A pull can find that
 * its session has ended and run the clean-up itself: it must not do so within [write], and the clean-up must not
 * wait for a pull. Nothing in [write] may wait for the main thread, which can be the one that signs out.
 */
internal object AccountWrites {
    private val lock = SynchronizedObject()
    private var account = 0L
    private var cleanUps = 0

    /** While a clean-up runs the account counts as gone, so a ticket taken then is worth nothing. */
    fun ticket(): Long = synchronized(lock) { if (cleanUps > 0) NO_ACCOUNT else account }

    /** Runs [block] and gives its result, or gives null without running it if the account has gone since [ticket]. */
    fun <T : Any> write(ticket: Long, block: () -> T?): T? = synchronized(lock) {
        if (ticket == account) block() else null
    }

    /** For a [block] that finds out itself, by what the clean-up clears, whether its account is still there. */
    fun <T : Any> write(block: () -> T?): T? = synchronized(lock) { write(ticket(), block) }

    fun cleanUp(wipe: () -> Unit) {
        synchronized(lock) {
            account += 1L
            cleanUps += 1
        }
        try {
            wipe()
        } finally {
            synchronized(lock) { cleanUps -= 1 }
        }
    }

    private const val NO_ACCOUNT = -1L
}
