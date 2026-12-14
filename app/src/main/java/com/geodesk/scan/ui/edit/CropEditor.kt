package com.geodesk.scan.ui.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.geodesk.scan.imaging.Pt
import com.geodesk.scan.imaging.Quad
import kotlin.math.min
import kotlin.math.roundToInt

/** Image rect when [imgW]x[imgH] is fitted (letterboxed) into [w]x[h] with [inset] margin. */
fun fitRect(w: Float, h: Float, imgW: Int, imgH: Int, inset: Float): Rect {
    val aw = (w - 2 * inset).coerceAtLeast(1f)
    val ah = (h - 2 * inset).coerceAtLeast(1f)
    val s = min(aw / imgW, ah / imgH)
    val dw = imgW * s
    val dh = imgH * s
    val left = (w - dw) / 2f
    val top = (h - dh) / 2f
    return Rect(left, top, left + dw, top + dh)
}

/**
 * Border adjuster. Handles 0..3 = corners (TL,TR,BR,BL), 4..7 = edge midpoints
 * (top, right, bottom, left) which move both adjacent corners. A magnifier loupe shows
 * the area under your finger while dragging a corner.
 * Always shows the original (unrotated) photo; rotation is applied after cropping.
 */
@Composable
fun CropEditor(
    image: ImageBitmap,
    quad: Quad,
    onQuadChange: (Quad) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val insetPx = with(density) { 28.dp.toPx() }
    val grabPx = with(density) { 44.dp.toPx() }
    val handlePx = with(density) { 11.dp.toPx() }
    val strokePx = with(density) { 2.dp.toPx() }
    val loupePx = with(density) { 56.dp.toPx() }
    val loupeMarginPx = with(density) { 12.dp.toPx() }
    val crossPx = with(density) { 10.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val warn = Color(0xFFE5484D)

    val latestQuad by rememberUpdatedState(quad)
    val latestOnChange by rememberUpdatedState(onQuadChange)
    var active by remember { mutableIntStateOf(-1) }
    var touch by remember { mutableStateOf(Offset.Zero) }

    Canvas(
        modifier.pointerInput(image) {
            var working = latestQuad
            detectDragGestures(
                onDragStart = { start ->
                    working = latestQuad
                    val r = fitRect(size.width.toFloat(), size.height.toFloat(), image.width, image.height, insetPx)
                    val handles = handlePositions(working, r)
                    val idx = handles.indices.minByOrNull { (handles[it] - start).getDistance() }
                    active = if (idx != null && (handles[idx] - start).getDistance() <= grabPx) idx else -1
                    touch = if (active in 0..3) handles[active] else start
                },
                onDrag = { change, delta ->
                    if (active < 0) return@detectDragGestures
                    change.consume()
                    val r = fitRect(size.width.toFloat(), size.height.toFloat(), image.width, image.height, insetPx)
                    if (active < 4) {
                        touch += delta
                        working = working.with(active, toNorm(touch, r))
                    } else {
                        val a = active - 4
                        val b = (a + 1) % 4
                        val dx = delta.x / r.width
                        val dy = delta.y / r.height
                        val pts = working.points()
                        working = working
                            .with(a, Pt(pts[a].x + dx, pts[a].y + dy))
                            .with(b, Pt(pts[b].x + dx, pts[b].y + dy))
                    }
                    latestOnChange(working)
                },
                onDragEnd = { active = -1 },
                onDragCancel = { active = -1 },
            )
        }
    ) {
        val r = fitRect(size.width, size.height, image.width, image.height, insetPx)
        drawImage(
            image,
            dstOffset = IntOffset(r.left.roundToInt(), r.top.roundToInt()),
            dstSize = IntSize(r.width.roundToInt(), r.height.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )

        val handles = handlePositions(quad, r)
        val corners = handles.take(4)
        val outline = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            for (i in 1..3) lineTo(corners[i].x, corners[i].y)
            close()
        }
        val dim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(r)
            addPath(outline)
        }
        drawPath(dim, Color.Black.copy(alpha = 0.5f))

        val lineColor = if (quad.isConvex()) accent else warn
        drawPath(outline, lineColor, style = Stroke(strokePx))
        handles.forEachIndexed { i, p ->
            val radius = if (i < 4) handlePx else handlePx * 0.7f
            drawCircle(Color.White, radius, p)
            drawCircle(lineColor, radius, p, style = Stroke(strokePx * 1.5f))
        }

        // Magnifier loupe for precise corner placement.
        if (active in 0..3) {
            val p = corners[active]
            val center = Offset(
                if (p.x < size.width / 2) size.width - loupePx - loupeMarginPx else loupePx + loupeMarginPx,
                loupePx + loupeMarginPx,
            )
            val zoom = 2.5f
            val imgPerPx = image.width / r.width
            val srcSide = ((2 * loupePx / zoom) * imgPerPx).roundToInt()
                .coerceIn(1, min(image.width, image.height))
            val ix = (p.x - r.left) * imgPerPx
            val iy = (p.y - r.top) * imgPerPx
            val sx = (ix - srcSide / 2f).roundToInt().coerceIn(0, image.width - srcSide)
            val sy = (iy - srcSide / 2f).roundToInt().coerceIn(0, image.height - srcSide)
            val topLeft = Offset(center.x - loupePx, center.y - loupePx)
            val lens = Path().apply { addOval(Rect(center, loupePx)) }
            clipPath(lens) {
                drawRect(Color.Black, topLeft = topLeft, size = Size(2 * loupePx, 2 * loupePx))
                drawImage(
                    image,
                    srcOffset = IntOffset(sx, sy),
                    srcSize = IntSize(srcSide, srcSide),
                    dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                    dstSize = IntSize((2 * loupePx).roundToInt(), (2 * loupePx).roundToInt()),
                )
                val scale = 2 * loupePx / srcSide
                val c = Offset(topLeft.x + (ix - sx) * scale, topLeft.y + (iy - sy) * scale)
                drawLine(lineColor, c - Offset(crossPx, 0f), c + Offset(crossPx, 0f), strokePx)
                drawLine(lineColor, c - Offset(0f, crossPx), c + Offset(0f, crossPx), strokePx)
            }
            drawCircle(Color.White, loupePx, center, style = Stroke(strokePx * 1.5f))
        }
    }
}

private fun handlePositions(q: Quad, r: Rect): List<Offset> {
    val c = q.points().map { Offset(r.left + it.x * r.width, r.top + it.y * r.height) }
    val mids = (0 until 4).map { i -> (c[i] + c[(i + 1) % 4]) / 2f }
    return c + mids
}

private fun toNorm(o: Offset, r: Rect) = Pt((o.x - r.left) / r.width, (o.y - r.top) / r.height).clamped()
