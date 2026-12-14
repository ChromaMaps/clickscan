package com.geodesk.scan.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.withTransaction
import com.geodesk.scan.imaging.Ann
import com.geodesk.scan.imaging.AnnotationRenderer
import com.geodesk.scan.imaging.Annotations
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.imaging.EdgeDetector
import com.geodesk.scan.imaging.IdCardComposer
import com.geodesk.scan.imaging.ImageProcessor
import com.geodesk.scan.imaging.Quad
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.ocr.OcrEngine
import com.geodesk.scan.pdf.ExportOptions
import com.geodesk.scan.pdf.ExportPage
import com.geodesk.scan.pdf.PdfExporter
import com.geodesk.scan.util.AutoName
import com.geodesk.scan.util.FileNameTemplate
import com.geodesk.scan.util.Share
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.max

class ScanRepository(
    val context: Context,
    private val db: AppDatabase,
    val files: FileStore,
    val settings: AppSettings,
) {
    private val dao = db.docDao()
    val backup = Backup(context, db)
    private fun now() = System.currentTimeMillis()

    // ---- Queries ---------------------------------------------------------------------------
    fun observeSummaries() = dao.observeSummaries()
    fun observeTrash() = dao.observeTrash()
    fun observeFolders() = dao.observeFolders()
    fun observeDocument(id: Long) = dao.observeDocument(id)
    fun observePages(docId: Long) = dao.observePages(docId)
    suspend fun getPage(id: Long) = dao.getPage(id)
    suspend fun getPages(docId: Long) = dao.getPages(docId)
    suspend fun getDocument(id: Long) = dao.getDocument(id)

    /** Next simple name: "Scan 1", "Scan 2", … (one higher than the highest existing number). */
    suspend fun defaultTitle(prefix: String = "Scan"): String {
        val pattern = Regex("^" + Regex.escape(prefix) + " (\\d{1,6})$")
        val highest = dao.titlesStartingWith(prefix)
            .mapNotNull { pattern.find(it.trim())?.groupValues?.get(1)?.toIntOrNull() }
            .maxOrNull() ?: 0
        return "$prefix ${highest + 1}"
    }

    // ---- Documents -------------------------------------------------------------------------
    suspend fun createDocument(title: String? = null, folderId: Long? = null): Long =
        dao.insertDocument(
            DocumentEntity(title = title?.trim()?.ifEmpty { null } ?: defaultTitle(), folderId = folderId)
        )

    suspend fun renameDocument(id: Long, title: String) {
        val doc = dao.getDocument(id) ?: return
        dao.updateDocument(doc.copy(title = title.trim().ifEmpty { doc.title }, updatedAt = now()))
    }

    suspend fun setTags(id: Long, raw: String) {
        val clean = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
        dao.setTags(id, clean, now())
    }

    suspend fun moveToFolder(ids: List<Long>, folderId: Long?) = dao.moveToFolder(ids, folderId, now())

    // ---- Folders ---------------------------------------------------------------------------
    suspend fun createFolder(name: String): Long = dao.insertFolder(FolderEntity(name = name.trim().ifEmpty { "Folder" }))

    suspend fun renameFolder(id: Long, name: String) {
        val f = dao.getFolder(id) ?: return
        dao.updateFolder(f.copy(name = name.trim().ifEmpty { f.name }))
    }

    /** Documents in the folder are kept and become unfiled. */
    suspend fun deleteFolder(id: Long) = db.withTransaction {
        dao.unfile(id)
        dao.deleteFolder(id)
    }

    // ---- Recently deleted ------------------------------------------------------------------
    suspend fun trashDocuments(ids: List<Long>) = dao.setDeleted(ids, now())
    suspend fun restoreDocuments(ids: List<Long>) = dao.setDeleted(ids, null)
    suspend fun emptyTrash() = deleteForever(dao.allTrashed())

    /** Called at app start: permanently removes documents deleted more than [days] ago. */
    suspend fun purgeTrash(days: Long = TRASH_DAYS) =
        deleteForever(dao.trashedBefore(now() - TimeUnit.DAYS.toMillis(days)))

    suspend fun deleteForever(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        db.withTransaction {
            for (id in ids) {
                dao.getPages(id).forEach { deleteFiles(it) }
                dao.deletePagesOf(id)
                dao.deleteDocument(id)
            }
        }
    }

    private fun deleteFiles(p: PageEntity) {
        files.delete(p.originalPath); files.delete(p.processedPath); files.delete(p.finalPath)
    }

    // ---- Adding pages ----------------------------------------------------------------------
    /** Pages from the ML Kit scanner: already cropped and cleaned, stored as-is. */
    suspend fun addScannedPages(docId: Long, uris: List<Uri>) = addImages(docId, uris, autoCrop = false)

    /** Raw camera/gallery/shared photos: auto-detect edges and apply the default photo filter. */
    suspend fun addPhotoPages(docId: Long, uris: List<Uri>) = addImages(docId, uris, autoCrop = true)

    /** A camera shot already cropped and enhanced in the review step. */
    data class EditedShot(val path: String, val quad: Quad?, val filter: ScanFilter, val rotation: Int)

    /**
     * Pages rendered at once when saving. Each full-resolution page needs ~100-150 MB at peak,
     * so phones with a small app heap do one at a time.
     */
    private val saveParallelism: Int by lazy {
        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        if (am.largeMemoryClass >= 384) 2 else 1
    }

    suspend fun addEditedShots(docId: Long, shots: List<EditedShot>): List<Long> = withContext(Dispatchers.IO) {
        // Decode/warp/filter/encode two pages at a time (each needs ~100 MB at peak), then
        // insert in the original order.
        val rendered = shots.parallelMap(saveParallelism) { shot ->
            val bitmap = BitmapIO.decodeUri(context, Uri.fromFile(File(shot.path)), BitmapIO.maxSide)
                ?: return@parallelMap null
            val original = files.saveJpeg(bitmap, files.newPageFile("orig"))
            val quad = shot.quad?.takeUnless { it.isFull() || !it.isConvex() }
            val rotation = norm(shot.rotation)
            val processed = ImageProcessor.renderBitmap(bitmap, quad, shot.filter, rotation)
            val processedFile = files.saveJpeg(processed, files.newPageFile("proc"))
            processed.recycle(); bitmap.recycle()
            PageEntity(
                documentId = docId, position = 0,
                originalPath = original.path, processedPath = processedFile.path,
                corners = quad?.encode(), filter = shot.filter.name, rotation = rotation,
                source = PageSource.PHOTO,
            )
        }.filterNotNull()
        if (rendered.isEmpty()) error("Couldn't read the captured image(s)")
        val ids = db.withTransaction {
            var position = dao.maxPosition(docId) + 1
            rendered.map { dao.insertPage(it.copy(position = position++)) }
        }
        dao.touch(docId, now())
        autoNameIfNeeded(docId)
        prefetchOcr(docId)
        ids
    }

    private suspend fun addImages(docId: Long, uris: List<Uri>, autoCrop: Boolean): List<Long> =
        withContext(Dispatchers.IO) {
            val photoFilter = settings.photoFilter
            val rendered = uris.parallelMap(saveParallelism) { uri ->
                val bitmap = BitmapIO.decodeUri(context, uri, BitmapIO.maxSide) ?: return@parallelMap null
                val original = files.saveJpeg(bitmap, files.newPageFile("orig"))
                val quad = if (autoCrop) EdgeDetector.detect(bitmap) else null
                val filter = if (autoCrop) photoFilter else ScanFilter.ORIGINAL
                val source = if (autoCrop) PageSource.PHOTO else PageSource.SCAN
                val processed = ImageProcessor.renderBitmap(bitmap, quad, filter, 0)
                val processedFile = files.saveJpeg(processed, files.newPageFile("proc"))
                processed.recycle(); bitmap.recycle()
                PageEntity(
                    documentId = docId, position = 0,
                    originalPath = original.path, processedPath = processedFile.path,
                    corners = quad?.encode(), filter = filter.name, source = source,
                )
            }.filterNotNull()
            if (rendered.isEmpty()) error("Couldn't read the selected image(s)")
            val ids = db.withTransaction {
                var position = dao.maxPosition(docId) + 1
                rendered.map { dao.insertPage(it.copy(position = position++)) }
            }
            dao.touch(docId, now())
            autoNameIfNeeded(docId)
            prefetchOcr(docId)
            ids
        }

    /**
     * Front + back of an ID card on one true-size A4 page.
     * [autoCrop] = true for raw photos (gallery); false for ML Kit scans (already cropped).
     */
    suspend fun addIdCard(docId: Long, front: Uri, back: Uri, autoCrop: Boolean): Long = withContext(Dispatchers.IO) {
        fun load(uri: Uri): Bitmap {
            val b = BitmapIO.decodeUri(context, uri, 2000) ?: error("Couldn't read the card image")
            if (!autoCrop) return b
            val q = EdgeDetector.detect(b) ?: return b
            val warped = ImageProcessor.warp(b, q)
            b.recycle()
            return warped
        }
        val f = load(front)
        val b = load(back)
        val page = IdCardComposer.compose(f, b)
        f.recycle(); b.recycle()
        val orig = files.saveJpeg(page, files.newPageFile("orig"))
        page.recycle()
        val proc = files.copy(orig, "proc")
        val id = dao.insertPage(
            PageEntity(documentId = docId, position = dao.maxPosition(docId) + 1,
                originalPath = orig.path, processedPath = proc.path, source = PageSource.ID_CARD)
        )
        dao.touch(docId, now())
        id
    }

    /** Rasterizes each PDF page into an editable page (so it can be cropped/filtered/annotated). */
    suspend fun importPdf(uri: Uri, folderId: Long? = null): Long = withContext(Dispatchers.IO) {
        val title = Share.displayName(context, uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF")
            ?: defaultTitle("Import")
        val docId = createDocument(title, folderId)
        var tempPdf: File? = null
        try {
            // Always work on a local copy: Outlook/Gmail/Teams often hand over a pipe, which
            // PdfRenderer can't seek. Deleted in finally.
            val temp = files.newTempFile("pdf")
            tempPdf = temp
            (context.contentResolver.openInputStream(uri) ?: error("Can't open PDF")).use { input ->
                temp.outputStream().use { input.copyTo(it) }
            }
            val pfd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(pfd)
            } catch (e: SecurityException) {
                pfd.close()
                throw IllegalStateException("This PDF is password protected. Unlock it in PDF Tools first.")
            } catch (e: java.io.IOException) {
                pfd.close()
                throw IllegalStateException("This file isn't a readable PDF.")
            }
            try {
                for (i in 0 until renderer.pageCount) {
                    val page = renderer.openPage(i)
                    try {
                        val scale = (2200f / max(page.width, page.height)).coerceAtMost(4f)
                        val bmp = Bitmap.createBitmap(
                            (page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888,
                        )
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val orig = files.saveJpeg(bmp, files.newPageFile("orig"))
                        val proc = files.copy(orig, "proc")
                        bmp.recycle()
                        dao.insertPage(
                            PageEntity(documentId = docId, position = i, originalPath = orig.path,
                                processedPath = proc.path, source = PageSource.PDF)
                        )
                    } finally {
                        page.close()
                    }
                }
            } finally {
                renderer.close(); pfd.close()
            }
            docId
        } catch (e: Throwable) {
            withContext(kotlinx.coroutines.NonCancellable) { deleteForever(listOf(docId)) }
            throw e
        } finally {
            tempPdf?.delete()
        }
    }

    // ---- Page edits ------------------------------------------------------------------------
    /**
     * Re-renders the page from its original. Annotations are kept: moved with the paper if the
     * crop changed, turned with the page if the rotation changed, and re-flattened.
     */
    suspend fun updatePageEdits(pageId: Long, quad: Quad?, filter: ScanFilter, rotation: Int) =
        withContext(Dispatchers.IO) {
            val page = dao.getPage(pageId) ?: return@withContext
            // Originals were already capped when added; HIGH_SIDE keeps high-detail pages sharp.
            val src = BitmapIO.decodeFile(page.originalPath, BitmapIO.HIGH_SIDE) ?: error("Original image missing")
            val usedQuad = quad?.takeUnless { it.isFull() }
            val out = ImageProcessor.renderBitmap(src, usedQuad, filter, rotation)
            val file = files.saveJpeg(out, files.newPageFile("proc"))
            src.recycle(); out.recycle()

            val delta = norm(rotation) - page.rotation
            val oldQuad = Quad.decode(page.corners)?.takeUnless { it.isFull() } ?: Quad.FULL
            val newQuad = usedQuad ?: Quad.FULL
            val anns = Annotations.decode(page.annotations).let {
                when {
                    it.isEmpty() -> it
                    // Crop changed: keep each mark on the same spot of the paper.
                    !oldQuad.near(newQuad, 0.002f) && oldQuad.isConvex() && newQuad.isConvex() -> runCatching {
                        Annotations.followCrop(
                            it, oldQuad, newQuad, page.rotation, norm(rotation),
                            oldPageAspect = BitmapIO.aspect(page.processedPath),
                            originalAspect = BitmapIO.aspect(page.originalPath),
                        )
                    }.getOrElse { _ -> if (delta != 0) Annotations.rotate(it, delta, BitmapIO.aspect(page.processedPath)) else it }
                    delta != 0 -> Annotations.rotate(it, delta, BitmapIO.aspect(page.processedPath))
                    else -> it
                }
            }
            val finalPath = flatten(file.path, anns)
            files.delete(page.processedPath); files.delete(page.finalPath)
            dao.updatePage(
                page.copy(
                    processedPath = file.path, corners = usedQuad?.encode(), filter = filter.name,
                    rotation = norm(rotation), annotations = Annotations.encode(anns), finalPath = finalPath,
                    ocrText = null, ocrLines = null,
                )
            )
            dao.touch(page.documentId, now())
            prefetchOcr(page.documentId)
        }

    /** Fast rotate: rotates the processed image directly instead of re-rendering. */
    suspend fun rotatePages(ids: Collection<Long>, delta: Int) = withContext(Dispatchers.IO) {
        var docId: Long? = null
        for (id in ids) {
            val page = dao.getPage(id) ?: continue
            val bmp = BitmapIO.decodeFile(page.processedPath, BitmapIO.HIGH_SIDE) ?: continue
            val aspect = bmp.width.toFloat() / bmp.height
            val rotated = BitmapIO.rotate(bmp, delta)
            val file = files.saveJpeg(rotated, files.newPageFile("proc"))
            if (rotated !== bmp) rotated.recycle()
            bmp.recycle()
            val anns = Annotations.rotate(Annotations.decode(page.annotations), delta, aspect)
            val finalPath = flatten(file.path, anns)
            files.delete(page.processedPath); files.delete(page.finalPath)
            dao.updatePage(
                page.copy(
                    processedPath = file.path, rotation = norm(page.rotation + delta),
                    annotations = Annotations.encode(anns), finalPath = finalPath, ocrText = null, ocrLines = null,
                )
            )
            docId = page.documentId
        }
        docId?.let { dao.touch(it, now()) }
    }

    /** Batch: same filter on many pages, keeping each page's crop and rotation. */
    suspend fun applyFilter(ids: Collection<Long>, filter: ScanFilter, onProgress: (Int, Int) -> Unit) {
        ids.forEachIndexed { i, id ->
            onProgress(i + 1, ids.size)
            val p = dao.getPage(id) ?: return@forEachIndexed
            updatePageEdits(id, Quad.decode(p.corners), filter, p.rotation)
        }
    }

    data class AutoCropResult(val cropped: Int, val skippedPreCropped: Int, val noEdges: Int)

    /**
     * Batch: re-run edge detection on raw photos. Scanner, PDF and ID-card pages are skipped,
     * because they are already cropped and detection would latch onto tables/boxes inside them.
     */
    suspend fun autoCrop(ids: Collection<Long>, onProgress: (Int, Int) -> Unit): AutoCropResult {
        var changed = 0
        var skipped = 0
        var none = 0
        ids.forEachIndexed { i, id ->
            onProgress(i + 1, ids.size)
            val p = dao.getPage(id) ?: return@forEachIndexed
            if (p.source != PageSource.PHOTO) {
                skipped++
                return@forEachIndexed
            }
            val q = withContext(Dispatchers.IO) {
                BitmapIO.decodeFile(p.originalPath, 1600)?.let { b -> EdgeDetector.detect(b).also { b.recycle() } }
            }
            if (q == null) {
                none++
                return@forEachIndexed
            }
            updatePageEdits(id, q, ScanFilter.from(p.filter), p.rotation)
            changed++
        }
        return AutoCropResult(changed, skipped, none)
    }

    // ---- Long image ------------------------------------------------------------------------
    /** All pages stacked into one tall JPEG (e.g. to text a receipt). */
    suspend fun exportLongImage(docId: Long): File = withContext(Dispatchers.IO) {
        val paths = dao.getPages(docId).map { it.outputPath }
        require(paths.isNotEmpty()) { "No pages" }
        // Common width; shrink further if the stack would be too tall to hold in memory.
        val sizes = paths.map { p ->
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(p, o)
            o.outWidth.coerceAtLeast(1) to o.outHeight.coerceAtLeast(1)
        }
        val gap = 16
        var width = 1240
        fun totalHeight(w: Int) = sizes.sumOf { (pw, ph) -> (ph.toLong() * w / pw).toInt() } + gap * (paths.size - 1)
        val maxHeight = 30_000
        if (totalHeight(width) > maxHeight) width = (width.toLong() * maxHeight / totalHeight(width)).toInt().coerceAtLeast(300)
        val height = totalHeight(width)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.rgb(230, 230, 230))
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        var y = 0
        for ((i, p) in paths.withIndex()) {
            val h = (sizes[i].second.toLong() * width / sizes[i].first).toInt()
            BitmapIO.decodeFile(p, maxOf(width, h))?.let { bmp ->
                canvas.drawBitmap(bmp, null, RectF(0f, y.toFloat(), width.toFloat(), (y + h).toFloat()), paint)
                bmp.recycle()
            }
            y += h + gap
        }
        val file = File(files.newExportDir("long"), safeFileName(suggestedFileName(docId)) + "_long.jpg")
        files.saveJpeg(out, file, 88)
        out.recycle()
        file
    }

    // ---- Annotations -----------------------------------------------------------------------
    suspend fun saveAnnotations(pageId: Long, anns: List<Ann>) = withContext(Dispatchers.IO) {
        val page = dao.getPage(pageId) ?: return@withContext
        val finalPath = flatten(page.processedPath, anns)
        files.delete(page.finalPath)
        dao.updatePage(
            page.copy(annotations = Annotations.encode(anns), finalPath = finalPath, ocrText = null, ocrLines = null)
        )
        dao.touch(page.documentId, now())
        prefetchOcr(page.documentId)
    }

    /** processed + annotations -> new JPEG. Returns null when there is nothing to draw. */
    private fun flatten(processedPath: String, anns: List<Ann>): String? {
        if (anns.isEmpty()) return null
        val base = BitmapIO.decodeFile(processedPath, BitmapIO.HIGH_SIDE) ?: return null
        val canvasBmp = if (base.isMutable) base else base.copy(Bitmap.Config.ARGB_8888, true).also { base.recycle() }
        AnnotationRenderer.draw(
            Canvas(canvasBmp), anns, RectF(0f, 0f, canvasBmp.width.toFloat(), canvasBmp.height.toFloat())
        )
        val file = files.saveJpeg(canvasBmp, files.newPageFile("final"))
        canvasBmp.recycle()
        return file.path
    }

    // ---- Signatures ------------------------------------------------------------------------
    fun listSignatures(): List<File> = files.listSignatures()

    suspend fun saveSignature(bitmap: Bitmap): File = withContext(Dispatchers.IO) {
        files.savePng(bitmap, files.newSignatureFile())
    }

    /** Library signatures can be deleted freely: pages use their own copies (see FileStore). */
    fun deleteSignature(file: File) {
        file.delete()
    }

    suspend fun copySignatureForPage(file: File): File = withContext(Dispatchers.IO) {
        files.copySignatureForPage(file)
    }

    /** App start: remove per-page signature copies no longer referenced by any page. */
    suspend fun pruneSignatureRefs() = withContext(Dispatchers.IO) {
        val referenced = dao.allAnnotations()
            .flatMap { Annotations.decode(it) }
            .filterIsInstance<Ann.Picture>()
            .map { it.path }
            .toSet()
        files.pruneSignatureRefs(referenced)
    }

    // ---- Page order / delete ---------------------------------------------------------------
    suspend fun deletePages(docId: Long, ids: Collection<Long>) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.getPages(docId).filter { it.id in ids }.forEach { deleteFiles(it); dao.deletePage(it.id) }
            renumber(docId)
            dao.touch(docId, now())
        }
    }

    /** Saves a full new page order (from drag-to-reorder). Unknown ids are ignored. */
    suspend fun reorderPages(docId: Long, orderedIds: List<Long>) = db.withTransaction {
        val pages = dao.getPages(docId).associateBy { it.id }
        val ordered = orderedIds.mapNotNull { pages[it] } + pages.values.filter { it.id !in orderedIds }
        val changed = ordered.mapIndexedNotNull { i, p -> if (p.position != i) p.copy(position = i) else null }
        if (changed.isNotEmpty()) {
            dao.updatePages(changed)
            dao.touch(docId, now())
        }
    }

    private suspend fun renumber(docId: Long) {
        val pages = dao.getPages(docId)
        val changed = pages.mapIndexedNotNull { i, p -> if (p.position != i) p.copy(position = i) else null }
        if (changed.isNotEmpty()) dao.updatePages(changed)
    }

    // ---- Merge / split / extract -----------------------------------------------------------
    private suspend fun copyPagesInto(targetDocId: Long, pages: List<PageEntity>) {
        var pos = dao.maxPosition(targetDocId) + 1
        for (p in pages) {
            val orig = files.copy(File(p.originalPath), "orig")
            val proc = files.copy(File(p.processedPath), "proc")
            val fin = p.finalPath?.let { files.copy(File(it), "final") }
            dao.insertPage(
                p.copy(id = 0, documentId = targetDocId, position = pos++,
                    originalPath = orig.path, processedPath = proc.path, finalPath = fin?.path)
            )
        }
    }

    suspend fun mergeDocuments(ids: List<Long>, title: String, deleteSources: Boolean, folderId: Long?): Long =
        withContext(Dispatchers.IO) {
            val newId = createDocument(title, folderId)
            for (id in ids) copyPagesInto(newId, dao.getPages(id))
            if (deleteSources) trashDocuments(ids)
            newId
        }

    suspend fun splitDocument(docId: Long, ranges: List<IntRange>): List<Long> = withContext(Dispatchers.IO) {
        val doc = dao.getDocument(docId) ?: error("Document not found")
        val pages = dao.getPages(docId)
        ranges.map { r ->
            val label = if (r.first == r.last) "p${r.first}" else "p${r.first}-${r.last}"
            val id = createDocument("${doc.title} ($label)", doc.folderId)
            copyPagesInto(id, pages.subList(r.first - 1, r.last))
            id
        }
    }

    suspend fun extractPages(docId: Long, pageIds: Set<Long>, title: String, removeFromSource: Boolean): Long =
        withContext(Dispatchers.IO) {
            val doc = dao.getDocument(docId)
            val selected = dao.getPages(docId).filter { it.id in pageIds }
            require(selected.isNotEmpty()) { "No pages selected" }
            val id = createDocument(title, doc?.folderId)
            copyPagesInto(id, selected)
            if (removeFromSource) deletePages(docId, pageIds)
            id
        }

    // ---- Export ----------------------------------------------------------------------------
    /** File name from the user's template, e.g. "{Site}_{KP}_{date}". */
    suspend fun suggestedFileName(docId: Long): String {
        val doc = dao.getDocument(docId) ?: return "Scan"
        val folder = doc.folderId?.let { dao.getFolder(it)?.name }
        return FileNameTemplate.apply(settings.nameTemplate, doc.title, folder, doc.tagList(), dao.getPages(docId).size)
    }

    suspend fun exportPdf(
        docId: Long, opts: ExportOptions, pageIds: Set<Long>? = null, onProgress: (String) -> Unit = {},
    ): ExportResult {
        val pages = dao.getPages(docId).filter { pageIds == null || it.id in pageIds }
        val exportPages = pages.mapIndexed { i, p ->
            val lines = if (opts.searchable) {
                onProgress("Reading text ${i + 1} of ${pages.size}…")
                // One unreadable page shouldn't sink the whole export; it just isn't searchable.
                try {
                    ocrLock.withLock { ensureOcr(dao.getPage(p.id) ?: p).second }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ClickScan", "OCR failed on page ${p.id}", e)
                    null
                }
            } else null
            ExportPage(p.outputPath, lines)
        }
        onProgress("Creating PDF…")
        return withContext(Dispatchers.IO) {
            val out = File(files.newExportDir("pdf"), safeFileName(opts.fileName) + ".pdf")
            val used = PdfExporter.exportWithinLimit(exportPages, out, opts) { onProgress("Shrinking to fit (step $it)…") }
            ExportResult(
                file = out,
                shrunkTo = used.takeIf { it < opts.quality.maxSide },
                overLimit = opts.maxBytes?.let { out.length() > it } ?: false,
            )
        }
    }

    /** [shrunkTo] = image long side used when the size limit forced smaller images. */
    data class ExportResult(val file: File, val shrunkTo: Int?, val overLimit: Boolean)

    suspend fun exportImages(docId: Long, pageIds: Set<Long>? = null): List<File> = withContext(Dispatchers.IO) {
        val base = safeFileName(suggestedFileName(docId))
        val dir = files.newExportDir("images")
        dao.getPages(docId).filter { pageIds == null || it.id in pageIds }.mapIndexed { i, p ->
            File(dir, "${base}_${"%02d".format(i + 1)}.jpg").also { File(p.outputPath).copyTo(it, true) }
        }
    }

    // ---- Search ----------------------------------------------------------------------------
    /**
     * Documents whose page text contains [query] (case-insensitive), each with a short
     * snippet around the first hit.
     */
    suspend fun searchText(query: String): Map<Long, String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyMap()
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val out = LinkedHashMap<Long, String>()
        for (m in dao.textMatches("%$escaped%")) {
            if (m.documentId in out) continue
            val text = m.ocrText ?: continue
            val at = text.indexOf(q, ignoreCase = true).takeIf { it >= 0 } ?: continue
            val start = (at - 30).coerceAtLeast(0)
            val end = (at + q.length + 40).coerceAtMost(text.length)
            val snippet = text.substring(start, end).replace(Regex("\\s+"), " ").trim()
            out[m.documentId] = (if (start > 0) "…" else "") + snippet + (if (end < text.length) "…" else "")
        }
        out
    }

    /** App start: read text of older scans in the background so search finds them too. */
    fun backfillOcr() {
        background.launch {
            delay(10_000)
            for (docId in dao.documentsMissingOcr()) {
                // Re-query after each pause, so pages skipped while the camera was open are
                // picked up again rather than waiting for the next app start.
                while (true) {
                    waitIfPaused()
                    val pending = dao.pagesWithoutOcr(docId)
                    if (pending.isEmpty()) break
                    val stopped = ocrLock.withLock {
                        for (p in pending) {
                            if (pauseBackground.value) return@withLock false
                            try {
                                dao.getPage(p.id)?.let { ensureOcr(it) }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.util.Log.w("ClickScan", "Backfill OCR stopped", e)
                                return@withLock true // model unavailable etc.; try next start
                            }
                        }
                        false
                    }
                    if (stopped) return@launch
                    if (!pauseBackground.value) break
                }
            }
        }
    }

    // ---- OCR -------------------------------------------------------------------------------
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * True while the camera is open: background text reading waits, so live edge detection,
     * focus and the crop/enhance previews get the whole CPU.
     */
    val pauseBackground = MutableStateFlow(false)
    private suspend fun waitIfPaused() { pauseBackground.first { !it } }
    private val ocrLock = Mutex()

    /**
     * Automatic names: once the first page's text is read, renames a document that still has
     * its made-up name ("Scan 3") to e.g. "Shell 2026-11-14". Never touches a name you typed.
     */
    fun autoNameIfNeeded(docId: Long) {
        if (!settings.autoName) return
        background.launch {
            val doc = dao.getDocument(docId) ?: return@launch
            if (!AutoName.isDefault(doc.title)) return@launch
            val text = ocrLock.withLock {
                val first = dao.getPages(docId).firstOrNull() ?: return@withLock null
                try {
                    ensureOcr(dao.getPage(first.id) ?: first).first
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ClickScan", "Auto name: OCR failed", e)
                    null
                }
            } ?: return@launch
            val name = AutoName.suggest(text) ?: return@launch
            // Re-check: the user may have renamed it while text was being read.
            val current = dao.getDocument(docId) ?: return@launch
            if (AutoName.isDefault(current.title)) dao.updateDocument(current.copy(title = name, updatedAt = now()))
        }
    }

    /**
     * Reads text of new or changed pages in the background, one page at a time, so search,
     * automatic names and searchable export have it ready.
     */
    fun prefetchOcr(docId: Long) {
        // Always on: library search and automatic names need the text too.
        background.launch {
            delay(1_500) // let the screen settle first
            ocrLock.withLock {
                for (p in dao.pagesWithoutOcr(docId)) {
                    waitIfPaused()
                    try {
                        dao.getPage(p.id)?.let { ensureOcr(it) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Model still downloading, unreadable image, … export will retry.
                        android.util.Log.w("ClickScan", "Background OCR skipped page ${p.id}", e)
                        return@withLock
                    }
                }
            }
        }
    }

    /** OCR of the page's output image, cached in the DB until the page changes. */
    private suspend fun ensureOcr(p: PageEntity): Pair<String, List<com.geodesk.scan.ocr.OcrLine>> {
        val cachedLines = OcrEngine.decodeLines(p.ocrLines)
        if (p.ocrText != null && cachedLines != null) return p.ocrText to cachedLines
        val bmp = withContext(Dispatchers.IO) { BitmapIO.decodeFile(p.outputPath, 2400) } ?: return "" to emptyList()
        val result = try {
            OcrEngine.recognize(bmp)
        } finally {
            bmp.recycle()
        }
        dao.setOcr(p.id, p.outputPath, result.text, OcrEngine.encodeLines(result.lines))
        return result.text to result.lines
    }

    suspend fun runOcr(docId: Long, onProgress: (Int, Int) -> Unit = { _, _ -> }): String {
        val pages = dao.getPages(docId)
        val sb = StringBuilder()
        pages.forEachIndexed { i, p ->
            onProgress(i + 1, pages.size)
            val text = ensureOcr(p).first
            if (pages.size > 1) sb.append("--- Page ${i + 1} ---\n")
            sb.append(text.trim()).append("\n\n")
        }
        return sb.toString().trim()
    }

    private fun norm(r: Int) = ((r % 360) + 360) % 360

    companion object {
        const val TRASH_DAYS = 30L
    }
}

/** Maps with at most [parallelism] items in flight; results keep the input order. */
private suspend fun <T, R> List<T>.parallelMap(parallelism: Int, block: suspend (T) -> R): List<R> = coroutineScope {
    val gate = Semaphore(parallelism)
    map { item -> async { gate.withPermit { block(item) } } }.awaitAll()
}
