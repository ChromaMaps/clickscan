package com.geodesk.scan

import com.geodesk.scan.imaging.Pt
import com.geodesk.scan.imaging.Quad
import com.geodesk.scan.util.FileNameTemplate
import com.geodesk.scan.util.PageRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Pure-Kotlin logic. Run with: ./gradlew :app:testDebugUnitTest */
class LogicTest {
    @Test fun ranges_basic() {
        assertEquals(listOf(1..3, 4..4, 5..8), PageRanges.parse("1-3, 4, 5-end", 8))
        assertEquals(listOf(1..2, 3..4, 5..5), PageRanges.parse("every 2", 5))
    }

    @Test(expected = IllegalArgumentException::class)
    fun ranges_outOfBounds() {
        PageRanges.parse("3-9", 5)
    }

    @Test fun template_tags_and_builtins() {
        val date = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 16, 9, 5) }.time
        val name = FileNameTemplate.apply(
            "{Site}_{KP}_{date}", "Log", "Cheecham", listOf("Site:Cheecham East", "kp=12+300"), 3, date,
        )
        assertEquals("Cheecham East_12+300_2026-11-16", name)
    }

    @Test fun template_missing_token_collapses() {
        assertEquals("Log_3p", FileNameTemplate.apply("{title}_{Site}_{pages}", "Log", null, emptyList(), 3))
        assertEquals("Log", FileNameTemplate.apply("{Site}", "Log", null, emptyList(), 1))
    }

    @Test fun quad_order_and_convexity() {
        val q = Quad.fromUnordered(listOf(Pt(0.9f, 0.9f), Pt(0.1f, 0.1f), Pt(0.9f, 0.1f), Pt(0.1f, 0.9f)))
        assertEquals(Pt(0.1f, 0.1f), q.tl)
        assertEquals(Pt(0.9f, 0.9f), q.br)
        assertTrue(q.isConvex())
        val crossed = q.copy(tr = q.br, br = q.tr) // bow-tie
        assertFalse(crossed.isConvex())
        assertTrue(Quad.decode(q.encode())!!.near(q))
    }
}
