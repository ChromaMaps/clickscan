package com.geodesk.scan.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.ui.common.NavEvent

/**
 * Two tabs:
 *  - Borders: corner/edge handles on the original photo, Auto detect, Full page.
 *  - Adjust: live preview of the final page with filters and Rotate, so rotation is always visible.
 * "Annotate" saves any pending edits first, then opens the annotation editor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditScreen(pageId: Long, onBack: () -> Unit, onAnnotate: () -> Unit) {
    val repo = LocalRepository.current
    val vm: PageEditViewModel = viewModel { PageEditViewModel(repo, pageId) }
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val tryBack: () -> Unit = {
        if (vm.hasChanges) {
            confirmDiscard = true
        } else {
            onBack()
        }
    }

    CollectEvents(vm, snackbar) { if (it == NavEvent.Back) onBack() }
    LaunchedEffect(tab) { if (tab == 1) vm.refreshPreview() }
    BackHandler(enabled = vm.hasChanges) { confirmDiscard = true }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = tryBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Edit page") },
                actions = {
                    IconButton(onClick = { vm.save(onDone = onAnnotate) }) { Icon(Icons.Outlined.Draw, "Annotate / sign") }
                    TextButton(onClick = { vm.save() }) { Text("Save") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.navigationBarsPadding()) {
                    if (tab == 0) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            ToolButton(Icons.Outlined.AutoFixHigh, "Auto detect", vm::autoDetect)
                            ToolButton(Icons.Outlined.CropFree, "Full page", vm::fullPage)
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                items(ScanFilter.entries) { f ->
                                    FilterChip(
                                        selected = vm.filter == f,
                                        onClick = { vm.chooseFilter(f) },
                                        label = { Text(f.label) },
                                    )
                                }
                            }
                            IconButton(onClick = vm::rotate) { Icon(Icons.AutoMirrored.Outlined.RotateRight, "Rotate") }
                        }
                    }
                    TabRow(selectedTabIndex = tab) {
                        Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Borders") })
                        Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Adjust") })
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            Modifier.padding(padding).fillMaxSize().background(Color(0xFF1B1B1B)),
            contentAlignment = Alignment.Center,
        ) {
            val image = vm.image
            when {
                image == null -> CircularProgressIndicator()
                tab == 0 -> {
                    CropEditor(
                        image = image,
                        quad = vm.quad,
                        onQuadChange = { vm.quad = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                    val badges = listOfNotNull(
                        if (vm.rotation != 0) "Rotated ${vm.rotation}° (see Adjust)" else null,
                        if (vm.hasAnnotations) "Annotations are kept" else null,
                    )
                    if (badges.isNotEmpty()) {
                        Text(
                            badges.joinToString(" · "),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                                .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                else -> {
                    vm.preview?.let {
                        Image(
                            it, contentDescription = "Preview", contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                        )
                    }
                    if (vm.previewBusy) CircularProgressIndicator()
                }
            }
        }
    }
    BusyDialog(vm.busy)

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Your border and filter edits on this page haven't been saved.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; vm.save() }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false; onBack() }) { Text("Discard") }
            },
        )
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}
