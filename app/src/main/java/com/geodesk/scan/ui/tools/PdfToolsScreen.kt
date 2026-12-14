package com.geodesk.scan.ui.tools

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.util.Share
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfToolsScreen(onBack: () -> Unit) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val vm: PdfToolsViewModel = viewModel {
        PdfToolsViewModel(repo.context, repo.files, createSavedStateHandle())
    }
    val snackbar = remember { SnackbarHostState() }
    CollectEvents(vm, snackbar) {}

    val pdf = arrayOf("application/pdf")
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
        vm.onSaveTarget(it)
    }
    val mergePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) vm.addToMerge(it)
    }
    val splitPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::pickSplit) }

    LaunchedEffect(vm) {
        launch { vm.saveRequests.collect { saveLauncher.launch(it) } }
        vm.shareRequests.collect { Share.files(context, it, "application/pdf") }
    }

    var ranges by rememberSaveable { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("PDF tools") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Work on existing PDF files directly. Text and vector content are kept as-is.",
                style = MaterialTheme.typography.bodySmall,
            )

            ToolCard("Merge PDFs") {
                vm.mergeList.forEachIndexed { i, p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${i + 1}. ${p.name}" + (p.pages?.let { " ($it p)" } ?: " — ${p.error}"),
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(onClick = { vm.moveMerge(i, -1) }) { Icon(Icons.Outlined.KeyboardArrowUp, "Up") }
                        IconButton(onClick = { vm.moveMerge(i, 1) }) { Icon(Icons.Outlined.KeyboardArrowDown, "Down") }
                        IconButton(onClick = { vm.removeMerge(i) }) { Icon(Icons.Outlined.Close, "Remove") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { mergePicker.launch(pdf) }) { Text("Add PDFs") }
                    Button(onClick = vm::requestMerge, enabled = vm.mergeList.size >= 2) { Text("Merge & save") }
                }
            }

            ToolCard("Split / extract pages") {
                SourceLine(vm.splitSource?.let { s -> s.name + (s.pages?.let { " ($it pages)" } ?: " — ${s.error}") })
                OutlinedButton(onClick = { splitPicker.launch(pdf) }) { Text("Choose PDF") }
                OutlinedTextField(
                    value = ranges, onValueChange = { ranges = it }, singleLine = true,
                    label = { Text("Ranges") },
                    supportingText = { Text("e.g. 1-3, 4-6, 7-end  or  every 1 (one file per page)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { vm.split(ranges) }, enabled = vm.splitSource?.pages != null) { Text("Split & share") }
            }
        }
    }
    BusyDialog(vm.busy)
}

@Composable
private fun ToolCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SourceLine(text: String?) {
    Text(text ?: "No file chosen", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

