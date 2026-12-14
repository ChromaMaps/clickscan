package com.geodesk.scan.ui.camera

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.geodesk.scan.ui.common.ZoomableBox
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.geodesk.scan.imaging.Quad
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.ui.edit.CropEditor

/** One page taken in this camera session. Quad etc. are relative to the photo (0..1). */
data class SessionPage(
    val id: Long,
    val path: String,
    val quad: Quad,
    val filter: ScanFilter,
    val rotation: Int,
    /** Small rendered copy (≤ 1100 px) for the Enhance pager. */
    val preview: ImageBitmap? = null,
    val busy: Boolean = false,
)

/** Border editing. [pageId] = null for a fresh shot not yet added. */
data class CropState(val pageId: Long?, val path: String, val image: ImageBitmap, val quad: Quad)

private val Panel = Color(0xFF1F1E1D)
private val Muted = Color(0xFFA6A39A)

/**
 * Full-screen review over the camera:
 *  - Borders: corners on the detected page edges; drag to adjust.
 *  - Enhance: swipe through every page taken so far. Filter, rotate, borders and delete act on
 *    the page on screen. "Keep scanning" returns to the camera; "Done" saves them all.
 */
@Composable
fun ShotReviewPanel(vm: CameraViewModel) {
    // Swallow stray taps so they never reach the hidden shutter or tap-to-focus underneath.
    Box(Modifier.fillMaxSize().background(Panel).pointerInput(Unit) { detectTapGestures { } }) {
        val crop = vm.crop
        val index = vm.enhanceIndex
        when {
            crop != null -> CropStep(vm, crop)
            index != null && vm.pages.isNotEmpty() -> EnhanceStep(vm, index)
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        actions()
    }
}

@Composable
private fun CropStep(vm: CameraViewModel, crop: CropState) {
    val fresh = crop.pageId == null
    val number = if (fresh) vm.pages.size + 1 else vm.pages.indexOfFirst { it.id == crop.pageId } + 1
    BackHandler { vm.cropCancel() }
    Column(Modifier.fillMaxSize()) {
        Header("Adjust borders", "Page $number") {
            TextButton(onClick = vm::autoDetect) { Text("Auto") }
            TextButton(onClick = vm::fullPage) { Text("Full") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CropEditor(image = crop.image, quad = crop.quad, onQuadChange = vm::setQuad, modifier = Modifier.fillMaxSize())
        }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = vm::cropCancel) { Text(if (fresh) "Retake" else "Cancel") }
            Spacer(Modifier.weight(1f))
            Button(onClick = vm::cropNext) { Text(if (fresh) "Next" else "Apply") }
        }
    }
}

@Composable
private fun EnhanceStep(vm: CameraViewModel, index: Int) {
    val pages = vm.pages
    val pager = rememberPagerState(initialPage = index.coerceIn(0, pages.lastIndex)) { pages.size }
    // Swiping tells the view model which page is on screen (and renders it if needed).
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { vm.showPage(it) } }
    // Deleting a page can move the index; keep the pager in step.
    LaunchedEffect(index) { if (pager.currentPage != index && index in pages.indices) pager.scrollToPage(index) }
    BackHandler { vm.keepScanning() }

    val current = pages.getOrNull(pager.currentPage)
    Column(Modifier.fillMaxSize()) {
        Header("Enhance", "Page ${pager.currentPage + 1} of ${pages.size}") {
            IconButton(onClick = { vm.editBorders(pager.currentPage) }) { Icon(Icons.Outlined.Crop, "Borders", tint = Color.White) }
            IconButton(onClick = { vm.rotate(pager.currentPage) }) {
                Icon(Icons.AutoMirrored.Outlined.RotateRight, "Rotate", tint = Color.White)
            }
            IconButton(onClick = { vm.deletePage(pager.currentPage) }) { Icon(Icons.Outlined.Delete, "Delete page", tint = Color.White) }
        }

        var zoomed by remember { mutableStateOf(false) }
        LaunchedEffect(pager.currentPage) { zoomed = false }
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            beyondViewportPageCount = 1,
            key = { pages.getOrNull(it)?.id ?: it.toLong() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { i ->
            val page = pages.getOrNull(i)
            // Neighbours render as they come into view.
            LaunchedEffect(page?.id, page?.preview == null) { if (page != null && page.preview == null && !page.busy) vm.ensurePreview(i) }
            // Pinch or double-tap to check the detail; zoom stays while trying filters, resets per page.
            ZoomableBox(
                key = page?.id,
                onZoomChange = { if (i == pager.currentPage) zoomed = it },
                modifier = Modifier.padding(16.dp),
            ) { zoom ->
                page?.preview?.let {
                    Image(it, contentDescription = "Page ${i + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().then(zoom))
                }
                if (page == null || page.busy || page.preview == null) CircularProgressIndicator()
            }
        }

        if (pages.size > 1) {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                pages.indices.forEach { i ->
                    Box(
                        Modifier.padding(3.dp).size(if (i == pager.currentPage) 8.dp else 6.dp).clip(CircleShape)
                            .background(if (i == pager.currentPage) MaterialTheme.colorScheme.primary else Muted)
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(ScanFilter.entries) { f ->
                    FilterChip(
                        selected = current?.filter == f,
                        onClick = { vm.setFilter(pager.currentPage, f) },
                        label = { Text(f.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Color.White,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                // Single mode: one page, straight to Done (Batch keeps the camera going).
                if (vm.batch) {
                    OutlinedButton(onClick = vm::keepScanning) { Text("Keep scanning", color = Color.White) }
                    Spacer(Modifier.width(8.dp))
                }
                Button(onClick = vm::finish) { Text(if (vm.batch) "Done" else "Save") }
            }
        }
    }
}
