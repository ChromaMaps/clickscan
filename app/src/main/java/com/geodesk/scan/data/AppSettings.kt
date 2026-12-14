package com.geodesk.scan.data

import android.content.Context
import com.geodesk.scan.imaging.ScanFilter
import com.geodesk.scan.pdf.PageSize
import com.geodesk.scan.pdf.Quality

/** Small key-value settings. SharedPreferences is plenty for a handful of values. */
class AppSettings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Filter applied automatically to camera / gallery photos. */
    var photoFilter: ScanFilter
        get() = ScanFilter.from(p.getString("photoFilter", ScanFilter.MAGIC.name))
        set(v) = p.edit().putString("photoFilter", v.name).apply()

    var pageSize: PageSize
        get() = PageSize.entries.firstOrNull { it.name == p.getString("pageSize", null) } ?: PageSize.AUTO
        set(v) = p.edit().putString("pageSize", v.name).apply()

    var quality: Quality
        get() = Quality.entries.firstOrNull { it.name == p.getString("quality", null) } ?: Quality.MEDIUM
        set(v) = p.edit().putString("quality", v.name).apply()

    /** Add an invisible OCR text layer to exported PDFs. */
    var searchable: Boolean
        get() = p.getBoolean("searchable", true)
        set(v) = p.edit().putBoolean("searchable", v).apply()

    var nameTemplate: String
        get() = p.getString("nameTemplate", DEFAULT_TEMPLATE) ?: DEFAULT_TEMPLATE
        set(v) = p.edit().putString("nameTemplate", v.ifBlank { DEFAULT_TEMPLATE }).apply()

    var lastWatermark: String
        get() = p.getString("watermark", "") ?: ""
        set(v) = p.edit().putString("watermark", v).apply()

    /** Store camera/gallery originals at 4096 px instead of 3200 px (fine print, large sheets). */
    var highDetail: Boolean
        get() = p.getBoolean("highDetail", false)
        set(v) = p.edit().putBoolean("highDetail", v).apply()

    /** Pre-filled "To" for Email export, e.g. an expenses inbox. Blank = ask each time. */
    var emailTo: String
        get() = p.getString("emailTo", "") ?: ""
        set(v) = p.edit().putString("emailTo", v.trim()).apply()

    /** Default PDF size limit in MB for export (0 = no limit). Many expense systems cap at 5 or 10 MB. */
    var sizeLimitMb: Int
        get() = p.getInt("sizeLimitMb", 0)
        set(v) = p.edit().putInt("sizeLimitMb", v).apply()

    /** Name new scans from their text (merchant/heading + date), replacing "Scan N". */
    var autoName: Boolean
        get() = p.getBoolean("autoName", true)
        set(v) = p.edit().putBoolean("autoName", v).apply()

    /** Camera: true = Batch (keep scanning after each page), false = Single (one page, then save). */
    var batchMode: Boolean
        get() = p.getBoolean("batchMode", true)
        set(v) = p.edit().putBoolean("batchMode", v).apply()

    companion object {
        const val DEFAULT_TEMPLATE = "{title}"
    }
}
