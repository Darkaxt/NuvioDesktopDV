package com.nuvio.app.features.watchprogress

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

private const val WATCH_PROGRESS_REMOTE_WRITE_DEDUP_WINDOW_MS = 5_000L

private data class RemoteProgressWriteKey(
    val profileId: Int,
    val progressKey: String,
)

private data class RemoteProgressWrite(
    val entry: WatchProgressEntry,
    val sentAtEpochMs: Long,
)

internal class RemoteProgressWriteDeduplicator(
    private val windowMs: Long = WATCH_PROGRESS_REMOTE_WRITE_DEDUP_WINDOW_MS,
) {
    private val lock = SynchronizedObject()
    private val recentWrites = mutableMapOf<RemoteProgressWriteKey, RemoteProgressWrite>()

    fun shouldSend(
        profileId: Int,
        entry: WatchProgressEntry,
        nowEpochMs: Long,
    ): Boolean = synchronized(lock) {
        recentWrites.entries.removeAll { (_, write) ->
            val elapsedMs = nowEpochMs - write.sentAtEpochMs
            elapsedMs < 0L || elapsedMs >= windowMs
        }
        val key = RemoteProgressWriteKey(
            profileId = profileId,
            progressKey = entry.resolvedProgressKey(),
        )
        val normalizedEntry = entry.copy(lastUpdatedEpochMs = 0L)
        val previous = recentWrites[key]
        if (previous?.entry == normalizedEntry) {
            return@synchronized false
        }
        recentWrites[key] = RemoteProgressWrite(
            entry = normalizedEntry,
            sentAtEpochMs = nowEpochMs,
        )
        true
    }

    fun clear() {
        synchronized(lock) {
            recentWrites.clear()
        }
    }
}
