package com.geodesk.scan.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Page annotations. All coordinates are normalized to the page image (0..1).
 * Sizes (stroke width, text size, picture width) are normalized to the page WIDTH,
 * so annotations look the same at any resolution (editor preview, 3200 px flatten, export).
 */
sealed class Ann {
    abstract val id: Long

    data class Ink(
        override val id: Long, val points: List<Pt>, val color: Int, val width: Float, val highlighter: Boolean,
    ) : Ann()

    data class Arrow(override val id: Long, val from: Pt, val to: Pt, val color: Int, val width: Float) : Ann()

    /** Plain text, [at] = top-left (before [rot]). [rot] = clockwise turn in degrees, with the page. */
    data class Label(
        override val id: Long, val at: Pt, val text: String, val color: Int, val size: Float, val rot: Int = 0,
    ) : Ann()

    /** Boxed stamp text, e.g. "APPROVED · 2026-11-16". [at] = top-left (before [rot]). */
    data class Stamp(
        override val id: Long, val at: Pt, val text: String, val color: Int, val size: Float, val rot: Int = 0,
    ) : Ann()

    /** Signature or image. [aspect] = height / width of the source image. */
    data class Picture(
        override val id: Long, val at: Pt, val width: Float, val aspect: Float, val path: String, val rot: Int = 0,
    ) : Ann()
}

object Annotations {
    private var counter = 0L
    fun newId(): Long = System.currentTimeMillis() * 1000 + (counter++ % 1000)

    // ---- JSON -------------------------------------------------------------------------------
    fun encode(list: List<Ann>): String? {
        if (list.isEmpty()) return null
        val arr = JSONArray()
        for (a in list) {
            val o = JSONObject().put("id", a.id)
            when (a) {
                is Ann.Ink -> o.put("t", "ink").put("c", a.color).put("w", a.width.toDouble())
                    .put("hl", a.highlighter).put("p", ptsToJson(a.points))
                is Ann.Arrow -> o.put("t", "arrow").put("c", a.color).put("w", a.width.toDouble())
                    .put("p", ptsToJson(listOf(a.from, a.to)))
                is Ann.Label -> o.put("t", "label").put("c", a.color).put("s", a.size.toDouble())
                    .put("x", a.at.x.toDouble()).put("y", a.at.y.toDouble()).put("text", a.text)
                is Ann.Stamp -> o.put("t", "stamp").put("c", a.color).put("s", a.size.toDouble())
                    .put("x", a.at.x.toDouble()).put("y", a.at.y.toDouble()).put("text", a.text)
                is Ann.Picture -> o.put("t", "pic").put("w", a.width.toDouble()).put("a", a.aspect.toDouble())
                    .put("x", a.at.x.toDouble()).put("y", a.at.y.toDouble()).put("path", a.path)
            }
            val rot = when (a) {
                is Ann.Label -> a.rot
                is Ann.Stamp -> a.rot
                is Ann.Picture -> a.rot
                else -> 0
            }
            if (rot != 0) o.put("r", rot)
            arr.put(o)
        }
        return arr.toString()
    }

    fun decode(json: String?): List<Ann> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val id = o.optLong("id", newId())
                val r = o.optInt("r", 0)
                when (o.getString("t")) {
                    "ink" -> Ann.Ink(id, jsonToPts(o.getJSONArray("p")), o.getInt("c"),
                        o.getDouble("w").toFloat(), o.optBoolean("hl"))
                    "arrow" -> jsonToPts(o.getJSONArray("p")).let {
                        Ann.Arrow(id, it[0], it[1], o.getInt("c"), o.getDouble("w").toFloat())
                    }
                    "label" -> Ann.Label(id, Pt(o.getDouble("x").toFloat(), o.getDouble("y").toFloat()),
                        o.getString("text"), o.getInt("c"), o.getDouble("s").toFloat(), r)
                    "stamp" -> Ann.Stamp(id, Pt(o.getDouble("x").toFloat(), o.getDouble("y").toFloat()),
                        o.getString("text"), o.getInt("c"), o.getDouble("s").toFloat(), r)
                    "pic" -> Ann.Picture(id, Pt(o.getDouble("x").toFloat(), o.getDouble("y").toFloat()),
                        o.getDouble("w").toFloat(), o.getDouble("a").toFloat(), o.getString("path"), r)
                    else -> null
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun ptsToJson(p: List<Pt>) = JSONArray().apply {
        p.forEach { put(it.x.toDouble()); put(it.y.toDouble()) }
    }

    private fun jsonToPts(a: JSONArray) = (0 until a.length() / 2).map {
        Pt(a.getDouble(it * 2).toFloat(), a.getDouble(it * 2 + 1).toFloat())
    }

    // ---- Transforms -------------------------------------------------------------------------
    fun translate(a: Ann, dx: Float, dy: Float): Ann {
        fun Pt.mv() = Pt(x + dx, y + dy)
        return when (a) {
            is Ann.Ink -> a.copy(points = a.points.map { it.mv() })
            is Ann.Arrow -> a.copy(from = a.from.mv(), to = a.to.mv())
            is Ann.Label -> a.copy(at = a.at.mv())
            is Ann.Stamp -> a.copy(at = a.at.mv())
            is Ann.Picture -> a.copy(at = a.at.mv())
        }
    }

    fun scale(a: Ann, f: Float): Ann = when (a) {
        is Ann.Ink -> a.copy(width = (a.width * f).coerceIn(0.001f, 0.08f))
        is Ann.Arrow -> a.copy(width = (a.width * f).coerceIn(0.001f, 0.05f))
        is Ann.Label -> a.copy(size = (a.size * f).coerceIn(0.01f, 0.25f))
        is Ann.Stamp -> a.copy(size = (a.size * f).coerceIn(0.01f, 0.25f))
        is Ann.Picture -> a.copy(width = (a.width * f).coerceIn(0.05f, 1f))
    }

    /**
     * Rotate annotations with the page by [degrees] (multiples of 90, clockwise; negative = back).
     * [aspect] = width / height of the page BEFORE rotation. Text, stamps and signatures turn
     * with the page around their anchor corner, exactly like the paper they're on.
     */
    fun rotate(list: List<Ann>, degrees: Int, aspect: Float): List<Ann> {
        val turns = (((degrees / 90) % 4) + 4) % 4
        var out = list
        var a = aspect
        repeat(turns) {
            val k = a // sizes are relative to width; new width = old height -> multiply by old w/h
            fun Pt.cw() = Pt(1f - y, x)
            out = out.map { item ->
                when (item) {
                    is Ann.Ink -> item.copy(points = item.points.map { it.cw() }, width = item.width * k)
                    is Ann.Arrow -> item.copy(from = item.from.cw(), to = item.to.cw(), width = item.width * k)
                    is Ann.Label -> item.copy(at = item.at.cw(), size = item.size * k, rot = (item.rot + 90) % 360)
                    is Ann.Stamp -> item.copy(at = item.at.cw(), size = item.size * k, rot = (item.rot + 90) % 360)
                    is Ann.Picture -> item.copy(at = item.at.cw(), width = item.width * k, rot = (item.rot + 90) % 360)
                }
            }
            a = 1f / a
        }
        return out
    }

    /**
     * Moves every point through [map] and scales sizes by [sizeFactor]. Used when the crop
     * changes: [map] takes a point on the old page to the same spot of paper on the new page.
     */
    fun remap(list: List<Ann>, sizeFactor: Float, map: (Pt) -> Pt): List<Ann> = list.map { a ->
        when (a) {
            is Ann.Ink -> a.copy(points = a.points.map(map), width = a.width * sizeFactor)
            is Ann.Arrow -> a.copy(from = map(a.from), to = map(a.to), width = a.width * sizeFactor)
            is Ann.Label -> a.copy(at = map(a.at), size = a.size * sizeFactor)
            is Ann.Stamp -> a.copy(at = map(a.at), size = a.size * sizeFactor)
            is Ann.Picture -> a.copy(at = map(a.at), width = a.width * sizeFactor)
        }
    }

    /**
     * Annotations on a page whose crop changes from [oldQuad] to [newQuad] (both in the
     * original photo's 0..1 space), with the page rotation going from [oldRotation] to
     * [newRotation]. [oldPageAspect] = width/height of the current processed page;
     * [originalAspect] = width/height of the original photo.
     */
    fun followCrop(
        list: List<Ann>, oldQuad: Quad, newQuad: Quad, oldRotation: Int, newRotation: Int,
        oldPageAspect: Float, originalAspect: Float,
    ): List<Ann> {
        if (list.isEmpty()) return list
        // 1. Back to the unrotated old crop.
        val unrotated = rotate(list, -oldRotation, oldPageAspect)
        // 2. Old crop -> original photo -> new crop.
        val toOriginal = Homography.squareToQuad(oldQuad)
        val toNew = Homography.squareToQuad(newQuad).inverse()
        val (oldW, _) = oldQuad.warpedSize(originalAspect)
        val (newW, newH) = newQuad.warpedSize(originalAspect)
        val moved = remap(unrotated, if (newW > 0f) oldW / newW else 1f) { toNew.map(toOriginal.map(it)) }
        // 3. Apply the new rotation.
        return rotate(moved, newRotation, if (newH > 0f) newW / newH else 1f)
    }
}

/**
 * Draws annotations on an android.graphics.Canvas into [dst] (the page area in canvas pixels).
 * Shared by the editor (via Compose nativeCanvas) and the flatten step, so what you see is
 * exactly what gets saved.
 */
object AnnotationRenderer {
    private val pictures = object : LruCache<String, Bitmap>(12) {}
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private const val HIGHLIGHT_ALPHA = 90

    fun draw(canvas: Canvas, items: List<Ann>, dst: RectF) {
        for (a in items) drawOne(canvas, a, dst)
    }

    @Synchronized
    private fun drawOne(canvas: Canvas, a: Ann, dst: RectF) {
        val w = dst.width()
        fun px(p: Pt) = floatArrayOf(dst.left + p.x * w, dst.top + p.y * dst.height())
        when (a) {
            is Ann.Ink -> {
                if (a.points.isEmpty()) return
                stroke.color = a.color
                stroke.alpha = if (a.highlighter) HIGHLIGHT_ALPHA else 255
                stroke.strokeWidth = a.width * w
                stroke.strokeCap = if (a.highlighter) Paint.Cap.SQUARE else Paint.Cap.ROUND
                val path = Path()
                val p0 = px(a.points[0])
                path.moveTo(p0[0], p0[1])
                if (a.points.size == 1) path.lineTo(p0[0] + 0.1f, p0[1])
                for (i in 1 until a.points.size) {
                    val p = px(a.points[i])
                    path.lineTo(p[0], p[1])
                }
                canvas.drawPath(path, stroke)
                stroke.alpha = 255
                stroke.strokeCap = Paint.Cap.ROUND
            }
            is Ann.Arrow -> {
                val f = px(a.from); val t = px(a.to)
                stroke.color = a.color
                stroke.alpha = 255
                stroke.strokeWidth = a.width * w
                canvas.drawLine(f[0], f[1], t[0], t[1], stroke)
                val ang = atan2((t[1] - f[1]).toDouble(), (t[0] - f[0]).toDouble())
                val head = max(stroke.strokeWidth * 4f, 12f)
                val spread = Math.toRadians(28.0)
                val path = Path().apply {
                    moveTo(t[0], t[1])
                    lineTo((t[0] - head * cos(ang - spread)).toFloat(), (t[1] - head * sin(ang - spread)).toFloat())
                    lineTo((t[0] - head * cos(ang + spread)).toFloat(), (t[1] - head * sin(ang + spread)).toFloat())
                    close()
                }
                fill.color = a.color
                canvas.drawPath(path, fill)
            }
            is Ann.Label -> rotated(canvas, a.rot, px(a.at)) {
                text.color = a.color
                text.textSize = a.size * w
                val p = px(a.at)
                canvas.drawText(a.text, p[0], p[1] - text.ascent(), text)
            }
            is Ann.Stamp -> rotated(canvas, a.rot, px(a.at)) {
                val r = localRect(a, dst)
                stroke.color = a.color
                stroke.alpha = 255
                stroke.strokeWidth = a.size * w * 0.12f
                canvas.drawRoundRect(r, a.size * w * 0.25f, a.size * w * 0.25f, stroke)
                text.color = a.color
                text.textSize = a.size * w
                val pad = a.size * w * 0.45f
                canvas.drawText(a.text, r.left + pad, r.top + pad - text.ascent(), text)
            }
            is Ann.Picture -> {
                val bmp = picture(a.path) ?: return
                rotated(canvas, a.rot, px(a.at)) { canvas.drawBitmap(bmp, null, localRect(a, dst), bmpPaint) }
            }
        }
    }

    private inline fun rotated(canvas: Canvas, rot: Int, pivot: FloatArray, draw: () -> Unit) {
        if (rot == 0) return draw()
        canvas.save()
        canvas.rotate(rot.toFloat(), pivot[0], pivot[1])
        draw()
        canvas.restore()
    }

    /** Axis-aligned bounding box in canvas pixels (after rotation); used for hit-testing and the selection frame. */
    @Synchronized
    fun bounds(a: Ann, dst: RectF): RectF {
        val r = localRect(a, dst)
        val rot = when (a) {
            is Ann.Label -> a.rot
            is Ann.Stamp -> a.rot
            is Ann.Picture -> a.rot
            else -> 0
        }
        if (rot == 0) return r
        val pivotX = r.left
        val pivotY = r.top
        Matrix().apply { setRotate(rot.toFloat(), pivotX, pivotY) }.mapRect(r)
        return r
    }

    /** Box before rotation: anchor at top-left. */
    private fun localRect(a: Ann, dst: RectF): RectF {
        val w = dst.width()
        val h = dst.height()
        return when (a) {
            is Ann.Ink -> {
                val xs = a.points.map { dst.left + it.x * w }
                val ys = a.points.map { dst.top + it.y * h }
                val pad = a.width * w / 2 + 6f
                RectF((xs.minOrNull() ?: 0f) - pad, (ys.minOrNull() ?: 0f) - pad,
                    (xs.maxOrNull() ?: 0f) + pad, (ys.maxOrNull() ?: 0f) + pad)
            }
            is Ann.Arrow -> {
                val pad = a.width * w * 4 + 6f
                RectF(dst.left + min(a.from.x, a.to.x) * w - pad, dst.top + min(a.from.y, a.to.y) * h - pad,
                    dst.left + max(a.from.x, a.to.x) * w + pad, dst.top + max(a.from.y, a.to.y) * h + pad)
            }
            is Ann.Label -> {
                text.textSize = a.size * w
                val x = dst.left + a.at.x * w
                val y = dst.top + a.at.y * h
                RectF(x, y, x + text.measureText(a.text), y + text.descent() - text.ascent())
            }
            is Ann.Stamp -> {
                text.textSize = a.size * w
                val pad = a.size * w * 0.45f
                val x = dst.left + a.at.x * w
                val y = dst.top + a.at.y * h
                RectF(x, y, x + text.measureText(a.text) + 2 * pad, y + text.descent() - text.ascent() + 2 * pad)
            }
            is Ann.Picture -> {
                val x = dst.left + a.at.x * w
                val y = dst.top + a.at.y * h
                RectF(x, y, x + a.width * w, y + a.width * w * a.aspect)
            }
        }
    }

    /** Decode pictures off the UI thread before the editor first draws them. */
    fun preload(items: List<Ann>) {
        items.filterIsInstance<Ann.Picture>().forEach { picture(it.path) }
    }

    private fun picture(path: String): Bitmap? =
        pictures.get(path) ?: BitmapIO.decodeFile(path, 1200)?.also { pictures.put(path, it) }
}
