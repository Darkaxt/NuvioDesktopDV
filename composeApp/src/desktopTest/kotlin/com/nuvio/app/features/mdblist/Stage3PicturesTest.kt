package com.nuvio.app.features.mdblist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.components.DesktopDetailHero
import com.nuvio.app.features.details.components.DetailActions
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterPreviewCard
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.mdbListServerSettings
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.details_actions_menu_label
import nuvio.composeapp.generated.resources.settings_scores_server_address
import nuvio.composeapp.generated.resources.settings_scores_server_address_invalid
import nuvio.composeapp.generated.resources.settings_scores_server_check
import nuvio.composeapp.generated.resources.settings_scores_server_connected
import nuvio.composeapp.generated.resources.settings_scores_server_wrong_key
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/** Pictures of the scores server's settings and the title buttons, in build/poster-scores; the workflow keeps them. */
@OptIn(ExperimentalTestApi::class)
class Stage3PicturesTest {
    private val folder = File("build/poster-scores").apply { mkdirs() }
    private val states = listOf(false to false, true to false, false to true, true to true)

    @BeforeTest
    @AfterTest
    fun noServer() {
        MdbListServerStorage.removeProfile(ProfileRepository.activeProfileId)
        MdbListSettingsRepository.onProfileChanged()
    }

    private fun text(resource: StringResource) = runBlocking { getString(resource) }

    private fun ComposeUiTest.write(name: String) {
        waitForIdle()
        ImageIO.write(onNodeWithTag("picture").captureToImage().toAwtImage(), "png", File(folder, "stage3-$name.png"))
    }

    @Composable
    private fun Picture(content: @Composable () -> Unit) = NuvioTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).testTag("picture").padding(24.dp)) { content() }
    }

    private fun name(isSaved: Boolean, isWatched: Boolean) =
        "${if (isSaved) "saved" else "not-saved"}-${if (isWatched) "watched" else "not-watched"}"

    private fun settings(answer: MdbListServerCheck, steps: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(1000, 560) {
        setContent {
            Picture {
                val settings = MdbListSettingsRepository.uiState.collectAsState().value
                LazyColumn(Modifier.fillMaxSize()) {
                    mdbListServerSettings(isTablet = true, settings = settings, check = { answer })
                }
            }
        }
        steps()
    }

    @Test
    fun scoresServerSettings() {
        settings(MdbListServerCheck.CONNECTED) { write("settings-empty") }
        MdbListSettingsRepository.setServer("https://scores.example", "made-up-key")
        settings(MdbListServerCheck.CONNECTED) {
            onNodeWithText(text(Res.string.settings_scores_server_check)).performClick()
            onNodeWithText(text(Res.string.settings_scores_server_connected)).assertExists()
            write("settings-connected")
        }
        settings(MdbListServerCheck.WRONG_KEY) {
            onNodeWithText(text(Res.string.settings_scores_server_check)).performClick()
            onNodeWithText(text(Res.string.settings_scores_server_wrong_key)).assertExists()
            write("settings-error-wrong-key")
            onNode(hasText(text(Res.string.settings_scores_server_address)) and hasSetTextAction())
                .performTextReplacement("http://scores.example")
            onNodeWithText(text(Res.string.settings_scores_server_address_invalid)).assertExists()
            write("settings-error-address")
        }
    }

    @Test
    fun titleButtonsInTheNormalLayout() = runDesktopComposeUiTest(620, 520) {
        setContent {
            Picture {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((isSaved, isWatched) in states) {
                        Caption(isSaved, isWatched)
                        DetailActions(
                            playLabel = "Play", playEnabled = true, isSaved = isSaved, isWatched = isWatched, isTablet = true,
                            shuffleEnabled = false, onPlayClick = {}, onPlayLongClick = null, onShuffleClick = {},
                            onWatchedClick = {}, onSaveClick = {}, onSaveLongClick = null,
                        )
                    }
                }
            }
        }
        openMenus()
        write("title-normal-layout")
    }

    @Test
    fun titleButtonsInTheWideLayout() {
        for ((isSaved, isWatched) in states) runDesktopComposeUiTest(1600, 760) {
            setContent {
                Picture {
                    DesktopDetailHero(
                        meta = MetaDetails(
                            "local", "movie", "An Invented Film", description = "A made-up title for this picture.",
                            releaseInfo = "2020", ageRating = "PG", runtime = "120 min", genres = listOf("Drama", "Mystery"),
                        ),
                        showOverallRatings = false, isMdbListActive = false, ratingOrder = emptyList(),
                        playButtonLabel = "Play", isPrimaryPlayEnabled = true, isSaved = isSaved, isWatched = isWatched,
                        onHeightChanged = {}, heroTrailerSourceUrl = null, heroTrailerReady = false, heroTrailerMuted = true,
                        onHeroTrailerMuteToggle = {}, onPlayClick = {}, onPlayLongClick = null, onShuffleClick = {},
                        shuffleEnabled = false, onWatchedClick = {}, onSaveClick = {}, onSaveLongClick = null,
                    )
                }
            }
            openMenus()
            write("title-wide-layout-${name(isSaved, isWatched)}")
        }
    }

    @Test
    fun hoverPreview() = runDesktopComposeUiTest(1000, 1000) {
        val film = MetaPreview(
            "local", "movie", "An Invented Film", description = "A made-up title for this picture.",
            releaseInfo = "2020", genres = listOf("Drama", "Mystery"),
        )
        setContent {
            Picture {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    for (row in states.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        for ((isSaved, isWatched) in row) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Caption(isSaved, isWatched)
                            HomePosterPreviewCard(
                                item = film, isWatched = isWatched, isSaved = isSaved, trailerEnabled = false,
                                trailerSoundEnabled = false, trailerStartSeconds = 0, trailerPlaybackSource = null,
                                modifier = Modifier, onClick = {}, onLongClick = null, onWatchedClick = {}, onSaveClick = {},
                            )
                        }
                    }
                }
            }
        }
        write("hover-preview")
    }

    @Composable
    private fun Caption(isSaved: Boolean, isWatched: Boolean) =
        Text(name(isSaved, isWatched).replace("not-", "not ").replace("-", ", "), color = MaterialTheme.colorScheme.onBackground)

    /** The buttons for saving and watching are behind the menu button. */
    private fun ComposeUiTest.openMenus() {
        val menus = onAllNodesWithContentDescription(text(Res.string.details_actions_menu_label))
        for (index in menus.fetchSemanticsNodes().indices) menus[index].performClick()
    }
}
