package com.geodesk.scan.imaging

import kotlin.math.abs
import kotlin.math.atan2

/** Normalized point (0..1 in image space). */
data class Pt(val x: Float, val y: Float) {
    fun clamped() = Pt(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

/** Document outline, corners ordered TL, TR, BR, BL. */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    fun points() = listOf(tl, tr, br, bl)

    fun with(index: Int, p: Pt): Quad = when (index) {
        0 -> copy(tl = p.clamped())
        1 -> copy(tr = p.clamped())
        2 -> copy(br = p.clamped())
        else -> copy(bl = p.clamped())
    }

    fun encode(): String = points().joinToString(",") { "${it.x},${it.y}" }

    fun isFull(eps: Float = 0.002f): Boolean = near(FULL, eps)

    /** Approximate equality: unsaved-edit detection and live-camera stability. */
    fun near(o: Quad, eps: Float = 0.001f): Boolean =
        points().zip(o.points()).all { (a, b) -> abs(a.x - b.x) < eps && abs(a.y - b.y) < eps }

    /** False when the user drags corners so edges cross; warping that would produce garbage. */
    fun isConvex(): Boolean {
        val p = points()
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-6f) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** Area as a fraction of the image (shoelace). */
    fun area(): Float {
        val p = points()
        var a = 0f
        for (i in 0 until 4) { val j = (i + 1) % 4; a += p[i].x * p[j].y - p[j].x * p[i].y }
        return abs(a) / 2f
    }

    /** The same outline after the image is rotated clockwise by [degrees] (0/90/180/270). */
    fun rotated(degrees: Int): Quad {
        val d = ((degrees % 360) + 360) % 360
        if (d == 0) return this
        val pts = points().map {
            when (d) {
                90 -> Pt(1f - it.y, it.x)
                180 -> Pt(1f - it.x, 1f - it.y)
                else -> Pt(it.y, 1f - it.x)
            }
        }
        return fromUnordered(pts)
    }

    /** Each corner moved [f] of the way toward the centre: trims a sliver of desk at the edges. */
    fun inset(f: Float): Quad {
        val cx = (tl.x + tr.x + br.x + bl.x) / 4f
        val cy = (tl.y + tr.y + br.y + bl.y) / 4f
        fun m(p: Pt) = Pt(p.x + (cx - p.x) * f, p.y + (cy - p.y) * f)
        return Quad(m(tl), m(tr), m(br), m(bl))
    }

    companion object {
        val FULL = Quad(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f), Pt(0f, 1f))

        fun decode(s: String?): Quad? {
            val v = s?.split(",")?.mapNotNull { it.trim().toFloatOrNull() } ?: return null
            if (v.size != 8) return null
            return Quad(Pt(v[0], v[1]), Pt(v[2], v[3]), Pt(v[4], v[5]), Pt(v[6], v[7]))
        }

        /** Orders 4 arbitrary points by angle around the centroid; robust for rotated pages. */
        fun fromUnordered(pts: List<Pt>): Quad {
            require(pts.size == 4)
            val cx = pts.sumOf { it.x.toDouble() } / 4
            val cy = pts.sumOf { it.y.toDouble() } / 4
            val sorted = pts.sortedBy { atan2(it.y - cy, it.x - cx) } // clockwise on screen (y down)
            val start = sorted.indices.minBy { sorted[it].x + sorted[it].y }
            val o = List(4) { sorted[(start + it) % 4].clamped() }
            return Quad(o[0], o[1], o[2], o[3])
        }
    }
}

/**
 * Perspective map from the unit square (a cropped page, 0..1) to a [Quad] in the original
 * photo (also 0..1), and back. Used to keep annotations on the same spot of the paper when
 * the crop changes.
 */
class Homography private constructor(private val m: DoubleArray) {
    fun map(p: Pt): Pt {
        val u = p.x.toDouble(); val v = p.y.toDouble()
        val w = m[6] * u + m[7] * v + m[8]
        return Pt(((m[0] * u + m[1] * v + m[2]) / w).toFloat(), ((m[3] * u + m[4] * v + m[5]) / w).toFloat())
    }

    fun inverse(): Homography {
        val (a, b, c, d, e) = m
        val f = m[5]; val g = m[6]; val h = m[7]; val i = m[8]
        val co = doubleArrayOf(
            e * i - f * h, c * h - b * i, b * f - c * e,
            f * g - d * i, a * i - c * g, c * d - a * f,
            d * h - e * g, b * g - a * h, a * e - b * d,
        )
        val det = a * co[0] + b * co[3] + c * co[6]
        require(kotlin.math.abs(det) > 1e-12) { "Degenerate quad" }
        return Homography(DoubleArray(9) { co[it] / det })
    }

    companion object {
        /** Unit square corners (0,0) (1,0) (1,1) (0,1) -> q.tl, q.tr, q.br, q.bl. */
        fun squareToQuad(q: Quad): Homography {
            val x0 = q.tl.x.toDouble(); val y0 = q.tl.y.toDouble()
            val x1 = q.tr.x.toDouble(); val y1 = q.tr.y.toDouble()
            val x2 = q.br.x.toDouble(); val y2 = q.br.y.toDouble()
            val x3 = q.bl.x.toDouble(); val y3 = q.bl.y.toDouble()
            val dx1 = x1 - x2; val dx2 = x3 - x2; val dx3 = x0 - x1 + x2 - x3
            val dy1 = y1 - y2; val dy2 = y3 - y2; val dy3 = y0 - y1 + y2 - y3
            val g: Double
            val h: Double
            if (kotlin.math.abs(dx3) < 1e-12 && kotlin.math.abs(dy3) < 1e-12) {
                g = 0.0; h = 0.0
            } else {
                val den = dx1 * dy2 - dx2 * dy1
                g = (dx3 * dy2 - dx2 * dy3) / den
                h = (dx1 * dy3 - dx3 * dy1) / den
            }
            return Homography(
                doubleArrayOf(
                    x1 - x0 + g * x1, x3 - x0 + h * x3, x0,
                    y1 - y0 + g * y1, y3 - y0 + h * y3, y0,
                    g, h, 1.0,
                )
            )
        }
    }
}

/** Width and height of the page the warp produces, in units of the original photo's HEIGHT. */
fun Quad.warpedSize(originalAspect: Float): Pair<Float, Float> {
    fun d(a: Pt, b: Pt) = kotlin.math.hypot(((a.x - b.x) * originalAspect).toDouble(), (a.y - b.y).toDouble()).toFloat()
    return maxOf(d(tl, tr), d(bl, br)) to maxOf(d(tl, bl), d(tr, br))
}
