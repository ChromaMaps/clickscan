package com.geodesk.scan.ui.document

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.geodesk.scan.data.PageEntity
import com.geodesk.scan.data.outputPath
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Page grid: hold and drag to reorder, hold and let go to delete (no extra library).
 * While dragging, a local copy of the order is rearranged live; on drop the full order is
 * handed to [onReorder] once. Tapping opens the page, or toggles it in selection mode.
 */
@Composable
fun ReorderablePageGrid(
    pages: List<PageEntity>,
    selectionMode: Boolean,
    selection: Set<Long>,
    contentPadding: PaddingValues,
    onTap: (PageEntity) -> Unit,
    onReorder: (List<Long>) -> Unit,
    /** Long-press released without dragging (used for "Delete page"). */
    onHold: (PageEntity) -> Unit = {},
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val order = remember { mutableStateListOf<PageEntity>() }
    var draggingKey by remember { mutableStateOf<Long?>(null) }
    /** Centre of the dragged card in viewport coordinates (follows the finger). */
    var dragCenter by remember { mutableStateOf(Offset.Zero) }
    /** A long-press that starts a drag must not also open the page on release. */
    var suppressClick by remember { mutableStateOf(false) }
    /** How far the finger moved since the long-press; tiny = a hold, not a drag. */
    var travelled by remember { mutableStateOf(0f) }
    val holdSlop = with(LocalDensity.current) { 12.dp.toPx() }
    val latestOnHold by rememberUpdatedState(onHold)
    val latestPages by rememberUpdatedState(pages)
    val latestOnReorder by rememberUpdatedState(onReorder)

    // Mirror DB order whenever we're not mid-drag. Not keyed on draggingKey, so after a drop the
    // local order stays put until the DB emits the new order (no snap-back flicker).
    LaunchedEffect(pages) {
        if (draggingKey == null) {
            order.clear()
            order.addAll(pages)
        }
    }

    fun itemCenter(key: Long): Offset? =
        gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let {
            Offset(it.offset.x + it.size.width / 2f, it.offset.y + it.size.height / 2f)
        }

    fun startDrag(key: Long) {
        travelled = 0f
        draggingKey = key
        suppressClick = true
        dragCenter = itemCenter(key) ?: Offset.Zero
    }

    fun moveBy(delta: Offset) {
        val key = draggingKey ?: return
        travelled += delta.getDistance()
        dragCenter += delta
        val info = gridState.layoutInfo
        val cur = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val localIndex = order.indexOfFirst { it.id == key }
        // Layout info lags one frame behind a swap. Wait until it catches up, otherwise the
        // stale positions trigger a second swap straight back.
        if (cur.index != localIndex) return
        val target = info.visibleItemsInfo.firstOrNull {
            it.key != key &&
                dragCenter.x >= it.offset.x && dragCenter.x <= it.offset.x + it.size.width &&
                dragCenter.y >= it.offset.y && dragCenter.y <= it.offset.y + it.size.height
        }
        if (target != null) {
            val to = order.indexOfFirst { it.id == target.key }
            if (to >= 0) order.add(to, order.removeAt(localIndex))
        }
        // Auto-scroll near the top/bottom edges. dragCenter is in viewport space, so the card
        // stays under the finger while the content scrolls beneath it.
        val edge = 140f
        val step = when {
            dragCenter.y > info.viewportEndOffset - edge -> 28f
            dragCenter.y < info.viewportStartOffset + edge -> -28f
            else -> 0f
        }
        if (step != 0f) scope.launch { gridState.scrollBy(step) }
    }

    fun drop() {
        val ids = order.map { it.id }
        val heldKey = draggingKey
        draggingKey = null
        if (travelled < holdSlop && heldKey != null) {
            // Held still and let go: offer delete instead of reordering.
            latestPages.firstOrNull { it.id == heldKey }?.let { latestOnHold(it) }
        }
        if (ids != latestPages.map { it.id }) latestOnReorder(ids)
        // The click from this same release (if any) is delivered before/at drop; clear afterwards.
        scope.launch {
            delay(250)
            suppressClick = false
        }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(112.dp),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(order, key = { _, p -> p.id }) { index, page ->
            val dragging = page.id == draggingKey
            val itemModifier = if (dragging) {
                Modifier.zIndex(1f).graphicsLayer {
                    // Read layout each frame: translation = finger centre - laid-out centre.
                    val home = itemCenter(page.id) ?: dragCenter
                    translationX = dragCenter.x - home.x
                    translationY = dragCenter.y - home.y
                    scaleX = 1.06f
                    scaleY = 1.06f
                }
            } else {
                Modifier.animateItem()
            }
            PageThumb(
                page = page,
                number = index + 1,
                selectionMode = selectionMode,
                selected = page.id in selection,
                dragging = dragging,
                modifier = itemModifier
                    .pointerInput(page.id, selectionMode) {
                        if (selectionMode) return@pointerInput
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                startDrag(page.id)
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                moveBy(amount)
                            },
                            onDragEnd = { drop() },
                            onDragCancel = { drop() },
                        )
                    }
                    .clickable { if (!suppressClick) onTap(page) },
            )
        }
    }
}

@Composable
private fun PageThumb(
    page: PageEntity,
    number: Int,
    selectionMode: Boolean,
    selected: Boolean,
    dragging: Boolean,
    modifier: Modifier,
) {
    Card(
        modifier = modifier.aspectRatio(0.72f),
        border = if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = if (dragging) 10.dp else 1.dp),
    ) {
        Box(Modifier.fillMaxSize()) {
            AsyncImage(
                model = File(page.outputPath),
                contentDescription = "Page $number",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(6.dp),
            )
            Text(
                "$number",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            if (page.annotations != null) {
                Icon(
                    Icons.Outlined.Draw, "Has annotations",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                )
            }
            if (selectionMode) {
                Icon(
                    if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                )
            }
        }
    }
}
