package com.nuvio.app.features.mdblist

import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryLocalState
import com.nuvio.app.features.library.LibraryStoragePayloadCodec
import com.nuvio.app.features.library.toLibraryItem
import com.nuvio.app.features.library.toMetaPreview
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.FakeServerProvider
import com.nuvio.app.features.servers.ServerCatalog
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.servers.installFakeServer
import com.nuvio.app.features.servers.removeFakeServer
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.tracking.WatchProgressSource
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.toContinueWatchingItem
import com.nuvio.app.features.watchprogress.toUpNextContinueWatchingItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A media server's title keeps its numbers when it is saved or played, so its posters have scores there too. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerTitleNumbersTest {
    private val ids = listOf("saved-film", FakeServerProvider.SHOW_ID)
        .associateWith { ServerItemRef("cfake", it).encode() }

    @AfterTest
    fun tearDown() {
        ids.values.forEach { WatchProgressRepository.clearProgress(it) }
        removeFakeServer()
        WatchProgressRepository.clearLocalState()
        ServerTitleNumbers.app.wipe()
    }

    @Test
    fun aSavedServerTitleIsAskedAboutUnderItsNumberAfterStorageAndSync() {
        val id = ids.getValue("saved-film")
        val poster = MetaPreview(id = id, type = "movie", name = "Film", externalIds = TrackingExternalIds(imdb = "tt12", tmdb = 34))
        val page = MetaDetails(id = id, type = "series", name = "Show", externalIds = TrackingExternalIds(tmdb = 56, tvdb = "7"))
        val saved = listOf(poster.toLibraryItem(1), page.toLibraryItem(2))
        assertEquals(listOf("tt12" to 34, null to 56), saved.map { it.imdbId to it.tmdbId })
        for (item in saved) {
            val state = LibraryLocalState()
            fun load(items: List<LibraryItem>) = state.beginProfileLoad(1).snapshot.token.let { state.completeProfileLoad(it, 1, items) }
            load(emptyList())
            // It was "sent", which leaves server titles out, and then the whole library is fetched without it.
            assertNotNull(state.markPushCompleted(state.upsert(item)))
            val pulled = assertNotNull(state.applyServerItems(state.snapshot(), emptyList())).snapshot
            val stored = LibraryStoragePayloadCodec.decode(LibraryStoragePayloadCodec.encode(pulled)).items.single()
            val expected = if (item.type == "movie") MdbListTitleRef("imdb", "movie", "tt12") else MdbListTitleRef("tmdb", "show", "56")
            assertEquals(expected, stored.toMetaPreview().mdbListRef())
            // A removed one stays removed.
            state.remove(item.id, item.type)
            assertEquals(emptyList(), assertNotNull(state.applyServerItems(state.snapshot(), emptyList())).snapshot.items)
        }
    }

    @Test
    fun ordinaryLibraryTitlesAreAskedAboutAsBefore() {
        for ((id, ref) in mapOf("tt5" to MdbListTitleRef("imdb", "movie", "tt5"), "tmdb:6" to MdbListTitleRef("tmdb", "movie", "6"), "kitsu:7" to null)) {
            val item = MetaPreview(id = id, type = "movie", name = "Film").toLibraryItem(1)
            assertEquals(id.takeIf { it.startsWith("tt") } to null, item.imdbId to item.tmdbId)
            assertEquals(ref, item.toMetaPreview().mdbListRef())
        }
    }

    @Test
    fun aPlayedServerTitleAndItsNextEpisodeAreAskedAboutUnderItsNumber() = runTest {
        val show = ids.getValue(FakeServerProvider.SHOW_ID)
        val provider = FakeServerProvider().apply {
            indexedIds["7"] = TrackingExternalIds(imdb = "tt77")
            indexedIds[FakeServerProvider.SHOW_ID] = TrackingExternalIds(tmdb = 550)
        }
        val connection = installFakeServer(provider)
        WatchProgressRepository.activateSource(WatchProgressSource.NUVIO_SYNC)
        // One is listed only, the other one's page was opened.
        ServerCatalog.page(CatalogTarget.Server(connection.id, FakeServerProvider.MOVIE_LIBRARY.id, "movie"), skip = 0)
        ServerCatalog.details(ServerItemRef(connection.id, FakeServerProvider.SHOW_ID))
        val listed = ServerItemRef(connection.id, "7").encode()
        try {
            play(listed, "movie")
            play(show, "series", season = 1, episode = 1)
            play("tt5", "movie")
            val entries = WatchProgressRepository.uiState.value.entries.associateBy { it.parentMetaId }
            val next = entries.getValue(show).toUpNextContinueWatchingItem(MetaVideo(id = "$show:1:2", title = "Two", season = 1, episode = 2))
            val items = listOf(listed, show, "tt5").map { entries.getValue(it).toContinueWatchingItem() } + next
            assertEquals(
                listOf(
                    MdbListTitleRef("imdb", "movie", "tt77"),
                    MdbListTitleRef("tmdb", "show", "550"),
                    MdbListTitleRef("imdb", "movie", "tt5"),
                    MdbListTitleRef("tmdb", "show", "550"),
                ),
                PosterScoresList.ofContinueWatching(items).refs,
            )
            // Both are there after a restart.
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { ServerTitleNumbers.app.known.first { listed in it.kept && show in it.kept } }
            }
            val restarted = ServerTitleNumbers(PlatformMdbListScoresStorage, backgroundScope)
            runCurrent()
            assertEquals(TrackingExternalIds(imdb = "tt77"), restarted.known.value.of(listed))
            assertEquals(TrackingExternalIds(tmdb = 550), restarted.known.value.of(show))
        } finally {
            listOf(listed, "tt5").forEach { WatchProgressRepository.clearProgress(it) }
        }
    }

    @Test
    fun onlyPlayedAndOpenedTitlesAreStoredAndTheOldestGoFirst() = runTest {
        val storage = MdbListTestScoresStorage()
        fun open() = ServerTitleNumbers(storage, backgroundScope, maxKept = 2).also { runCurrent() }
        fun id(number: Int) = ServerItemRef("c", "$number").encode()
        val numbers = open()
        numbers.see((1..4).associate { id(it) to TrackingExternalIds(tmdb = it.toLong()) } + ("tt1" to TrackingExternalIds(imdb = "tt1")))
        assertEquals(TrackingExternalIds(tmdb = 4), numbers.known.value.of(id(4)))
        assertNull(numbers.known.value.of("tt1"))
        // Nothing is known of these.
        numbers.keep(id(9))
        numbers.keep(id(8), TrackingExternalIds(tvdb = "8"))
        numbers.keep("tt1", TrackingExternalIds(imdb = "tt1"))
        runCurrent()
        assertNull(storage.files[MdbListScoresStorage.SERVER_TITLES])
        (1..3).forEach { numbers.keep(id(it)) }
        runCurrent()
        assertEquals(setOf(id(2), id(3)), open().known.value.kept.keys)
        storage.files[MdbListScoresStorage.SERVER_TITLES] = "damaged"
        assertEquals(emptyMap(), open().known.value.kept)
    }

    @Test
    fun aTitleStillToBeWrittenDoesNotComeBackAfterAWipe() = runTest {
        val storage = MdbListTestScoresStorage()
        val id = ServerItemRef("c", "1").encode()
        val numbers = ServerTitleNumbers(storage, backgroundScope)
        numbers.keep(id, TrackingExternalIds(tmdb = 1))
        numbers.wipe()
        runCurrent()
        assertNull(numbers.known.value.of(id))
        assertEquals(emptyMap(), storage.files)
        // One that is played afterwards is kept, and goes with the next wipe.
        numbers.keep(id, TrackingExternalIds(tmdb = 1))
        runCurrent()
        assertEquals(setOf(MdbListScoresStorage.SERVER_TITLES), storage.files.keys)
        numbers.wipe()
        val reopened = ServerTitleNumbers(storage, backgroundScope)
        runCurrent()
        assertNull(reopened.known.value.of(id))
    }

    private fun play(id: String, type: String, season: Int? = null, episode: Int? = null) = WatchProgressRepository.upsertPlaybackProgress(
        session = WatchProgressPlaybackSession(
            profileId = ProfileRepository.activeProfileId, contentType = type, parentMetaId = id, parentMetaType = type,
            videoId = if (season == null) id else "$id:$season:$episode", title = "Title", seasonNumber = season, episodeNumber = episode,
        ),
        snapshot = PlayerPlaybackSnapshot(isLoading = false, durationMs = 6_000_000, positionMs = 1_200_000),
        syncRemote = false,
    )
}
