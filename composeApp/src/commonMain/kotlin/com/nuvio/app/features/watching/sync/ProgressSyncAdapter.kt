package com.nuvio.app.features.watching.sync

import com.nuvio.app.features.watchprogress.WatchProgressEntry

data class ProgressSyncRecord(
    val contentId: String,
    val contentType: String,
    val videoId: String,
    val season: Int? = null,
    val episode: Int? = null,
    val position: Long = 0L,
    val duration: Long = 0L,
    val lastWatched: Long = 0L,
    val progressKey: String = "",
)

data class ProgressDeltaEvent(
    val eventId: Long,
    val operation: String,
    val progressKey: String,
    val contentId: String = "",
    val contentType: String = "",
    val videoId: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    val position: Long = 0L,
    val duration: Long = 0L,
    val lastWatched: Long = 0L,
)

/** `account` is the ticket from where the change was made or the pull began, see AccountServer. */
interface ProgressSyncAdapter {
    suspend fun pull(
        account: Long,
        profileId: Int,
        sinceLastWatched: Long? = null,
        limit: Int? = null,
    ): List<ProgressSyncRecord>

    suspend fun getDeltaCursor(account: Long, profileId: Int): Long? = null

    suspend fun pullDelta(
        account: Long,
        profileId: Int,
        sinceEventId: Long,
        limit: Int,
    ): List<ProgressDeltaEvent> = emptyList()

    suspend fun push(
        account: Long,
        profileId: Int,
        entries: Collection<WatchProgressEntry>,
    )

    suspend fun delete(
        account: Long,
        profileId: Int,
        entries: Collection<WatchProgressEntry>,
    )
}
