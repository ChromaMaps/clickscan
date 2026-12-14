package com.geodesk.scan.ui.camera

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.util.Size as AndroidSize
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.FlashAuto
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.imaging.EdgeDetector
import com.geodesk.scan.imaging.Pt
import com.geodesk.scan.imaging.Quad
import com.geodesk.scan.ui.common.BaseViewModel
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.common.CollectEvents
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.ui.common.NavEvent
import com.geodesk.scan.ui.edit.fitRect
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import com.geodesk.scan.imaging.ImageProcessor
import com.geodesk.scan.imaging.ScanFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

/** Focus ring: white while focusing, green once the lens reports focus locked. */
private data class FocusRing(val pos: Offset, val state: State, val auto: Boolean, val id: Long) {
    enum class State { FOCUSING, FOCUSED, FAILED }
}

private val FocusGreen = Color(0xFF34C759)

/** Flash button cycles through these. TORCH keeps the light on for preview and capture. */
private enum class Flash { OFF, AUTO, ON, TORCH }

/** Long side of the on-screen page preview. */
private const val PREVIEW_SIDE = 1800
/** Long side the session photo is decoded at (crop step and previews). */
private const val SOURCE_SIDE = 2400

class CameraViewModel(
    private val repo: ScanRepository,
    private val docId: Long?,
    private val folderId: Long?,
) : BaseViewModel() {
    /** Every page taken in this session, already cropped/enhanced settings, in order. */
    val pages = mutableStateListOf<SessionPage>()
    /** (newDocId, pageId to open in the editor when only one page was taken). */
    val finishedNew = MutableSharedFlow<Pair<Long, Long?>>(extraBufferCapacity = 1)

    /** Border editing for a fresh shot (pageId = null) or a page already in [pages]. */
    var crop by mutableStateOf<CropState?>(null); private set
    /** Page shown in the swipeable Enhance step; null = Enhance is closed. */
    var enhanceIndex by mutableStateOf<Int?>(null); private set

    val reviewing: Boolean get() = crop != null || enhanceIndex != null

    /** Single = one page then save; Batch = keep scanning. Remembered between sessions. */
    var batch by mutableStateOf(repo.settings.batchMode); private set
    fun setBatchMode(on: Boolean) { batch = on; repo.settings.batchMode = on }

    private var nextId = 1L
    private val renderJobs = HashMap<Long, Job>()
    /** One decoded photo kept around: the page being edited is usually the last one used. */
    private var cached: Pair<String, Bitmap>? = null

    fun newFile(): File = repo.files.newCaptureFile()

    private suspend fun source(path: String): Bitmap? {
        cached?.let { if (it.first == path) return it.second }
        val bmp = withContext(Dispatchers.IO) { BitmapIO.decodeUri(repo.context, Uri.fromFile(File(path)), SOURCE_SIDE) }
        if (bmp != null) cached = path to bmp
        return bmp
    }

    /** Fresh shot: opens borders with the page edges already detected. */
    fun onCaptured(file: File) {
        viewModelScope.launch {
            val bmp = source(file.path)
            if (bmp == null) {
                file.delete(); messages.emit("Couldn't read the photo. Try again."); return@launch
            }
            val quad = withContext(Dispatchers.Default) { EdgeDetector.detect(bmp) } ?: Quad.FULL
            crop = CropState(pageId = null, path = file.path, image = bmp.asImageBitmap(), quad = quad)
        }
    }

    /** Re-open borders for the page on screen in Enhance. */
    fun editBorders(index: Int) {
        val page = pages.getOrNull(index) ?: return
        viewModelScope.launch {
            val bmp = source(page.path) ?: return@launch
            crop = CropState(pageId = page.id, path = page.path, image = bmp.asImageBitmap(), quad = page.quad)
        }
    }

    fun setQuad(q: Quad) { crop = crop?.copy(quad = q) }

    fun autoDetect() {
        val c = crop ?: return
        viewModelScope.launch {
            val bmp = source(c.path) ?: return@launch
            val q = withContext(Dispatchers.Default) { EdgeDetector.detect(bmp) }
            if (q != null) crop = crop?.copy(quad = q) else messages.emit("No page edges found. Drag the corners.")
        }
    }

    fun fullPage() { crop = crop?.copy(quad = Quad.FULL) }

    /** Borders done: add the shot (or update the page) and show it in Enhance. */
    fun cropNext() {
        val c = crop ?: return
        if (!c.quad.isConvex()) { message("Borders cross over. Fix the corners first."); return }
        val index = if (c.pageId == null) {
            pages += SessionPage(nextId++, c.path, c.quad, repo.settings.photoFilter, 0)
            pages.lastIndex
        } else {
            val i = pages.indexOfFirst { it.id == c.pageId }
            if (i < 0) return
            pages[i] = pages[i].copy(quad = c.quad, preview = null)
            i
        }
        crop = null
        enhanceIndex = index
        render(pages[index].id)
    }

    /** Fresh shot: throw it away (retake). Existing page: leave it unchanged. */
    fun cropCancel() {
        val c = crop ?: return
        if (c.pageId == null) File(c.path).delete()
        crop = null
    }

    /** Called as the user swipes in Enhance. */
    fun showPage(index: Int) {
        val page = pages.getOrNull(index) ?: return
        enhanceIndex = index
        if (page.preview == null && renderJobs[page.id]?.isActive != true) render(page.id)
    }

    /** Renders a neighbouring page as it scrolls into view, without changing the page on screen. */
    fun ensurePreview(index: Int) {
        val page = pages.getOrNull(index) ?: return
        if (page.preview == null && renderJobs[page.id]?.isActive != true) render(page.id)
    }

    fun setFilter(index: Int, f: ScanFilter) = update(index) { it.copy(filter = f) }
    fun rotate(index: Int) = update(index) { it.copy(rotation = (it.rotation + 90) % 360) }

    private fun update(index: Int, change: (SessionPage) -> SessionPage) {
        val page = pages.getOrNull(index) ?: return
        pages[index] = change(page)
        render(page.id)
    }

    fun deletePage(index: Int) {
        val page = pages.getOrNull(index) ?: return
        renderJobs.remove(page.id)?.cancel()
        File(page.path).delete()
        if (cached?.first == page.path) cached = null
        pages.removeAt(index)
        enhanceIndex = if (pages.isEmpty()) null else index.coerceAtMost(pages.lastIndex)
    }

    /** Back to the camera for another page; everything taken so far is kept. */
    fun keepScanning() { enhanceIndex = null }

    private fun render(id: Long) {
        renderJobs[id]?.cancel()
        renderJobs[id] = viewModelScope.launch {
            val page = pages.firstOrNull { it.id == id } ?: return@launch
            setBusy(id, true)
            val bmp = source(page.path)
            if (bmp == null) { setBusy(id, false); return@launch }
            val out = withContext(Dispatchers.Default) {
                // Warp straight from the 2400 px photo to a page about the size of the screen,
                // then filter that: sharp enough to zoom in, and still quick to switch filters
                // (the saved page is rendered again at full resolution).
                ImageProcessor.renderBitmap(bmp, page.quad.takeUnless { it.isFull() }, page.filter, page.rotation, PREVIEW_SIDE)
            }
            val i = pages.indexOfFirst { it.id == id }
            if (i >= 0) pages[i] = pages[i].copy(preview = out.asImageBitmap(), busy = false)
        }
    }

    private fun setBusy(id: Long, busy: Boolean) {
        val i = pages.indexOfFirst { it.id == id }
        if (i >= 0) pages[i] = pages[i].copy(busy = busy)
    }

    fun finish() = launchBusy("Saving ${pages.size} page(s)…") {
        val shots = pages.map { ScanRepository.EditedShot(it.path, it.quad.takeUnless { q -> q.isFull() }, it.filter, it.rotation) }
        if (shots.isEmpty()) {
            nav.emit(NavEvent.Back); return@launchBusy
        }
        if (docId != null) {
            repo.addEditedShots(docId, shots)
            clearSession()
            nav.emit(NavEvent.Back)
        } else {
            val id = repo.createDocument(null, folderId)
            try {
                repo.addEditedShots(id, shots)
            } catch (e: Throwable) {
                withContext(NonCancellable) { repo.deleteForever(listOf(id)) }
                throw e
            }
            clearSession()
            // Pages are already cropped and enhanced, so open the document, not the editor.
            finishedNew.emit(id to null)
        }
    }

    private fun clearSession() {
        repo.files.clearCaptures()
        pages.clear()
        crop = null
        enhanceIndex = null
        cached = null
    }

    fun discard() = clearSession()
}

/**
 * Built-in camera (CameraX): live page outline from OpenCV on a low-res analysis stream,
 * manual shutter, multi-page batches. Each shot goes straight to crop, then enhance, then
 * "Keep scanning" or "Done". Works without Google Play services.
 */
@Composable
fun CameraScreen(
    docId: Long?,
    folderId: Long?,
    onBack: () -> Unit,
    onFinishedNew: (docId: Long, singlePageId: Long?) -> Unit,
) {
    val repo = LocalRepository.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val vm: CameraViewModel = viewModel { CameraViewModel(repo, docId, folderId) }
    val snackbar = remember { SnackbarHostState() }
    val accent = MaterialTheme.colorScheme.primary
    val latestFinished by rememberUpdatedState(onFinishedNew)

    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }
    LaunchedEffect(Unit) { if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA) }

    CollectEvents(vm, snackbar) { if (it == NavEvent.Back) onBack() }
    LaunchedEffect(vm) { vm.finishedNew.collect { (id, page) -> latestFinished(id, page) } }

    var liveQuad by remember { mutableStateOf<Quad?>(null) }
    var frameAspect by remember { mutableFloatStateOf(3f / 4f) }
    var stableFrames by remember { mutableIntStateOf(0) }
    var capturing by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var flash by remember { mutableStateOf(Flash.OFF) }
    var ring by remember { mutableStateOf<FocusRing?>(null) }
    var missedFrames by remember { mutableIntStateOf(0) }
    /** What is drawn: eases toward liveQuad every display frame, so the outline glides. */
    var shownQuad by remember { mutableStateOf<Quad?>(null) }
    var focusedArea by remember { mutableFloatStateOf(0f) }
    /** When focus last locked, and where (view px). Used to skip refocusing before a shot. */
    var focusedAt by remember { mutableLongStateOf(0L) }
    var focusedPos by remember { mutableStateOf<Offset?>(null) }
    var manualFocusAt by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()

    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }
    val fourThree = remember {
        ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(fourThree)
            .build()
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    // Background text reading waits while the camera is open (keeps preview and focus smooth).
    val repoForPause = LocalRepository.current
    DisposableEffect(Unit) {
        repoForPause.pauseBackground.value = true
        onDispose { repoForPause.pauseBackground.value = false }
    }
    val paused = remember { AtomicBoolean(false) }
    LaunchedEffect(vm.reviewing) { paused.set(vm.reviewing) }
    DisposableEffect(Unit) { onDispose { analysisExecutor.shutdown() } }

    /**
     * Focuses and meters on [pos] (view pixels). Calls [done] on the main thread with
     * true when the lens reports focus locked.
     */
    fun focusOn(pos: Offset, auto: Boolean, done: (Boolean) -> Unit = {}) {
        val cam = camera ?: return done(false)
        val id = SystemClock.uptimeMillis()
        ring = FocusRing(pos, FocusRing.State.FOCUSING, auto, id)
        val point = previewView.meteringPointFactory.createPoint(pos.x, pos.y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(5, TimeUnit.SECONDS)
            .build()
        val future = try {
            cam.cameraControl.startFocusAndMetering(action)
        } catch (e: Exception) {
            ring = null; return done(false)
        }
        future.addListener({
            val ok = runCatching { future.get().isFocusSuccessful }.getOrDefault(false)
            if (ok) {
                focusedAt = SystemClock.uptimeMillis()
                focusedPos = pos
                focusedArea = liveQuad?.area() ?: 0f
            }
            if (ring?.id == id) ring = ring?.copy(state = if (ok) FocusRing.State.FOCUSED else FocusRing.State.FAILED)
            done(ok)
        }, ContextCompat.getMainExecutor(context))
    }

    /** Centre of the detected page in view pixels, or the screen centre. */
    fun pageCenter(): Offset {
        val w = previewView.width.toFloat()
        val h = previewView.height.toFloat()
        val q = liveQuad ?: return Offset(w / 2f, h / 2f)
        val r = fitRect(w, h, 1000, (1000 / frameAspect).toInt().coerceAtLeast(1), 0f)
        val cx = q.points().map { it.x }.average().toFloat()
        val cy = q.points().map { it.y }.average().toFloat()
        return Offset(r.left + cx * r.width, r.top + cy * r.height)
    }

    fun shoot() {
        val file = vm.newFile()
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    capturing = false
                    stableFrames = 0
                    vm.onCaptured(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    capturing = false
                    vm.message("Capture failed: ${exception.message}")
                }
            },
        )
    }

    /**
     * True when the page has shifted (> 12 % of the width) or changed size (> 15 %, i.e. the
     * phone moved closer or further) since focus last locked: the lens should refocus.
     */
    fun pageMovedSinceFocus(): Boolean {
        val last = focusedPos ?: return true
        if ((pageCenter() - last).getDistance() > previewView.width * 0.12f) return true
        val a = liveQuad?.area() ?: return false
        return focusedArea > 0f && kotlin.math.abs(a - focusedArea) / focusedArea > 0.15f
    }

    /** Shoots at once if focus locked recently; otherwise focuses on the page first (max 1.5 s). */
    fun takePicture() {
        if (capturing) return
        capturing = true
        val fresh = SystemClock.uptimeMillis() - focusedAt < 3_000 && !pageMovedSinceFocus()
        if (fresh || camera == null) {
            shoot(); return
        }
        var fired = false
        fun fireOnce() { if (!fired) { fired = true; shoot() } }
        focusOn(pageCenter(), auto = true) { fireOnce() }
        scope.launch { kotlinx.coroutines.delay(1_500); fireOnce() }
    }

    DisposableEffect(hasPermission, lifecycleOwner) {
        if (!hasPermission) return@DisposableEffect onDispose { }
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var lastRun = 0L
        val mainExecutor = ContextCompat.getMainExecutor(context)
        providerFuture.addListener({
            val p = providerFuture.get()
            provider = p
            val preview = Preview.Builder().setResolutionSelector(fourThree).build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(AndroidSize(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                        )
                        .build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                // RGBA straight from CameraX: no YUV conversion in the analyzer.
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                try {
                    val now = SystemClock.uptimeMillis()
                    // Paused while a shot is being cropped/enhanced: frees the CPU for that.
                    if (!paused.get() && now - lastRun >= 80) {
                        lastRun = now
                        // Detect on the sensor-oriented frame and rotate the 4 corners instead
                        // of rotating the whole bitmap.
                        val raw = proxy.toBitmap()
                        val rot = proxy.imageInfo.rotationDegrees
                        val q = EdgeDetector.detect(raw, EdgeDetector.LIVE_SIDE)?.rotated(rot)
                        val aspect = if (rot % 180 == 0) raw.width.toFloat() / raw.height else raw.height.toFloat() / raw.width
                        raw.recycle()
                        mainExecutor.execute {
                            val prev = liveQuad
                            stableFrames = if (q != null && prev != null && q.near(prev, 0.02f)) stableFrames + 1 else 0
                            liveQuad = when {
                                // Tiny changes are noise: hold still (the drawn outline glides anyway).
                                q != null && prev != null && q.near(prev, 0.006f) -> { missedFrames = 0; prev }
                                q != null -> { missedFrames = 0; q }
                                // Brief miss (motion blur, hand passing): keep the outline a moment.
                                prev != null && ++missedFrames < 4 -> prev
                                else -> null
                            }
                            frameAspect = aspect
                        }
                    }
                } catch (e: Exception) {
                    // Skip a bad frame; the next one will try again.
                } finally {
                    proxy.close()
                }
            }
            try {
                p.unbindAll()
                camera = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analysis)
            } catch (e: Exception) {
                vm.message("Camera unavailable: ${e.message}")
            }
        }, mainExecutor)
        onDispose {
            camera = null
            provider?.unbindAll()
        }
    }

    // Flash: capture flash mode for OFF/AUTO/ON, torch for TORCH.
    LaunchedEffect(flash, camera) {
        val cam = camera ?: return@LaunchedEffect
        imageCapture.flashMode = when (flash) {
            Flash.AUTO -> ImageCapture.FLASH_MODE_AUTO
            Flash.ON -> ImageCapture.FLASH_MODE_ON
            Flash.OFF, Flash.TORCH -> ImageCapture.FLASH_MODE_OFF
        }
        runCatching { cam.cameraControl.enableTorch(flash == Flash.TORCH) }
    }
    // Outline animation: exponential ease (time constant ~70 ms) toward the latest detection.
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { t ->
                val dt = if (last == 0L) 0f else (t - last) / 1e9f
                last = t
                val target = liveQuad
                val cur = shownQuad
                shownQuad = when {
                    target == null -> null
                    cur == null || !cur.near(target, 0.25f) -> target // new page: jump, don't sweep
                    cur.near(target, 0.0005f) -> target
                    else -> blend(cur, target, 1f - kotlin.math.exp(-dt / 0.07f))
                }
            }
        }
    }
    // Hide the ring a moment after focus locks (or fails); keep it while focusing.
    LaunchedEffect(ring) {
        val r = ring ?: return@LaunchedEffect
        if (r.state != FocusRing.State.FOCUSING) {
            kotlinx.coroutines.delay(if (r.state == FocusRing.State.FOCUSED) 1_200 else 600)
            if (ring?.id == r.id) ring = null
        } else {
            kotlinx.coroutines.delay(4_000) // camera never answered
            if (ring?.id == r.id) ring = null
        }
    }
    // Auto focus on the page once its outline holds steady, unless it was just focused
    // there or the user tapped to focus a moment ago.
    LaunchedEffect(stableFrames >= 4) {
        if (stableFrames < 4 || capturing || vm.reviewing) return@LaunchedEffect
        val now = SystemClock.uptimeMillis()
        if (now - manualFocusAt < 5_000) return@LaunchedEffect
        if (pageMovedSinceFocus() || now - focusedAt > 6_000) focusOn(pageCenter(), auto = true)
    }

    BackHandler(enabled = vm.pages.isNotEmpty() && !vm.reviewing) { confirmDiscard = true }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            Canvas(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    // Tap to focus and meter exposure on that spot.
                    detectTapGestures { pos ->
                        manualFocusAt = SystemClock.uptimeMillis()
                        focusOn(pos, auto = false)
                    }
                }
            ) {
                ring?.let { r ->
                    val color = when (r.state) {
                        FocusRing.State.FOCUSED -> FocusGreen
                        FocusRing.State.FOCUSING -> Color.White
                        FocusRing.State.FAILED -> Color.White.copy(alpha = 0.5f)
                    }
                    val radius = (if (r.auto) 26.dp else 36.dp).toPx()
                    drawCircle(color, radius = radius, center = r.pos, style = Stroke(width = (if (r.state == FocusRing.State.FOCUSED) 3.dp else 2.dp).toPx()))
                    if (r.state == FocusRing.State.FOCUSED) drawCircle(FocusGreen, radius = 3.dp.toPx(), center = r.pos)
                }
                val q = shownQuad ?: return@Canvas
                // FIT_CENTER: the frame is letterboxed exactly like fitRect with no inset.
                val imgW = 1000
                val imgH = (1000 / frameAspect).toInt().coerceAtLeast(1)
                val r = fitRect(size.width, size.height, imgW, imgH, 0f)
                val pts = q.points().map { Offset(r.left + it.x * r.width, r.top + it.y * r.height) }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    pts.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
                val locked = stableFrames >= 4
                drawPath(path, accent.copy(alpha = if (locked) 0.30f else 0.15f))
                drawPath(path, if (locked) accent else Color.White, style = Stroke(width = 6f))
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Camera permission is needed to scan.", color = Color.White)
                Spacer(Modifier.size(12.dp))
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            }
        }

        // Top bar
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (vm.pages.isNotEmpty()) confirmDiscard = true else onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (camera?.cameraInfo?.hasFlashUnit() == true) {
                IconButton(onClick = { flash = Flash.entries[(flash.ordinal + 1) % Flash.entries.size] }) {
                    Icon(
                        when (flash) {
                            Flash.OFF -> Icons.Outlined.FlashOff
                            Flash.AUTO -> Icons.Outlined.FlashAuto
                            Flash.ON -> Icons.Outlined.FlashOn
                            Flash.TORCH -> Icons.Outlined.FlashlightOn
                        },
                        contentDescription = "Flash: ${flash.name.lowercase()}",
                        tint = if (flash == Flash.OFF) Color.White else accent,
                    )
                }
            }
        }

        // Bottom controls
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        ModeSwitch(batch = vm.batch, onChange = vm::setBatchMode)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (vm.pages.isEmpty()) "" else "${vm.pages.size} page${if (vm.pages.size == 1) "" else "s"}",
                color = Color.White, modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(76.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
                    .padding(6.dp).clip(CircleShape)
                    .background(if (capturing) Color.Gray else Color.White)
                    .clickable(enabled = hasPermission && !capturing) { takePicture() }
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (vm.pages.isNotEmpty()) Button(onClick = vm::finish) { Text("Done") }
            }
        }
        }
        if (vm.reviewing) ShotReviewPanel(vm)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp))
    }
    BusyDialog(vm.busy)

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard ${vm.pages.size} page(s)?") },
            text = { Text("Tap Keep to add them, or Discard to throw them away.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; vm.finish() }) { Text("Keep") } },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false; vm.discard(); onBack() }) { Text("Discard") }
            },
        )
    }
}

/** Single / Batch pill above the shutter. */
@Composable
private fun ModeSwitch(batch: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f)).padding(4.dp),
    ) {
        listOf(false to "Single", true to "Batch").forEach { (value, label) ->
            val on = value == batch
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (on) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onChange(value) }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            ) {
                Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Corner-wise interpolation between two outlines (t = 0 keeps [a], 1 gives [b]). */
private fun blend(a: Quad, b: Quad, t: Float): Quad {
    fun l(p: Pt, q: Pt) = Pt(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t)
    return Quad(l(a.tl, b.tl), l(a.tr, b.tr), l(a.br, b.br), l(a.bl, b.bl))
}
