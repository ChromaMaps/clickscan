package com.geodesk.scan

import com.geodesk.scan.util.AutoName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AutoNameTest {
    private val today = LocalDate.of(2026, 11, 16)

    @Test fun receipt() {
        val text = """
            WELCOME
            SHELL
            123 Main St NW
            Edmonton AB
            (780) 555-0199
            11/14/2026 08:42
            Regular 40.112 L
            TOTAL 84.20
        """.trimIndent()
        assertEquals("Shell 2026-11-14", AutoName.suggest(text, today))
    }

    @Test fun noteWithTitleNoDate() {
        assertEquals("Site meeting notes", AutoName.suggest("Site meeting notes\n- slope stable\n- check piezo", today))
    }

    @Test fun isoAndMonthNames() {
        assertEquals(LocalDate.of(2026, 11, 3), AutoName.date("Date: 2026-11-03", today))
        assertEquals(LocalDate.of(2026, 11, 14), AutoName.date("Nov 14, 2026", today))
        assertEquals(LocalDate.of(2026, 9, 7), AutoName.date("07-Sep-26", today))
    }

    @Test fun dayFirstWhenUnambiguous() {
        assertEquals(LocalDate.of(2026, 11, 14), AutoName.date("14/11/2026", today))
    }

    @Test fun ambiguousPicksMostRecentPast() {
        // 03/04/2026 = Mar 4 or Apr 3; both past; Apr 3 is closer to today.
        assertEquals(LocalDate.of(2026, 4, 3), AutoName.date("03/04/2026", today))
        // 11/12/2026: Nov 12 (past) beats Dec 11 (future).
        assertEquals(LocalDate.of(2026, 11, 12), AutoName.date("11/12/2026", today))
    }

    @Test fun longLineShortened() {
        val t = AutoName.title("Quarterly geotechnical inspection summary for the northern corridor")!!
        assertTrue(t.length <= 40)
        assertFalse(t.endsWith(" "))
    }

    @Test fun nothingUsable() {
        assertNull(AutoName.suggest("12345\n$ 4.50\n***", today))
    }

    @Test fun defaultNames() {
        assertTrue(AutoName.isDefault("Scan 12"))
        assertTrue(AutoName.isDefault("Import 3"))
        assertFalse(AutoName.isDefault("Shell 2026-11-14"))
        assertFalse(AutoName.isDefault("Scan 2026-11-16 1412"))
    }
}
