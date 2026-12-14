package com.geodesk.scan.ui.share

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.util.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Imports files shared into the app. Activity-scoped, so the import keeps running if the
 * phone is rotated mid-import (it used to be cancelled, leaving a half-built document).
 * Images go into one new document; each PDF becomes its own document. Shares arriving
 * during an import are queued and imported in order.
 */
class ShareImportViewModel(private val repo: ScanRepository) : ViewModel() {
    private var label by mutableStateOf<String?>(null)
    private var waiting by mutableIntStateOf(0)
    /** Progress text, with how many more shares are queued. */
    val busy: String? get() = label?.let { if (waiting > 0) "$it (+$waiting waiting)" else it }
    val openDocument = MutableSharedFlow<Long>(replay = 1, extraBufferCapacity = 1)
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Shares that arrive while one is importing wait here instead of being dropped. */
    private val queue = ArrayDeque<List<Uri>>()
    private var running = false

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        queue.addLast(uris)
        if (running) {
            waiting = queue.size
            return
        }
        running = true
        viewModelScope.launch {
            try {
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    waiting = queue.size
                    importOne(next)
                }
            } finally {
                running = false
                waiting = 0
                label = null
            }
        }
    }

    private suspend fun importOne(uris: List<Uri>) {
        try {
            var lastDoc: Long? = null
            val (pdfs, images) = uris.partition { Share.isPdf(repo.context, it) }
            if (images.isNotEmpty()) {
                label = "Importing ${images.size} image(s)…"
                val id = repo.createDocument(repo.defaultTitle("Shared"))
                try {
                    repo.addPhotoPages(id, images)
                    lastDoc = id
                } catch (e: Throwable) {
                    withContext(NonCancellable) { repo.deleteForever(listOf(id)) }
                    throw e
                }
            }
            pdfs.forEachIndexed { i, uri ->
                label = "Importing PDF ${i + 1} of ${pdfs.size}…"
                lastDoc = repo.importPdf(uri)
            }
            lastDoc?.let { openDocument.emit(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errors.emit(e.message ?: "Couldn't import shared file")
        }
    }

    /** Clears the replayed "open document" once the UI has navigated. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun consumed() = openDocument.resetReplayCache()
}
