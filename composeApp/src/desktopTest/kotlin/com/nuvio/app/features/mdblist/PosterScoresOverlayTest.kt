package com.nuvio.app.features.mdblist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.nuvio.app.core.ui.AnimatedArtworkMode
import com.nuvio.app.core.ui.LocalPosterCardStyleUiState
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterCard
import com.nuvio.app.features.home.components.HomePosterPreviewCard
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.awt.Color as AwtColor

/** Our own score labels on the real poster card. */
class PosterScoresOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    @OptIn(DelicateCoilApi::class)
    @After
    fun forgetPictures() = SingletonImageLoader.reset()

    private class Source(
        override val sites: MutableStateFlow<List<String>?>,
        override val state: MutableStateFlow<MdbListScoresState>,
    ) : PosterScoresSource {
        val wants = AtomicInteger()
        override suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing {
            wants.incrementAndGet()
            awaitCancellation()
        }
    }

    private fun source(sites: List<String>?, vararg scores: Pair<Int, Map<String, Int>>) = Source(
        MutableStateFlow(sites),
        MutableStateFlow(MdbListScoresState(scores = scores.associate { (id, values) -> ref(id) to MdbListTitleScores(values, givenAtEpochMs = 1) })),
    )

    private fun ref(id: Int) = MdbListTitleRef("imdb", "movie", "tt$id")
    private fun film(id: Int, poster: String? = null) = MetaPreview(id = "tt$id", type = "movie", name = "T$id", poster = poster)

    @Composable
    private fun Cards(source: PosterScoresSource, widthDp: Int = 100, content: @Composable () -> Unit) {
        NuvioTheme {
            CompositionLocalProvider(
                LocalPosterScoresSource provides source,
                LocalPosterCardStyleUiState provides PosterCardStyleUiState(
                    widthDp = widthDp,
                    hoverPreviewEnabled = false,
                    animatedArtworkMode = AnimatedArtworkMode.Off,
                ),
                content = content,
            )
        }
    }

    private val isCard = SemanticsMatcher("poster card") {
        it.title() != null && SemanticsActions.OnClick in it.config
    }

    private fun SemanticsNode.title(): String? =
        config.getOrNull(SemanticsProperties.Text)?.map { it.text }?.firstOrNull { it.startsWith("T") }

    private fun SemanticsNode.scores(): String? = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    private fun cards(): Map<String, String?> =
        compose.onAllNodes(isCard).fetchSemanticsNodes().associate { it.title()!! to it.scores() }

    @Test
    fun siteAndScoreArePartOfThePostersDescription() {
        val source = source(listOf("imdb", "tmdb"), 1 to mapOf("tmdb" to 72, "imdb" to 81, "trakt" to 5))
        compose.setContent {
            Cards(source) {
                Row {
                    HomePosterCard(film(1), onClick = {})
                    HomePosterCard(film(2), onClick = {})
                    HomePosterCard(film(3), onClick = {}, listScore = ListScore(null, 64))
                }
            }
        }
        val cards = cards()
        assertEquals("IMDb 81%, TMDB 72%", cards["T1"])
        assertEquals(null, cards["T2"])
        assertEquals("This list 64%", cards["T3"])
    }

    @Test
    fun continueWatchingShowsTheScoresOfAServerTitleAlsoWhenItsNumberIsFoundLater() {
        val source = source(listOf("imdb"), 1 to mapOf("imdb" to 81), 2 to mapOf("imdb" to 72))
        val served = ServerItemRef("c", "overlay-test").encode()
        fun entry(id: String) = ContinueWatchingItem(
            parentMetaId = id, parentMetaType = "movie", videoId = id, title = id, subtitle = "", imageUrl = null,
            resumePositionMs = 0, durationMs = 0, progressFraction = 0f,
        )
        compose.setContent {
            Cards(source) {
                Row {
                    listOf("tt1", served).forEach { id -> Box(Modifier.size(130.dp, 195.dp)) { PosterScoresOverlay(entry(id), null) } }
                }
            }
        }
        fun labels() = compose.onAllNodes(SemanticsMatcher("scores") { it.scores() != null }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.scores() }
        assertEquals(listOf<String?>("IMDb 81%"), labels())
        try {
            compose.runOnIdle { ServerTitleNumbers.app.see(mapOf(served to TrackingExternalIds(imdb = "tt2"))) }
            compose.waitForIdle()
            assertEquals(listOf<String?>("IMDb 81%", "IMDb 72%"), labels())
        } finally {
            ServerTitleNumbers.app.wipe()
        }
    }

    @Test
    fun theHoverPreviewShowsTheStoredScoresAndAsksNothing() {
        val before = MdbListSettingsRepository.snapshot()
        MdbListSettingsRepository.setApiKey("made-up-key")
        MdbListSettingsRepository.setEnabled(true)
        try {
            val source = source(null, 1 to mapOf("imdb" to 81, "trakt" to 64))
            var id by mutableIntStateOf(1)
            compose.setContent {
                Cards(source) {
                    HomePosterPreviewCard(
                        item = film(id).copy(imdbRating = "7.7"), isWatched = false, isSaved = false, trailerEnabled = false,
                        trailerSoundEnabled = false, trailerStartSeconds = 0, trailerPlaybackSource = null, modifier = Modifier,
                        onClick = {}, onLongClick = {}, onWatchedClick = {}, onSaveClick = {},
                    )
                }
            }
            fun count(text: String) =
                compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size
            assertEquals(1, count("8.1"))
            assertEquals(1, count("64"))
            assertEquals(0, count("7.7"))
            // Without scores in the store the catalog's own number stays.
            compose.runOnIdle { id = 2 }
            compose.waitForIdle()
            assertEquals(1, count("IMDb 7.7"))
            assertEquals(0, count("8.1"))
            assertEquals(0, source.wants.get())
        } finally {
            MdbListSettingsRepository.setEnabled(before.enabled)
            MdbListSettingsRepository.setApiKey(before.apiKey)
        }
    }

    @Test
    fun aCardReusedForAnotherTitleShowsThatTitlesScoresAtOnce() {
        val source = source(listOf("trakt"), 1 to mapOf("trakt" to 11), 2 to mapOf("trakt" to 22))
        var id by mutableIntStateOf(1)
        compose.setContent { Cards(source) { HomePosterCard(film(id), onClick = {}) } }
        for ((next, expected) in listOf(1 to "Trakt 11%", 2 to "Trakt 22%", 3 to null, 1 to "Trakt 11%")) {
            compose.runOnIdle { id = next }
            assertEquals(expected, cards()["T$next"])
        }
    }

    @Test
    fun withoutOurOwnLabelsNothingIsDrawnOrAsked() {
        val source = source(null, 1 to mapOf("trakt" to 11))
        var poster by mutableStateOf<String?>(null)
        compose.setContent { Cards(source) { HomePosterCard(film(1, poster), onClick = {}, listScore = ListScore("trakt", 9)) } }
        compose.waitForIdle()
        Thread.sleep(200)
        assertEquals(0, source.wants.get())
        assertEquals(null, cards()["T1"])

        source.sites.value = listOf("trakt")
        compose.waitUntil(5_000) { source.wants.get() == 1 }
        assertEquals("Trakt 9%", cards()["T1"])
        // Recomposing asks nothing again, and a new session does.
        source.state.value = source.state.value.copy(
            lists = mapOf(MdbListScoresStore.FilterBar() to MdbListListState(isLoading = true, failed = emptySet())),
        )
        compose.waitForIdle()
        Thread.sleep(200)
        assertEquals(1, source.wants.get())
        source.state.value = source.state.value.copy(session = 1)
        compose.waitUntil(5_000) { source.wants.get() == 2 }

        // An add-on's poster that already has scores printed on it.
        compose.runOnIdle { poster = "none://aioratings.com/none.jpg" }
        compose.waitForIdle()
        val drawn = compose.onAllNodes(isScores).fetchSemanticsNodes()
        assertTrue(drawn.isEmpty())
    }

    private val isScores = SemanticsMatcher("scores") { node -> node.scores()?.contains('%') == true }

    /** Review focus 1: a fast run through 1,000 titles, films and series mixed, on cards the grid uses again. */
    @Test
    fun aThousandTitlesScrolledFastTakeFewQuestionsAndNoCardShowsAnotherTitlesScore() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val now = 1_700_000_000_000L
            val server = MdbListTestServer { now }
            server.score = { id -> 1 + id.removePrefix("tt").toInt() % 99 }
            val store = MdbListTestDevice(scope, server, { now }).store
            val wants = AtomicInteger()
            val source = object : PosterScoresSource {
                override val sites = MutableStateFlow<List<String>?>(listOf("trakt"))
                override val state = store.state
                override suspend fun show(visible: List<MdbListTitleRef>, loadedAround: List<MdbListTitleRef>): Nothing {
                    wants.incrementAndGet()
                    store.show(visible, loadedAround)
                }
            }
            val titles = (1..1_000).map { film(it).copy(type = if (it % 3 == 0) "series" else "movie") }
            val around = PosterScoresList.of(titles)
            compose.setContent {
                Cards(source) {
                    LazyVerticalGrid(GridCells.FixedSize(150.dp), Modifier.size(1000.dp, 700.dp).testTag("grid")) {
                        items(titles, key = { it.id }, contentType = { "poster" }) {
                            HomePosterCard(it, onClick = {}, scoresAround = around)
                        }
                    }
                }
            }
            fun check(allShown: Boolean) {
                val cards = cards()
                assertTrue(cards.size >= 12, "only ${cards.size} cards")
                cards.forEach { (title, shown) ->
                    val expected = "Trakt ${server.score(title.drop(1))}%"
                    assertTrue(shown == expected || (shown == null && !allShown), "$title shows $shown")
                }
            }
            for (index in 0 until 1_000 step 18) {
                compose.onNodeWithTag("grid").performScrollToIndex(index)
                compose.waitForIdle()
                check(allShown = false)
                Thread.sleep(25)
            }
            compose.waitUntil(timeoutMillis = 20_000) { store.scores.value.size == 1_000 || cards().values.all { it != null } }
            check(allShown = true)
            compose.onNodeWithTag("grid").performScrollToIndex(0)
            compose.waitUntil(timeoutMillis = 20_000) { cards().values.all { it != null } }
            check(allShown = true)

            val asked = server.questions.flatMap { question -> question.ids.map { question.kind to it } }
            println("1,000 titles: ${wants.get()} posters came up, ${server.questions.size} questions for ${asked.size} titles")
            assertEquals(asked.size, asked.toSet().size, "a title was asked twice")
            assertTrue(server.questions.size <= 10, "${server.questions.size} questions")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun labelsChangeNeitherTheCardNorThePictureAboveThem() {
        val poster = poster(light = true)
        val source = source(null, 1 to mapOf("imdb" to 81, "tmdb" to 72, "trakt" to 77))
        compose.setContent {
            Cards(source, widthDp = 129) {
                Row(Modifier.testTag("card")) { HomePosterCard(film(1, poster), onClick = {}) }
            }
        }
        val card = compose.onNodeWithTag("card")
        fun pixels() = card.captureToImage().toPixelMap()
        compose.waitUntil(10_000) { pixels()[90, 40].let { it.red > 0.8f && it.green > 0.6f } }
        val without = pixels()
        source.sites.value = listOf("imdb", "tmdb", "trakt")
        compose.waitForIdle()
        val with = pixels()
        assertEquals(without.width to without.height, with.width to with.height)
        val changed = (0 until with.height).filter { y -> (0 until with.width).any { x -> with[x, y] != without[x, y] } }
        assertTrue(changed.isNotEmpty(), "no labels")
        val pictureHeight = 181 / 0.675f
        assertTrue(changed.first() > pictureHeight - 32, "changed from ${changed.first()}")
        assertTrue(changed.last() < pictureHeight, "changed to ${changed.last()}")
    }

    /** Written to build/poster-scores for a look at them; the workflow keeps them. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun drawnPictures() {
        val folder = File("build/poster-scores").apply { mkdirs() }
        for (light in listOf(true, false)) for (density in listOf(1f, 2f)) {
            val poster = poster(light)
            runDesktopComposeUiTest((1560 * density).toInt(), (1200 * density).toInt()) {
                val source = source(
                    listOf("imdb", "tmdb", "trakt", "tomatoes", "metacritic", "letterboxd", "audience", "mal"),
                    1 to mapOf("imdb" to 81),
                    2 to mapOf("imdb" to 81, "tmdb" to 72),
                    3 to mapOf("imdb" to 81, "tmdb" to 72, "trakt" to 100),
                    4 to mapOf("tomatoes" to 93, "metacritic" to 64, "letterboxd" to 77),
                    5 to mapOf("audience" to 38, "mal" to 85, "tomatoes" to 41),
                )
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(density)) {
                        Column(
                            Modifier.fillMaxSize().background(Color(0xFF101216)).padding(12.dp).testTag("sheet"),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (width in listOf(69, 93, 129, 186)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Sheet(source, width, density, poster) }
                            }
                        }
                    }
                }
                val sheet = onNodeWithTag("sheet")
                waitUntil(timeoutMillis = 20_000) {
                    val pixels = sheet.captureToImage().toPixelMap()
                    pixels[(60 * density).toInt(), (60 * density).toInt()].red > (if (light) 0.8f else 0.09f)
                }
                Thread.sleep(500)
                waitForIdle()
                val name = "posters-${if (light) "light" else "dark"}-${(density * 100).toInt()}.png"
                ImageIO.write(sheet.captureToImage().toAwtImage(), "png", File(folder, name))
            }
        }
    }

    @Composable
    private fun Sheet(source: PosterScoresSource, widthDp: Int, density: Float, poster: String) {
        for ((id, fontScale, listScore) in listOf(
            Triple(1, 1f, null), Triple(2, 1f, null), Triple(3, 1f, null), Triple(4, 1f, null), Triple(5, 1f, null),
            Triple(2, 1f, ListScore(null, 64)), Triple(3, 1.5f, null), Triple(3, 2f, null),
        )) {
            // The widest cards would not all fit on one line.
            if (widthDp == 186 && (id == 1 || id == 5 || fontScale == 1.5f)) continue
            Cards(source, widthDp) {
                // Inside the theme, which sets a text size of its own.
                CompositionLocalProvider(LocalDensity provides Density(density, LocalDensity.current.fontScale * fontScale)) {
                    HomePosterCard(film(id, poster), listScore = listScore)
                }
            }
        }
    }

    /** A busy picture, so a label has to stand out from more than one plain colour. */
    @OptIn(DelicateCoilApi::class)
    private fun poster(light: Boolean): String {
        val image = BufferedImage(500, 740, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            paint = if (light) GradientPaint(0f, 0f, AwtColor(255, 246, 214), 500f, 740f, AwtColor(250, 250, 250))
            else GradientPaint(0f, 0f, AwtColor(44, 48, 60), 500f, 740f, AwtColor(6, 7, 10))
            fillRect(0, 0, 500, 740)
            for (index in 0 until 14) {
                val shade = if (light) 170 + index * 5 else 12 + index * 4
                color = AwtColor(shade, shade, (shade + 12).coerceAtMost(255))
                fillOval(30 + index * 37 % 420, 250 + index * 71 % 470, 120, 90)
            }
            dispose()
        }
        val picture = image.toComposeImageBitmap().asSkiaBitmap().asImage()
        val answer = object : Interceptor {
            override suspend fun intercept(chain: Interceptor.Chain) = SuccessResult(picture, chain.request, DataSource.MEMORY)
        }
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(PlatformContext.INSTANCE).components { add(answer) }.build(),
        )
        return "https://example.org/poster.png"
    }
}
