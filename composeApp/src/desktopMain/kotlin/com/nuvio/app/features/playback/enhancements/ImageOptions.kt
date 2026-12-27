package com.nuvio.app.features.playback.enhancements

import com.nuvio.app.core.storage.DesktopCache
import java.nio.file.Path

/** mpv's own values, read from a fresh player before anything is changed. */
internal data class BaseImageOptions(val scale: String, val deband: String) {
    /** The integrated-graphics profile of the native player (`profile=fast`). */
    val fastProfile: Boolean get() = scale == "bilinear"
}

/** The live mpv options of the image features. They run after the video filters, so also after SVP. */
internal object ImageOptions {
    private const val SHARP_SCALER = "ewa_lanczossharp"
    const val ANTI_RINGING = "0.6"

    /** [original] shows the picture as mpv draws it without any of them (spec E9). */
    fun of(
        running: Set<EnhancementFeature>,
        base: BaseImageOptions,
        shader: (EnhancementFeature) -> String,
        original: Boolean = false,
    ): Map<String, String> {
        val active = if (original) emptySet() else running
        val sharpScaler = EnhancementFeature.EwaLanczos in active || EnhancementFeature.Fsrcnnx in active
        return linkedMapOf(
            "scale" to if (sharpScaler) SHARP_SCALER else base.scale,
            "scale-antiring" to if (EnhancementFeature.AntiRinging in active) ANTI_RINGING else "0",
            "deband" to if (EnhancementFeature.Debanding in active) "yes" else "no",
            "glsl-shaders" to SHADERS.filter { it in active }.joinToString(";", transform = shader),
        )
    }

    private val SHADERS = listOf(EnhancementFeature.Fsrcnnx, EnhancementFeature.Sharpening)
}

/**
 * The shaders, extracted from the app's resources once per version.
 * FSRCNNX x2 8-0-4-1 by igv (https://github.com/igv/FSRCNN-TensorFlow, release 1.1, LGPL-3.0).
 * The sharpening shader follows AMD FidelityFX CAS (https://gpuopen.com/fidelityfx-cas/, MIT).
 */
internal object EnhancementShaders {
    private val files = mapOf(
        EnhancementFeature.Fsrcnnx to "FSRCNNX_x2_8-0-4-1.glsl",
        EnhancementFeature.Sharpening to "nuvio-sharpen.glsl",
    )

    private val directory: Path by lazy {
        DesktopCache.installVersionedFiles(
            "player-shaders",
            files.values.associateWithTo(linkedMapOf()) { name ->
                requireNotNull(javaClass.getResourceAsStream("/player-ui/shaders/$name")) { "Missing shader $name" }.use { it.readBytes() }
            },
        )
    }

    fun path(feature: EnhancementFeature): String = directory.resolve(files.getValue(feature)).toString().replace('\\', '/')
}
