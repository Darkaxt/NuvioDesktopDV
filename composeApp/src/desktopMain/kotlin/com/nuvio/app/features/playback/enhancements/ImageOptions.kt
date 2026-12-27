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

    /** The features an mpv option of [of] belongs to. */
    val OWNERS = mapOf(
        "scale" to setOf(EnhancementFeature.EwaLanczos),
        "scale-antiring" to setOf(EnhancementFeature.AntiRinging),
        "deband" to setOf(EnhancementFeature.Debanding),
        "glsl-shaders" to setOf(EnhancementFeature.Fsrcnnx, EnhancementFeature.Sharpening),
    )

    private val SHADERS = listOf(EnhancementFeature.Fsrcnnx, EnhancementFeature.Sharpening)
}

/**
 * Sets the options in the player and remembers only what it accepted. A refused value is tried again a few
 * times ([retry] turns), then left until it changes or the user chooses again ([forget]).
 */
internal class AppliedOptions(private val set: (name: String, value: String) -> Int) {
    private class Refusal(val value: String, val attempts: Int)

    private val applied = mutableMapOf<String, String>()
    private val refusals = mutableMapOf<String, Refusal>()

    /** The options the player does not have as wanted. */
    val refused: Set<String> get() = refusals.keys.toSet()

    fun apply(wanted: Map<String, String>, retry: Boolean) = wanted.forEach { (name, value) ->
        if (applied[name] == value) {
            refusals -= name
            return@forEach
        }
        val before = refusals[name]?.takeIf { it.value == value }
        if (before != null && (!retry || before.attempts >= MAX_ATTEMPTS)) return@forEach
        if (set(name, value) >= 0) {
            applied[name] = value
            refusals -= name
        } else {
            refusals[name] = Refusal(value, (before?.attempts ?: 0) + 1)
        }
    }

    fun forget() = refusals.clear()

    /** A new player has none of them. */
    fun reset() {
        applied.clear()
        refusals.clear()
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
    }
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
