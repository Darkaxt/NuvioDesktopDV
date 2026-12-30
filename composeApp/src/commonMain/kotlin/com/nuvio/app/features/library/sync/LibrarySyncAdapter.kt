package com.nuvio.app.features.library.sync

import com.nuvio.app.features.library.LibraryItem
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LibrarySyncKey(
    @SerialName("content_id") val contentId: String,
    @SerialName("content_type") val contentType: String,
)

data class LibraryDeltaEvent(
    val eventId: Long,
    val operation: String,
    val item: LibraryItem,
)

/** [account] is the ticket from where the change was made or the pull began, see AccountServer. */
interface LibrarySyncAdapter {
    suspend fun pullSnapshot(
        account: Long,
        profileId: Int,
        pageSize: Int,
    ): List<LibraryItem>

    suspend fun getDeltaCursor(account: Long, profileId: Int): Long

    suspend fun pullDelta(
        account: Long,
        profileId: Int,
        sinceEventId: Long,
        limit: Int,
    ): List<LibraryDeltaEvent>

    suspend fun pushItems(
        account: Long,
        profileId: Int,
        items: Collection<LibraryItem>,
    )

    suspend fun deleteItems(
        account: Long,
        profileId: Int,
        keys: Collection<LibrarySyncKey>,
    )
}

fun LibraryItem.toLibrarySyncKey(): LibrarySyncKey =
    LibrarySyncKey(
        contentId = id,
        contentType = type,
    )
