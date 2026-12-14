package com.geodesk.scan

import android.app.Application
import android.util.Log
import com.geodesk.scan.data.AppDatabase
import com.geodesk.scan.data.AppSettings
import com.geodesk.scan.data.Backup
import com.geodesk.scan.data.FileStore
import com.geodesk.scan.data.ScanRepository
import com.geodesk.scan.imaging.BitmapIO
import com.geodesk.scan.imaging.Cv
import com.geodesk.scan.pdf.PdfExporter
import com.geodesk.scan.util.CrashLog
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class ScanApp : Application() {
    lateinit var repository: ScanRepository
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // The tiny relaunch process must not touch the database or files.
        if (RestartActivity.isRestartProcess(this)) return
        CrashLog.install(this)
        // Must run before Room opens the database.
        val restored = runCatching { Backup.applyPendingRestore(this) }
            .onFailure { Log.e("ScanApp", "restore", it) }.getOrDefault(false)

        Cv.initAsync()
        PDFBoxResourceLoader.init(applicationContext)
        PdfExporter.unicodeFont = { assets.open("fonts/DejaVuSans.ttf") }

        val settings = AppSettings(this)
        BitmapIO.maxSide = if (settings.highDetail) BitmapIO.HIGH_SIDE else BitmapIO.STANDARD_SIDE
        val store = FileStore(this)
        val db = AppDatabase.get(this)
        if (restored) {
            // One-off and quick; blocking keeps screens from reading old paths.
            runBlocking(Dispatchers.IO) {
                runCatching { Backup.rewritePathsIfNeeded(this@ScanApp, db) }.onFailure { Log.e("ScanApp", "rewrite", it) }
            }
        }
        repository = ScanRepository(this, db, store, settings)
        appScope.launch {
            runCatching { store.pruneExports() }
            runCatching { repository.purgeTrash() }.onFailure { Log.e("ScanApp", "purge", it) }
            runCatching { repository.pruneSignatureRefs() }.onFailure { Log.e("ScanApp", "sigrefs", it) }
            repository.backfillOcr()
        }
    }
}
