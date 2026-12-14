package com.geodesk.scan.ui.library

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.data.DocumentSummary
import com.geodesk.scan.data.FolderEntity
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.NavEvent
import com.geodesk.scan.pdf.ExportOptions
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Folder filter: [ALL] or a folder id. */
const val ALL = -1L

class LibraryViewModel(private val repo: ScanRepository) : BaseViewModel() {
    val query = MutableStateFlow("")
    val folderFilter = MutableStateFlow(ALL)

    val folders: StateFlow<List<FolderEntity>> =
        repo.observeFolders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Documents whose page text matches the search, with a snippet. Debounced while typing. */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val textHits: StateFlow<Map<Long, String>> = query
        .debounce(250)
        .mapLatest { q -> runCatching { repo.searchText(q) }.getOrDefault(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Title, tag OR page-text search, within the selected folder. */
    val docs: StateFlow<List<DocumentSummary>> =
        combine(repo.observeSummaries(), query, folderFilter, textHits) { list, q, folder, hits ->
            val term = q.trim()
            list.filter { s ->
                (folder == ALL || s.doc.folderId == folder) &&
                    (term.isEmpty() || s.doc.title.contains(term, true) || s.doc.tags.contains(term, true) || s.doc.id in hits)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** New documents go into the folder you are looking at. */
    private val targetFolder: Long? get() = folderFilter.value.takeIf { it != ALL }
    fun currentFolder(): Long? = targetFolder

    /** Creates a document and fills it; removes the empty document if filling fails. */
    private suspend fun <T> newDocument(title: String, fill: suspend (Long) -> T): Pair<Long, T> {
        val id = repo.createDocument(title, targetFolder)
        return try {
            id to fill(id)
        } catch (e: Throwable) {
            // NonCancellable: if the import was cancelled, the cleanup must still run.
            withContext(NonCancellable) { repo.deleteForever(listOf(id)) }
            throw e
        }
    }

    fun onScanned(uris: List<Uri>) = launchBusy("Saving scan…") {
        val (id, _) = newDocument(repo.defaultTitle()) { repo.addScannedPages(it, uris) }
        nav.emit(NavEvent.Document(id))
    }

    fun onGallery(uris: List<Uri>) = launchBusy("Importing ${uris.size} image(s)…") {
        val (id, _) = newDocument(repo.defaultTitle("Import")) { repo.addPhotoPages(it, uris) }
        nav.emit(NavEvent.Document(id))
    }

    fun onIdCard(front: Uri, back: Uri, cropped: Boolean) = launchBusy("Building ID card page…") {
        val (id, _) = newDocument(repo.defaultTitle("ID card")) { repo.addIdCard(it, front, back, !cropped) }
        nav.emit(NavEvent.Document(id))
    }

    fun onPdf(uri: Uri) = launchBusy("Importing PDF…") {
        nav.emit(NavEvent.Document(repo.importPdf(uri, targetFolder)))
    }

    fun trash(ids: List<Long>) = launchBusy("Moving to Recently deleted…") {
        repo.trashDocuments(ids)
        messages.emit("${ids.size} moved to Recently deleted")
    }

    fun merge(ids: List<Long>, title: String, deleteSources: Boolean) = launchBusy("Merging…") {
        val id = repo.mergeDocuments(ids, title.ifBlank { repo.defaultTitle("Merged") }, deleteSources, targetFolder)
        nav.emit(NavEvent.Document(id))
    }

    fun moveTo(ids: List<Long>, folderId: Long?) = launchQuiet { repo.moveToFolder(ids, folderId) }

    fun createFolderAndMove(name: String, ids: List<Long>) = launchQuiet {
        val f = repo.createFolder(name)
        if (ids.isNotEmpty()) repo.moveToFolder(ids, f)
        folderFilter.value = f
    }

    fun renameFolder(id: Long, name: String) = launchQuiet { repo.renameFolder(id, name) }

    fun deleteFolder(id: Long) = launchQuiet {
        repo.deleteFolder(id)
        if (folderFilter.value == id) folderFilter.value = ALL
    }

    suspend fun nextMergeTitle() = repo.defaultTitle("Merged")

    /** PDFs ready to share, one per selected document, built with the Settings defaults. */
    val shareReady = MutableSharedFlow<List<File>>(extraBufferCapacity = 1)

    fun share(ids: List<Long>) = launchBusy("Preparing ${ids.size} PDF(s)…") {
        val s = repo.settings
        val files = ids.mapIndexed { i, id ->
            progress("Preparing PDF ${i + 1} of ${ids.size}…")
            val opts = ExportOptions(
                fileName = repo.suggestedFileName(id), pageSize = s.pageSize, quality = s.quality,
                searchable = s.searchable, maxBytes = s.sizeLimitMb.takeIf { it > 0 }?.let { it * 1_000_000L },
            )
            repo.exportPdf(id, opts).file
        }
        shareReady.emit(files)
    }
}
