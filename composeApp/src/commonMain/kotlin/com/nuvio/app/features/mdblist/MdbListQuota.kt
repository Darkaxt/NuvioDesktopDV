package com.nuvio.app.features.mdblist

import com.nuvio.app.features.profiles.ProfilePinCrypto
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * What is left of the day's requests by account, read from every MDBList answer and kept over a restart.
 * Accounts are named by a hash, so no key or token reaches the disk.
 */
internal class MdbListQuota(
    private val storage: MdbListScoresStorage,
    private val nowEpochMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    @Serializable
    private data class Account(
        val limit: Long = DEFAULT_LIMIT,
        val remaining: Long? = null,
        val resetsAt: Long = 0,
        val stoppedUntil: Long = 0,
        /** Poster questions of [uncountedDay] whose answer did not name what is left. */
        val uncounted: Int = 0,
        val uncountedDay: Long = 0,
        val changedAt: Long = 0,
    )

    private val lock = SynchronizedObject()
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded: Map<String, Account>? = null
    private var wipes = 0

    /** To be taken before a request, whose answer counts only if nothing was wiped since. */
    val generation: Int get() = synchronized(lock) { wipes }

    fun observe(account: String, status: Int, askedIn: Int, header: (String) -> String?) {
        val now = nowEpochMs()
        fun number(name: String) = header(name)?.substringBefore(',')?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        val namedReset = number("x-ratelimit-reset")?.takeIf { it <= Long.MAX_VALUE / 1_000 }?.times(1_000)
        val reset = namedReset?.takeIf { isAhead(it, now) }
        val remaining = number("x-ratelimit-remaining")
        update(account, askedIn) { known ->
            var next = known
            // A late answer of the day before says nothing about this one.
            if (remaining != null && (namedReset == null || reset != null)) {
                next = next.copy(
                    limit = number("x-ratelimit-limit")?.takeIf { it > 0 } ?: next.limit,
                    remaining = remaining,
                    resetsAt = reset ?: ((now / DAY_MS + 1) * DAY_MS),
                )
            }
            if (status == 429) {
                val retryAt = header("retry-after")?.let { retryAfterEpochMs(it, now) }?.takeIf { isAhead(it, now) }
                val end = if (remaining == 0L) listOfNotNull(retryAt, reset).maxOrNull() else retryAt ?: reset
                next = next.copy(stoppedUntil = maxOf(end ?: (now + STOP_MS), next.stoppedUntil.takeIf { isAhead(it, now) } ?: 0))
            }
            next
        }
    }

    /** Until when nothing may be asked after "too many requests"; null when asking is fine. */
    fun stoppedUntil(accounts: List<String>): Long? = synchronized(lock) {
        val now = nowEpochMs()
        accounts.mapNotNull { stored()[it]?.stoppedUntil }.filter { isAhead(it, now) }.maxOrNull()
    }

    /** Posters ask only while more than 40% of the day is left, or a fixed number of times when that is unknown. */
    fun allowsPosters(accounts: List<String>): Boolean = synchronized(lock) {
        if (stoppedUntil(accounts) != null) return@synchronized false
        val now = nowEpochMs()
        val known = accounts.mapNotNull { stored()[it] }
        if (known.sumOf { it.uncountedOn(now / DAY_MS) } >= UNCOUNTED_POSTER_QUESTIONS) return@synchronized false
        val newest = known.filter { it.remaining != null && isAhead(it.resetsAt, now) }.maxByOrNull { it.changedAt }
        val remaining = newest?.remaining ?: return@synchronized true
        remaining * 100 > newest.limit * POSTER_RESERVE_PERCENT
    }

    fun countPosterQuestionWithoutNumber(account: String, askedIn: Int) = update(account, askedIn) {
        val day = nowEpochMs() / DAY_MS
        it.copy(uncounted = it.uncountedOn(day) + 1, uncountedDay = day)
    }

    /** Forgets all accounts, on the device too, and the requests that still run. */
    fun wipe() = synchronized(lock) {
        wipes++
        loaded = emptyMap()
        storage.clear(MdbListScoresStorage.QUOTA)
    }

    private fun Account.uncountedOn(day: Long): Int = if (uncountedDay == day) uncounted else 0

    /** Every end that MDBList names is at most a day away; the rest is a wrong clock or a damaged file. */
    private fun isAhead(time: Long, now: Long): Boolean = time > now && time - now <= 2 * DAY_MS

    private fun stored(): Map<String, Account> = loaded ?: runCatching {
        storage.read(MdbListScoresStorage.QUOTA)?.let { json.decodeFromString<Map<String, Account>>(it) }
    }.getOrNull().orEmpty().also { loaded = it }

    private fun update(account: String, askedIn: Int, change: (Account) -> Account) = synchronized(lock) {
        if (askedIn != wipes) return@synchronized
        val known = stored()[account] ?: Account()
        val next = change(known)
        if (next == known) return@synchronized
        val all = (stored() + (account to next.copy(changedAt = nowEpochMs())))
            .entries.sortedByDescending { it.value.changedAt }.take(MAX_ACCOUNTS).associate { it.key to it.value }
        loaded = all
        runCatching { storage.write(MdbListScoresStorage.QUOTA, json.encodeToString(all)) }
        Unit
    }

    companion object {
        const val POSTER_RESERVE_PERCENT = 40
        const val UNCOUNTED_POSTER_QUESTIONS = 200
        const val STOP_MS = 60 * 60_000L
        private const val DEFAULT_LIMIT = 1_000L
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val MAX_ACCOUNTS = 20

        fun keyAccount(apiKey: String): String = ProfilePinCrypto.sha256Hex("key:$apiKey")
        fun userAccount(userId: Long): String = ProfilePinCrypto.sha256Hex("user:$userId")
        fun tokenAccount(accessToken: String): String = ProfilePinCrypto.sha256Hex("token:$accessToken")
    }
}

/** The names of an account in [MdbListQuota], best first: until MDBList told the user, only the token is known. */
internal fun MdbListAuthStore.quotaAccounts(credential: MdbListRatingsCredential): List<String> = when (credential) {
    is MdbListRatingsCredential.ApiKey -> listOf(MdbListQuota.keyAccount(credential.value))
    is MdbListRatingsCredential.Account -> listOfNotNull(
        state.value.user?.id?.let(MdbListQuota::userAccount),
        authorization()?.takeIf { it.scope == credential.scope }?.let { MdbListQuota.tokenAccount(it.tokens.accessToken) },
    )
}
