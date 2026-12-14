package com.geodesk.scan

import com.geodesk.scan.imaging.Ann
import com.geodesk.scan.imaging.Annotations
import com.geodesk.scan.imaging.Homography
import com.geodesk.scan.imaging.Pt
import com.geodesk.scan.imaging.Quad
import com.geodesk.scan.imaging.warpedSize
import com.geodesk.scan.pdf.PdfExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {
    private fun near(a: Pt, b: Pt, eps: Float = 1e-4f) =
        assertTrue("$a != $b", kotlin.math.abs(a.x - b.x) < eps && kotlin.math.abs(a.y - b.y) < eps)

    private val skewed = Quad(Pt(0.1f, 0.05f), Pt(0.85f, 0.12f), Pt(0.95f, 0.9f), Pt(0.02f, 0.8f))

    @Test fun homographyHitsCornersAndInverts() {
        val h = Homography.squareToQuad(skewed)
        near(h.map(Pt(0f, 0f)), skewed.tl)
        near(h.map(Pt(1f, 0f)), skewed.tr)
        near(h.map(Pt(1f, 1f)), skewed.br)
        near(h.map(Pt(0f, 1f)), skewed.bl)
        val inv = h.inverse()
        val p = Pt(0.37f, 0.61f)
        near(inv.map(h.map(p)), p)
    }

    @Test fun fullQuadIsIdentity() {
        val h = Homography.squareToQuad(Quad.FULL)
        near(h.map(Pt(0.3f, 0.7f)), Pt(0.3f, 0.7f))
    }

    @Test fun rotateFourTimesIsIdentity() {
        val a = listOf<Ann>(Ann.Stamp(1, Pt(0.2f, 0.3f), "PAID", 0, 0.03f))
        val r = Annotations.rotate(a, 360, 0.75f).single() as Ann.Stamp
        near(r.at, Pt(0.2f, 0.3f))
        assertEquals(0, r.rot)
        assertEquals(0.03f, r.size, 1e-5f)
        val once = Annotations.rotate(a, 90, 0.75f).single() as Ann.Stamp
        assertEquals(90, once.rot)
        val back = Annotations.rotate(listOf(once), -90, 1f / 0.75f).single() as Ann.Stamp
        near(back.at, Pt(0.2f, 0.3f))
        assertEquals(0, back.rot)
    }

    /** A mark at the centre of the full photo lands on the right spot of a tighter crop. */
    @Test fun followCropKeepsMarkOnPaper() {
        val crop = Quad(Pt(0.25f, 0.25f), Pt(0.75f, 0.25f), Pt(0.75f, 0.75f), Pt(0.25f, 0.75f))
        val mark = listOf<Ann>(Ann.Label(1, Pt(0.5f, 0.5f), "x", 0, 0.02f))
        val out = Annotations.followCrop(mark, Quad.FULL, crop, 0, 0, oldPageAspect = 1f, originalAspect = 1f)
        val l = out.single() as Ann.Label
        near(l.at, Pt(0.5f, 0.5f))
        assertEquals(0.04f, l.size, 1e-5f) // page is half as wide, so relative size doubles
        val corner = Annotations.followCrop(
            listOf<Ann>(Ann.Label(1, Pt(0.25f, 0.25f), "x", 0, 0.02f)), Quad.FULL, crop, 0, 0, 1f, 1f,
        ).single() as Ann.Label
        near(corner.at, Pt(0f, 0f))
    }

    @Test fun followCropRoundTrip() {
        val mark = listOf<Ann>(Ann.Arrow(1, Pt(0.4f, 0.4f), Pt(0.6f, 0.7f), 0, 0.005f))
        val there = Annotations.followCrop(mark, Quad.FULL, skewed, 0, 90, 0.75f, 0.75f)
        val (w, h) = skewed.warpedSize(0.75f)
        val back = Annotations.followCrop(there, skewed, Quad.FULL, 90, 0, h / w, 0.75f).single() as Ann.Arrow
        near(back.from, Pt(0.4f, 0.4f), 1e-3f)
        near(back.to, Pt(0.6f, 0.7f), 1e-3f)
        assertEquals(0.005f, back.width, 1e-4f)
    }

    @Test fun sizeStepsShrink() {
        val sides = PdfExporter.SIZE_STEPS.map { it.first }
        assertEquals(sides.sortedDescending(), sides)
    }

    @Test
    fun insetTrimsTowardCentre() {
        val q = Quad(Pt(0.1f, 0.1f), Pt(0.9f, 0.1f), Pt(0.9f, 0.9f), Pt(0.1f, 0.9f)).inset(0.01f)
        assertEquals(0.104f, q.tl.x, 1e-5f)
        assertEquals(0.896f, q.br.y, 1e-5f)
        assertTrue(q.isConvex())
    }

    @Test
    fun rotatedQuadFollowsTheFrame() {
        // A page in the left half of a sensor frame ends up in the top half after 90° clockwise.
        val q = Quad(Pt(0.1f, 0.2f), Pt(0.4f, 0.2f), Pt(0.4f, 0.8f), Pt(0.1f, 0.8f))
        val r = q.rotated(90)
        assertTrue(r.points().all { it.y <= 0.41f })
        assertEquals(q.area(), r.area(), 1e-5f)
        assertEquals(q, q.rotated(360))
        assertEquals(0.18f, q.area(), 1e-5f)
    }
}
