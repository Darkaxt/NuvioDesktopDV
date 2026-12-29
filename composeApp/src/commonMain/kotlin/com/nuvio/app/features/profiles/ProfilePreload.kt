package com.nuvio.app.features.profiles

import com.nuvio.app.core.sync.AccountWrites
import kotlinx.atomicfu.atomic

/** What was read ahead for a profile. It counts for the account whose ticket was taken before the reading only. */
internal class ProfilePreload<T : Any> {
    private class Entry<T>(val account: Long, val profileId: Int, val value: T)

    private val entry = atomic<Entry<T>?>(null)

    fun put(account: Long, profileId: Int, value: T) {
        entry.value = Entry(account, profileId, value)
    }

    fun take(profileId: Int): T? = entry.getAndSet(null)
        ?.takeIf { it.profileId == profileId && it.account == AccountWrites.ticket() }
        ?.value
}
