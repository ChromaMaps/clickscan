package com.geodesk.scan.ui.document

import com.geodesk.scan.data.PageEntity

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterBAndW
import androidx.compose.material.icons.outlined.Image
import com.geodesk.scan.util.Print
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.ViewDay
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.ConfirmDialog
import com.geodesk.scan.ui.common.FolderPickerDialog
import com.geodesk.scan.ui.common.IdSetSaver
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.ui.common.NavEvent
import com.geodesk.scan.ui.common.TextInputDialog
import com.geodesk.scan.ui.common.rememberCaptureActions
import com.geodesk.scan.util.Share
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(
    docId: Long,
    onBack: () -> Unit,
    onEditPage: (Long) -> Unit,
    onViewPage: (Long) -> Unit,
    onAnnotatePage: (Long) -> Unit,
    onOpenDocument: (Long) -> Unit,
    onOpenCamera: () -> Unit,
    onOcr: () -> Unit,
) {
    val repo = LocalRepository.current
    val vm: DocumentViewModel = viewModel { DocumentViewModel(repo, docId) }
    val doc by vm.document.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // Saveable: survives rotation and process death.
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf(setOf<Long>()) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var showTags by rememberSaveable { mutableStateOf(false) }
    var showMove by rememberSaveable { mutableStateOf(false) }
    var exportName by rememberSaveable { mutableStateOf<String?>(null) }
    var showSplit by rememberSaveable { mutableStateOf(false) }
    var showExtract by rememberSaveable { mutableStateOf(false) }
    var showBatchFilter by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteDoc by rememberSaveable { mutableStateOf(false) }
    var confirmDeletePages by rememberSaveable { mutableStateOf(false) }
    /** Page held (long-press, no drag): ask to delete it. */
    var holdDelete by remember { mutableStateOf<PageEntity?>(null) }
    // Path of an exported PDF waiting for the "Save as" picker. A path (not File) so it's saveable;
    // the file lives in cache so it still exists if the app was killed while the picker was open.
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }

    val title = doc?.title.orEmpty()
    val folderName = folders.firstOrNull { it.id == doc?.folderId }?.name
    /** Selected pages, or null = whole document. */
    val scope: Set<Long>? = selection.takeIf { selectMode && it.isNotEmpty() }
    val scopeLabel = if (scope != null) "${scope.size} selected page(s)" else "All ${pages.size} page(s)"

    fun exitSelect() {
        selectMode = false
        selection = emptySet()
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = pendingSave?.let(::File)
        pendingSave = null
        if (uri != null && f != null) {
            if (f.exists()) vm.copyToUri(f, uri) else vm.message("Export expired. Please export again.")
        }
    }

    CollectEvents(vm, snackbar) { ev ->
        when (ev) {
            is NavEvent.Document -> onOpenDocument(ev.docId)
            is NavEvent.Editor -> onEditPage(ev.pageId)
            NavEvent.Back -> onBack()
        }
    }
    LaunchedEffect(vm) {
        launch {
            vm.exportReady.collect { (file, target) ->
                when (target) {
                    ExportTarget.EMAIL -> {
                        val (subject, body) = vm.emailText(file)
                        Share.email(context, file, "application/pdf", subject, body, vm.settings.emailTo)
                    }
                    ExportTarget.ONEDRIVE -> if (!Share.oneDrive(context, file, "application/pdf")) {
                        vm.message("OneDrive app not found. Pick OneDrive or another folder here.")
                        pendingSave = file.path
                        saveLauncher.launch(file.name)
                    }
                    ExportTarget.SHARE -> Share.files(context, listOf(file), "application/pdf")
                    ExportTarget.SAVE -> {
                        pendingSave = file.path
                        saveLauncher.launch(file.name)
                    }
                }
            }
        }
        launch { vm.openExport.collect { exportName = it } }
        vm.shareImages.collect { Share.files(context, it, "image/jpeg") }
    }
    LaunchedEffect(vm) {
        vm.printReady.collect { Print.pdf(context, it, it.nameWithoutExtension) }
    }
    // Drop selections for pages that no longer exist. Skip the initial empty emission so a
    // restored selection isn't wiped before pages load.
    LaunchedEffect(pages) {
        if (pages.isEmpty()) return@LaunchedEffect
        val ids = pages.map { it.id }.toSet()
        selection = selection.filter { it in ids }.toSet()
    }

    val capture = rememberCaptureActions(
        onScanned = vm::addScanned,
        onGallery = vm::addGallery,
        onPdf = null,
        onIdCard = vm::addIdCard,
        onError = vm::message,
    )

    BackHandler(enabled = selectMode) { exitSelect() }

    Scaffold(
        topBar = {
            if (selectMode) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { exitSelect() }) { Icon(Icons.Outlined.Close, "Done selecting") } },
                    title = { Text(if (selection.isEmpty()) "Select pages" else "${selection.size} selected") },
                    actions = {
                        val has = selection.isNotEmpty()
                        IconButton(onClick = { vm.rotate(selection) }, enabled = has) { Icon(Icons.AutoMirrored.Outlined.RotateRight, "Rotate") }
                        IconButton(onClick = { vm.requestExport() }, enabled = has) { Icon(Icons.Outlined.Share, "Export selected") }
                        IconButton(onClick = { showOverflow = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                            DropdownMenuItem(
                                text = { Text("Select all") },
                                onClick = { showOverflow = false; selection = pages.map { it.id }.toSet() },
                            )
                            selection.singleOrNull()?.let { only ->
                                DropdownMenuItem(
                                    text = { Text("Annotate / sign") },
                                    leadingIcon = { Icon(Icons.Outlined.Draw, null) },
                                    onClick = { showOverflow = false; onAnnotatePage(only) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Apply filter") }, enabled = has,
                                leadingIcon = { Icon(Icons.Outlined.FilterBAndW, null) },
                                onClick = { showOverflow = false; showBatchFilter = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Auto-crop") }, enabled = has,
                                leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, null) },
                                onClick = { showOverflow = false; vm.autoCrop(selection) },
                            )
                            DropdownMenuItem(
                                text = { Text("Extract to new document") }, enabled = has,
                                leadingIcon = { Icon(Icons.Outlined.ViewAgenda, null) },
                                onClick = { showOverflow = false; showExtract = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Share as images") }, enabled = has,
                                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                                onClick = { showOverflow = false; vm.exportImages(selection) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete pages") }, enabled = has,
                                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                onClick = { showOverflow = false; confirmDeletePages = true },
                            )
                        }
                    },
                )
            } else {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    },
                    title = {
                        Column(Modifier.clickable { showRename = true }) {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOfNotNull(folderName, doc?.tags?.takeIf { it.isNotBlank() }).joinToString(" · ")
                            if (sub.isNotEmpty()) {
                                Text(
                                    sub, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { selectMode = true }, enabled = pages.isNotEmpty()) {
                            Icon(Icons.Outlined.CheckBox, "Select pages")
                        }
                        IconButton(onClick = { vm.requestExport() }, enabled = pages.isNotEmpty()) {
                            Icon(Icons.Outlined.Share, "Export PDF")
                        }
                        IconButton(onClick = { showOverflow = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                            DropdownMenuItem(
                                text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                onClick = { showOverflow = false; showRename = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Tags") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Label, null) },
                                onClick = { showOverflow = false; showTags = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Move to folder") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                                onClick = { showOverflow = false; showMove = true },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Apply filter to all") }, enabled = pages.isNotEmpty(),
                                leadingIcon = { Icon(Icons.Outlined.FilterBAndW, null) },
                                onClick = { showOverflow = false; showBatchFilter = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Auto-crop all") }, enabled = pages.isNotEmpty(),
                                leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, null) },
                                onClick = { showOverflow = false; vm.autoCrop(null) },
                            )
                            DropdownMenuItem(
                                text = { Text("Extract text (OCR)") }, enabled = pages.isNotEmpty(),
                                leadingIcon = { Icon(Icons.Outlined.TextFields, null) },
                                onClick = { showOverflow = false; onOcr() },
                            )
                            DropdownMenuItem(
                                text = { Text("Split document") }, enabled = pages.size > 1,
                                leadingIcon = { Icon(Icons.Outlined.ContentCut, null) },
                                onClick = { showOverflow = false; showSplit = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Share as images") }, enabled = pages.isNotEmpty(),
                                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                                onClick = { showOverflow = false; vm.exportImages(null) },
                            )
                            DropdownMenuItem(
                                text = { Text("Share as long image") }, enabled = pages.isNotEmpty(),
                                leadingIcon = { Icon(Icons.Outlined.ViewDay, null) },
                                onClick = { showOverflow = false; vm.longImage() },
                            )
                            DropdownMenuItem(
                                text = { Text("Print") }, enabled = pages.isNotEmpty(),
                                leadingIcon = { Icon(Icons.Outlined.Print, null) },
                                onClick = { showOverflow = false; vm.print() },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Delete document") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                onClick = { showOverflow = false; confirmDeleteDoc = true },
                            )
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!selectMode) {
                Box {
                    ExtendedFloatingActionButton(
                        onClick = { showAddMenu = true },
                        icon = { Icon(Icons.Outlined.Add, null) },
                        text = { Text("Add page") },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                    DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Scan") }, leadingIcon = { Icon(Icons.Outlined.DocumentScanner, null) },
                            onClick = { showAddMenu = false; onOpenCamera() },
                        )
                        DropdownMenuItem(
                            text = { Text("Gallery") }, leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) },
                            onClick = { showAddMenu = false; capture.gallery() },
                        )
                        DropdownMenuItem(
                            text = { Text("ID card") }, leadingIcon = { Icon(Icons.Outlined.Badge, null) },
                            onClick = { showAddMenu = false; capture.idCard() },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize()) {
            if (!selectMode && pages.size > 1) {
                Text(
                    "Hold a page to delete it, or hold and drag to reorder",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = padding.calculateTopPadding(), start = 16.dp),
                )
            }
            ReorderablePageGrid(
                pages = pages,
                selectionMode = selectMode,
                selection = selection,
                contentPadding = PaddingValues(
                    start = 12.dp, end = 12.dp,
                    top = if (!selectMode && pages.size > 1) 8.dp else padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 96.dp,
                ),
                onHold = { holdDelete = it },
                onTap = { page ->
                    if (selectMode) {
                        selection = if (page.id in selection) selection - page.id else selection + page.id
                    } else {
                        onViewPage(page.id)
                    }
                },
                onReorder = vm::reorder,
            )
        }
    }

    BusyDialog(vm.busy)

    if (showRename) {
        TextInputDialog(
            title = "Rename", initial = title, confirmLabel = "Save", label = "Document name",
            onDismiss = { showRename = false },
            onConfirm = { t, _ -> vm.rename(t); showRename = false },
        )
    }
    if (showTags) {
        TextInputDialog(
            title = "Tags", initial = doc?.tags.orEmpty(), confirmLabel = "Save", label = "Comma separated",
            supportingText = "Use Key:Value for file names, e.g. Site:Cheecham, KP:12+300, inclinometer",
            onDismiss = { showTags = false },
            onConfirm = { t, _ -> vm.setTags(t); showTags = false },
        )
    }
    if (showMove) {
        FolderPickerDialog(
            folders = folders,
            onDismiss = { showMove = false },
            onPick = { vm.moveTo(it); showMove = false },
            onCreate = { vm.createFolderAndMove(it); showMove = false },
        )
    }
    exportName?.let { name ->
        ExportDialog(
            defaultName = name,
            settings = vm.settings,
            pageCountLabel = scopeLabel,
            onDismiss = { exportName = null },
            onExport = { opts, target -> vm.export(opts, target, scope); exportName = null },
        )
    }
    if (showBatchFilter) {
        BatchFilterDialog(
            scopeLabel = scopeLabel,
            onDismiss = { showBatchFilter = false },
            onApply = { vm.applyFilter(scope, it); showBatchFilter = false },
        )
    }
    if (showSplit) {
        TextInputDialog(
            title = "Split document", initial = "", confirmLabel = "Split",
            label = "Page ranges",
            supportingText = "${pages.size} pages. e.g. 1-3, 4-6, 7-end  or  every 2",
            onDismiss = { showSplit = false },
            onConfirm = { t, _ -> vm.split(t); showSplit = false },
        )
    }
    if (showExtract) {
        TextInputDialog(
            title = "Extract ${selection.size} page(s)", initial = "$title (extract)", confirmLabel = "Extract",
            label = "New document name",
            checkboxLabel = "Remove them from this document",
            onDismiss = { showExtract = false },
            onConfirm = { t, remove ->
                vm.extract(selection, t, remove); showExtract = false; exitSelect()
            },
        )
    }
    holdDelete?.let { page ->
        val number = pages.indexOfFirst { it.id == page.id } + 1
        ConfirmDialog(
            title = "Delete page $number?",
            text = "This page is removed from the document.",
            confirmLabel = "Delete",
            onDismiss = { holdDelete = null },
            onConfirm = { vm.deletePages(setOf(page.id)); holdDelete = null },
        )
    }
    if (confirmDeletePages) {
        ConfirmDialog(
            title = "Delete ${selection.size} page(s)?", text = "This can't be undone.", confirmLabel = "Delete",
            onDismiss = { confirmDeletePages = false },
            onConfirm = { vm.deletePages(selection); confirmDeletePages = false; selection = emptySet() },
        )
    }
    if (confirmDeleteDoc) {
        ConfirmDialog(
            title = "Delete document?", text = "\"$title\" moves to Recently deleted for 30 days.", confirmLabel = "Delete",
            onDismiss = { confirmDeleteDoc = false },
            onConfirm = { confirmDeleteDoc = false; vm.deleteDocument() },
        )
    }
}
