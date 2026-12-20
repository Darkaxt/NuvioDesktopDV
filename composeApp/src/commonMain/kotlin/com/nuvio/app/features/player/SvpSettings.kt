package com.nuvio.app.features.player

/** Global SVP interpolation switch (spec P5). Windows-only; machine-local and never cloud-synced. */
enum class SvpMode(val storageValue: String) {
    Off("off"),
    Automatic("automatic");

    companion object {
        fun fromStorage(value: String?): SvpMode =
            entries.firstOrNull { it.storageValue == value } ?: Off
    }
}

/**
 * Which filter interpolates when motion interpolation runs (spec P5). Machine-local like [SvpMode].
 * SVP uses the installed SVP 4; fruc_vulkan is FFmpeg's filter on NVIDIA's optical-flow hardware,
 * built into the player (RTX 30 or newer with a driver exposing VK_NV_optical_flow).
 */
enum class InterpolationBackend(val storageValue: String, val label: String) {
    Svp("svp", "SVP 4"),
    FrucVulkan("fruc_vulkan", "NVIDIA optical flow (fruc_vulkan)");

    companion object {
        val Default: InterpolationBackend = Svp

        fun fromStorage(value: String?): InterpolationBackend =
            entries.firstOrNull { it.storageValue == value } ?: Default
    }
}

/** Installed SVP summary for the settings screen; null where SVP is not supported. */
internal expect fun platformSvpInstallationSummary(): String?

/** Forgets the frame-rate limits interpolation and AnimeJaNai learned on this PC; null where unsupported. */
internal expect fun platformForgetLearnedLimits(): (() -> Unit)?
