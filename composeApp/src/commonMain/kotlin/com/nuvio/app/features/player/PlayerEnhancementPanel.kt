package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.playback.classification.AnimationToggleSurface
import com.nuvio.app.features.playback.classification.rememberAnimationToggle
import com.nuvio.app.features.playback.classification.toTitleFacts
import com.nuvio.app.features.playback.enhancements.ActiveEnhancementMenu
import com.nuvio.app.features.playback.enhancements.EnhancementChoice
import com.nuvio.app.features.playback.enhancements.EnhancementChoices
import com.nuvio.app.features.playback.enhancements.EnhancementFeature
import com.nuvio.app.features.playback.enhancements.EnhancementGroup
import com.nuvio.app.features.playback.enhancements.EnhancementMenu
import com.nuvio.app.features.playback.enhancements.EnhancementPerformance
import com.nuvio.app.features.playback.enhancements.platformEnhancementChoices
import kotlinx.serialization.Serializable
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.animation_toggle_explicit_desc
import nuvio.composeapp.generated.resources.animation_toggle_suggested_desc
import nuvio.composeapp.generated.resources.animation_toggle_title
import nuvio.composeapp.generated.resources.enhancement_choice_auto
import nuvio.composeapp.generated.resources.enhancement_choice_off
import nuvio.composeapp.generated.resources.enhancement_choice_on
import nuvio.composeapp.generated.resources.enhancement_group_image
import nuvio.composeapp.generated.resources.enhancement_group_motion
import nuvio.composeapp.generated.resources.enhancement_group_upscaling
import nuvio.composeapp.generated.resources.enhancement_performance
import nuvio.composeapp.generated.resources.enhancement_performance_gpu
import nuvio.composeapp.generated.resources.enhancement_performance_waiting
import nuvio.composeapp.generated.resources.enhancement_recommended
import nuvio.composeapp.generated.resources.enhancement_show_original
import nuvio.composeapp.generated.resources.enhancement_target_rate
import nuvio.composeapp.generated.resources.player_enhancements_title
import org.jetbrains.compose.resources.stringResource

/** The Enhancements menu as the native controls layer draws it; it sits above the video surface on Windows. */
@Serializable
data class PlayerControlEnhancementState(
    val visible: Boolean = false,
    val panelTitle: String = "",
    val picture: String = "",
    val performance: String = "",
    val recommendedLabel: String = "",
    /** Auto, Off and On, in the order they are drawn. */
    val choiceLabels: List<String> = emptyList(),
    val originalLabel: String = "",
    val groups: List<PlayerControlEnhancementGroup> = emptyList(),
    val animationAvailable: Boolean = false,
    val animationLabel: String = "",
    val animationDescription: String = "",
    val animationChecked: Boolean = false,
    val animationError: String = "",
)

@Serializable
data class PlayerControlEnhancementGroup(val title: String, val rows: List<PlayerControlEnhancementRow>)

@Serializable
data class PlayerControlEnhancementRow(
    val id: String,
    val label: String,
    /** Index into [PlayerControlEnhancementState.choiceLabels]. */
    val choice: Int,
    val running: Boolean,
    val recommended: Boolean,
    val detail: String,
    val warning: String,
    /** Its own labels instead of [PlayerControlEnhancementState.choiceLabels]. */
    val options: List<String> = emptyList(),
)

/** The choices in drawing order; events carry the index. */
private val drawnChoices = listOf(EnhancementChoice.Auto, EnhancementChoice.Off, EnhancementChoice.On)

/** True where the player has the Enhancements menu (Windows). */
internal val enhancementPanelSupported: Boolean
    get() = platformEnhancementChoices() != null

internal class PlayerEnhancementControls(
    val state: PlayerControlEnhancementState,
    val toggleAnimation: (() -> Unit)?,
)

/**
 * `enhancement:<feature id>` with the drawn choice's index, or `enhancementOriginal` with 1 while the
 * button is held. False for every other event.
 */
internal fun handleEnhancementEvent(type: String, value: Double): Boolean {
    val controller = ActiveEnhancementMenu.controller.value
    if (type == "enhancementOriginal") {
        controller?.showOriginal(value >= 0.5)
        return true
    }
    val id = type.removePrefix("enhancement:").takeIf { it != type } ?: return false
    if (id == EnhancementChoices.TARGET_RATE_ID) {
        controller?.chooseTargetRate(controller.menu.value?.targetRates?.getOrNull(value.toInt() - 1)?.divisor ?: 0)
        return true
    }
    val feature = EnhancementFeature.ofId(id)
    val choice = drawnChoices.getOrNull(value.toInt())
    if (feature != null && choice != null) controller?.choose(feature, choice)
    return true
}

@Composable
internal fun rememberPlayerEnhancementControls(
    visible: Boolean,
    parentMetaId: String,
    parentMetaType: String,
    title: String,
    meta: MetaDetails?,
): PlayerEnhancementControls {
    val facts = remember(meta, parentMetaId) { meta?.takeIf { it.id == parentMetaId }?.toTitleFacts() }
    val toggle = rememberAnimationToggle(
        metaId = parentMetaId,
        metaType = parentMetaType,
        displayTitle = meta?.takeIf { it.id == parentMetaId }?.name ?: title,
        facts = facts,
        surface = AnimationToggleSurface.Player,
    )
    val controller by ActiveEnhancementMenu.controller.collectAsState()
    val menu = controller?.menu?.collectAsState()?.value
    DisposableEffect(controller, visible) {
        val opened = controller
        opened?.setMenuOpen(visible)
        onDispose { opened?.setMenuOpen(false) }
    }
    if (!visible) {
        return PlayerEnhancementControls(PlayerControlEnhancementState(), toggle?.let { binding -> { binding.set(!binding.enabled) } })
    }
    val state = PlayerControlEnhancementState(
        visible = true,
        panelTitle = stringResource(Res.string.player_enhancements_title),
        picture = menu?.picture.orEmpty(),
        performance = menu?.performance?.text() ?: stringResource(Res.string.enhancement_performance_waiting),
        recommendedLabel = stringResource(Res.string.enhancement_recommended),
        choiceLabels = drawnChoices.map { it.label() },
        originalLabel = stringResource(Res.string.enhancement_show_original),
        groups = menu?.groups().orEmpty(),
        animationAvailable = toggle != null,
        animationLabel = stringResource(Res.string.animation_toggle_title),
        animationDescription = when {
            toggle == null -> ""
            toggle.isExplicit -> stringResource(Res.string.animation_toggle_explicit_desc)
            else -> stringResource(Res.string.animation_toggle_suggested_desc)
        },
        animationChecked = toggle?.enabled == true,
        animationError = toggle?.state?.error.orEmpty(),
    )
    return PlayerEnhancementControls(state, toggle?.let { binding -> { binding.set(!binding.enabled) } })
}

@Composable
private fun EnhancementMenu.groups(): List<PlayerControlEnhancementGroup> = EnhancementGroup.entries.map { group ->
    PlayerControlEnhancementGroup(
        title = group.label(),
        rows = rows.filter { it.feature.group == group }.map { row ->
            PlayerControlEnhancementRow(
                id = row.feature.id,
                label = row.feature.label,
                choice = drawnChoices.indexOf(row.choice),
                running = row.running,
                recommended = row.recommended,
                detail = row.detail,
                warning = row.warning,
            )
        } + if (group == EnhancementGroup.Motion && targetRates.isNotEmpty()) listOf(targetRateRow()) else emptyList(),
    )
}

@Composable
private fun EnhancementMenu.targetRateRow() = PlayerControlEnhancementRow(
    id = EnhancementChoices.TARGET_RATE_ID,
    label = stringResource(Res.string.enhancement_target_rate),
    choice = targetRates.indexOfFirst { it.divisor == targetDivisor } + 1,
    running = false,
    recommended = false,
    detail = "",
    warning = "",
    options = listOf(EnhancementChoice.Auto.label()) + targetRates.map { it.label },
)

@Composable
internal fun EnhancementGroup.label(): String = stringResource(
    when (this) {
        EnhancementGroup.Motion -> Res.string.enhancement_group_motion
        EnhancementGroup.Upscaling -> Res.string.enhancement_group_upscaling
        EnhancementGroup.Image -> Res.string.enhancement_group_image
    },
)

@Composable
internal fun EnhancementChoice.label(): String = stringResource(
    when (this) {
        EnhancementChoice.Auto -> Res.string.enhancement_choice_auto
        EnhancementChoice.On -> Res.string.enhancement_choice_on
        EnhancementChoice.Off -> Res.string.enhancement_choice_off
    },
)

@Composable
private fun EnhancementPerformance.text(): String {
    val frames = stringResource(Res.string.enhancement_performance, seconds, dropped.toString(), late.toString())
    val gpu = gpuMillis ?: return frames
    return "$frames · " + stringResource(Res.string.enhancement_performance_gpu, oneDecimal(gpu), oneDecimal(budgetMillis))
}

private fun oneDecimal(value: Double): String {
    val tenths = kotlin.math.round(value * 10).toLong()
    return "${tenths / 10}.${tenths % 10}"
}
