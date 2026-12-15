package com.nuvio.app.core.ui

import coil3.BitmapImage
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.IRect
import org.jetbrains.skia.ImageInfo

private const val TRIMMED_CACHE_LIMIT = 256

/**
 * Crops the transparent padding around static badge art, so badges from different packs fill their chip
 * the same way. Animated badges ([AnimatedSkiaImage]) are left as they are. The memory cache keeps the
 * untrimmed image, so trimmed results are kept here by URL and decoded size.
 */
internal class BadgeTrimInterceptor : Interceptor {
    private val trimmed = object : LinkedHashMap<String, BitmapImage>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BitmapImage>?) = size > TRIMMED_CACHE_LIMIT
    }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val result = chain.proceed()
        if (result !is SuccessResult) return result
        val image = result.image as? BitmapImage ?: return result
        val key = "${chain.request.data}@${image.width}x${image.height}"
        val cached = synchronized(trimmed) { trimmed[key] }
        if (cached != null) return result.copy(image = cached)
        val bitmap = trimTransparent(image.bitmap) ?: return result
        val trimmedImage = bitmap.asImage() as BitmapImage
        synchronized(trimmed) { trimmed[key] = trimmedImage }
        return result.copy(image = trimmedImage)
    }
}

/** [bitmap] cropped to its pixels with alpha above [alphaThreshold], or null when there is nothing to crop. */
internal fun trimTransparent(bitmap: Bitmap, alphaThreshold: Int = 24): Bitmap? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
    val pixels = bitmap.readPixels(info, width * 4, 0, 0) ?: return null
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) {
        val row = y * width * 4
        for (x in 0 until width) {
            if ((pixels[row + x * 4 + 3].toInt() and 0xFF) > alphaThreshold) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                bottom = y
            }
        }
    }
    if (right < 0) return null
    if (left == 0 && top == 0 && right == width - 1 && bottom == height - 1) return null
    val cropped = Bitmap()
    if (!bitmap.extractSubset(cropped, IRect.makeLTRB(left, top, right + 1, bottom + 1))) return null
    cropped.setImmutable()
    return cropped
}
