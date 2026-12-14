package com.geodesk.scan.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Builds a document name from recognised text: the first heading-like line (a receipt's
 * merchant, a note's title) plus a date found on the page, e.g. "Shell 2026-11-14".
 * Returns null when nothing usable is found, so the default "Scan N" name stays.
 */
object AutoName {
    private const val MAX_LEN = 40

    /** Lines that are never a good name on receipts and forms. */
    private val SKIP = Regex(
        "^(welcome|thank you|thanks|receipt|customer copy|merchant copy|copy|invoice|sales receipt|" +
            "tax invoice|order|transaction record|cardholder copy|duplicate|original|page \\d+)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val URL = Regex("(https?://|www\\.|\\.com\\b|\\.ca\\b|@)", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("\\(?\\d{3}\\)?[ .-]?\\d{3}[ .-]?\\d{4}")
    /** "123 Main St", "#4 - 5600 …": street addresses. */
    private val ADDRESS = Regex("^#?\\d+[\\w-]*\\s+\\S+")

    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )

    fun suggest(text: String, today: LocalDate = LocalDate.now()): String? {
        val title = title(text)
        val date = date(text, today)
        val name = listOfNotNull(title, date?.format(DateTimeFormatter.ISO_LOCAL_DATE)).joinToString(" ")
        return name.ifBlank { null }
    }

    /** First heading-like line within the first 10 lines. */
    fun title(text: String): String? {
        for (raw in text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(10)) {
            val letters = raw.count { it.isLetter() }
            if (letters < 3) continue
            if (letters < raw.count { it.isDigit() }) continue
            if (SKIP.containsMatchIn(raw) || URL.containsMatchIn(raw) || PHONE.containsMatchIn(raw)) continue
            if (ADDRESS.containsMatchIn(raw)) continue
            val clean = raw.replace(Regex("[^\\p{L}\\p{N} &'.,-]"), " ").replace(Regex("\\s+"), " ").trim(' ', '.', ',', '-')
            if (clean.count { it.isLetter() } < 3) continue
            val cased = if (clean.none { it.isLowerCase() }) titleCase(clean) else clean
            return shorten(cased)
        }
        return null
    }

    /**
     * A date on the page. Numeric dates where day and month are both ≤ 12 (03/04/2026) are
     * ambiguous; the reading closest to today, and not in the future, wins, since scans are
     * usually of recent paper.
     */
    fun date(text: String, today: LocalDate): LocalDate? {
        val found = mutableListOf<LocalDate>()
        fun add(y: Int, m: Int, d: Int) {
            val year = if (y < 100) 2000 + y else y
            runCatching { LocalDate.of(year, m, d) }.getOrNull()
                ?.takeIf { it.year in 1990..today.year + 1 }?.let { found += it }
        }
        // 2026-11-14, 2026/11/14, 2026.11.14
        Regex("\\b(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})\\b").findAll(text).forEach {
            add(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
        }
        // Nov 14, 2026 / November 14 2026
        Regex("\\b([A-Za-z]{3,9})\\.? (\\d{1,2}),? (\\d{4})\\b").findAll(text).forEach {
            MONTHS[it.groupValues[1].lowercase().take(4).let { k -> if (k == "sept") k else k.take(3) }]
                ?.let { m -> add(it.groupValues[3].toInt(), m, it.groupValues[2].toInt()) }
        }
        // 14 Nov 2026 / 14-Nov-26
        Regex("\\b(\\d{1,2})[ -]([A-Za-z]{3,9})\\.?[ ,-]+(\\d{2,4})\\b").findAll(text).forEach {
            MONTHS[it.groupValues[2].lowercase().take(3)]
                ?.let { m -> add(it.groupValues[3].toInt(), m, it.groupValues[1].toInt()) }
        }
        // 14/11/2026 or 11/14/2026 or 11/14/26
        Regex("\\b(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2}|\\d{4})\\b").findAll(text).forEach {
            val a = it.groupValues[1].toInt(); val b = it.groupValues[2].toInt(); val y = it.groupValues[3].toInt()
            when {
                a > 12 -> add(y, b, a)          // day first
                b > 12 -> add(y, a, b)          // month first
                else -> { add(y, a, b); add(y, b, a) } // ambiguous: both, pick below
            }
        }
        val past = found.filter { !it.isAfter(today) }
        return (past.ifEmpty { found }).minByOrNull { kotlin.math.abs(it.toEpochDay() - today.toEpochDay()) }
    }

    private fun titleCase(s: String) = s.lowercase().split(' ').joinToString(" ") { w ->
        w.replaceFirstChar { it.titlecase() }
    }

    private fun shorten(s: String): String {
        if (s.length <= MAX_LEN) return s
        val cut = s.take(MAX_LEN)
        val space = cut.lastIndexOf(' ')
        return (if (space > 15) cut.take(space) else cut).trim()
    }

    /** True for names the app made up ("Scan 3"), which auto-naming may replace. */
    fun isDefault(title: String) = Regex("^(Scan|Import|Shared) \\d+$").matches(title.trim())
}
