package com.geodesk.scan.imaging

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    MAGIC("Auto enhance"),
    ENHANCE("Enhance"),
    GRAY("Grayscale"),
    BW("B&W"),
    /** Faded thermal receipts: flattens shadows, darkens faint print, keeps grey (no harsh threshold). */
    RECEIPT("Receipt"),
    /** Whiteboards: wipes glare and grey to pure white, makes marker colours vivid. */
    WHITEBOARD("Whiteboard");

    companion object {
        fun from(name: String?): ScanFilter = entries.firstOrNull { it.name == name } ?: ORIGINAL
    }
}

object ImageProcessor {

    /**
     * crop (perspective) -> filter -> rotate. Never returns or recycles [src];
     * the caller owns and may recycle the result.
     */
    /** [maxSide] > 0 caps the output's long side (screen previews); 0 keeps full resolution. */
    fun renderBitmap(src: Bitmap, quad: Quad?, filter: ScanFilter, rotation: Int, maxSide: Int = 0): Bitmap {
        Cv.await()
        var cur = src
        if (quad != null && !quad.isFull() && quad.isConvex()) {
            cur = warp(cur, quad, maxSide)
        } else if (maxSide > 0 && maxOf(src.width, src.height) > maxSide) {
            val k = maxSide.toFloat() / maxOf(src.width, src.height)
            cur = Bitmap.createScaledBitmap(src, (src.width * k).roundToInt(), (src.height * k).roundToInt(), true)
        }

        val filtered = applyFilter(cur, filter)
        if (filtered !== cur && cur !== src) cur.recycle()
        cur = filtered

        val rotated = BitmapIO.rotate(cur, rotation)
        if (rotated !== cur && cur !== src) cur.recycle()
        cur = rotated

        return if (cur === src) src.copy(Bitmap.Config.ARGB_8888, false) else cur
    }

    fun warp(src: Bitmap, quad: Quad, maxSide: Int = 0): Bitmap {
        Cv.await()
        val w = src.width.toDouble()
        val h = src.height.toDouble()
        val p = quad.points().map { Point(it.x * w, it.y * h) }
        var fw = max(dist(p[0], p[1]), dist(p[3], p[2]))
        var fh = max(dist(p[0], p[3]), dist(p[1], p[2]))
        if (maxSide > 0 && max(fw, fh) > maxSide) {
            val k = maxSide / max(fw, fh)
            fw *= k; fh *= k
        }
        val outW = fw.roundToInt().coerceAtLeast(1)
        val outH = fh.roundToInt().coerceAtLeast(1)

        val srcPts = MatOfPoint2f(p[0], p[1], p[2], p[3])
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0), Point(outW - 1.0, 0.0), Point(outW - 1.0, outH - 1.0), Point(0.0, outH - 1.0)
        )
        val transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val srcMat = Mat()
        val dst = Mat()
        Utils.bitmapToMat(src, srcMat)
        Imgproc.warpPerspective(
            srcMat, dst, transform, Size(outW.toDouble(), outH.toDouble()),
            Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE
        )
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(dst, out)
        release(srcPts, dstPts, transform, srcMat, dst)
        return out
    }

    fun applyFilter(src: Bitmap, filter: ScanFilter): Bitmap {
        Cv.await()
        if (filter == ScanFilter.ORIGINAL) return src
        val rgba = Mat()
        val rgb = Mat()
        Utils.bitmapToMat(src, rgba)
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        val result = when (filter) {
            ScanFilter.MAGIC -> DocEnhancer.color(rgb, DocEnhancer.AUTO)
            ScanFilter.ENHANCE -> DocEnhancer.color(rgb, DocEnhancer.GENTLE)
            ScanFilter.GRAY -> DocEnhancer.lightness(rgb, DocEnhancer.AUTO)
            ScanFilter.BW -> blackWhite(rgb)
            ScanFilter.RECEIPT -> DocEnhancer.lightness(rgb, DocEnhancer.RECEIPT)
            ScanFilter.WHITEBOARD -> DocEnhancer.color(rgb, DocEnhancer.WHITEBOARD)
            ScanFilter.ORIGINAL -> rgb.clone()
        }
        val outRgba = Mat()
        Imgproc.cvtColor(
            result, outRgba,
            if (result.channels() == 1) Imgproc.COLOR_GRAY2RGBA else Imgproc.COLOR_RGB2RGBA
        )
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(outRgba, out)
        release(rgba, rgb, result, outRgba)
        return out
    }


    private fun blackWhite(rgb: Mat): Mat {
        // Start from the cleaned, evenly lit brightness so shadows never turn black.
        val flat = DocEnhancer.lightness(rgb, DocEnhancer.Params(gamma = 1.2, sharpen = 0.4))
        val bw = Mat()
        val block = odd(min(flat.cols(), flat.rows()) / 50, 15)
        // Light blur first so paper texture doesn't turn into speckles.
        Imgproc.GaussianBlur(flat, flat, Size(3.0, 3.0), 0.0)
        Imgproc.adaptiveThreshold(
            flat, bw, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 12.0
        )
        // Remove isolated dark dots (salt-and-pepper) left by the threshold.
        val clean = Mat()
        Imgproc.medianBlur(bw, clean, 3)
        flat.release(); bw.release()
        return clean
    }

    private fun odd(v: Int, min: Int): Int = v.coerceAtLeast(min).let { if (it % 2 == 0) it + 1 else it }
    private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
    private fun release(vararg m: Mat) = m.forEach { it.release() }
}
