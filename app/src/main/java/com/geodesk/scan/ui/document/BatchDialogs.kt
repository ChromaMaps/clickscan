package com.geodesk.scan.ui.document

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.geodesk.scan.imaging.ScanFilter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchFilterDialog(scopeLabel: String, onDismiss: () -> Unit, onApply: (ScanFilter) -> Unit) {
    var filter by remember { mutableStateOf(ScanFilter.MAGIC) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Apply filter") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$scopeLabel. Crop and rotation are kept.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScanFilter.entries.forEach {
                        FilterChip(selected = filter == it, onClick = { filter = it }, label = { Text(it.label) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(filter) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
