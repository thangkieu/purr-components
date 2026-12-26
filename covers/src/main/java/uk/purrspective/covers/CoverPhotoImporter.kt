package uk.purrspective.covers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Saves a picked photo as a cover, at most [MAX_EDGE_PX] on its longest side. */
object CoverPhotoImporter {
    const val MAX_EDGE_PX = 2048

    /** Returns false if the photo can't be read or saved. */
    suspend fun import(context: Context, uri: Uri, target: File): Boolean = withContext(Dispatchers.IO) {
        try {
            val picked = checkNotNull(decode(context, uri)) { "Not a picture" }
            val scaled = scale(picked)
            target.parentFile?.mkdirs()
            target.outputStream().use { check(scaled.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            if (scaled !== picked) scaled.recycle()
            picked.recycle()
            true
        } catch (e: Exception) {
            failed(target, e)
        } catch (e: OutOfMemoryError) {
            failed(target, e)
        }
    }

    private fun failed(target: File, why: Throwable): Boolean {
        Log.w("CoverPhotoImporter", "Couldn't use a picked cover photo", why)
        target.delete()
        return false
    }

    /** Reads a photo at the size covers are kept in, or up to twice that on Android 8 and older. */
    private fun decode(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > MAX_EDGE_PX) {
                    val ratio = MAX_EDGE_PX.toFloat() / longest
                    decoder.setTargetSize(
                        (info.size.width * ratio).toInt().coerceAtLeast(1),
                        (info.size.height * ratio).toInt().coerceAtLeast(1)
                    )
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sampleSize = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= MAX_EDGE_PX) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun scale(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE_PX) return bitmap
        val ratio = MAX_EDGE_PX.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
