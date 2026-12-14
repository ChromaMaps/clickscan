package com.geodesk.scan.ui.edit

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.imaging.EdgeDetector
import com.geodesk.scan.imaging.ImageProcessor
import com.geodesk.scan.imaging.Quad
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.NavEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PageEditViewModel(private val repo: ScanRepository, private val pageId: Long) : BaseViewModel() {
    /** Display-resolution copy of the ORIGINAL image; quad is normalized so it maps to full-res too. */
    private var source: Bitmap? = null

    var image by mutableStateOf<ImageBitmap?>(null); private set
    var quad by mutableStateOf(Quad.FULL)
    var filter by mutableStateOf(ScanFilter.ORIGINAL); private set
    var rotation by mutableIntStateOf(0); private set
    var preview by mutableStateOf<ImageBitmap?>(null); private set
    var previewBusy by mutableStateOf(false); private set
    var hasAnnotations by mutableStateOf(false); private set

    // Values as loaded, used to detect unsaved edits.
    private var savedQuad = Quad.FULL
    private var savedFilter = ScanFilter.ORIGINAL
    private var savedRotation = 0

    val hasChanges: Boolean
        get() = image != null && (!quad.near(savedQuad) || filter != savedFilter || rotation != savedRotation)

    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            val page = repo.getPage(pageId)
            if (page == null) {
                messages.emit("Page not found"); nav.emit(NavEvent.Back); return@launch
            }
            val bmp = withContext(Dispatchers.IO) { BitmapIO.decodeFile(page.originalPath, 2400) }
            if (bmp == null) {
                messages.emit("Image file missing"); nav.emit(NavEvent.Back); return@launch
            }
            source = bmp
            quad = Quad.decode(page.corners) ?: Quad.FULL
            filter = ScanFilter.from(page.filter)
            rotation = page.rotation
            hasAnnotations = page.annotations != null
            savedQuad = quad; savedFilter = filter; savedRotation = rotation
            image = bmp.asImageBitmap()
            refreshPreview()
        }
    }

    fun autoDetect() {
        val s = source ?: return
        viewModelScope.launch {
            val q = withContext(Dispatchers.Default) { EdgeDetector.detect(s) }
            if (q != null) quad = q else messages.emit("No document edges found. Drag the corners manually.")
        }
    }

    fun fullPage() { quad = Quad.FULL }

    fun rotate() {
        rotation = (rotation + 90) % 360
        refreshPreview()
    }

    fun chooseFilter(f: ScanFilter) {
        filter = f
        refreshPreview()
    }

    fun refreshPreview() {
        val s = source ?: return
        val q = quad.takeUnless { it.isFull() || !it.isConvex() }
        val f = filter
        val r = rotation
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            previewBusy = true
            try {
                val out = withContext(Dispatchers.Default) { ImageProcessor.renderBitmap(s, q, f, r, 1800) }
                preview = out.asImageBitmap() // old preview bitmap is left to GC (may still be drawing)
            } finally {
                previewBusy = false
            }
        }
    }

    /** Saves if needed, then runs [after] (Back, or open the annotation editor). */
    fun save(after: NavEvent = NavEvent.Back, onDone: (() -> Unit)? = null) {
        if (!quad.isConvex()) {
            message("Borders cross over. Fix the corners first.")
            return
        }
        if (!hasChanges) {
            if (onDone != null) onDone() else nav.tryEmit(after)
            return
        }
        launchBusy("Saving page…") {
            repo.updatePageEdits(pageId, quad.takeUnless { it.isFull() }, filter, rotation)
            savedQuad = quad; savedFilter = filter; savedRotation = rotation
            if (onDone != null) onDone() else nav.emit(after)
        }
    }
}
