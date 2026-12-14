package com.geodesk.scan.ui.common

import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.data.FolderEntity
import com.geodesk.scan.data.ScanRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

val LocalRepository = staticCompositionLocalOf<ScanRepository> { error("Repository not provided") }

/** Savers so id selections survive rotation and process death via rememberSaveable. */
val IdListSaver: Saver<List<Long>, LongArray> = Saver(save = { it.toLongArray() }, restore = { it.toList() })
val IdSetSaver: Saver<Set<Long>, LongArray> = Saver(save = { it.toLongArray() }, restore = { it.toSet() })

sealed interface NavEvent {
    data class Document(val docId: Long) : NavEvent
    data class Editor(val docId: Long, val pageId: Long) : NavEvent
    data object Back : NavEvent
}

abstract class BaseViewModel : ViewModel() {
    var busy by mutableStateOf<String?>(null)
        protected set
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val nav = MutableSharedFlow<NavEvent>(extraBufferCapacity = 4)

    fun message(text: String) {
        messages.tryEmit(text)
    }

    /** Updates the busy dialog text while a long batch runs. */
    protected fun progress(label: String) {
        busy = label
    }

    protected fun launchBusy(label: String, block: suspend () -> Unit) = viewModelScope.launch {
        busy = label
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("GeoDeskScan", label, e)
            messages.emit(e.message ?: e.javaClass.simpleName)
        } finally {
            busy = null
        }
    }

    /** Same error handling as [launchBusy] without the blocking dialog. For fast ops like reorder. */
    protected fun launchQuiet(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("GeoDeskScan", "quiet op", e)
            messages.emit(e.message ?: e.javaClass.simpleName)
        }
    }
}

@Composable
fun CollectEvents(vm: BaseViewModel, snackbar: SnackbarHostState, onNav: (NavEvent) -> Unit) {
    val currentOnNav by rememberUpdatedState(onNav)
    LaunchedEffect(vm) {
        launch { vm.messages.collect { snackbar.showSnackbar(it) } }
        vm.nav.collect { currentOnNav(it) }
    }
}

@Composable
fun BusyDialog(label: String?) {
    if (label == null) return
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Card {
            Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Spacer(Modifier.width(16.dp))
                Text(label)
            }
        }
    }
}

@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (text: String, checked: Boolean) -> Unit,
    label: String? = null,
    supportingText: String? = null,
    checkboxLabel: String? = null,
    singleLine: Boolean = true,
) {
    var text by remember { mutableStateOf(initial) }
    var checked by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = singleLine,
                    label = label?.let { { Text(it) } },
                    supportingText = supportingText?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (checkboxLabel != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = { checked = it })
                        Text(checkboxLabel)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text, checked) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Pick a destination folder, "No folder", or create a new one. */
@Composable
fun FolderPickerDialog(
    folders: List<FolderEntity>,
    onDismiss: () -> Unit,
    onPick: (Long?) -> Unit,
    onCreate: (String) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        TextInputDialog(
            title = "New folder", initial = "", confirmLabel = "Create & move", label = "Folder name",
            onDismiss = { creating = false },
            onConfirm = { name, _ -> creating = false; onCreate(name) },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column {
                ListItem(
                    headlineContent = { Text("No folder") },
                    leadingContent = { Icon(Icons.Outlined.FolderOff, null) },
                    modifier = Modifier.clickable { onPick(null) },
                )
                folders.forEach { f ->
                    ListItem(
                        headlineContent = { Text(f.name) },
                        leadingContent = { Icon(Icons.Outlined.Folder, null) },
                        modifier = Modifier.clickable { onPick(f.id) },
                    )
                }
                ListItem(
                    headlineContent = { Text("New folder…") },
                    leadingContent = { Icon(Icons.Outlined.CreateNewFolder, null) },
                    modifier = Modifier.clickable { creating = true },
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
