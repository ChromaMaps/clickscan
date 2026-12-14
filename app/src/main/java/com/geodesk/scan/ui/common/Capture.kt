package com.geodesk.scan.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

class CaptureActions(
    /** ML Kit scanner: live edge detection, auto-capture, crop, filters, multi-page. */
    val scan: () -> Unit,
    val gallery: () -> Unit,
    val importPdf: () -> Unit,
    /** Two captures (front, back) composed onto one A4 page. */
    val idCard: () -> Unit,
)

fun Context.findActivity(): Activity {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    error("No activity in context")
}

/**
 * The built-in camera (CameraX + live edge overlay) is a screen, not a launcher, so it is
 * navigated to directly and is not part of this class.
 */
@Composable
fun rememberCaptureActions(
    onScanned: (List<Uri>) -> Unit,
    onGallery: (List<Uri>) -> Unit,
    onPdf: ((Uri) -> Unit)?,
    onIdCard: (front: Uri, back: Uri, alreadyCropped: Boolean) -> Unit,
    onError: (String) -> Unit,
): CaptureActions {
    val context = LocalContext.current

    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val pages = GmsDocumentScanningResult.fromActivityResultIntent(res.data)?.pages.orEmpty()
            if (pages.isNotEmpty()) onScanned(pages.map { it.imageUri })
        }
    }

    val idScanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val pages = GmsDocumentScanningResult.fromActivityResultIntent(res.data)?.pages.orEmpty()
            if (pages.size == 2) onIdCard(pages[0].imageUri, pages[1].imageUri, true)
            else if (pages.isNotEmpty()) onError("ID card needs 2 captures: front, then back")
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) onGallery(uris)
    }

    val idGalleryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxItems = 2)) { uris ->
            if (uris.size == 2) onIdCard(uris[0], uris[1], false)
            else if (uris.isNotEmpty()) onError("Pick 2 images: front, then back")
        }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPdf?.invoke(uri)
    }

    fun startScanner(pageLimit: Int, onReady: (IntentSenderRequest) -> Unit, onFail: () -> Unit) {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(pageLimit)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(context.findActivity())
            .addOnSuccessListener { onReady(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { onFail() }
    }

    val imagesOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    return CaptureActions(
        scan = {
            startScanner(50, { scanLauncher.launch(it) }) {
                onError("Scanner unavailable on this phone. Use Camera instead.")
            }
        },
        gallery = { galleryLauncher.launch(imagesOnly) },
        importPdf = { pdfLauncher.launch(arrayOf("application/pdf")) },
        idCard = {
            // Without Play services, fall back to picking 2 photos.
            startScanner(2, { idScanLauncher.launch(it) }) { idGalleryLauncher.launch(imagesOnly) }
        },
    )
}
