package com.geodesk.scan.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class FileStore(private val context: Context) {
    private val pagesDir: File get() = File(context.filesDir, "pages").apply { mkdirs() }
    val signaturesDir: File get() = File(context.filesDir, "signatures").apply { mkdirs() }
    val exportDir: File get() = File(context.cacheDir, "exports").apply { mkdirs() }
    private val captureDir: File get() = File(context.cacheDir, "captures").apply { mkdirs() }

    private fun unique() = "${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"

    /** Unique name every time so Coil never shows a stale cached thumbnail. */
    fun newPageFile(prefix: String): File = File(pagesDir, "${prefix}_${unique()}.jpg")

    fun saveJpeg(bitmap: Bitmap, file: File, quality: Int = 92): File {
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        return file
    }

    fun savePng(bitmap: Bitmap, file: File): File {
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    fun copy(src: File, prefix: String): File = newPageFile(prefix).also { src.copyTo(it, overwrite = true) }

    fun delete(path: String?) {
        if (path != null) runCatching { File(path).delete() }
    }

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /** Target file for the built-in camera. */
    fun newCaptureFile(): File = File(captureDir, "capture_${unique()}.jpg")

    fun clearCaptures() {
        captureDir.listFiles()?.forEach { it.delete() }
    }

    fun newSignatureFile(): File = File(signaturesDir, "sig_${unique()}.png")

    /**
     * Signatures placed on a page are COPIED here, so deleting a signature from the library
     * never breaks pages that already use it (they re-flatten on crop/rotate/edit).
     */
    private val sigRefDir: File get() = File(context.filesDir, "sigrefs").apply { mkdirs() }

    fun copySignatureForPage(src: File): File =
        File(sigRefDir, "ref_${unique()}.png").also { src.copyTo(it, overwrite = true) }

    /** Deletes per-page signature copies no annotation refers to any more. */
    fun pruneSignatureRefs(referenced: Set<String>) {
        // Only old files: a just-placed signature may not be saved into an annotation yet.
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        sigRefDir.listFiles()?.filter { it.path !in referenced && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    /** Temp copy of a shared file (some providers only give a non-seekable stream). */
    fun newTempFile(ext: String): File = File(captureDir, "in_${unique()}.$ext")

    fun listSignatures(): List<File> =
        signaturesDir.listFiles { f -> f.extension == "png" }?.sortedByDescending { it.lastModified() }.orEmpty()

    /**
     * Fresh folder for every export. A share that is still being read by another app is never
     * deleted by the next export. Old folders are pruned at app start.
     */
    fun newExportDir(sub: String): File = File(exportDir, "${sub}_${unique()}").apply { mkdirs() }

    fun pruneExports(maxAgeMs: Long = 6 * 60 * 60 * 1000L) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        exportDir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    }
}

fun safeFileName(name: String): String =
    name.trim().ifEmpty { "Scan" }.replace(Regex("[^A-Za-z0-9 ._()+-]"), "_").take(100)
