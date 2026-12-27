package com.nuvio.app.features.playback.enhancements

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class EnhancementRow(
    val feature: EnhancementFeature,
    val choice: EnhancementChoice,
    val running: Boolean,
    val recommended: Boolean,
    /** What it does now, or why it does not run. */
    val detail: String = "",
    val warning: String = "",
)

/** Frames lost in the last [seconds] and the graphics time per frame against the time available. */
data class EnhancementPerformance(
    val seconds: Int,
    val dropped: Long,
    val late: Long,
    val gpuMillis: Double?,
    val budgetMillis: Double,
)

/** An output rate this video and display allow: the refresh rate divided by [divisor]. */
data class EnhancementTargetRate(val divisor: Int, val label: String)

data class EnhancementMenu(
    val picture: String = "",
    val performance: EnhancementPerformance? = null,
    val showingOriginal: Boolean = false,
    val rows: List<EnhancementRow> = emptyList(),
    /** Empty when this video cannot be interpolated. */
    val targetRates: List<EnhancementTargetRate> = emptyList(),
    val targetDivisor: Int = 0,
)

/** The attached player's side of the menu. */
interface EnhancementMenuController {
    /** Null until a video plays; kept up to date only while the menu is open. */
    val menu: StateFlow<EnhancementMenu?>
    fun choose(feature: EnhancementFeature, choice: EnhancementChoice)
    /** 0 is Auto. */
    fun chooseTargetRate(divisor: Int)
    fun showOriginal(show: Boolean)
    fun setMenuOpen(open: Boolean)
}

object ActiveEnhancementMenu {
    val controller = MutableStateFlow<EnhancementMenuController?>(null)
}

/** The user's choices, shared by the player's menu and Settings; kept on this computer. */
interface EnhancementChoiceStore {
    val choices: StateFlow<EnhancementChoices>
    fun choose(feature: EnhancementFeature, choice: EnhancementChoice)
    fun chooseTargetRate(divisor: Int)
}

/** Null where the enhancements do not exist (everything but Windows). */
internal expect fun platformEnhancementChoices(): EnhancementChoiceStore?
