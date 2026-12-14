package com.geodesk.scan.data

import android.content.Context
import android.net.Uri
import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Whole-library backup as one zip: database, page images, signatures and settings.
 *
 * Restore REPLACES the library. It is done in two steps because the database is open while
 * the app runs: [stageRestore] validates and unpacks into a staging folder, the app restarts,
 * and [applyPendingRestore] swaps the files in at the very start of the next launch, before
 * Room opens the database. Stored file paths are then rewritten if the app's data folder
 * changed (for example on a new phone or another Android user).
 */
class Backup(private val context: Context, private val db: AppDatabase) {

    data class Info(val documents: Int, val pages: Int, val createdAt: Long, val appVersion: String)

    /** Builds the backup zip in the export cache and returns it. */
    suspend fun create(onProgress: (String) -> Unit = {}): File = withContext(Dispatchers.IO) {
        // Fold the write-ahead log into scans.db so one file holds everything.
        db.openHelper.writableDatabase.query(SimpleSQLiteQuery("PRAGMA wal_checkpoint(TRUNCATE)")).use { it.moveToFirst() }
        val docs = db.query(SimpleSQLiteQuery("SELECT COUNT(*) FROM documents WHERE deletedAt IS NULL"), null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val pages = db.query(SimpleSQLiteQuery("SELECT COUNT(*) FROM pages"), null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        val dir = File(context.cacheDir, "exports/backup_${System.currentTimeMillis()}").apply { mkdirs() }
        val out = File(dir, "ClickScan_backup_$stamp.zip")
        val manifest = JSONObject()
            .put("format", FORMAT)
            .put("schema", AppDatabase.VERSION)
            .put("app", appVersion())
            .put("createdAt", System.currentTimeMillis())
            .put("filesDir", context.filesDir.absolutePath)
            .put("documents", docs)
            .put("pages", pages)

        // Hold the write lock while copying: no other write (e.g. background OCR) can commit or
        // checkpoint mid-copy, so the database file and its WAL are copied as one consistent state.
        val w = db.openHelper.writableDatabase
        var locked = true
        w.beginTransaction()
        try {
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, file: File, compress: Boolean) {
                // A page file removed by an edit since it was listed is skipped, not fatal.
                val input = try { file.inputStream() } catch (e: java.io.FileNotFoundException) { return }
                zip.setLevel(if (compress) Deflater.BEST_SPEED else Deflater.NO_COMPRESSION)
                zip.putNextEntry(ZipEntry(name).apply { time = file.lastModified() })
                input.use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
            val dbFile = context.getDatabasePath(AppDatabase.FILE_NAME)
            put("db/${AppDatabase.FILE_NAME}", dbFile, compress = true)
            File(dbFile.path + "-wal").takeIf { it.exists() && it.length() > 0 }?.let {
                put("db/${AppDatabase.FILE_NAME}-wal", it, compress = true)
            }
            // Database captured; images never change in place, so release the lock now.
            w.endTransaction()
            locked = false
            prefsFile(context).takeIf { it.exists() }?.let { put("prefs/settings.xml", it, compress = true) }
            val all = DATA_DIRS.flatMap { d -> File(context.filesDir, d).listFiles()?.filter { it.isFile }.orEmpty().map { d to it } }
            all.forEachIndexed { i, (d, f) ->
                if (i % 20 == 0) onProgress("Backing up ${i + 1} of ${all.size} files…")
                put("files/$d/${f.name}", f, compress = false)
            }
        }
        } finally {
            if (locked) w.endTransaction()
        }
        out
    }

    /**
     * Checks the zip and unpacks it into the staging folder. Nothing in the live library is
     * touched until the app restarts.
     */
    suspend fun stageRestore(uri: Uri): Info = withContext(Dispatchers.IO) {
        val staging = stagingDir(context)
        staging.deleteRecursively()
        staging.mkdirs()
        val temp = File(context.cacheDir, "restore_${System.currentTimeMillis()}.zip")
        try {
            (context.contentResolver.openInputStream(uri) ?: error("Can't open the backup file")).use { input ->
                temp.outputStream().use { input.copyTo(it) }
            }
            val zip = try {
                ZipFile(temp)
            } catch (e: Exception) {
                error("This isn't a ClickScan backup (not a zip file).")
            }
            zip.use {
                val manifestEntry = it.getEntry(MANIFEST) ?: error("This isn't a ClickScan backup (no manifest).")
                val manifest = JSONObject(it.getInputStream(manifestEntry).bufferedReader().readText())
                if (manifest.optInt("format") != FORMAT) error("Unsupported backup format.")
                val schema = manifest.optInt("schema")
                if (schema > AppDatabase.VERSION) error("This backup is from a newer app version. Update ClickScan first.")
                if (it.getEntry("db/${AppDatabase.FILE_NAME}") == null) error("The backup has no database.")

                for (entry in it.entries()) {
                    if (entry.isDirectory) continue
                    val target = safeTarget(staging, entry.name) ?: continue
                    target.parentFile?.mkdirs()
                    it.getInputStream(entry).use { input -> target.outputStream().use { o -> input.copyTo(o) } }
                }
                // Marker last: a half-unpacked staging folder is never applied.
                File(staging, READY).writeText("ok")
                Info(
                    documents = manifest.optInt("documents"),
                    pages = manifest.optInt("pages"),
                    createdAt = manifest.optLong("createdAt"),
                    appVersion = manifest.optString("app"),
                )
            }
        } catch (e: Throwable) {
            staging.deleteRecursively()
            throw e
        } finally {
            temp.delete()
        }
    }

    private fun appVersion(): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"

    companion object {
        private const val FORMAT = 1
        private const val MANIFEST = "manifest.json"
        private const val READY = "READY"
        private val DATA_DIRS = listOf("pages", "signatures", "sigrefs")
        private const val PREF_REWRITE = "restore_rewrite_from"

        private fun stagingDir(context: Context) = File(context.filesDir, "restore_staging")
        private fun prefsFile(context: Context) = File(context.applicationInfo.dataDir, "shared_prefs/settings.xml")

        /** Only known folders, no path tricks ("../"). */
        private fun safeTarget(root: File, name: String): File? {
            val ok = name == MANIFEST || name == "db/${AppDatabase.FILE_NAME}" || name == "db/${AppDatabase.FILE_NAME}-wal" ||
                name == "prefs/settings.xml" ||
                DATA_DIRS.any { d -> name.startsWith("files/$d/") && name.count { it == '/' } == 2 }
            if (!ok || name.contains("..") || name.contains('\\')) return null
            val f = File(root, name)
            return f.takeIf { it.canonicalPath.startsWith(root.canonicalPath + File.separator) }
        }

        /**
         * Call at app start BEFORE the database is opened. Returns true if a restore was applied.
         */
        fun applyPendingRestore(context: Context): Boolean {
            val staging = stagingDir(context)
            if (!File(staging, READY).exists()) {
                if (staging.exists()) staging.deleteRecursively()
                return false
            }
            val manifest = runCatching { JSONObject(File(staging, MANIFEST).readText()) }.getOrNull()
            // Database
            val dbFile = context.getDatabasePath(AppDatabase.FILE_NAME)
            dbFile.parentFile?.mkdirs()
            listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm"), File(dbFile.path + "-journal"))
                .forEach { it.delete() }
            File(staging, "db/${AppDatabase.FILE_NAME}").copyTo(dbFile, overwrite = true)
            // Changes committed after the last checkpoint; SQLite replays them on open.
            File(staging, "db/${AppDatabase.FILE_NAME}-wal").takeIf { it.exists() }
                ?.copyTo(File(dbFile.path + "-wal"), overwrite = true)
            // Images and signatures
            for (d in DATA_DIRS) {
                val live = File(context.filesDir, d)
                live.deleteRecursively()
                val staged = File(staging, "files/$d")
                if (staged.exists() && !staged.renameTo(live)) staged.copyRecursively(live, overwrite = true)
            }
            // Settings
            File(staging, "prefs/settings.xml").takeIf { it.exists() }?.let {
                val target = prefsFile(context)
                target.parentFile?.mkdirs()
                it.copyTo(target, overwrite = true)
            }
            // Path rewrite happens after Room opens the database (see rewritePathsIfNeeded).
            val from = manifest?.optString("filesDir").orEmpty()
            // commit(), not apply(): must be on disk before the staging folder is deleted.
            context.getSharedPreferences("restore", Context.MODE_PRIVATE).edit()
                .putString(PREF_REWRITE, from).commit()
            staging.deleteRecursively()
            return true
        }

        /** After a restore: point stored paths at this phone's data folder. Run off the main thread. */
        fun rewritePathsIfNeeded(context: Context, db: AppDatabase) {
            val prefs = context.getSharedPreferences("restore", Context.MODE_PRIVATE)
            val from = prefs.getString(PREF_REWRITE, null) ?: return
            val to = context.filesDir.absolutePath
            if (from.isNotEmpty() && from != to) {
                val w = db.openHelper.writableDatabase
                // JSON (annotations) stores "/" escaped as "\/".
                val fromJson = from.replace("/", "\\/")
                val toJson = to.replace("/", "\\/")
                w.beginTransaction()
                try {
                    for (col in listOf("originalPath", "processedPath", "finalPath")) {
                        w.execSQL("UPDATE pages SET $col = REPLACE($col, ?, ?) WHERE $col IS NOT NULL", arrayOf(from, to))
                    }
                    w.execSQL("UPDATE pages SET annotations = REPLACE(annotations, ?, ?) WHERE annotations IS NOT NULL", arrayOf(from, to))
                    w.execSQL("UPDATE pages SET annotations = REPLACE(annotations, ?, ?) WHERE annotations IS NOT NULL", arrayOf(fromJson, toJson))
                    w.setTransactionSuccessful()
                } finally {
                    w.endTransaction()
                }
            }
            prefs.edit().remove(PREF_REWRITE).apply()
        }
    }
}
