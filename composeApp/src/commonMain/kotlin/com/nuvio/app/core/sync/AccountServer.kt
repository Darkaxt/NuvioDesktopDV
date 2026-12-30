package com.nuvio.app.core.sync

import com.nuvio.app.core.network.SupabaseProvider
import io.github.jan.supabase.SupabaseClient
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/** What the request was for has ended with its account, like a job that was cancelled. */
internal class AccountGoneException : CancellationException("The account of this request has gone")

/**
 * The one way to the account server. It has a single client, which sends with the session of whoever is signed in at
 * that moment, so a request for the account before would reach the account of now.
 */
internal object AccountServer {
    /**
     * Runs [send], which makes one request, only while the account of the ticket [account] is there. The ticket is from
     * where the change was made or the job began: one taken after a wait can be the next account's. The client takes
     * the session's token before anything in it waits, so a retry goes out with the token of the same account.
     */
    suspend fun <T> request(account: Long, send: suspend SupabaseClient.() -> T): T {
        if (!AccountWrites.isCurrent(account)) throw AccountGoneException()
        return SupabaseProvider.client.send()
    }
}

/**
 * Keeps a job that sends to a tracker on the account of [ticket]. A tracker has a token of its own and reads it after
 * waits, when the next account may have signed in to the same tracker.
 */
internal class ForAccount(val ticket: Long) : AbstractCoroutineContextElement(ForAccount) {
    companion object Key : CoroutineContext.Key<ForAccount>
}

/** Before a tracker's token is read. A job without [ForAccount] is not bound to an account. */
internal suspend fun checkAccountOfJob() {
    val job = currentCoroutineContext()[ForAccount] ?: return
    if (!AccountWrites.isCurrent(job.ticket)) throw AccountGoneException()
}

/** Runs [send] for the account of [ticket], with whose data and token it goes to a tracker. */
internal suspend fun <T> sendToTracker(ticket: Long, send: suspend () -> T): T = withContext(ForAccount(ticket)) {
    checkAccountOfJob()
    send()
}
