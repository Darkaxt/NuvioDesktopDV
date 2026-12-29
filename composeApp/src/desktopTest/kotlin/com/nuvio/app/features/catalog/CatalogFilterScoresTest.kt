package com.nuvio.app.features.catalog

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.mdblist.MdbListScoresStore
import com.nuvio.app.features.mdblist.MdbListServer
import com.nuvio.app.features.mdblist.MdbListTestDevice
import com.nuvio.app.features.mdblist.MdbListTestScoresServer
import com.nuvio.app.features.mdblist.MdbListTestServer
import com.nuvio.app.features.mdblist.failed
import com.nuvio.app.features.mdblist.isLoading
import com.nuvio.app.features.mdblist.mdbListRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import org.junit.Rule
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One list that stays on the screen while its sort is chosen, cleared and chosen again. */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogFilterScoresTest {
    @get:Rule
    val compose = createComposeRule()

    private val test = TestScope()
    private val server = MdbListTestScoresServer()
    private val device = MdbListTestDevice(
        test.backgroundScope, MdbListTestServer(::now), ::now, ownServerHttp = server,
        ownServer = MdbListServer.of("https://scores.example", "server-key"),
    )
    private val items = (1..3).map { MetaPreview(id = "tt$it", type = "movie", name = "Film $it") }
    private val titles = items.map { requireNotNull(it.mdbListRef()) }
    private var sortsByScore by mutableStateOf(true)
    private fun now() = 1_800_000_000_000L + test.currentTime

    @AfterTest
    fun tearDown() = test.cancel()

    @Test
    fun clearingTheSortEndsItsQuestionsAndTheNextSortStartsAnew() {
        server.entry = {
            if (it.endsWith("tt1")) MdbListTestScoresServer.without(it, "pending") else MdbListTestScoresServer.ok(it, 60)
        }
        compose.setContent {
            val state by device.store.state.collectAsState()
            val pending = if (sortsByScore) titles.filter { state.scores[it] == null } else emptyList()
            AskForCatalogScores(device.bar, items, pending, state, { true }, device::request, { device.showFilterBar(it) })
        }
        pass(MdbListScoresStore.JOIN_MS)
        assertEquals(listOf(1, 1, 1), asked())
        assertTrue(device.store.state.value.isLoading)

        compose.runOnIdle { sortsByScore = false }
        pass(120_000)
        assertEquals(listOf(1, 1, 1), asked())
        assertFalse(device.store.state.value.isLoading || device.store.state.value.failed)

        compose.runOnIdle { sortsByScore = true }
        pass(120_000)
        assertEquals(listOf(5, 1, 1), asked())
        assertTrue(device.store.state.value.failed)
    }

    @Test
    fun aGenreThatWasNotAskedAboutNeverShowsTheFailureOfAnother() {
        server.entry = {
            if (it.endsWith("tt1")) MdbListTestScoresServer.without(it, "pending") else MdbListTestScoresServer.ok(it, 60)
        }
        var genre by mutableStateOf("A")
        val failures = mutableSetOf<String>()
        compose.setContent {
            val state by device.store.state.collectAsState()
            val pending = titles.filter { (it.id == "tt1") == (genre == "A") && state.scores[it] == null }
            AskForCatalogScores(device.bar, items, pending, state, { true }, device::request, { device.showFilterBar(it) })
            if (pending.isNotEmpty() && state.lists[device.bar]?.hasFailed(pending) == true) failures += genre
        }
        pass(120_000)
        assertEquals(setOf("A"), failures)
        assertEquals(listOf(4, 0, 0), asked())

        failures.clear()
        compose.runOnIdle { genre = "B" }
        pass(5_000)
        assertEquals(emptySet(), failures)
        assertEquals(listOf(4, 1, 1), asked())

        compose.runOnIdle { genre = "A" }
        pass(120_000)
        assertEquals(setOf("A"), failures)
        assertEquals(listOf(4, 1, 1), asked())

        compose.runOnIdle { device.store.retry(device.bar) }
        pass(120_000)
        assertEquals(listOf(8, 1, 1), asked())
    }

    private fun asked() = (1..3).map { id -> server.questions.count { "imdb:movie:tt$id" in it.titles } }

    /** Both clocks: that of the store, and the frames of the list, which reacts to it. */
    private fun pass(ms: Long) {
        compose.waitForIdle()
        test.runCurrent()
        var left = ms
        while (left > 0) {
            val step = minOf(left, 500)
            test.advanceTimeBy(step)
            test.runCurrent()
            compose.waitForIdle()
            left -= step
        }
        test.runCurrent()
        compose.waitForIdle()
    }
}
