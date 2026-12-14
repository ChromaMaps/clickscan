package com.geodesk.scan.pdf

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File

/** Operates directly on existing PDF files (keeps vector text intact, unlike rasterizing). */
object PdfTools {
    private const val MAIN_MEMORY = 48L * 1024 * 1024

    fun open(context: Context, uri: Uri, password: String = ""): PDDocument {
        val input = context.contentResolver.openInputStream(uri) ?: error("Can't open file")
        return input.use {
            try {
                PDDocument.load(it, password, MemoryUsageSetting.setupMixed(MAIN_MEMORY).setTempDir(context.cacheDir))
            } catch (e: InvalidPasswordException) {
                throw IllegalStateException(
                    if (password.isEmpty()) "PDF is password protected" else "Wrong password"
                )
            }
        }
    }

    fun pageCount(context: Context, uri: Uri): Int = open(context, uri).use { it.numberOfPages }

    fun merge(context: Context, uris: List<Uri>, out: File) {
        val sources = mutableListOf<PDDocument>()
        try {
            uris.forEach { sources += open(context, it) }
            PDDocument().use { dest ->
                val merger = PDFMergerUtility()
                sources.forEach { merger.appendDocument(dest, it) }
                dest.save(out)
            }
        } finally {
            sources.forEach { runCatching { it.close() } }
        }
    }

    fun split(context: Context, uri: Uri, ranges: List<IntRange>, outDir: File, baseName: String): List<File> =
        open(context, uri).use { src ->
            ranges.map { r ->
                PDDocument().use { dst ->
                    for (p in r) dst.importPage(src.getPage(p - 1))
                    val label = if (r.first == r.last) "p${r.first}" else "p${r.first}-${r.last}"
                    File(outDir, "${baseName}_$label.pdf").also { dst.save(it) }
                }
            }
        }


}
