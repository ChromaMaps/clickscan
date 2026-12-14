package com.geodesk.scan.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * File-name template, e.g. "{Site}_{KP}_{date}".
 * Built-in tokens: {title} {folder} {date} {time} {pages}.
 * Any other token {Key} is filled from a document tag written as "Key:Value" or "Key=Value"
 * (case-insensitive). Unknown tokens are dropped and leftover separators tidied up.
 */
object FileNameTemplate {
    val BUILT_IN = listOf("{title}", "{folder}", "{date}", "{time}", "{pages}")

    fun apply(
        template: String,
        title: String,
        folder: String?,
        tags: List<String>,
        pages: Int,
        now: Date = Date(),
    ): String {
        val tagMap = tags.mapNotNull { t ->
            val i = t.indexOfFirst { it == ':' || it == '=' }
            if (i > 0) t.substring(0, i).trim().lowercase() to t.substring(i + 1).trim() else null
        }.toMap()
        val filled = Regex("""\{([^{}]+)\}""").replace(template) { m ->
            when (val key = m.groupValues[1].trim().lowercase()) {
                "title" -> title
                "folder" -> folder.orEmpty()
                "date" -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)
                "time" -> SimpleDateFormat("HHmm", Locale.US).format(now)
                "pages" -> "${pages}p"
                else -> tagMap[key].orEmpty()
            }
        }
        return filled
            .replace(Regex("""([_\- ])[_\- ]+"""), "$1") // collapse "__" left by empty tokens
            .trim('_', '-', ' ')
            .ifBlank { title.ifBlank { "Scan" } }
    }
}
