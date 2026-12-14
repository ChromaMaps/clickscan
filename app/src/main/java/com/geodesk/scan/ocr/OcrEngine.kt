package com.geodesk.scan.ocr

import android.graphics.Bitmap
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

/** One recognized text line, box normalized to the image (0..1). */
data class OcrLine(val text: String, val l: Float, val t: Float, val r: Float, val b: Float)

data class OcrResult(val text: String, val lines: List<OcrLine>)

/**
 * On-device OCR (Latin script) through Google Play services. Runs offline once Play has
 * downloaded the model (requested at install via the manifest; a few MB, usually instant).
 */
object OcrEngine {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun recognize(bitmap: Bitmap): OcrResult {
        val result = try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
        } catch (e: MlKitException) {
            if (e.errorCode == MlKitException.UNAVAILABLE) {
                throw IllegalStateException("Text recognition is still downloading. Connect to the internet and try again in a minute.", e)
            }
            throw e
        }
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val lines = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            OcrLine(line.text, box.left / w, box.top / h, box.right / w, box.bottom / h)
        }
        return OcrResult(result.text, lines)
    }

    fun encodeLines(lines: List<OcrLine>): String = JSONArray().apply {
        lines.forEach {
            put(JSONObject().put("s", it.text).put("l", it.l.toDouble()).put("t", it.t.toDouble())
                .put("r", it.r.toDouble()).put("b", it.b.toDouble()))
        }
    }.toString()

    fun decodeLines(json: String?): List<OcrLine>? {
        if (json == null) return null
        return runCatching {
            val a = JSONArray(json)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                OcrLine(o.getString("s"), o.getDouble("l").toFloat(), o.getDouble("t").toFloat(),
                    o.getDouble("r").toFloat(), o.getDouble("b").toFloat())
            }
        }.getOrNull()
    }
}
