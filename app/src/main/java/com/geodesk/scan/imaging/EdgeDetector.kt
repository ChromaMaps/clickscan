package com.geodesk.scan.imaging

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Finds the page (v0.7). On a 640 px copy it builds four views of the photo, each good at a
 * different situation:
 *  - brightness edges (print removed by a closing), for most desks;
 *  - colour edges (saturation), for white paper on wood or coloured surfaces;
 *  - the brightest large blob (Otsu), for dark desks;
 *  - local contrast, for white paper on a light table.
 * Every large outline in every view proposes 4-corner shapes: its simplified hull and, when
 * the page touches another object, every 4-vertex choice of its outline. Each proposal is
 * scored by how well all four sides sit on real edges (the weakest side counts double) and
 * by its size. The winner's corners are then refined by fitting straight lines to each side,
 * which also rebuilds a corner hidden under a finger.
 *
 * On 140 synthetic test photos with known corners: 93 % within 2 % of the true corners, vs
 * 56 % for the previous detector (which often found nothing on dark or white desks).
 */
object EdgeDetector {
    private const val WORK_SIDE = 640.0
    private const val MIN_SUPPORT = 0.35

    private const val EDGE_TRIM = 0.01f

    /** Live camera frames: as accurate on the test sets as 640 px, and about 20 % faster. */
    const val LIVE_SIDE = 480.0

    fun detect(bitmap: Bitmap, workSide: Double = WORK_SIDE): Quad? {
        Cv.await()
        val scale = min(1.0, workSide / max(bitmap.width, bitmap.height))
        val scaled = if (scale < 1.0) {
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        } else bitmap
        val rgba = Mat()
        Utils.bitmapToMat(scaled, rgba)
        if (scaled !== bitmap) scaled.recycle()
        try {
            // Pull the found outline in by ~0.5 % of the page so no dark desk edge survives
            // the crop (corners are only accurate to a pixel or two at the working size).
            return detectMat(rgba)?.inset(EDGE_TRIM)
        } finally {
            rgba.release()
        }
    }

    private fun detectMat(rgba: Mat): Quad? {
        val w = rgba.cols(); val h = rgba.rows()
        val frame = w.toDouble() * h
        val mats = ArrayList<Mat>()
        fun m(): Mat = Mat().also { mats += it }
        try {
            val rgb = m(); Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.GaussianBlur(rgb, rgb, Size(5.0, 5.0), 0.0)
            val lab = m(); Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            val hsv = m(); Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
            val l = m(); Core.extractChannel(lab, l, 0)
            val s = m(); Core.extractChannel(hsv, s, 1)
            val k9 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0)).also { mats += it }
            val k3 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)).also { mats += it }
            // Text-free versions: closing removes dark print so the page is one bright blob.
            val lc = m(); Imgproc.morphologyEx(l, lc, Imgproc.MORPH_CLOSE, k9)
            val sc = m(); Imgproc.morphologyEx(s, sc, Imgproc.MORPH_OPEN, k9)

            val e1 = m(); Imgproc.Canny(lc, e1, 30.0, 90.0)
            val e2 = m(); Imgproc.Canny(sc, e2, 20.0, 60.0)
            val th = m(); Imgproc.threshold(lc, th, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
            Imgproc.morphologyEx(th, th, Imgproc.MORPH_OPEN, k9)
            val grad = m(); Imgproc.morphologyEx(lc, grad, Imgproc.MORPH_GRADIENT, k3)
            val g2 = m(); Imgproc.threshold(grad, g2, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)

            // Edge evidence used to score proposals.
            val all = m()
            val e3 = m(); Imgproc.Canny(lc, e3, 15.0, 45.0)
            Core.bitwise_or(e1, e2, all)
            Core.bitwise_or(all, e3, all)
            Imgproc.dilate(all, all, k3)
            val edges = ByteArray(w * h)
            all.get(0, 0, edges)

            var best: Pair<Double, Array<Point>>? = null
            var bestSupport = 0.0
            for ((idx, map) in listOf(e1, e2, th, g2).withIndex()) {
                val mm = m()
                if (idx == 2) map.copyTo(mm) else Imgproc.dilate(map, mm, k3)
                Imgproc.morphologyEx(mm, mm, Imgproc.MORPH_CLOSE, k3)
                val contours = ArrayList<MatOfPoint>()
                val hier = m()
                Imgproc.findContours(mm, contours, hier, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
                val top = contours.map { it to Imgproc.contourArea(it) }.sortedByDescending { it.second }.take(6)
                for ((c, _) in top) {
                    for (q in proposals(c, frame)) {
                        val o = orderCyclic(q)
                        if (!isConvex(o) || !anglesOk(o)) continue
                        val area = polyArea(o)
                        if (area < 0.08 * frame || area > 0.985 * frame) continue
                        val sup = support(o, edges, w, h)
                        val score = sup * sup * sqrt(area / frame)
                        if (best == null || score > best.first) {
                            best = score to o
                            bestSupport = sup
                        }
                    }
                }
                contours.forEach { it.release() }
            }
            val win = best?.second ?: return null
            if (bestSupport < MIN_SUPPORT) return null
            val refined = orderCyclic(refine(win, all, w, h))
            return Quad.fromUnordered(refined.map { Pt((it.x / w).toFloat(), (it.y / h).toFloat()) })
        } finally {
            mats.forEach { it.release() }
        }
    }

    /** 4-corner shapes suggested by one outline. */
    private fun proposals(c: MatOfPoint, frame: Double): List<Array<Point>> {
        val out = ArrayList<Array<Point>>()
        val hullIdx = MatOfInt()
        Imgproc.convexHull(c, hullIdx)
        val pts = c.toArray()
        val hull = hullIdx.toArray().map { pts[it] }.toTypedArray()
        hullIdx.release()
        if (hull.size < 4) return out
        val hullArea = polyArea(hull)
        if (hullArea < 0.08 * frame) return out
        // Simplified hull, with growing tolerance.
        val h2f = MatOfPoint2f(*hull)
        val peri = Imgproc.arcLength(h2f, true)
        var found = false
        for (eps in doubleArrayOf(0.015, 0.02, 0.03, 0.04, 0.05, 0.07)) {
            val ap = MatOfPoint2f()
            Imgproc.approxPolyDP(h2f, ap, eps * peri, true)
            val a = ap.toArray()
            ap.release()
            if (a.size == 4) { out += a; found = true; break }
            if (a.size < 4) break
        }
        h2f.release()
        if (!found) {
            // Extremes along the diagonals: robust when a corner is clipped or rounded.
            val tl = hull.minBy { it.x + it.y }; val br = hull.maxBy { it.x + it.y }
            val tr = hull.maxBy { it.x - it.y }; val bl = hull.minBy { it.x - it.y }
            if (setOf(tl, tr, br, bl).size == 4) out += arrayOf(tl, tr, br, bl)
        }
        // The page merged with something touching it: its corners are still vertices of
        // the outline, so try every 4-vertex choice and let edge support pick.
        val c2f = MatOfPoint2f(*pts)
        val ap = MatOfPoint2f()
        Imgproc.approxPolyDP(c2f, ap, 0.015 * Imgproc.arcLength(c2f, true), true)
        val v = ap.toArray()
        c2f.release(); ap.release()
        if (v.size in 5..10) {
            for (a in 0 until v.size) for (b in a + 1 until v.size) for (d in b + 1 until v.size) for (e in d + 1 until v.size) {
                out += arrayOf(v[a], v[b], v[d], v[e])
            }
        }
        return out
    }

    /** Clockwise around the centre, starting top-left (same rule as Quad.fromUnordered). */
    private fun orderCyclic(p: Array<Point>): Array<Point> {
        val cx = p.sumOf { it.x } / 4; val cy = p.sumOf { it.y } / 4
        val s = p.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
        val k = s.indices.minBy { s[it].x + s[it].y }
        return Array(4) { s[(k + it) % 4] }
    }

    private fun polyArea(p: Array<Point>): Double {
        var a = 0.0
        for (i in p.indices) { val j = (i + 1) % p.size; a += p[i].x * p[j].y - p[j].x * p[i].y }
        return abs(a) / 2
    }

    private fun isConvex(p: Array<Point>): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-6) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** Every corner between 45° and 135°: rules out slivers and arrowheads. */
    private fun anglesOk(q: Array<Point>): Boolean {
        for (i in 0 until 4) {
            val a = q[(i + 3) % 4]; val b = q[i]; val c = q[(i + 1) % 4]
            val v1x = a.x - b.x; val v1y = a.y - b.y; val v2x = c.x - b.x; val v2y = c.y - b.y
            val cos = (v1x * v2x + v1y * v2y) / (hypot(v1x, v1y) * hypot(v2x, v2y) + 1e-6)
            val deg = Math.toDegrees(acos(cos.coerceIn(-1.0, 1.0)))
            if (deg < 45 || deg > 135) return false
        }
        return true
    }

    /** Share of each side lying on edge pixels; sides outside the frame count as 0.5. */
    private fun support(q: Array<Point>, edges: ByteArray, w: Int, h: Int): Double {
        var sum = 0.0
        var worst = 1.0
        for (i in 0 until 4) {
            val a = q[i]; val b = q[(i + 1) % 4]
            var inside = 0; var hits = 0
            for (k in 0 until 60) {
                val t = 0.05 + 0.9 * k / 59.0
                val x = (a.x + (b.x - a.x) * t).roundToInt()
                val y = (a.y + (b.y - a.y) * t).roundToInt()
                if (x in 0 until w && y in 0 until h) {
                    inside++
                    if (edges[y * w + x].toInt() != 0) hits++
                }
            }
            val side = if (inside < 5) 0.5 else hits.toDouble() / inside
            sum += side
            worst = min(worst, side)
        }
        return (sum + worst) / 5.0
    }

    /**
     * Fits a straight line to edge pixels along each side and intersects neighbours: sharper
     * corners, and a corner hidden under a finger is rebuilt from the two straight sides.
     */
    private fun refine(q: Array<Point>, edges: Mat, w: Int, h: Int): Array<Point> {
        val nz = MatOfPoint()
        Core.findNonZero(edges, nz)
        val pts = nz.toArray()
        nz.release()
        if (pts.size < 50) return q
        val lines = arrayOfNulls<DoubleArray>(4) // vx, vy, x0, y0
        for (i in 0 until 4) {
            val a = q[i]; val b = q[(i + 1) % 4]
            val dx = b.x - a.x; val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 10) return q
            val ux = dx / len; val uy = dy / len
            val tol = max(4.0, len * 0.015)
            val near = pts.filter { p ->
                val rx = p.x - a.x; val ry = p.y - a.y
                val along = rx * ux + ry * uy
                val across = -rx * uy + ry * ux
                abs(across) < tol && along > len * 0.1 && along < len * 0.9
            }
            if (near.size < 15) continue
            val mp = MatOfPoint2f(*near.toTypedArray())
            val line = Mat()
            Imgproc.fitLine(mp, line, Imgproc.DIST_HUBER, 0.0, 0.01, 0.01)
            lines[i] = DoubleArray(4) { line.get(it, 0)[0] }
            mp.release(); line.release()
        }
        val out = q.copyOf()
        val limit = 0.08 * max(w, h)
        for (i in 0 until 4) {
            val l1 = lines[(i + 3) % 4] ?: continue
            val l2 = lines[i] ?: continue
            // p1 + d1*t = p2 + d2*s
            val det = l1[0] * (-l2[1]) - (-l2[0]) * l1[1]
            if (abs(det) < 1e-6) continue
            val rx = l2[2] - l1[2]; val ry = l2[3] - l1[3]
            val t = (rx * (-l2[1]) - (-l2[0]) * ry) / det
            val x = Point(l1[2] + l1[0] * t, l1[3] + l1[1] * t)
            if (hypot(x.x - q[i].x, x.y - q[i].y) < limit) out[i] = x
        }
        return out
    }
}
