package com.geodesk.scan.util

/** Parses "1-3, 5, 7-end" or "every 2" into 1-based inclusive ranges. */
object PageRanges {
    fun parse(input: String, pageCount: Int): List<IntRange> {
        val text = input.trim().lowercase()
        require(text.isNotEmpty()) { "Enter page ranges, e.g. 1-3, 4-6" }
        require(pageCount > 0) { "Document has no pages" }
        Regex("""every\s*(\d+)""").matchEntire(text)?.let {
            return everyN(it.groupValues[1].toInt(), pageCount)
        }
        return text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
            val bits = part.split('-').map { it.trim() }
            val start = bits[0].toIntOrNull()
            val end = when {
                bits.size == 1 -> start
                bits[1].isEmpty() || bits[1] == "end" -> pageCount
                else -> bits[1].toIntOrNull()
            }
            require(bits.size <= 2 && start != null && end != null) { "Can't read \"$part\"" }
            require(start in 1..pageCount && end in start..pageCount) { "\"$part\" is outside 1-$pageCount" }
            start..end
        }
    }

    fun everyN(n: Int, count: Int): List<IntRange> {
        require(n >= 1) { "N must be at least 1" }
        return (1..count step n).map { it..minOf(it + n - 1, count) }
    }
}
