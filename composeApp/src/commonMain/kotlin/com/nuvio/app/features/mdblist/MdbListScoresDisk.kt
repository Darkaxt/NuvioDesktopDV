package com.nuvio.app.features.mdblist

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The scores kept on the device by account, together at most [maxTitles]; the oldest go first. */
internal class MdbListScoresDisk(
    private val storage: MdbListScoresStorage,
    private val maxTitles: Int = 5_000,
) {
    @Serializable
    private data class StoredTitle(
        val ref: String,
        val at: Long,
        val scores: Map<String, Int> = emptyMap(),
        val age: String? = null,
        val exact: Map<String, Double> = emptyMap(),
        val certified: Set<String> = emptySet(),
    )

    private val log = Logger.withTag("MdbListScores")
    private val lock = SynchronizedObject()
    private val json = Json { ignoreUnknownKeys = true }

    fun load(account: String): Map<MdbListTitleRef, MdbListTitleScores> =
        synchronized(lock) { read()[account].orEmpty() }

    /** Adds to what is stored, unless [isCurrent] says that the account was left meanwhile. */
    fun save(
        account: String,
        titles: Map<MdbListTitleRef, MdbListTitleScores>,
        nowEpochMs: Long,
        isCurrent: () -> Boolean,
    ) = synchronized(lock) {
        if (!isCurrent()) return@synchronized
        val stored = read()
        write(stored + (account to stored[account].orEmpty().withAnswers(titles, nowEpochMs)))
    }

    /** [forget] drops what was read from here before; nothing is read or saved between the two. */
    fun clear(forget: () -> Unit) = synchronized(lock) {
        storage.clear(MdbListScoresStorage.TITLES)
        forget()
    }

    private fun read(): Map<String, Map<MdbListTitleRef, MdbListTitleScores>> =
        // A damaged file counts as empty; its titles are asked again.
        runCatching {
            storage.read(MdbListScoresStorage.TITLES)?.let { payload ->
                json.decodeFromString<Map<String, List<StoredTitle>>>(payload).mapValues { (_, titles) ->
                    titles.mapNotNull { title ->
                        val ref = title.ref.toRef() ?: return@mapNotNull null
                        ref to MdbListTitleScores(
                            title.scores.filterValues { it in 0..100 }, title.age, title.at, title.exact, title.certified,
                        )
                    }.toMap()
                }
            }
        }.getOrNull().orEmpty()

    private fun write(accounts: Map<String, Map<MdbListTitleRef, MdbListTitleScores>>) {
        val kept = accounts.flatMap { (account, titles) -> titles.map { account to it } }
            .sortedByDescending { (_, title) -> title.value.givenAtEpochMs }
            .take(maxTitles)
            .groupBy({ it.first }) { (_, title) ->
                val (ref, scores) = title
                StoredTitle(
                    ref.encode(), scores.givenAtEpochMs, scores.scores, scores.ageRating, scores.exact, scores.certified,
                )
            }
        runCatching { storage.write(MdbListScoresStorage.TITLES, json.encodeToString(kept)) }
            .onFailure { log.w { "Scores could not be saved" } }
    }

    private fun MdbListTitleRef.encode() = "$idProvider/$mediaType/$id"

    private fun String.toRef(): MdbListTitleRef? =
        split('/').takeIf { it.size == 3 && it.none(String::isEmpty) }?.let { (provider, type, id) ->
            MdbListTitleRef(provider, type, id)
        }
}
