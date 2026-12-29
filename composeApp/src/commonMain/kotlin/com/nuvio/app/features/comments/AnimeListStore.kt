package com.nuvio.app.features.comments

import co.touchlab.kermit.Logger
import com.nuvio.app.features.trakt.TraktPlatformClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the anime list needs from the device. The app's implementation is outside this package's shared files. */
internal interface AnimeListPlatform {
    /** The kept file, or null when there is none. */
    fun read(name: String): ByteArray?

    /** Replaces the file as a whole: after a crash the old or the new one is there, never a part. */
    fun write(name: String, bytes: ByteArray)

    /**
     * Asks for [url], with If-None-Match when there is an [etag]. The body of an answer 200 goes to [onBytes] in parts:
     * a buffer that is used again, and how much of it is filled. A body that ends too early is an error.
     */
    suspend fun download(url: String, etag: String?, onBytes: (ByteArray, Int) -> Unit): AnimeListAnswer
}

internal class AnimeListAnswer(val status: Int, val etag: String?)

internal expect fun animeListPlatform(): AnimeListPlatform

/**
 * The anime list and its copy on the device. It is public data and the same for every profile. A copy is used at once;
 * one older than a week is renewed in the background. One download at a time, which goes on when the page is left.
 */
internal class AnimeListStore(
    private val platform: () -> AnimeListPlatform = ::animeListPlatform,
    private val nowMs: () -> Long = { TraktPlatformClock.nowEpochMs() },
    /** Reading, parsing and searching happen here, never on the interface's thread. */
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val minEntries: Int = MIN_ENTRIES,
    private val minLinked: Int = MIN_LINKED,
) {
    private val log = Logger.withTag("AnimeListStore")
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val mutex = Mutex()

    // All below only inside the mutex.
    private var isLoaded = false
    private var list: AnimeList? = null
    private var state = State()
    /** What the state file may say: it always speaks of the list in the list file, which a full disk can leave behind. */
    private var savedState = State()
    private var isListSaved = false
    private var download: Deferred<Result<AnimeList>>? = null
    private var lastError: Throwable? = null

    /**
     * What [search] finds in the list. Without a copy it waits for the download, or gives null when [waits] is false and
     * leaves the download to go on by itself. After a failure only [isRetry] asks again at once, and only without a copy.
     */
    suspend fun <T : Any> find(waits: Boolean, isRetry: Boolean, search: (AnimeList) -> T): T? = withContext(worker) {
        val (kept, running) = mutex.withLock {
            load()
            if (isDue(isRetry)) download = scope.async { runCatching { fetch() }.also { finished(it) } }
            list to download
        }
        val found = kept ?: if (!waits) {
            null
        } else {
            running?.await()?.getOrThrow() ?: throw IllegalStateException("The anime list could not be loaded", lastError)
        }
        found?.let(search)
    }

    private fun load() {
        if (isLoaded) return
        list = readKept(LIST_FILE)?.let { AnimeList.fromByteArray(it) }
        state = readKept(STATE_FILE)?.let { State.from(it) } ?: State()
        // The answer "not changed" would be of no use without the copy.
        if (list == null) state = State(failedAtMs = state.failedAtMs)
        savedState = state
        isListSaved = list != null
        isLoaded = true
    }

    private fun readKept(name: String): ByteArray? =
        runCatching { platform().read(name) }.onFailure { log.w(it) { "Could not read $name" } }.getOrNull()

    private fun isDue(isRetry: Boolean): Boolean {
        if (download != null) return false
        if (list != null && state.checkedAtMs.isWithin(MAX_AGE_MS)) return false
        return (list == null && isRetry) || !state.failedAtMs.isWithin(PAUSE_AFTER_FAILURE_MS)
    }

    /** False for [State.NEVER], and for a time in the future: then the clock was changed. */
    private fun Long.isWithin(durationMs: Long): Boolean = this != State.NEVER && nowMs() - this in 0 until durationMs

    /** The new list, or the kept one when that is still the latest. */
    private suspend fun fetch(): AnimeList {
        val (kept, etag) = mutex.withLock { list to state.etag }
        val parser = AnimeListParser()
        val answer = platform().download(ANIME_LIST_URL, etag, parser::feed)
        if (answer.status == 304 && kept != null) {
            keep(kept, isNew = false, State(checkedAtMs = nowMs(), etag = etag))
            return kept
        }
        if (answer.status != 200) throw IllegalStateException("The anime list answered HTTP ${answer.status}")
        val fresh = parser.finish(minEntries, minLinked)
        keep(fresh, isNew = true, State(checkedAtMs = nowMs(), etag = answer.etag))
        return fresh
    }

    private suspend fun finished(result: Result<AnimeList>) {
        result.exceptionOrNull()?.let { error ->
            log.w(error) { "The anime list could not be loaded" }
            val saved = mutex.withLock {
                state = state.copy(failedAtMs = nowMs())
                savedState = savedState.copy(failedAtMs = state.failedAtMs)
                savedState
            }
            save(STATE_FILE, saved.toByteArray())
        }
        mutex.withLock {
            result.onSuccess { list = it }
            lastError = result.exceptionOrNull()
            download = null
        }
    }

    /** Saves the list too when it is new or could not be saved before; its state only follows when that worked. */
    private suspend fun keep(list: AnimeList, isNew: Boolean, new: State) {
        val isSaved = mutex.withLock {
            state = new
            if (isNew) isListSaved = false
            isListSaved
        }
        if (!isSaved && !save(LIST_FILE, list.toByteArray())) return
        mutex.withLock {
            isListSaved = true
            savedState = new
        }
        save(STATE_FILE, new.toByteArray())
    }

    private fun save(name: String, bytes: ByteArray): Boolean =
        runCatching { platform().write(name, bytes) }.onFailure { log.w(it) { "Could not keep $name" } }.isSuccess

    private data class State(
        val checkedAtMs: Long = NEVER,
        val failedAtMs: Long = NEVER,
        val etag: String? = null,
    ) {
        fun toByteArray(): ByteArray = "$checkedAtMs\n$failedAtMs\n${etag.orEmpty()}".encodeToByteArray()

        companion object {
            const val NEVER = -1L

            fun from(bytes: ByteArray): State? {
                val lines = bytes.decodeToString().split('\n')
                if (lines.size != 3) return null
                return State(
                    checkedAtMs = lines[0].toLongOrNull() ?: return null,
                    failedAtMs = lines[1].toLongOrNull() ?: return null,
                    etag = lines[2].ifBlank { null },
                )
            }
        }
    }

    private companion object {
        const val LIST_FILE = "anime-list.bin"
        const val STATE_FILE = "anime-list.state"
        const val MAX_AGE_MS = 7 * 24 * 60 * 60_000L
        const val PAUSE_AFTER_FAILURE_MS = 60 * 60_000L

        // On 29 December 2026 it had 23,393 usable entries, 8,479 of them with an IMDb or TMDB number.
        const val MIN_ENTRIES = 15_000
        const val MIN_LINKED = 5_000
    }
}
