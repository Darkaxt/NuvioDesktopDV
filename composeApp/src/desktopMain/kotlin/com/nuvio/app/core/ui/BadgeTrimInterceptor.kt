package com.nuvio.app.core.ui

import coil3.BitmapImage
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.size.Dimension
import coil3.size.Size
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.IRect
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import kotlin.math.roundToInt

private const val TRIMMED_CACHE_LIMIT = 256

/**
 * Crops the transparent padding around static badge art and scales it once, with good filtering, to the pixel
 * size the chip draws it at. Decoding at chip size first and trimming the small bitmap afterwards left it a few
 * pixels short, so it was stretched back up when drawn: blurry at large sizes, jagged at small ones.
 * Animated badges ([AnimatedSkiaImage]) are left as they are. The memory cache keeps the decoded original, so
 * results are kept here by URL and target size.
 */
internal class BadgeTrimInterceptor : Interceptor {
    private val trimmed = object : LinkedHashMap<String, BitmapImage>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BitmapImage>?) = size > TRIMMED_CACHE_LIMIT
    }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val target = chain.size
        val targetHeight = (target.height as? Dimension.Pixels)?.px
        val targetWidth = (target.width as? Dimension.Pixels)?.px
        val key = "${chain.request.data}@${targetWidth ?: "-"}x${targetHeight ?: "-"}"
        val result = if (targetHeight != null) chain.withSize(Size.ORIGINAL).proceed() else chain.proceed()
        if (result !is SuccessResult) return result
        val image = result.image as? BitmapImage ?: return result
        val cached = synchronized(trimmed) { trimmed[key] }
        if (cached != null) return result.copy(image = cached)
        val source = trimTransparent(image.bitmap) ?: image.bitmap
        val scaled = if (targetHeight != null) downscaleToFit(source, targetWidth, targetHeight) else null
        val out = scaled ?: source
        if (out === image.bitmap) return result
        val outImage = out.asImage() as BitmapImage
        synchronized(trimmed) { trimmed[key] = outImage }
        return result.copy(image = outImage)
    }
}

/**
 * [bitmap] scaled down to fit [maxWidth] x [maxHeight], keeping its shape, or null when it already fits. Halves
 * with linear filtering (a 2x2 average each pass) while far above the target, then one Mitchell cubic pass,
 * which keeps thin strokes and small text crisp without the shimmer of a single large jump.
 */
internal fun downscaleToFit(bitmap: Bitmap, maxWidth: Int?, maxHeight: Int): Bitmap? {
    if (bitmap.width <= 0 || bitmap.height <= 0 || maxHeight <= 0) return null
    val scale = minOf(
        maxHeight.toFloat() / bitmap.height,
        if (maxWidth != null && maxWidth > 0) maxWidth.toFloat() / bitmap.width else Float.MAX_VALUE,
    )
    if (scale >= 1f) return null
    val finalWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
    val finalHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
    var current = bitmap
    while (current.width / 2 >= finalWidth * 2 && current.height / 2 >= finalHeight * 2) {
        current = resample(current, current.width / 2, current.height / 2, SamplingMode.LINEAR) ?: return null
    }
    return resample(current, finalWidth, finalHeight, SamplingMode.MITCHELL)
}

private fun resample(bitmap: Bitmap, width: Int, height: Int, sampling: SamplingMode): Bitmap? {
    val out = Bitmap()
    if (!out.allocPixels(ImageInfo.makeN32Premul(width, height))) return null
    val pixmap = out.peekPixels() ?: return null
    val image = Image.makeFromBitmap(bitmap)
    val ok = try {
        image.scalePixels(pixmap, sampling, false)
    } finally {
        image.close()
    }
    if (!ok) return null
    out.setImmutable()
    return out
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
