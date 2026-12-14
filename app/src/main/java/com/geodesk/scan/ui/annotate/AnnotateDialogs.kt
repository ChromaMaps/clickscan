package com.geodesk.scan.ui.annotate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.graphics.Path as ComposePath


@Composable
fun ColorRow(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        colors.forEach { c ->
            Box(
                Modifier.size(if (c == selected) 30.dp else 24.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(c))
                    .border(2.dp, if (c == selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(50))
                    .clickable { onPick(c) }
            )
        }
    }
}

/**
 * Saved signatures to reuse, or draw a new one. New signatures are saved as transparent PNGs
 * cropped to the ink, so they sit cleanly on the page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SignatureDialog(
    signatures: List<File>,
    onPick: (File) -> Unit,
    onDelete: (File) -> Unit,
    onSaveNew: (Bitmap) -> Unit,
    onDismiss: () -> Unit,
) {
    var drawing by remember { mutableStateOf(signatures.isEmpty()) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf(listOf<Offset>()) }
    val strokePx = with(LocalDensity.current) { 3.dp.toPx() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (drawing) "Draw your signature" else "Signatures") },
        text = {
            if (drawing) {
                Canvas(
                    Modifier.fillMaxWidth().height(200.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { current = listOf(it) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    current = current + change.position
                                },
                                onDragEnd = {
                                    if (current.size > 1) strokes.add(current)
                                    current = emptyList()
                                },
                            )
                        }
                ) {
                    (strokes + listOf(current)).forEach { s ->
                        if (s.size < 2) return@forEach
                        val path = ComposePath().apply {
                            moveTo(s[0].x, s[0].y)
                            s.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(path, Color(0xFF111111), style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tap one to place it. Signatures are stored only on this phone.",
                        style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(signatures, key = { it.path }) { f ->
                            Box(
                                Modifier.size(140.dp, 80.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                    .clickable { onPick(f) }
                            ) {
                                AsyncImage(f, "Signature", contentScale = ContentScale.Fit,
                                    modifier = Modifier.padding(6.dp).fillMaxWidth())
                                Icon(
                                    Icons.Outlined.Close, "Delete signature",
                                    modifier = Modifier.align(Alignment.TopEnd).size(22.dp).clickable { onDelete(f) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (drawing) {
                TextButton(
                    onClick = { renderSignature(strokes, strokePx)?.let(onSaveNew) },
                    enabled = strokes.isNotEmpty(),
                ) { Text("Save & place") }
            } else {
                TextButton(onClick = { drawing = true }) { Text("Draw new") }
            }
        },
        dismissButton = {
            Row {
                if (drawing && strokes.isNotEmpty()) TextButton(onClick = { strokes.clear() }) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Strokes -> transparent PNG-ready bitmap cropped to the ink, at 2x for crisp printing. */
private fun renderSignature(strokes: List<List<Offset>>, strokePx: Float): Bitmap? {
    val pts = strokes.flatten()
    if (pts.isEmpty()) return null
    val scale = 2f
    val pad = strokePx * 3
    val minX = pts.minOf { it.x } - pad
    val minY = pts.minOf { it.y } - pad
    val w = ((pts.maxOf { it.x } + pad - minX) * scale).toInt().coerceAtLeast(1)
    val h = ((pts.maxOf { it.y } + pad - minY) * scale).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF111111.toInt()
        style = Paint.Style.STROKE
        strokeWidth = strokePx * scale
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    strokes.forEach { s ->
        val path = Path()
        path.moveTo((s[0].x - minX) * scale, (s[0].y - minY) * scale)
        s.drop(1).forEach { path.lineTo((it.x - minX) * scale, (it.y - minY) * scale) }
        canvas.drawPath(path, paint)
    }
    return bmp
}
