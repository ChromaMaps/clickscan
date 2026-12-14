package com.geodesk.scan.ui.document

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.data.DocumentEntity
import com.geodesk.scan.data.FolderEntity
import com.geodesk.scan.data.PageEntity
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.pdf.ExportOptions
import com.geodesk.scan.pdf.Quality
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.NavEvent
import com.geodesk.scan.util.PageRanges
import com.geodesk.scan.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class ExportTarget { EMAIL, ONEDRIVE, SAVE, SHARE }

class DocumentViewModel(private val repo: ScanRepository, val docId: Long) : BaseViewModel() {
    val document: StateFlow<DocumentEntity?> =
        repo.observeDocument(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val pages: StateFlow<List<PageEntity>> =
        repo.observePages(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val folders: StateFlow<List<FolderEntity>> =
        repo.observeFolders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val exportReady = MutableSharedFlow<Pair<File, ExportTarget>>(extraBufferCapacity = 1)
    val shareImages = MutableSharedFlow<List<File>>(extraBufferCapacity = 1)
    val printReady = MutableSharedFlow<File>(extraBufferCapacity = 1)
    /** Emits the template-based file name when the export dialog should open. */
    val openExport = MutableSharedFlow<String>(extraBufferCapacity = 1)

    val settings get() = repo.settings

    // ---- Adding pages ----
    fun addScanned(uris: List<Uri>) = launchBusy("Adding ${uris.size} page(s)…") { repo.addScannedPages(docId, uris) }
    fun addGallery(uris: List<Uri>) = launchBusy("Importing ${uris.size} image(s)…") { repo.addPhotoPages(docId, uris) }
    fun addIdCard(front: Uri, back: Uri, cropped: Boolean) =
        launchBusy("Building ID card page…") { repo.addIdCard(docId, front, back, !cropped) }

    // ---- Page operations ----
    fun rotate(ids: Set<Long>, delta: Int = 90) = launchBusy("Rotating…") { repo.rotatePages(ids, delta) }

    /** Drag-to-reorder drop. Quick DB-only op, so no blocking dialog. */
    fun reorder(orderedIds: List<Long>) = launchQuiet { repo.reorderPages(docId, orderedIds) }

    fun deletePages(ids: Set<Long>) = launchBusy("Deleting…") { repo.deletePages(docId, ids) }

    fun applyFilter(ids: Set<Long>?, filter: ScanFilter) = launchBusy("Applying filter…") {
        val target = ids ?: pages.value.map { it.id }
        repo.applyFilter(target, filter) { i, n -> progress("Applying ${filter.label} $i of $n…") }
        messages.emit("${filter.label} applied to ${target.size} page(s)")
    }

    fun autoCrop(ids: Set<Long>?) = launchBusy("Detecting edges…") {
        val target = ids ?: pages.value.map { it.id }
        val r = repo.autoCrop(target) { i, total -> progress("Detecting edges $i of $total…") }
        messages.emit(
            listOfNotNull(
                "Cropped ${r.cropped} of ${target.size}",
                if (r.skippedPreCropped > 0) "${r.skippedPreCropped} already cropped (skipped)" else null,
                if (r.noEdges > 0) "${r.noEdges} had no clear edges" else null,
            ).joinToString(" · ")
        )
    }

    fun extract(ids: Set<Long>, title: String, removeFromSource: Boolean) = launchBusy("Extracting…") {
        val id = repo.extractPages(docId, ids, title.ifBlank { "${document.value?.title ?: "Scan"} (extract)" }, removeFromSource)
        nav.emit(NavEvent.Document(id))
    }

    fun split(rangesText: String) = launchBusy("Splitting…") {
        val ranges = PageRanges.parse(rangesText, pages.value.size)
        val ids = repo.splitDocument(docId, ranges)
        messages.emit("Created ${ids.size} new document(s) in your library")
    }

    // ---- Document operations ----
    fun rename(title: String) = launchQuiet { repo.renameDocument(docId, title) }
    fun setTags(tags: String) = launchQuiet { repo.setTags(docId, tags) }
    fun moveTo(folderId: Long?) = launchQuiet { repo.moveToFolder(listOf(docId), folderId) }
    fun createFolderAndMove(name: String) = launchQuiet {
        repo.moveToFolder(listOf(docId), repo.createFolder(name))
    }

    fun deleteDocument() = launchBusy("Deleting…") {
        repo.trashDocuments(listOf(docId))
        nav.emit(NavEvent.Back)
    }

    fun requestExport() = viewModelScope.launch { openExport.emit(repo.suggestedFileName(docId)) }

    fun export(opts: ExportOptions, target: ExportTarget, pageIds: Set<Long>?) = launchBusy("Preparing…") {
        opts.watermark?.let { repo.settings.lastWatermark = it }
        val result = repo.exportPdf(docId, opts, pageIds) { progress(it) }
        val mb = "%.1f MB".format(result.file.length() / 1_000_000.0)
        when {
            result.overLimit -> messages.emit("Still $mb at the smallest size. Try fewer pages per PDF.")
            result.shrunkTo != null -> messages.emit("Shrunk to $mb to fit the size limit")
        }
        exportReady.emit(result.file to target)
    }

    fun exportImages(pageIds: Set<Long>?) = launchBusy("Preparing images…") {
        shareImages.emit(repo.exportImages(docId, pageIds))
    }

    /** Subject and body for Email export. */
    fun emailText(file: File): Pair<String, String> {
        val title = file.nameWithoutExtension
        return title to "Attached: ${file.name}"
    }

    /** Builds a print-ready PDF (High quality, no hidden text) and opens Android's print screen. */
    fun print() = launchBusy("Preparing to print…") {
        val s = repo.settings
        val opts = ExportOptions(
            fileName = repo.suggestedFileName(docId), pageSize = s.pageSize, quality = Quality.HIGH, searchable = false,
        )
        printReady.emit(repo.exportPdf(docId, opts) { progress(it) }.file)
    }

    /** All pages as one tall image, shared like any photo. */
    fun longImage() = launchBusy("Stacking pages…") {
        shareImages.emit(listOf(repo.exportLongImage(docId)))
    }

    fun copyToUri(file: File, uri: Uri) = launchBusy("Saving…") {
        withContext(Dispatchers.IO) { Share.copyFileToUri(repo.context, file, uri) }
        messages.emit("Saved ${file.name}")
    }
}
