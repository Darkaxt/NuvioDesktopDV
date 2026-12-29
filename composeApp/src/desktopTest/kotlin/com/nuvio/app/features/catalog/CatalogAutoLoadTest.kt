package com.nuvio.app.features.catalog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A 100-page list of 20 titles each, shown 5 by 5 in a real grid. Scores rise towards the end. */
class CatalogAutoLoadTest {
    @get:Rule
    val compose = createComposeRule()

    private var uiState by mutableStateOf(page(CatalogUiState()))
    private var filter by mutableStateOf(CatalogFilter())
    private lateinit var grid: LazyGridState
    private lateinit var autoLoad: CatalogAutoLoad
    private lateinit var shown: List<MetaPreview>

    @Test
    fun anUnfilteredListLoadsOnlyWhatTheScreenNeeds() {
        show()
        assertEquals(40, uiState.items.size)
        assertFalse(autoLoad.isPaused)
    }

    @Test
    fun aFilterFillsTheScreenAndOneWithoutMatchesPauses() {
        show()
        filter = CatalogFilter(genre = "Rare")
        compose.waitForIdle()
        assertTrue(shown.size >= 25, "shown ${shown.size}")
        assertTrue(uiState.items.size in 250..400, "checked ${uiState.items.size}")

        filter = CatalogFilter(genre = "None")
        compose.waitForIdle()
        val checked = uiState.items.size
        assertTrue(autoLoad.isPaused)

        compose.runOnIdle { autoLoad.resume() }
        compose.waitForIdle()
        assertTrue(autoLoad.isPaused)
        assertEquals(checked + CATALOG_AUTO_LOAD_BUDGET, uiState.items.size)
    }

    @Test
    fun sortingKeepsTheTopInViewUntilTheUserScrolls() {
        show()
        filter = CatalogFilter(sort = CatalogSort.NEWEST)
        compose.waitForIdle()
        assertTrue(autoLoad.isPaused)
        assertEquals(0, grid.firstVisibleItemIndex)
        assertEquals(uiState.items.last().releaseInfo, shown.first().releaseInfo)

        compose.onNodeWithTag("grid").performMouseInput { scroll(300f) }
        compose.waitForIdle()
        assertTrue(grid.firstVisibleItemIndex > 0)
        val top = shown[grid.firstVisibleItemIndex]
        compose.runOnIdle { autoLoad.resume() }
        compose.waitForIdle()
        assertEquals(top, shown[grid.firstVisibleItemIndex])
    }

    /** The scrollbar and the controller stick move the grid at once, without an observable scroll. */
    @Test
    fun anInstantScrollKeepsItsPlaceAndLiftsThePauseAtTheEnd() {
        show()
        filter = CatalogFilter(sort = CatalogSort.NEWEST)
        compose.waitForIdle()
        val checked = uiState.items.size
        compose.runOnIdle { runBlocking { grid.scrollToItem(100) } }
        compose.waitForIdle()
        assertTrue(autoLoad.isPaused)
        assertEquals(checked, uiState.items.size)

        val end = shown[shown.size - 25]
        compose.runOnIdle { runBlocking { grid.scrollToItem(shown.lastIndex) } }
        compose.waitForIdle()
        assertEquals(checked + CATALOG_AUTO_LOAD_BUDGET, uiState.items.size)
        assertTrue(autoLoad.isPaused)
        assertEquals(end, shown[grid.firstVisibleItemIndex])
    }

    @Test
    fun changingTheFilterReturnsToTheTop() {
        show()
        compose.onNodeWithTag("grid").performScrollToIndex(30)
        compose.waitForIdle()
        assertTrue(grid.firstVisibleItemIndex > 0)
        filter = CatalogFilter(hideWatched = true)
        compose.waitForIdle()
        assertEquals(0, grid.firstVisibleItemIndex)
        filter = CatalogFilter()
        compose.waitForIdle()
        assertEquals(0, grid.firstVisibleItemIndex)
    }

    private fun show() {
        compose.setContent {
            grid = rememberLazyGridState()
            val result = applyCatalogFilter(uiState.items, filter)
            shown = result.items
            autoLoad = rememberCatalogAutoLoad(
                gridState = grid,
                uiState = uiState,
                filterState = CatalogFilterState(
                    filter = filter,
                    target = TARGET,
                    result = result,
                    filtersLocally = filter.isActive,
                    genres = emptyList(),
                    genreRequired = false,
                    selectedGenre = null,
                    scoreSources = listOf(CATALOG_SCORE_SOURCE_LIST),
                    isLoadingFacts = false,
                    factsFailed = false,
                    onRetryFacts = {},
                    listScores = emptyMap(),
                    onChange = {},
                ),
                threshold = 15,
                loadMore = { uiState = page(uiState) },
            )
            LazyVerticalGrid(GridCells.Fixed(5), Modifier.size(500.dp).testTag("grid"), grid) {
                items(result.items, key = { it.stableKey() }) { Box(Modifier.height(100.dp)) }
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        val TARGET = CatalogTarget.Addon("https://example.org/manifest.json", "series", "test")

        fun page(state: CatalogUiState): CatalogUiState {
            val first = state.items.size
            val items = state.items + (first until first + 20).map {
                MetaPreview(
                    id = "tt$it",
                    type = "series",
                    name = "Title $it",
                    releaseInfo = "${1900 + it / 20}",
                    genres = if (it % 10 == 0) listOf("Rare") else emptyList(),
                )
            }
            return CatalogUiState(items = items, nextSkip = items.size.takeIf { it < 2_000 })
        }
    }
}
