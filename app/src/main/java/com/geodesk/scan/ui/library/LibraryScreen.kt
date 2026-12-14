package com.geodesk.scan.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.geodesk.scan.data.DocumentSummary
import com.geodesk.scan.data.FolderEntity
import com.geodesk.scan.util.Share
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.ConfirmDialog
import com.geodesk.scan.ui.common.FolderPickerDialog
import com.geodesk.scan.ui.common.IdListSaver
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.ui.common.NavEvent
import com.geodesk.scan.ui.common.TextInputDialog
import com.geodesk.scan.ui.common.rememberCaptureActions
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    onOpenDocument: (Long) -> Unit,
    onOpenEditor: (docId: Long, pageId: Long) -> Unit,
    onOpenCamera: (folderId: Long?) -> Unit,
    onOpenTools: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSettings: () -> Unit,
    openGallery: Boolean = false,
    onGalleryOpened: () -> Unit = {},
) {
    val repo = LocalRepository.current
    val vm: LibraryViewModel = viewModel { LibraryViewModel(repo) }
    val docs by vm.docs.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val folderFilter by vm.folderFilter.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    // Saveable so selections survive rotation. Ordered list = merge order.
    var selection by rememberSaveable(stateSaver = IdListSaver) { mutableStateOf(listOf<Long>()) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var showMerge by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var showMove by rememberSaveable { mutableStateOf(false) }
    var showNewFolder by rememberSaveable { mutableStateOf(false) }
    var folderMenuFor by remember { mutableStateOf<FolderEntity?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    val textHits by vm.textHits.collectAsStateWithLifecycle()

    fun toggle(id: Long) {
        selection = if (id in selection) selection - id else selection + id
    }

    CollectEvents(vm, snackbar) { ev ->
        when (ev) {
            is NavEvent.Document -> onOpenDocument(ev.docId)
            is NavEvent.Editor -> onOpenEditor(ev.docId, ev.pageId)
            NavEvent.Back -> Unit
        }
    }
    val context = LocalContext.current
    LaunchedEffect(vm) {
        vm.shareReady.collect { files ->
            Share.files(context, files, "application/pdf")
            selection = emptyList()
        }
    }
    // Drop selected ids for documents that are no longer listed.
    LaunchedEffect(docs) {
        if (selection.isNotEmpty() && docs.isNotEmpty()) {
            val ids = docs.map { it.doc.id }.toSet()
            selection = selection.filter { it in ids }
        }
    }

    val capture = rememberCaptureActions(
        onScanned = vm::onScanned,
        onGallery = vm::onGallery,
        onPdf = vm::onPdf,
        onIdCard = vm::onIdCard,
        onError = vm::message,
    )
    // "Import images" home-screen shortcut.
    LaunchedEffect(openGallery) {
        if (openGallery) { capture.gallery(); onGalleryOpened() }
    }

    BackHandler(enabled = selection.isNotEmpty() || searching) {
        if (selection.isNotEmpty()) {
            selection = emptyList()
        } else {
            searching = false
            vm.query.value = ""
        }
    }

    Scaffold(
        topBar = {
            if (selection.isNotEmpty()) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { selection = emptyList() }) { Icon(Icons.Outlined.Close, "Clear selection") }
                    },
                    title = { Text("${selection.size} selected") },
                    actions = {
                        if (selection.size >= 2) {
                            IconButton(onClick = { showMerge = true }) { Icon(Icons.Outlined.Layers, "Merge") }
                        }
                        IconButton(onClick = { vm.share(selection) }) { Icon(Icons.Outlined.Share, "Share as PDF") }
                        IconButton(onClick = { showMove = true }) { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, "Move to folder") }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        if (searching) {
                            TextField(
                                value = query,
                                onValueChange = { vm.query.value = it },
                                placeholder = { Text("Search title or tag") },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                ),
                            )
                        } else {
                            Text("ClickScan")
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            searching = !searching
                            if (!searching) vm.query.value = ""
                        }) { Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, "Search") }
                        IconButton(onClick = { showMenu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("PDF tools") }, leadingIcon = { Icon(Icons.Outlined.Handyman, null) },
                                onClick = { showMenu = false; onOpenTools() },
                            )
                            DropdownMenuItem(
                                text = { Text("Recently deleted") }, leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null) },
                                onClick = { showMenu = false; onOpenTrash() },
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                                onClick = { showMenu = false; onOpenSettings() },
                            )
                        }
                    },
                )
            }
        },
        bottomBar = {
            BottomAppBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp,
                actions = {
                    IconButton(onClick = capture.gallery) { Icon(Icons.Outlined.PhotoLibrary, "Import images") }
                    IconButton(onClick = capture.importPdf) { Icon(Icons.Outlined.PictureAsPdf, "Import PDF") }
                    IconButton(onClick = capture.idCard) { Icon(Icons.Outlined.Badge, "ID card") }
                },
                floatingActionButton = {
                    ExtendedFloatingActionButton(
                        onClick = { onOpenCamera(vm.currentFolder()) },
                        icon = { Icon(Icons.Outlined.DocumentScanner, null) },
                        text = { Text("Scan") },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation(),
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            FolderBar(
                folders = folders,
                selected = folderFilter,
                onSelect = { vm.folderFilter.value = it },
                onLongPress = { folderMenuFor = it },
                onNew = { showNewFolder = true },
            )
            if (docs.isEmpty()) {
                EmptyLibrary(filtered = query.isNotBlank() || folderFilter != ALL)
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(docs, key = { it.doc.id }) { s ->
                        DocumentRow(
                            summary = s,
                            snippet = textHits[s.doc.id]?.takeIf { query.isNotBlank() },
                            folderName = if (folderFilter == ALL) folders.firstOrNull { it.id == s.doc.folderId }?.name else null,
                            selectionMode = selection.isNotEmpty(),
                            selected = s.doc.id in selection,
                            modifier = Modifier.combinedClickable(
                                onClick = { if (selection.isNotEmpty()) toggle(s.doc.id) else onOpenDocument(s.doc.id) },
                                onLongClick = { toggle(s.doc.id) },
                            ),
                        )
                        HorizontalDivider(
                            Modifier.padding(start = 80.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
        }
    }

    BusyDialog(vm.busy)

    val mergeTitle by produceState<String?>(null, showMerge) { value = if (showMerge) vm.nextMergeTitle() else null }
    if (showMerge && mergeTitle != null) {
        TextInputDialog(
            title = "Merge ${selection.size} documents",
            initial = mergeTitle!!,
            confirmLabel = "Merge",
            label = "New document name",
            supportingText = "Pages are combined in the order you selected them",
            checkboxLabel = "Move originals to Recently deleted",
            onDismiss = { showMerge = false },
            onConfirm = { title, deleteSources ->
                vm.merge(selection, title, deleteSources)
                showMerge = false
                selection = emptyList()
            },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete ${selection.size} document(s)?",
            text = "They move to Recently deleted and are removed for good after 30 days.",
            confirmLabel = "Delete",
            onDismiss = { confirmDelete = false },
            onConfirm = {
                vm.trash(selection)
                confirmDelete = false
                selection = emptyList()
            },
        )
    }
    if (showMove) {
        FolderPickerDialog(
            folders = folders,
            onDismiss = { showMove = false },
            onPick = { vm.moveTo(selection, it); showMove = false; selection = emptyList() },
            onCreate = { vm.createFolderAndMove(it, selection); showMove = false; selection = emptyList() },
        )
    }
    if (showNewFolder) {
        TextInputDialog(
            title = "New folder", initial = "", confirmLabel = "Create", label = "e.g. project or site name",
            onDismiss = { showNewFolder = false },
            onConfirm = { name, _ -> vm.createFolderAndMove(name, emptyList()); showNewFolder = false },
        )
    }
    folderMenuFor?.let { f -> FolderMenuDialog(f, vm, onDismiss = { folderMenuFor = null }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderBar(
    folders: List<FolderEntity>,
    selected: Long,
    onSelect: (Long) -> Unit,
    onLongPress: (FolderEntity) -> Unit,
    onNew: () -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(selected = selected == ALL, onClick = { onSelect(ALL) }, label = { Text("All") })
        }
        items(folders, key = { it.id }) { f ->
            // Own chip so a long-press can open rename/delete (FilterChip only supports click).
            val isSel = selected == f.id
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                border = if (isSel) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.height(32.dp).clip(RoundedCornerShape(8.dp))
                    .combinedClickable(onClick = { onSelect(f.id) }, onLongClick = { onLongPress(f) }),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp).fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(f.name, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item {
            AssistChip(
                onClick = onNew,
                label = { Text("Folder") },
                leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
private fun FolderMenuDialog(folder: FolderEntity, vm: LibraryViewModel, onDismiss: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        TextInputDialog(
            title = "Rename folder", initial = folder.name, confirmLabel = "Save",
            onDismiss = onDismiss,
            onConfirm = { name, _ -> vm.renameFolder(folder.id, name); onDismiss() },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(folder.name) },
        text = { Text("Deleting a folder keeps its documents; they become unfiled.") },
        confirmButton = { TextButton(onClick = { renaming = true }) { Text("Rename") } },
        dismissButton = {
            TextButton(onClick = { vm.deleteFolder(folder.id); onDismiss() }) { Text("Delete folder") }
        },
    )
}

@Composable
private fun DocumentRow(
    summary: DocumentSummary,
    snippet: String?,
    folderName: String?,
    selectionMode: Boolean,
    selected: Boolean,
    modifier: Modifier,
) {
    val date = remember(summary.doc.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(summary.doc.updatedAt))
    }
    val tags = summary.doc.tagList()
    ListItem(
        modifier = modifier,
        headlineContent = { Text(summary.doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(
                    listOfNotNull(
                        "${summary.pageCount} page${if (summary.pageCount == 1) "" else "s"}",
                        folderName,
                        date,
                    ).joinToString(" · ")
                )
                if (snippet != null) {
                    Text(
                        snippet, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tags.isNotEmpty()) {
                    Text(
                        tags.joinToString("  ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        leadingContent = {
            Box(
                Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            ) {
                summary.coverPath?.let {
                    AsyncImage(
                        model = File(it), contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        },
        trailingContent = if (selectionMode) {
            { Checkbox(checked = selected, onCheckedChange = null) }
        } else null,
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else ListItemDefaults.colors(),
    )
}

@Composable
private fun EmptyLibrary(filtered: Boolean) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.DocumentScanner, null, Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            if (filtered) "Nothing here" else "Nothing scanned yet",
            style = MaterialTheme.typography.headlineSmall,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (filtered) "Try another folder or search."
            else "Notes, documents and receipts. Tap Scan to start.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
