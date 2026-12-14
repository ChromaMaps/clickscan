package com.geodesk.scan.ui.annotate

import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.imaging.Ann
import com.geodesk.scan.imaging.AnnotationRenderer
import com.geodesk.scan.imaging.Pt
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.ui.common.NavEvent
import com.geodesk.scan.ui.common.TextInputDialog
import com.geodesk.scan.ui.edit.fitRect
import kotlin.math.roundToInt

private fun Rect.toRectF() = RectF(left, top, right, bottom)
private fun toNorm(o: Offset, r: Rect) = Pt((o.x - r.left) / r.width, (o.y - r.top) / r.height)

/**
 * Annotation editor. Draws on the processed page (crop + filter); the result is flattened into a
 * separate "final" image, so the scan itself is never altered and annotations stay editable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnotateScreen(pageId: Long, onBack: () -> Unit) {
    val repo = LocalRepository.current
    val vm: AnnotateViewModel = viewModel { AnnotateViewModel(repo, pageId) }
    val snackbar = remember { SnackbarHostState() }
    val insetPx = with(LocalDensity.current) { 12.dp.toPx() }
    val dashPx = with(LocalDensity.current) { 6.dp.toPx() }
    val selColor = MaterialTheme.colorScheme.primary

    var textAt by remember { mutableStateOf<Pt?>(null) }
    var signAt by remember { mutableStateOf<Pt?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    CollectEvents(vm, snackbar) { if (it == NavEvent.Back) onBack() }
    BackHandler(enabled = vm.hasChanges) { confirmDiscard = true }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (vm.hasChanges) confirmDiscard = true else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                title = { Text("Annotate") },
                actions = {
                    IconButton(onClick = vm::undo, enabled = vm.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                    IconButton(onClick = { confirmClear = true }, enabled = vm.items.isNotEmpty()) {
                        Icon(Icons.Outlined.LayersClear, "Clear all")
                    }
                    TextButton(onClick = vm::save) { Text("Save") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.navigationBarsPadding().padding(bottom = 4.dp)) {
                    val sel = vm.selected
                    if (vm.tool == Tool.SELECT && sel != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Selected", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = { vm.scaleSelected(0.85f) }) { Icon(Icons.Outlined.Remove, "Smaller") }
                            IconButton(onClick = { vm.scaleSelected(1.18f) }) { Icon(Icons.Outlined.Add, "Larger") }
                            IconButton(onClick = vm::deleteSelected) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    } else if (vm.tool in setOf(Tool.PEN, Tool.ARROW, Tool.TEXT)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            ColorRow(INK_COLORS, vm.inkColor) { vm.inkColor = it }
                        }
                    } else if (vm.tool == Tool.HIGHLIGHT) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            ColorRow(HIGHLIGHT_COLORS, vm.highlightColor) { vm.highlightColor = it }
                        }
                    } else {
                        Text(
                            hint(vm.tool),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(Tool.entries) { t ->
                            ToolChip(t, selected = vm.tool == t) { vm.chooseTool(t) }
                        }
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
            if (image == null) {
                CircularProgressIndicator()
            } else {
                fun rectFor(size: Size) = fitRect(size.width, size.height, image.width, image.height, insetPx)
                fun hit(p: Offset, r: Rect): Ann? =
                    vm.items.lastOrNull { AnnotationRenderer.bounds(it, r.toRectF()).contains(p.x, p.y) }

                Canvas(
                    Modifier.fillMaxSize()
                        .pointerInput(vm.tool) {
                            val area = { rectFor(Size(size.width.toFloat(), size.height.toFloat())) }
                            when (vm.tool) {
                                Tool.PEN, Tool.HIGHLIGHT, Tool.ARROW -> detectDragGestures(
                                    onDragStart = { vm.startStroke(toNorm(it, area())) },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        vm.extendStroke(toNorm(change.position, area()))
                                    },
                                    onDragEnd = { vm.endStroke() },
                                    onDragCancel = { vm.endStroke() },
                                )
                                Tool.SELECT -> detectDragGestures(
                                    onDragStart = { p ->
                                        val h = hit(p, area())
                                        vm.selectedId = h?.id
                                        if (h != null) vm.beginMove()
                                    },
                                    onDrag = { change, d ->
                                        if (vm.selectedId != null) {
                                            change.consume()
                                            val r = area()
                                            vm.moveSelected(d.x / r.width, d.y / r.height)
                                        }
                                    },
                                )
                                Tool.TEXT, Tool.SIGN -> Unit
                            }
                        }
                        .pointerInput(vm.tool) {
                            detectTapGestures { p ->
                                val r = rectFor(Size(size.width.toFloat(), size.height.toFloat()))
                                if (!r.contains(p)) return@detectTapGestures
                                when (vm.tool) {
                                    Tool.SELECT -> vm.selectedId = hit(p, r)?.id
                                    Tool.TEXT -> textAt = toNorm(p, r)
                                    Tool.SIGN -> signAt = toNorm(p, r)
                                    else -> Unit
                                }
                            }
                        }
                ) {
                    val r = rectFor(size)
                    drawImage(
                        image,
                        dstOffset = IntOffset(r.left.roundToInt(), r.top.roundToInt()),
                        dstSize = IntSize(r.width.roundToInt(), r.height.roundToInt()),
                        filterQuality = FilterQuality.Medium,
                    )
                    val all = vm.items + listOfNotNull(vm.draft)
                    drawIntoCanvas { AnnotationRenderer.draw(it.nativeCanvas, all, r.toRectF()) }
                    vm.selected?.let { s ->
                        val b = AnnotationRenderer.bounds(s, r.toRectF())
                        drawRect(
                            selColor, topLeft = Offset(b.left, b.top), size = Size(b.width(), b.height()),
                            style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, dashPx))),
                        )
                    }
                }
            }
        }
    }
    BusyDialog(vm.busy)

    textAt?.let { at ->
        TextInputDialog(
            title = "Add text", initial = "", confirmLabel = "Place", label = "Text",
            onDismiss = { textAt = null },
            onConfirm = { t, _ -> vm.addLabel(at, t); textAt = null },
        )
    }
    signAt?.let { at ->
        SignatureDialog(
            signatures = vm.signatures,
            onPick = { vm.addSignature(at, it); signAt = null },
            onDelete = vm::deleteSignature,
            onSaveNew = { vm.saveNewSignature(it, at); signAt = null },
            onDismiss = { signAt = null },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard annotations?") },
            text = { Text("Your changes on this page haven't been saved.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; vm.save() }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false; onBack() }) { Text("Discard") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Remove all annotations?") },
            text = { Text("You can still Undo before saving.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.clearAll() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

private fun hint(t: Tool) = when (t) {
    Tool.SELECT -> "Tap an item to select it, drag to move"
    Tool.TEXT -> "Tap where the text should go"
    Tool.SIGN -> "Tap where the signature should go"
    else -> ""
}

private fun icon(t: Tool): ImageVector = when (t) {
    Tool.SELECT -> Icons.Outlined.PanTool
    Tool.PEN -> Icons.Outlined.Draw
    Tool.HIGHLIGHT -> Icons.Outlined.BorderColor
    Tool.ARROW -> Icons.Outlined.NorthEast
    Tool.TEXT -> Icons.Outlined.TextFields
    Tool.SIGN -> Icons.Outlined.Gesture
}

@Composable
private fun ToolChip(t: Tool, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 2.dp)) {
        if (selected) {
            FilledTonalIconButton(onClick = onClick) { Icon(icon(t), t.label) }
        } else {
            IconButton(onClick = onClick, colors = IconButtonDefaults.iconButtonColors()) { Icon(icon(t), t.label) }
        }
        Text(t.label, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.width(56.dp))
    }
}
