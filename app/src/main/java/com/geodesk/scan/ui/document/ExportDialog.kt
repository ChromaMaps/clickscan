package com.geodesk.scan.ui.document

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.geodesk.scan.data.AppSettings
import com.geodesk.scan.pdf.ExportOptions
import com.geodesk.scan.pdf.PageSize
import com.geodesk.scan.pdf.Quality

/** Size-limit choices in MB. 0 = no limit. */
private val SIZE_LIMITS = listOf(0, 2, 5, 10)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportDialog(
    defaultName: String,
    settings: AppSettings,
    pageCountLabel: String,
    onDismiss: () -> Unit,
    onExport: (ExportOptions, ExportTarget) -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    var size by remember { mutableStateOf(settings.pageSize) }
    var quality by remember { mutableStateOf(settings.quality) }
    var searchable by remember { mutableStateOf(settings.searchable) }
    var limitMb by remember { mutableIntStateOf(settings.sizeLimitMb) }
    var more by remember { mutableStateOf(false) }
    // Starts empty on purpose: a remembered "DRAFT" must never slip onto a final copy.
    var watermark by remember { mutableStateOf("") }
    val lastWatermark = remember { settings.lastWatermark }

    fun go(target: ExportTarget) {
        settings.sizeLimitMb = limitMb
        onExport(
            ExportOptions(
                fileName = name, pageSize = size, quality = quality,
                searchable = searchable,
                watermark = watermark.ifBlank { null },
                maxBytes = limitMb.takeIf { it > 0 }?.let { it * 1_000_000L },
            ),
            target,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export PDF") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(pageCountLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("File name") }, modifier = Modifier.fillMaxWidth(),
                )
                Label("Size limit")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SIZE_LIMITS.forEach { mb ->
                        FilterChip(
                            selected = limitMb == mb, onClick = { limitMb = mb },
                            label = { Text(if (mb == 0) "None" else "$mb MB") },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Searchable text", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Search and copy text in any PDF viewer", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = searchable, onCheckedChange = { searchable = it })
                }
                TextButton(onClick = { more = !more }) {
                    Text(if (more) "Fewer options" else "More options")
                    Spacer(Modifier.width(4.dp))
                    Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                }
                if (more) {
                    Label("Page size")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PageSize.entries.forEach {
                            FilterChip(selected = size == it, onClick = { size = it }, label = { Text(it.label) })
                        }
                    }
                    Label("Image quality")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Quality.entries.forEach {
                            FilterChip(selected = quality == it, onClick = { quality = it }, label = { Text(it.label) })
                        }
                    }
                    OutlinedTextField(
                        value = watermark, onValueChange = { watermark = it }, singleLine = true,
                        label = { Text("Watermark") },
                        placeholder = { Text("e.g. DRAFT, COPY") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (watermark.isBlank() && lastWatermark.isNotBlank()) {
                        AssistChip(onClick = { watermark = lastWatermark }, label = { Text("Use \"$lastWatermark\"") })
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { go(ExportTarget.EMAIL) }, modifier = Modifier.weight(1f)) {
                        ActionLabel(Icons.Outlined.Email, "Email")
                    }
                    OutlinedButton(onClick = { go(ExportTarget.ONEDRIVE) }, modifier = Modifier.weight(1f)) {
                        ActionLabel(Icons.Outlined.Cloud, "OneDrive")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { go(ExportTarget.SAVE) }, modifier = Modifier.weight(1f)) {
                        ActionLabel(Icons.Outlined.SaveAlt, "Save")
                    }
                    OutlinedButton(onClick = { go(ExportTarget.SHARE) }, modifier = Modifier.weight(1f)) {
                        ActionLabel(Icons.Outlined.Share, "Share")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge)

@Composable
private fun ActionLabel(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(text)
}
