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

    fun ticket(): Long = synchronized(lock) { account }

    /** Runs [block] and gives its result, or gives null without running it if the account has gone since [ticket]. */
    fun <T : Any> write(ticket: Long, block: () -> T): T? = synchronized(lock) {
        if (ticket == account) block() else null
    }

    fun cleanUp(wipe: () -> Unit) {
        endTickets()
        try {
            wipe()
        } finally {
            // Also those taken meanwhile: until the wipe is over the old account counts as signed in.
            endTickets()
        }
    }

    private fun endTickets() = synchronized(lock) { account += 1L }
}
