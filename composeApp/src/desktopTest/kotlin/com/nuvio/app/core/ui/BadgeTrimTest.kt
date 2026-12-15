package com.nuvio.app.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

class BadgeTrimTest {
    private fun bitmap(opaqueRows: IntRange): Bitmap {
        val info = ImageInfo(96, 96, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
        val pixels = ByteArray(96 * 96 * 4)
        for (y in opaqueRows) for (x in 0 until 96) {
            val i = (y * 96 + x) * 4
            pixels[i] = 0xFF.toByte()
            pixels[i + 3] = 0xFF.toByte()
        }
        return Bitmap().apply {
            allocPixels(info)
            installPixels(info, pixels, 96 * 4)
        }
    }

    @Test
    fun `transparent rows above and below are cropped`() {
        val trimmed = assertNotNull(trimTransparent(bitmap(26..69)))
        assertEquals(44, trimmed.height)
        assertEquals(96, trimmed.width)
    }

    @Test
    fun `an opaque image is left as it is`() {
        assertNull(trimTransparent(bitmap(0..95)))
    }

    @Test
    fun `a fully transparent image is left as it is`() {
        assertNull(trimTransparent(bitmap(IntRange.EMPTY)))
    }
}
