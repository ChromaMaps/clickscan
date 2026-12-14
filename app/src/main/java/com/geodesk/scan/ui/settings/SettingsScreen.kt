package com.geodesk.scan.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.RestartActivity
import com.geodesk.scan.data.Backup
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.pdf.PageSize
import com.geodesk.scan.pdf.Quality
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.ConfirmDialog
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.util.CrashLog
import com.geodesk.scan.util.FileNameTemplate
import com.geodesk.scan.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

enum class BackupTarget { ONEDRIVE, SAVE, SHARE }

class SettingsViewModel(private val repo: ScanRepository) : BaseViewModel() {
    val backupReady = MutableSharedFlow<Pair<File, BackupTarget>>(extraBufferCapacity = 1)
    val restoreStaged = MutableSharedFlow<Backup.Info>(extraBufferCapacity = 1)

    fun backup(target: BackupTarget) = launchBusy("Preparing backup…") {
        val file = repo.backup.create { progress(it) }
        backupReady.emit(file to target)
    }

    fun restore(uri: Uri) = launchBusy("Checking backup…") {
        restoreStaged.emit(repo.backup.stageRestore(uri))
    }

    fun copyToUri(file: File, uri: Uri) = launchBusy("Saving backup…") {
        withContext(Dispatchers.IO) { Share.copyFileToUri(repo.context, file, uri) }
        messages.emit("Backup saved")
    }
}

/** Settings are saved as you change them (SharedPreferences). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val repo = LocalRepository.current
    val s = repo.settings
    val vm: SettingsViewModel = viewModel { SettingsViewModel(repo) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var filter by remember { mutableStateOf(s.photoFilter) }
    var highDetail by remember { mutableStateOf(s.highDetail) }
    var autoName by remember { mutableStateOf(s.autoName) }
    var size by remember { mutableStateOf(s.pageSize) }
    var quality by remember { mutableStateOf(s.quality) }
    var searchable by remember { mutableStateOf(s.searchable) }
    var template by remember { mutableStateOf(s.nameTemplate) }
    var emailTo by remember { mutableStateOf(s.emailTo) }
    var crash by remember { mutableStateOf(CrashLog.lastCrash(context)) }
    var staged by remember { mutableStateOf<Backup.Info?>(null) }
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }

    val preview = FileNameTemplate.apply(
        template, title = "Hotel receipt", folder = "Expenses",
        tags = listOf("Project:Athabasca", "receipt"), pages = 1,
    )

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val f = pendingSave?.let(::File)
        pendingSave = null
        if (uri != null && f != null) {
            if (f.exists()) vm.copyToUri(f, uri) else vm.message("Backup expired. Please try again.")
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restore(uri)
    }

    CollectEvents(vm, snackbar) { }
    LaunchedEffect(vm) {
        launch {
            vm.restoreStaged.collect { staged = it }
        }
        vm.backupReady.collect { (file, target) ->
            when (target) {
                BackupTarget.ONEDRIVE -> if (!Share.oneDrive(context, file, "application/zip")) {
                    vm.message("OneDrive app not found. Pick OneDrive or another folder here.")
                    pendingSave = file.path
                    saveLauncher.launch(file.name)
                }
                BackupTarget.SAVE -> {
                    pendingSave = file.path
                    saveLauncher.launch(file.name)
                }
                BackupTarget.SHARE -> Share.files(context, listOf(file), "application/zip")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Settings") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Section("Scanning") {
                Caption("Filter applied to camera and gallery photos")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ScanFilter.entries.forEach {
                        FilterChip(selected = filter == it, onClick = { filter = it; s.photoFilter = it }, label = { Text(it.label) })
                    }
                }
                SwitchRow(
                    "Automatic names",
                    "Names new scans from their text, e.g. \"Shell 2026-11-14\". Names you type are never changed.",
                    autoName,
                ) { autoName = it; s.autoName = it }
                SwitchRow(
                    "High detail", "Keeps more pixels for fine print. Larger files.", highDetail,
                ) {
                    highDetail = it; s.highDetail = it
                    BitmapIO.maxSide = if (it) BitmapIO.HIGH_SIDE else BitmapIO.STANDARD_SIDE
                }
            }

            Section("Email") {
                OutlinedTextField(
                    value = emailTo,
                    onValueChange = { emailTo = it; s.emailTo = it },
                    singleLine = true,
                    label = { Text("Send to (optional)") },
                    placeholder = { Text("e.g. expenses@company.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    supportingText = { Text("Pre-filled when you export by email. Separate several with commas.") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Section("PDF") {
                Caption("Page size")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PageSize.entries.forEach {
                        FilterChip(selected = size == it, onClick = { size = it; s.pageSize = it }, label = { Text(it.label) })
                    }
                }
                Caption("Image quality")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Quality.entries.forEach {
                        FilterChip(selected = quality == it, onClick = { quality = it; s.quality = it }, label = { Text(it.label) })
                    }
                }
                SwitchRow("Searchable text", "Adds a few seconds per page on first export", searchable) {
                    searchable = it; s.searchable = it
                }
            }

            Section("File names") {
                OutlinedTextField(
                    value = template,
                    onValueChange = { template = it; s.nameTemplate = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("Example: $preview.pdf") },
                )
                Caption("Tap to add. {Key} is filled from a document tag written as Key:Value.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FileNameTemplate.BUILT_IN.forEach { token ->
                        AssistChip(
                            onClick = {
                                template = if (template.isBlank()) token else "${template}_$token"
                                s.nameTemplate = template
                            },
                            label = { Text(token) },
                        )
                    }
                }
            }

            Section("Backup") {
                Caption("One zip with every document, page, signature and setting. Keep it somewhere safe, like OneDrive.")
                LinkRow("Back up to OneDrive") { vm.backup(BackupTarget.ONEDRIVE) }
                LinkRow("Save backup file") { vm.backup(BackupTarget.SAVE) }
                LinkRow("Share backup") { vm.backup(BackupTarget.SHARE) }
                LinkRow("Restore from backup…") { confirmRestore = true }
            }

            Section("Help") {
                val c = crash
                if (c == null) {
                    Caption("No crashes recorded.")
                } else {
                    val at = remember(c) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(c.lastModified())) }
                    Caption("Last crash: $at")
                    LinkRow("Send crash report") {
                        Share.email(context, c, "text/plain", "ClickScan crash report", c.readText().take(4000), null)
                    }
                    LinkRow("Clear crash report") { CrashLog.clear(context); crash = null }
                }
                val version = remember {
                    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
                }
                Caption("ClickScan $version")
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    BusyDialog(vm.busy)

    if (confirmRestore) {
        ConfirmDialog(
            title = "Restore from backup?",
            text = "Everything currently in the app is replaced by the backup. Back up first if you want to keep it.",
            confirmLabel = "Choose file",
            onDismiss = { confirmRestore = false },
            onConfirm = {
                confirmRestore = false
                restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
            },
        )
    }
    staged?.let { info ->
        val date = remember(info) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(info.createdAt)) }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Backup ready") },
            text = { Text("${info.documents} document(s), ${info.pages} page(s) from $date. The app restarts to finish restoring.") },
            confirmButton = { TextButton(onClick = { RestartActivity.restart(context) }) { Text("Restart now") } },
            dismissButton = { TextButton(onClick = { staged = null }) { Text("Later") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun Caption(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Caption(subtitle)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LinkRow(text: String, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
    )
}
