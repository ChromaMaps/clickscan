package com.geodesk.scan.ui.tools

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.geodesk.scan.data.FileStore
import com.geodesk.scan.data.safeFileName
import com.geodesk.scan.pdf.PdfTools
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.util.PageRanges
import com.geodesk.scan.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.File

data class PickedPdf(val uri: Uri, val name: String, val pages: Int?, val error: String?)

/**
 * Results are written to a cache file FIRST, then the "Save as" picker opens. The pending file
 * path lives in [SavedStateHandle], so saving still works if Android kills the app while the
 * picker is open.
 */
class PdfToolsViewModel(
    private val app: Context,
    private val files: FileStore,
    private val state: SavedStateHandle,
) : BaseViewModel() {
    val mergeList = mutableStateListOf<PickedPdf>()
    var splitSource by mutableStateOf<PickedPdf?>(null); private set

    val saveRequests = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val shareRequests = MutableSharedFlow<List<File>>(extraBufferCapacity = 1)

    private var pendingPath: String?
        get() = state[KEY_PENDING]
        set(v) { state[KEY_PENDING] = v }

    private suspend fun describe(uri: Uri): PickedPdf = withContext(Dispatchers.IO) {
        val name = Share.displayName(app, uri) ?: "document.pdf"
        try {
            PickedPdf(uri, name, PdfTools.pageCount(app, uri), null)
        } catch (e: Exception) {
            PickedPdf(uri, name, null, e.message ?: "Unreadable PDF")
        }
    }

    fun addToMerge(uris: List<Uri>) = launchBusy("Reading PDFs…") { uris.forEach { mergeList += describe(it) } }
    fun moveMerge(index: Int, delta: Int) {
        val to = index + delta
        if (to in mergeList.indices) mergeList.add(to, mergeList.removeAt(index))
    }
    fun removeMerge(index: Int) { mergeList.removeAt(index) }

    fun pickSplit(uri: Uri) = launchBusy("Reading PDF…") { splitSource = describe(uri) }

    fun requestMerge() {
        if (mergeList.size < 2) return message("Pick at least 2 PDFs")
        mergeList.firstOrNull { it.error != null }?.let { return message("${it.name}: ${it.error}") }
        val uris = mergeList.map { it.uri }
        produceThenSave("Merging…", "merged.pdf") { out -> PdfTools.merge(app, uris, out) }
    }

    fun split(rangesText: String) {
        val src = splitSource ?: return
        val count = src.pages ?: return message(src.error ?: "Unreadable PDF")
        launchBusy("Splitting…") {
            val ranges = PageRanges.parse(rangesText, count)
            val outDir = files.newExportDir("split")
            val base = safeFileName(src.name.removeSuffix(".pdf"))
            val result = withContext(Dispatchers.IO) { PdfTools.split(app, src.uri, ranges, outDir, base) }
            shareRequests.emit(result)
        }
    }

    private fun produceThenSave(label: String, name: String, produce: (File) -> Unit) = launchBusy(label) {
        val out = File(files.newExportDir("tools"), safeFileName(name.removeSuffix(".pdf")) + ".pdf")
        withContext(Dispatchers.IO) { produce(out) }
        pendingPath = out.path
        saveRequests.emit(out.name)
    }

    fun onSaveTarget(uri: Uri?) {
        val path = pendingPath ?: return
        pendingPath = null
        if (uri == null) return
        val file = File(path)
        if (!file.exists()) return message("Result expired. Please run the tool again.")
        launchBusy("Saving…") {
            withContext(Dispatchers.IO) { Share.copyFileToUri(app, file, uri) }
            messages.emit("Saved ${file.name}")
        }
    }

    private companion object {
        const val KEY_PENDING = "pending_save_path"
    }
}
