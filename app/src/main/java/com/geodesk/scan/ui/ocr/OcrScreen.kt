package com.geodesk.scan.ui.ocr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.util.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class OcrViewModel(repo: ScanRepository, docId: Long) : BaseViewModel() {
    var text by mutableStateOf("")
    var progressText by mutableStateOf<String?>("Starting…"); private set

    init {
        viewModelScope.launch {
            try {
                text = repo.runOcr(docId) { i, n -> progressText = "Reading page $i of $n…" }
                if (text.isBlank()) messages.emit("No text found")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                messages.emit("OCR failed: ${e.message}")
            } finally {
                progressText = null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrScreen(docId: Long, onBack: () -> Unit) {
    val repo = LocalRepository.current
    val vm: OcrViewModel = viewModel { OcrViewModel(repo, docId) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    CollectEvents(vm, snackbar) {}

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Extracted text") },
                actions = {
                    IconButton(onClick = {
                        clipboard.setText(AnnotatedString(vm.text)); vm.message("Copied")
                    }, enabled = vm.text.isNotBlank()) { Icon(Icons.Outlined.ContentCopy, "Copy") }
                    IconButton(onClick = { Share.text(context, vm.text) }, enabled = vm.text.isNotBlank()) {
                        Icon(Icons.Outlined.Share, "Share")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val p = vm.progressText
        if (p != null) {
            Column(
                Modifier.padding(padding).fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(p)
            }
        } else {
            OutlinedTextField(
                value = vm.text,
                onValueChange = { vm.text = it },
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(padding).padding(12.dp).fillMaxSize(),
            )
        }
    }
}
