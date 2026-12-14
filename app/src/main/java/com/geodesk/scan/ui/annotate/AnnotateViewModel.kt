package com.geodesk.scan.ui.annotate

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.imaging.Ann
import com.geodesk.scan.imaging.AnnotationRenderer
import com.geodesk.scan.imaging.Annotations
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.imaging.Pt
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.NavEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Tool(val label: String) {
    SELECT("Move"), PEN("Pen"), HIGHLIGHT("Highlight"), ARROW("Arrow"), TEXT("Text"), SIGN("Sign")
}

val INK_COLORS = listOf(
    0xFF111111.toInt(), 0xFF1D4ED8.toInt(), 0xFFDC2626.toInt(), 0xFF15803D.toInt(), 0xFFF97316.toInt(),
)
val HIGHLIGHT_COLORS = listOf(0xFFFDE047.toInt(), 0xFF86EFAC.toInt(), 0xFFF9A8D4.toInt(), 0xFF7DD3FC.toInt())

class AnnotateViewModel(private val repo: ScanRepository, private val pageId: Long) : BaseViewModel() {
    var image by mutableStateOf<ImageBitmap?>(null); private set
    /** Page width / height, to convert widths into normalized heights. */
    var pageAspect by mutableFloatStateOf(1f); private set

    var items by mutableStateOf(listOf<Ann>()); private set
    var draft by mutableStateOf<Ann?>(null); private set
    var selectedId by mutableStateOf<Long?>(null)
    var tool by mutableStateOf(Tool.PEN); private set
    var inkColor by mutableIntStateOf(INK_COLORS[0])
    var highlightColor by mutableIntStateOf(HIGHLIGHT_COLORS[0])
    var signatures by mutableStateOf(listOf<File>()); private set

    private val history = ArrayDeque<List<Ann>>()
    var canUndo by mutableStateOf(false); private set
    private var saved = emptyList<Ann>()
    val hasChanges: Boolean get() = items != saved

    val selected: Ann? get() = items.firstOrNull { it.id == selectedId }

    init {
        viewModelScope.launch {
            val page = repo.getPage(pageId)
            if (page == null) {
                messages.emit("Page not found"); nav.emit(NavEvent.Back); return@launch
            }
            val bmp = withContext(Dispatchers.IO) { BitmapIO.decodeFile(page.processedPath, 2000) }
            if (bmp == null) {
                messages.emit("Image file missing"); nav.emit(NavEvent.Back); return@launch
            }
            pageAspect = bmp.width.toFloat() / bmp.height
            val loaded = Annotations.decode(page.annotations)
            withContext(Dispatchers.IO) { AnnotationRenderer.preload(loaded) }
            items = loaded
            saved = items
            image = bmp.asImageBitmap()
            refreshSignatures()
        }
    }

    fun chooseTool(t: Tool) {
        tool = t
        if (t != Tool.SELECT) selectedId = null
    }

    private fun commit(newItems: List<Ann>) {
        history.addLast(items)
        if (history.size > 60) history.removeFirst()
        items = newItems
        canUndo = true
    }

    fun undo() {
        val prev = history.removeLastOrNull() ?: return
        items = prev
        canUndo = history.isNotEmpty()
        if (selected == null) selectedId = null
    }

    // ---- Freehand / arrow ----
    fun startStroke(p: Pt) {
        draft = when (tool) {
            Tool.PEN -> Ann.Ink(Annotations.newId(), listOf(p), inkColor, 0.004f, false)
            Tool.HIGHLIGHT -> Ann.Ink(Annotations.newId(), listOf(p), highlightColor, 0.028f, true)
            Tool.ARROW -> Ann.Arrow(Annotations.newId(), p, p, inkColor, 0.005f)
            else -> null
        }
    }

    fun extendStroke(p: Pt) {
        draft = when (val d = draft) {
            is Ann.Ink -> {
                // Highlighter draws a straight line at any angle (rotated or slanted text), and
                // snaps to exactly horizontal or vertical when within ~6 degrees.
                if (d.highlighter) d.copy(points = listOf(d.points.first(), snapStraight(d.points.first(), p)))
                else d.copy(points = d.points + p)
            }
            is Ann.Arrow -> d.copy(to = p)
            else -> d
        }
    }

    private fun snapStraight(start: Pt, end: Pt): Pt {
        // Compare angles on screen: x is relative to page width, y to page height.
        val dx = (end.x - start.x) * pageAspect
        val dy = end.y - start.y
        val deg = Math.toDegrees(kotlin.math.atan2(kotlin.math.abs(dy).toDouble(), kotlin.math.abs(dx).toDouble()))
        return when {
            deg < 6.0 -> Pt(end.x, start.y)
            deg > 84.0 -> Pt(start.x, end.y)
            else -> end
        }
    }

    fun endStroke() {
        val d = draft ?: return
        draft = null
        val tiny = d is Ann.Arrow && kotlin.math.hypot((d.to.x - d.from.x).toDouble(), (d.to.y - d.from.y).toDouble()) < 0.01
        if (!tiny) commit(items + d)
    }

    // ---- Placed items ----
    fun addLabel(at: Pt, text: String) {
        if (text.isBlank()) return
        val a = Ann.Label(Annotations.newId(), at, text.trim(), inkColor, 0.035f)
        commit(items + a)
        selectAfterPlace(a)
    }

    /** Places a COPY of the library signature, so deleting it from the library is safe. */
    fun addSignature(at: Pt, libraryFile: File) = launchQuiet {
        val file = repo.copySignatureForPage(libraryFile)
        placePicture(at, file)
    }

    private suspend fun placePicture(at: Pt, file: File) {
        withContext(Dispatchers.IO) { AnnotationRenderer.preload(listOf(Ann.Picture(0, at, 0.1f, 1f, file.path))) }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return message("Signature file missing")
        val width = 0.32f
        val aspect = o.outHeight.toFloat() / o.outWidth
        val hNorm = width * aspect * pageAspect // picture height as a fraction of page height
        val pos = Pt((at.x - width / 2).coerceIn(0f, 1f - width), (at.y - hNorm / 2).coerceIn(0f, 1f))
        val a = Ann.Picture(Annotations.newId(), pos, width, aspect, file.path)
        commit(items + a)
        selectAfterPlace(a)
    }

    /** After placing text/signature, switch to Move so it can be positioned right away. */
    private fun selectAfterPlace(a: Ann) {
        tool = Tool.SELECT
        selectedId = a.id
    }

    // ---- Move / resize / delete selected ----
    fun beginMove() {
        history.addLast(items)
        canUndo = true
    }

    fun moveSelected(dx: Float, dy: Float) {
        val id = selectedId ?: return
        items = items.map { if (it.id == id) Annotations.translate(it, dx, dy) else it }
    }

    fun scaleSelected(f: Float) {
        val id = selectedId ?: return
        commit(items.map { if (it.id == id) Annotations.scale(it, f) else it })
    }

    fun deleteSelected() {
        val id = selectedId ?: return
        commit(items.filterNot { it.id == id })
        selectedId = null
    }

    // ---- Signatures ----
    private fun refreshSignatures() {
        signatures = repo.listSignatures()
    }

    fun saveNewSignature(bitmap: Bitmap, at: Pt) = launchBusy("Saving signature…") {
        val file = repo.saveSignature(bitmap)
        bitmap.recycle()
        refreshSignatures()
        placePicture(at, repo.copySignatureForPage(file))
    }

    fun deleteSignature(file: File) {
        repo.deleteSignature(file)
        refreshSignatures()
    }

    fun clearAll() {
        if (items.isNotEmpty()) commit(emptyList())
        selectedId = null
    }

    fun save() = launchBusy("Saving annotations…") {
        repo.saveAnnotations(pageId, items)
        saved = items
        nav.emit(NavEvent.Back)
    }
}
