package com.geodesk.scan.ui.trash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.geodesk.scan.data.DocumentSummary
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.ConfirmDialog
import com.geodesk.scan.ui.common.LocalRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.util.concurrent.TimeUnit

class TrashViewModel(private val repo: ScanRepository) : BaseViewModel() {
    val docs: StateFlow<List<DocumentSummary>> =
        repo.observeTrash().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun restore(id: Long) = launchQuiet {
        repo.restoreDocuments(listOf(id))
        messages.emit("Restored")
    }

    fun deleteForever(id: Long) = launchBusy("Deleting…") { repo.deleteForever(listOf(id)) }
    fun emptyTrash() = launchBusy("Emptying…") { repo.emptyTrash() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(onBack: () -> Unit) {
    val repo = LocalRepository.current
    val vm: TrashViewModel = viewModel { TrashViewModel(repo) }
    val docs by vm.docs.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmOne by remember { mutableStateOf<DocumentSummary?>(null) }
    CollectEvents(vm, snackbar) {}

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Recently deleted") },
                actions = {
                    TextButton(onClick = { confirmEmpty = true }, enabled = docs.isNotEmpty()) { Text("Empty") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (docs.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing here. Deleted documents stay for ${ScanRepository.TRASH_DAYS} days.")
            }
        } else {
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                items(docs, key = { it.doc.id }) { s ->
                    val deletedAt = s.doc.deletedAt ?: 0L
                    val left = ScanRepository.TRASH_DAYS -
                        TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - deletedAt)
                    ListItem(
                        headlineContent = { Text(s.doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("${s.pageCount} pages · ${left.coerceAtLeast(0)} days left") },
                        leadingContent = {
                            Box(
                                Modifier.size(40.dp, 54.dp).clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                s.coverPath?.let {
                                    AsyncImage(File(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                }
                            }
                        },
                        trailingContent = {
                            Row {
                                IconButton(onClick = { vm.restore(s.doc.id) }) { Icon(Icons.Outlined.Restore, "Restore") }
                                IconButton(onClick = { confirmOne = s }) { Icon(Icons.Outlined.DeleteForever, "Delete forever") }
                            }
                        },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    BusyDialog(vm.busy)

    if (confirmEmpty) {
        ConfirmDialog(
            title = "Empty Recently deleted?", text = "All ${docs.size} documents will be permanently removed.",
            confirmLabel = "Delete all",
            onDismiss = { confirmEmpty = false },
            onConfirm = { confirmEmpty = false; vm.emptyTrash() },
        )
    }
    confirmOne?.let { s ->
        ConfirmDialog(
            title = "Delete forever?", text = "\"${s.doc.title}\" can't be recovered.", confirmLabel = "Delete",
            onDismiss = { confirmOne = null },
            onConfirm = { confirmOne = null; vm.deleteForever(s.doc.id) },
        )
    }
}
