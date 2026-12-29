package com.squid.orbit.feature.notes.ui.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Decoding the app's own image files, at the size they are actually drawn.
 *
 * ## Why this exists rather than an image-loading library
 *
 * Every image here is a local file this app wrote itself. There is no network, no
 * cache invalidation, no content negotiation and no URL — which is most of what
 * an image library is for. What is left is two things worth getting right, and
 * they are both short:
 *
 * 1. **Never decode at full resolution for a thumbnail.** A 12-megapixel photo is
 *    48 MB as an ARGB bitmap. A feed of twenty of those is an out-of-memory crash
 *    and nothing else. `inSampleSize` decodes straight to roughly the size that
 *    will be drawn, so the same photo costs a few hundred kilobytes.
 * 2. **Respect the rotation tag.** Phone cameras routinely store a portrait photo
 *    as a landscape buffer plus "rotate 90". Ignoring it lays every portrait shot
 *    on its side.
 *
 * Bitmaps are held in a size-bounded [LruCache] keyed by path *and* requested
 * size, so the grid's thumbnail and the full-screen view do not evict each other.
 */
private object BitmapCache {

    private val cache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
        // An eighth of the heap. Generous enough to keep a screenful, small
        // enough that it is never the reason the app is killed.
        (Runtime.getRuntime().maxMemory() / 8L).coerceIn(4L * 1024 * 1024, 64L * 1024 * 1024)
            .toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        if (bitmap.byteCount <= 0) return
        cache.put(key, bitmap)
    }

    fun evictAll() = cache.evictAll()
}

/**
 * Loads [file], scaled so its longest edge is about [maxEdge] pixels.
 *
 * Returns null until the decode finishes and if it fails — the caller draws a
 * placeholder in both cases, which is why they are the same value. Decoding
 * happens on the IO dispatcher; nothing here touches the main thread.
 */
@Composable
fun rememberLocalImage(file: File?, maxEdge: Int): ImageBitmap? {
    val path = file?.path
    var image by remember(path, maxEdge) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(path, maxEdge) {
        if (path == null) {
            image = null
            return@LaunchedEffect
        }
        val key = "$path@$maxEdge"
        val cached = BitmapCache.get(key)
        if (cached != null) {
            image = cached.asImageBitmap()
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) { decodeScaled(File(path), maxEdge) }
        if (decoded != null) {
            BitmapCache.put(key, decoded)
            image = decoded.asImageBitmap()
        }
    }

    return image
}

/** Clears the decoded-bitmap cache. Only used when leaving the module. */
fun clearImageCache() = BitmapCache.evictAll()

private fun decodeScaled(file: File, maxEdge: Int): Bitmap? {
    if (!file.exists() || maxEdge <= 0) return null

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeFile(file.path, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = runCatching { BitmapFactory.decodeFile(file.path, options) }.getOrNull()
        ?: return null

    val rotation = rotationOf(file)
    if (rotation == 0) return decoded

    return runCatching {
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val rotated = Bitmap.createBitmap(
            decoded,
            0,
            0,
            decoded.width,
            decoded.height,
            matrix,
            true,
        )
        if (rotated !== decoded) decoded.recycle()
        rotated
    }.getOrDefault(decoded)
}

/**
 * The largest power of two that still leaves the image at or above [maxEdge].
 *
 * Powers of two because that is the only thing `inSampleSize` honours exactly;
 * anything else is rounded down to one anyway. Staying *above* the target and
 * letting the layout scale down is what keeps a thumbnail from looking soft.
 */
internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
    if (width <= 0 || height <= 0 || maxEdge <= 0) return 1
    var sample = 1
    var longest = maxOf(width, height)
    while (longest / 2 >= maxEdge) {
        longest /= 2
        sample *= 2
    }
    return sample
}

private fun rotationOf(file: File): Int = runCatching {
    when (
        ExifInterface(file.path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    ) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }
}.getOrDefault(0)
