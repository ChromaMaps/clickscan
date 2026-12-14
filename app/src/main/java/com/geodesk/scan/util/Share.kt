package com.geodesk.scan.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File

object Share {
    private fun uri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun files(context: Context, files: List<File>, mime: String) {
        if (files.isEmpty()) return
        val uris = files.map { uri(context, it) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = mime
        intent.clipData = ClipData.newUri(context.contentResolver, files[0].name, uris[0]).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, null))
    }

    const val ONEDRIVE_PACKAGE = "com.microsoft.skydrive"

    private fun sendIntent(context: Context, file: File, mime: String): Intent {
        val u = uri(context, file)
        return Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .also { it.clipData = ClipData.newUri(context.contentResolver, file.name, u) }
    }

    /**
     * Opens an email app with the file attached. Only email apps are offered (mailto selector).
     * Falls back to the normal share sheet if no app accepts it that way.
     */
    fun email(context: Context, file: File, mime: String, subject: String, body: String, to: String?) {
        val intent = sendIntent(context, file, mime)
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
        to?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.let {
            intent.putExtra(Intent.EXTRA_EMAIL, it.toTypedArray())
        }
        // Started directly (not via a chooser) so the mailto selector limits it to email apps.
        intent.selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            intent.selector = null
            context.startActivity(Intent.createChooser(intent, "Send"))
        }
    }

    fun isOneDriveInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(ONEDRIVE_PACKAGE, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * Hands the file to the OneDrive app's upload screen (pick folder, upload).
     * Returns false if OneDrive isn't installed, so the caller can fall back to the Save picker,
     * where OneDrive also appears when its app is signed in.
     */
    fun oneDrive(context: Context, file: File, mime: String): Boolean {
        if (!isOneDriveInstalled(context)) return false
        val intent = sendIntent(context, file, mime).setPackage(ONEDRIVE_PACKAGE)
        return try {
            context.startActivity(intent); true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    fun text(context: Context, text: String) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(intent, null))
    }

    fun copyFileToUri(context: Context, file: File, target: Uri) {
        val out = context.contentResolver.openOutputStream(target) ?: error("Can't write to destination")
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
    }

    fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    fun isPdf(context: Context, uri: Uri): Boolean =
        context.contentResolver.getType(uri) == "application/pdf" ||
            displayName(context, uri)?.endsWith(".pdf", ignoreCase = true) == true
}
