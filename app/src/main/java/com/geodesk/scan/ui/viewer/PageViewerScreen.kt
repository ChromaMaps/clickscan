package com.geodesk.scan.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.data.DocumentEntity
import com.geodesk.scan.data.PageEntity
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.data.outputPath
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.pdf.ExportOptions
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.ZoomableBox
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File

class PageViewerViewModel(private val repo: ScanRepository, val docId: Long) : BaseViewModel() {
    val document: StateFlow<DocumentEntity?> =
        repo.observeDocument(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val pages: StateFlow<List<PageEntity>> =
        repo.observePages(docId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val shareReady = MutableSharedFlow<File>(extraBufferCapacity = 1)

    fun rotate(pageId: Long) = launchBusy("Rotating…") { repo.rotatePages(listOf(pageId), 90) }

    /** One-page PDF with the Settings defaults. */
    fun sharePage(pageId: Long, number: Int) = launchBusy("Preparing PDF…") {
        val s = repo.settings
        val name = repo.suggestedFileName(docId) + "_p$number"
        val opts = ExportOptions(
            fileName = name, pageSize = s.pageSize, quality = s.quality, searchable = s.searchable,
            maxBytes = s.sizeLimitMb.takeIf { it > 0 }?.let { it * 1_000_000L },
        )
        shareReady.emit(repo.exportPdf(docId, opts, setOf(pageId)).file)
    }
}

/**
 * Swipe through the pages like a PDF. Pinch or double-tap to zoom; the pager only turns pages
 * when the current page isn't zoomed. Edit opens borders and filters for the page on screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageViewerScreen(
    docId: Long,
    startPageId: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onAnnotate: (Long) -> Unit,
) {
    val repo = LocalRepository.current
    val vm: PageViewerViewModel = viewModel { PageViewerViewModel(repo, docId) }
    val pages by vm.pages.collectAsStateWithLifecycle()
    val doc by vm.document.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    CollectEvents(vm, snackbar) { }
    LaunchedEffect(vm) { vm.shareReady.collect { Share.files(context, listOf(it), "application/pdf") } }

    if (pages.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val start = remember(pages.isNotEmpty()) { pages.indexOfFirst { it.id == startPageId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { pages.size }
    val current = pages.getOrNull(pager.currentPage.coerceAtMost(pages.lastIndex))
    var zoomed by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(doc?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Page ${pager.currentPage + 1} of ${pages.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { current?.let { vm.sharePage(it.id, pager.currentPage + 1) } }) {
                        Icon(Icons.Outlined.Share, "Share this page")
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Action(Icons.Outlined.Crop, "Edit") { current?.let { onEdit(it.id) } }
                    Action(Icons.Outlined.Draw, "Annotate") { current?.let { onAnnotate(it.id) } }
                    Action(Icons.AutoMirrored.Outlined.RotateRight, "Rotate") { current?.let { vm.rotate(it.id) } }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            beyondViewportPageCount = 1,
            key = { pages[it].id },
            modifier = Modifier.padding(padding).fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer),
        ) { index ->
            val page = pages[index]
            ZoomablePage(
                path = page.outputPath,
                onZoomChange = { if (index == pager.currentPage) zoomed = it },
            )
        }
    }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    BusyDialog(vm.busy)
}

@Composable
private fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** One page: loads at screen-friendly size, pinch/double-tap zoom, pan when zoomed. */
@Composable
private fun ZoomablePage(path: String, onZoomChange: (Boolean) -> Unit) {
    // Keyed on the path: edits write a new file, so the page refreshes after Edit/Annotate/Rotate.
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { BitmapIO.decodeFile(path, 2400) }
    }
    ZoomableBox(key = path, onZoomChange = onZoomChange) { zoom ->
        val image = remember(bitmap) { bitmap?.asImageBitmap() }
        if (image == null) {
            CircularProgressIndicator()
        } else {
            Image(
                image, contentDescription = "Page",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(12.dp).then(zoom),
            )
        }
    }
}
