package com.geodesk.scan.pdf

import android.graphics.BitmapFactory
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.ocr.OcrLine
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min

enum class PageSize(val label: String, val w: Float, val h: Float) {
    AUTO("Fit image", 0f, 0f),
    A4("A4", 595f, 842f),
    LETTER("Letter", 612f, 792f),
    LEGAL("Legal", 612f, 1008f),
}

enum class Quality(val label: String, val maxSide: Int, val jpeg: Float) {
    FULL("Full", 4096, 0.90f),
    HIGH("High", 2480, 0.90f),
    MEDIUM("Medium", 1700, 0.75f),
    LOW("Small", 1100, 0.60f),
}

data class ExportOptions(
    val fileName: String,
    val pageSize: PageSize = PageSize.AUTO,
    val quality: Quality = Quality.MEDIUM,
    val password: String? = null,
    /** Invisible OCR text layer so the PDF can be searched and text selected. */
    val searchable: Boolean = false,
    /** Diagonal semi-transparent text on every page, e.g. "DRAFT" or "FOR REVIEW". */
    val watermark: String? = null,
    /** Shrink images until the PDF fits, e.g. 5 MB for an expense system. Null = no limit. */
    val maxBytes: Long? = null,
)

/** One page to export: image path + optional OCR lines (normalized to that image). */
data class ExportPage(val imagePath: String, val lines: List<OcrLine>?)

object PdfExporter {
    /** Long side of an AUTO page in points (A4 height). */
    private const val AUTO_LONG_SIDE = 842f
    private const val MARGIN = 18f

    /** Opens the bundled Unicode TTF (set by ScanApp). Null = standard Helvetica only. */
    @Volatile var unicodeFont: (() -> InputStream)? = null

    /**
     * Image steps tried, largest first, when a size limit is set. The OCR text layer is reused
     * across attempts, so only the image encoding is repeated.
     */
    val SIZE_STEPS: List<Pair<Int, Float>> = listOf(
        2480 to 0.85f, 2000 to 0.78f, 1700 to 0.72f, 1400 to 0.65f, 1200 to 0.58f, 1000 to 0.5f, 850 to 0.45f, 700 to 0.4f,
    )

    /**
     * Writes the PDF. With [ExportOptions.maxBytes], retries at smaller image sizes until it fits.
     * Returns the image long side actually used.
     */
    fun exportWithinLimit(pages: List<ExportPage>, out: File, opts: ExportOptions, onStep: (Int) -> Unit = {}): Int {
        export(pages, out, opts, opts.quality.maxSide, opts.quality.jpeg)
        val limit = opts.maxBytes ?: return opts.quality.maxSide
        if (out.length() <= limit) return opts.quality.maxSide
        val steps = SIZE_STEPS.filter { it.first < opts.quality.maxSide }
        for ((i, step) in steps.withIndex()) {
            onStep(i + 1)
            export(pages, out, opts, step.first, step.second)
            if (out.length() <= limit) return step.first
        }
        return steps.lastOrNull()?.first ?: opts.quality.maxSide
    }

    fun export(pages: List<ExportPage>, out: File, opts: ExportOptions) =
        export(pages, out, opts, opts.quality.maxSide, opts.quality.jpeg)

    private fun export(pages: List<ExportPage>, out: File, opts: ExportOptions, maxSide: Int, jpeg: Float) {
        require(pages.isNotEmpty()) { "No pages to export" }
        PDDocument().use { doc ->
            val fonts = Fonts(doc)
            val watermarkState = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.18f }
            for (src in pages) {
                // Fast path: a stored JPEG that already fits is embedded byte-for-byte. No decode,
                // no second lossy compression. Used for High/Full quality only, so lower qualities
                // and size-limit retries still shrink the file.
                val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(src.imagePath, b)
                if (b.outWidth <= 0 || b.outHeight <= 0) continue
                val passthrough = b.outMimeType == "image/jpeg" && max(b.outWidth, b.outHeight) <= maxSide && jpeg >= 0.85f
                val bmp = if (passthrough) null else (BitmapIO.decodeFile(src.imagePath, maxSide) ?: continue)
                val imgW = bmp?.width ?: b.outWidth
                val imgH = bmp?.height ?: b.outHeight
                val landscape = imgW > imgH
                val (pw, ph) = when (opts.pageSize) {
                    PageSize.AUTO -> {
                        val s = AUTO_LONG_SIDE / max(imgW, imgH)
                        imgW * s to imgH * s
                    }
                    else -> if (landscape) opts.pageSize.h to opts.pageSize.w else opts.pageSize.w to opts.pageSize.h
                }
                val page = PDPage(PDRectangle(pw, ph))
                doc.addPage(page)
                val image = if (bmp == null) {
                    JPEGFactory.createFromByteArray(doc, File(src.imagePath).readBytes())
                } else {
                    JPEGFactory.createFromImage(doc, bmp, jpeg).also { bmp.recycle() }
                }
                val margin = if (opts.pageSize == PageSize.AUTO) 0f else MARGIN
                val s = min((pw - 2 * margin) / imgW, (ph - 2 * margin) / imgH)
                val dw = imgW * s
                val dh = imgH * s
                val ox = (pw - dw) / 2f
                val oy = (ph - dh) / 2f

                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(image, ox, oy, dw, dh)
                    if (opts.searchable) src.lines?.let { drawTextLayer(cs, fonts, it, ox, oy, dw, dh) }
                    opts.watermark?.takeIf { it.isNotBlank() }?.let {
                        drawWatermark(cs, fonts, it.trim(), pw, ph, watermarkState)
                    }
                }
            }
            opts.password?.takeIf { it.isNotBlank() }?.let { pw ->
                val policy = StandardProtectionPolicy(pw, pw, AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
            }
            doc.save(out)
        }
    }

    /**
     * Fonts for one document. Text that standard Helvetica can encode uses it (no embedding,
     * smallest PDF); anything else (accents beyond Latin-1, Greek, Cyrillic, symbols) uses the
     * bundled DejaVu Sans, embedded as a subset of only the glyphs used.
     */
    private class Fonts(private val doc: PDDocument) {
        private var unicode: PDFont? = null
        private var unicodeFailed = false
        private val encodable = HashMap<Char, Boolean>()

        fun unicode(): PDFont? {
            if (unicode == null && !unicodeFailed) {
                unicode = runCatching { unicodeFont?.invoke()?.use { PDType0Font.load(doc, it, true) } }.getOrNull()
                unicodeFailed = unicode == null
            }
            return unicode
        }

        /** Picks a font and returns the text with any still-unencodable characters as '?'. */
        fun pick(text: String, standard: PDFont): Pair<PDFont, String> {
            if (isWinAnsi(text)) return standard to text
            val u = unicode() ?: return standard to winAnsi(text)
            val clean = buildString {
                for (c in text) {
                    val ok = encodable.getOrPut(c) { runCatching { u.encode(c.toString()); true }.getOrDefault(false) }
                    append(if (ok) c else '?')
                }
            }
            return u to clean
        }
    }

    /**
     * Invisible text (render mode NEITHER) stretched to each OCR line box, so search hits and
     * text selection line up with the scanned words.
     */
    private fun drawTextLayer(
        cs: PDPageContentStream, fonts: Fonts, lines: List<OcrLine>, ox: Float, oy: Float, dw: Float, dh: Float,
    ) {
        for (line in lines) {
            if (line.text.isBlank()) continue
            val (font, text) = fonts.pick(line.text, PDType1Font.HELVETICA)
            val boxW = (line.r - line.l) * dw
            val boxH = (line.b - line.t) * dh
            if (boxW <= 1f || boxH <= 1f) continue
            try {
                val unitWidth = font.getStringWidth(text) / 1000f
                if (unitWidth <= 0f) continue
                val x = ox + line.l * dw
                val baseline = oy + (1f - line.b) * dh + boxH * 0.2f
                cs.beginText()
                cs.setRenderingMode(RenderingMode.NEITHER)
                cs.setFont(font, 1f)
                cs.setTextMatrix(Matrix(boxW / unitWidth, 0f, 0f, boxH, x, baseline))
                cs.showText(text)
                cs.endText()
            } catch (e: Exception) {
                // Skip a line that can't be encoded; the rest stay searchable.
                runCatching { cs.endText() }
            }
        }
    }

    private fun drawWatermark(
        cs: PDPageContentStream, fonts: Fonts, text: String, pw: Float, ph: Float, state: PDExtendedGraphicsState,
    ) {
        val (font, safe) = fonts.pick(text, PDType1Font.HELVETICA_BOLD)
        val diag = kotlin.math.sqrt(pw * pw + ph * ph)
        val unit = font.getStringWidth(safe) / 1000f
        if (unit <= 0f) return
        val size = (diag * 0.6f / unit).coerceIn(24f, 140f)
        cs.saveGraphicsState()
        cs.setGraphicsStateParameters(state)
        cs.setNonStrokingColor(0.55f, 0.1f, 0.1f)
        cs.beginText()
        cs.setFont(font, size)
        val m = Matrix.getRotateInstance(Math.atan2(ph.toDouble(), pw.toDouble()), pw / 2f, ph / 2f)
        m.translate(-unit * size / 2f, -size / 3f)
        cs.setTextMatrix(m)
        cs.showText(safe)
        cs.endText()
        cs.restoreGraphicsState()
    }

    private fun isWinAnsi(s: String) = s.all { it.code in 32..126 || it.code in 160..255 }

    /** Keep only characters the standard 14 fonts can encode (WinAnsi). */
    private fun winAnsi(s: String): String = buildString {
        for (c in s) append(if (c.code in 32..126 || c.code in 160..255) c else '?')
    }
}
