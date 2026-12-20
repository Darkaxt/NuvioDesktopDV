package com.nuvio.app.core.window

import com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * Whether the host can be showing the player's picture right now: the main window is visible and not
 * minimised, or the picture is in its own picture-in-picture window, and the Windows session is not locked. Playback budgets are judged only while this holds;
 * it reacts at once, unlike mpv's vsync estimate (a mean over its last 1000 vsyncs).
 */
internal object DesktopPresentation {
    /** Maintained by the main window (visibility and minimised state). */
    @Volatile var windowShown: Boolean = true

    fun hostPresenting(): Boolean = (windowShown || DesktopPlayerPictureInPicture.isEnabled) && !sessionLocked()

    private interface User32 : Library {
        fun OpenInputDesktop(flags: Int, inherit: Boolean, access: Int): Pointer?
        fun SwitchDesktop(desktop: Pointer): Boolean
        fun CloseDesktop(desktop: Pointer): Boolean
    }

    private const val DESKTOP_SWITCHDESKTOP = 0x0100

    private val user32: User32? by lazy {
        if (!System.getProperty("os.name").orEmpty().lowercase().contains("win")) null
        else runCatching { Native.load("user32", User32::class.java) }.getOrNull()
    }

    /** The input desktop cannot be switched to while the lock screen (Winlogon desktop) owns input. */
    private fun sessionLocked(): Boolean {
        val api = user32 ?: return false
        return runCatching {
            val desktop = api.OpenInputDesktop(0, false, DESKTOP_SWITCHDESKTOP) ?: return@runCatching true
            try {
                !api.SwitchDesktop(desktop)
            } finally {
                api.CloseDesktop(desktop)
            }
        }.getOrDefault(false)
    }
}
