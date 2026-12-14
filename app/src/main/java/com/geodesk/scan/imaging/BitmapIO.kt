package com.geodesk.scan.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlin.math.max
import kotlin.math.roundToInt

object BitmapIO {
    /** Long-side cap for stored originals. ~300 dpi for Letter/A4. */
    const val STANDARD_SIDE = 3200
    /** "High detail" setting: ~400 dpi Letter/A4, readable fine print on larger sheets. */
    const val HIGH_SIDE = 4096

    /** Current cap, set from Settings at start and whenever it changes. */
    @Volatile var maxSide: Int = STANDARD_SIDE

    fun decodeUri(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Bounds-only decode always returns null; success is judged by outWidth/outHeight.
        val stream = resolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val degrees = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        }.getOrDefault(0)
        val scaled = scaleDownRecycling(decoded, maxSide)
        val rotated = rotate(scaled, degrees)
        if (rotated !== scaled) scaled.recycle()
        return rotated
    }

    fun decodeFile(path: String, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        val b = BitmapFactory.decodeFile(path, opts) ?: return null
        return scaleDownRecycling(b, maxSide)
    }

    /** Width / height of an image file without decoding it. 1f if unreadable. */
    fun aspect(path: String): Float {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else 1f
    }

    private fun sampleSize(w: Int, h: Int, maxSide: Int): Int {
        var s = 1
        while (max(w, h) / (s * 2) >= maxSide) s *= 2
        return s
    }

    /** Returns [b] if small enough, otherwise a scaled copy (and recycles [b]). */
    fun scaleDownRecycling(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val s = maxSide.toFloat() / m
        val out = Bitmap.createScaledBitmap(
            b, (b.width * s).roundToInt().coerceAtLeast(1), (b.height * s).roundToInt().coerceAtLeast(1), true
        )
        if (out !== b) b.recycle()
        return out
    }

    /** Does NOT recycle the input. Returns the input itself when degrees == 0. */
    fun rotate(b: Bitmap, degrees: Int): Bitmap {
        val d = ((degrees % 360) + 360) % 360
        if (d == 0) return b
        val m = Matrix().apply { postRotate(d.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }
}
