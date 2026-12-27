package com.nuvio.app.features.playback.enhancements

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One reading of the player's counters while it plays steadily. */
internal data class PerformanceSample(
    val atMillis: Long,
    val dropped: Long,
    val late: Long,
    val outputFps: Double,
    val gpuMillis: Double?,
)

internal data class PerformanceReport(
    val seconds: Int,
    val dropped: Long,
    val late: Long,
    val outputFps: Double,
    val gpuMillis: Double?,
    val lostShare: Double,
) {
    val budgetMillis: Double get() = 1000.0 / outputFps
}

/**
 * Notices what makes older counters useless: another combination or picture size, and a jump in the video
 * between two readings. Counters from before belong to another load.
 */
internal class LoadWatch {
    private var load: Any? = null
    private var position = Double.NaN
    private var atMillis = 0L

    /** True when [current] is another load than before. */
    fun changed(current: Any): Boolean = (load != current).also { load = current }

    /** True when the video is not where playing since the last reading would have brought it. */
    fun jumped(seconds: Double?, speed: Double, now: Long): Boolean {
        val expected = position + (now - atMillis) / 1000.0 * speed
        position = seconds ?: Double.NaN
        atMillis = now
        return seconds != null && !(kotlin.math.abs(seconds - expected) <= JUMP_SECONDS)
    }

    fun forget() {
        load = null
    }

    private companion object {
        const val JUMP_SECONDS = 1.0
    }
}

/** Counters over the last [WINDOW_MILLIS]; pauses, seeks and stream changes start it again. */
internal class PerformanceWindow {
    private val samples = ArrayDeque<PerformanceSample>()

    fun reset() = samples.clear()

    fun add(sample: PerformanceSample): PerformanceReport? {
        val last = samples.lastOrNull()
        // Counters restart with the output, and a changed frame rate is a different load.
        if (last != null && (sample.dropped < last.dropped || sample.late < last.late || differs(sample.outputFps, last.outputFps))) reset()
        samples.addLast(sample)
        while (sample.atMillis - samples.first().atMillis > WINDOW_MILLIS) samples.removeFirst()
        val first = samples.first()
        val elapsed = sample.atMillis - first.atMillis
        if (elapsed < MIN_REPORT_MILLIS || sample.outputFps <= 0) return null
        val dropped = sample.dropped - first.dropped
        val late = sample.late - first.late
        val expected = sample.outputFps * elapsed / 1000.0
        return PerformanceReport(
            seconds = (elapsed / 1000).toInt(),
            dropped = dropped,
            late = late,
            outputFps = sample.outputFps,
            gpuMillis = samples.mapNotNull { it.gpuMillis }.takeIf { it.isNotEmpty() }?.average(),
            lostShare = maxOf(dropped, late) / expected,
        )
    }

    /**
     * True when frames were lost for a whole window and drawing the picture took most of the time per frame.
     * Drawing time alone proves nothing: a graphics card with little to do lowers its clock and takes longer.
     */
    fun drawingIsTooSlow(report: PerformanceReport): Boolean {
        val gpu = report.gpuMillis ?: return false
        return report.seconds >= JUDGE_SECONDS && report.lostShare >= LOST_SHARE && gpu >= report.budgetMillis * GPU_SHARE
    }

    /** A whole window without that problem: an earlier warning no longer describes this playback. */
    fun isFine(report: PerformanceReport): Boolean = report.seconds >= JUDGE_SECONDS && !drawingIsTooSlow(report)

    /** No frame lost for a whole window, and drawing took at most a third of the time per frame. */
    fun hasRoom(report: PerformanceReport): Boolean {
        val gpu = report.gpuMillis ?: return false
        return report.seconds >= JUDGE_SECONDS && report.dropped + report.late == 0L && gpu <= report.budgetMillis * ROOM_SHARE
    }

    private fun differs(a: Double, b: Double): Boolean = kotlin.math.abs(a - b) > b * 0.1

    companion object {
        const val WINDOW_MILLIS = 10_000L
        private const val MIN_REPORT_MILLIS = 2_000L
        private const val JUDGE_SECONDS = 9
        private const val LOST_SHARE = 0.05
        private const val GPU_SHARE = 0.6
        private const val ROOM_SHARE = 0.33

        /** Graphics time of a new frame from mpv's `vo-passes`, in milliseconds. */
        fun gpuMillis(voPasses: String): Double? = runCatching {
            val passes = Json.parseToJsonElement(voPasses).jsonObject["fresh"]!!.jsonArray
            passes.sumOf { it.jsonObject["avg"]!!.jsonPrimitive.long } / 1_000_000.0
        }.getOrNull()?.takeIf { it > 0 }
    }
}
