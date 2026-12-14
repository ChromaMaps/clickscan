package com.geodesk.scan.imaging

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfInt
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Document enhancement (v0.7, paper light and tone curve revised in v0.8): the core of Auto enhance, Enhance, Grayscale, Receipt,
 * Whiteboard and B&W. Works in Lab so brightness and colour are handled separately:
 *
 *  1. Even lighting: brightness divided by the paper's own brightness (estimated without the
 *     print at ~400 px), so paper is white everywhere: no shadows, no gradient.
 *  2. Colour cast: the paper's local tint (median at low resolution) is subtracted, so warm
 *     indoor light gives white paper, not yellow.
 *  3. Tone: black point from the darkest ink, near-white greys pushed to white, then a gamma
 *     that darkens thin and faint strokes. Coloured ink (pen, stamps, highlighter) is exempt,
 *     so red stays red and yellow highlighter isn't bleached.
 *  4. Unsharp mask on brightness only: crisp text without colour fringes.
 *  5. Plain paper is made neutral; coloured pixels keep (boosted) colour.
 *
 * Only 8-bit and 16-bit images are used at full size, so a 12 MP page stays well under
 * 100 MB. Prototyped and checked against a float reference (mean difference < 1 level).
 */
object DocEnhancer {
    data class Params(
        val gamma: Double = 1.5,
        val chroma: Double = 1.35,
        val colorBoost: Double = 0.6,
        val white: Double = 245.0,
        val sharpen: Double = 1.5,
        val inkLightness: Double = 0.9,
        val neutralPaper: Boolean = true,
        /** Ease the tone curve back to linear for light greys (shaded boxes, pictures). */
        val lift: Boolean = true,
    )

    /** Sharpening ignores detail smaller than this many levels (see run(), step 4). */
    private const val GATE = 4.0

    val AUTO = Params()
    val GENTLE = Params(gamma = 1.15, chroma = 1.15, colorBoost = 0.3, white = 246.0, sharpen = 0.8, inkLightness = 0.95)
    val WHITEBOARD = Params(gamma = 1.3, chroma = 1.8, colorBoost = 0.8, white = 215.0, sharpen = 1.0, inkLightness = 0.85)
    // Receipts: faint thermal print wants the full gamma all the way up.
    val RECEIPT = Params(gamma = 1.9, sharpen = 1.6, white = 235.0, lift = false)

    /** RGB 8UC3 in, RGB 8UC3 out. */
    fun color(rgb: Mat, p: Params = AUTO): Mat {
        val r = run(rgb, p, wantColor = true)
        return r
    }

    /** RGB in, single-channel cleaned brightness out (paper white, ink dark). */
    fun lightness(rgb: Mat, p: Params = AUTO): Mat = run(rgb, p, wantColor = false)

    private fun run(rgb: Mat, p: Params, wantColor: Boolean): Mat {
        val lab = Mat()
        Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
        val ch = ArrayList<Mat>(3)
        Core.split(lab, ch)
        lab.release()
        val l = ch[0]; val a = ch[1]; val b = ch[2]

        // 1. Even lighting.
        val bgL = backgroundLight(l)
        val ln = Mat()
        Core.divide(l, bgL, ln, 255.0)
        release(l, bgL)

        // 2. Colour weight 0..255 from |A - tintA| + |B - tintB|.
        val bgA = backgroundTint(a)
        val bgB = backgroundTint(b)
        val w = Mat()
        run {
            val da = Mat(); val db = Mat()
            Core.absdiff(a, bgA, da)
            Core.absdiff(b, bgB, db)
            Core.add(da, db, da)
            // convertTo saturates: (col - 4) / 8 * 255, negatives -> 0.
            da.convertTo(w, CvType.CV_8U, 255.0 / 8.0, -4.0 * 255.0 / 8.0)
            release(da, db)
        }

        // 3. Tone: text curve vs ink curve, blended by w.
        val lo = min(percentile(ln, 0.005), 110.0)
        val lt = Mat()
        Core.LUT(ln, toneLut(lo, p.white, p.gamma, p.lift), lt)
        val lc = Mat()
        Core.LUT(ln, inkLut(p.inkLightness), lc)
        ln.release()
        val lt16 = Mat(); val lc16 = Mat(); val w16 = Mat()
        lt.convertTo(lt16, CvType.CV_16S)
        lc.convertTo(lc16, CvType.CV_16S)
        w.convertTo(w16, CvType.CV_16S)
        release(lc)
        Core.subtract(lc16, lt16, lc16)              // d = Lc - Lt
        Core.multiply(lc16, w16, lc16, 1.0 / 255.0)  // d * w / 255
        Core.add(lt16, lc16, lt16)
        lt16.convertTo(lt, CvType.CV_8U)
        release(lt16, lc16)

        // 4. Sharpen brightness.
        val sigma = 1.2 * max(lt.cols(), lt.rows()) / 2000.0 + 0.6
        val blur = Mat()
        Imgproc.GaussianBlur(lt, blur, Size(0.0, 0.0), sigma)
        // Gated: detail smaller than ~gate levels (paper grain, sensor noise) isn't boosted,
        // so text edges can be sharpened harder without making the paper speckled.
        val ls = Mat()
        run {
            val gate = Mat()
            Core.absdiff(lt, blur, gate)
            gate.convertTo(gate, CvType.CV_8U, 255.0 / GATE, -255.0) // clip((|d| - g) / g) * 255
            val lt16 = Mat(); val d16 = Mat(); val g16 = Mat()
            lt.convertTo(lt16, CvType.CV_16S)
            blur.convertTo(d16, CvType.CV_16S)
            Core.subtract(lt16, d16, d16)
            gate.convertTo(g16, CvType.CV_16S)
            Core.multiply(d16, g16, d16, p.sharpen / 255.0)
            Core.add(lt16, d16, lt16)
            lt16.convertTo(ls, CvType.CV_8U)
            release(gate, lt16, d16, g16)
        }
        release(blur, lt)

        if (!wantColor) {
            release(a, b, bgA, bgB, w, w16)
            return ls
        }

        // 5. Chroma: d * (chroma + boost * w/255), pulled to neutral on plain paper.
        val keep16 = Mat()
        run {
            val inv = Mat()
            Core.bitwise_not(w, inv) // 255 - w
            val keep = Mat()
            if (p.neutralPaper) {
                val paper = Mat()
                Core.LUT(ls, paperRamp, paper)
                Core.multiply(paper, inv, paper, 1.0 / 255.0)
                Core.bitwise_not(paper, keep) // 255 = keep colour
                paper.release()
            } else {
                keep.create(w.size(), CvType.CV_8U); keep.setTo(Scalar(255.0))
            }
            keep.convertTo(keep16, CvType.CV_16S)
            release(inv, keep, w)
        }
        val outAB = listOf(a to bgA, b to bgB).map { (c, bg) ->
            val d = Mat(); val bg16 = Mat(); val t = Mat()
            c.convertTo(d, CvType.CV_16S)
            bg.convertTo(bg16, CvType.CV_16S)
            Core.subtract(d, bg16, d)
            d.convertTo(t, CvType.CV_16S, p.chroma)          // d * chroma
            Core.multiply(d, w16, d, p.colorBoost / 255.0)   // d * boost * w/255
            Core.add(t, d, t)
            Core.multiply(t, keep16, t, 1.0 / 255.0)
            Core.add(t, Scalar(128.0), t)
            val out = Mat()
            t.convertTo(out, CvType.CV_8U)
            release(d, bg16, t, c, bg)
            out
        }
        release(w16, keep16)
        val merged = Mat()
        Core.merge(listOf(ls, outAB[0], outAB[1]), merged)
        release(ls, outAB[0], outAB[1])
        val out = Mat()
        Imgproc.cvtColor(merged, out, Imgproc.COLOR_Lab2RGB)
        merged.release()
        return out
    }

    /**
     * Paper brightness without the print (v0.8), worked out at ~400 px:
     *  - env: max filter then a smaller min filter (removes text, keeps shadow edges in place);
     *  - big: closing with a kernel 15 % of the page, which also fills shaded boxes, banners and
     *    pictures, so those keep their tone instead of being flattened to white;
     *  - where env is much darker than big (a real shadow, > ~25 %), follow env instead.
     */
    private fun backgroundLight(l: Mat): Mat {
        val s = 400.0 / max(l.cols(), l.rows())
        val sm = Mat()
        Imgproc.resize(l, sm, Size(max(8.0, (l.cols() * s).toInt().toDouble()), max(8.0, (l.rows() * s).toInt().toDouble())), 0.0, 0.0, Imgproc.INTER_AREA)
        val n = max(sm.cols(), sm.rows())
        val k = odd((n * 0.015).toInt(), 3)
        val env = Mat()
        Imgproc.dilate(sm, env, ellipse(k))
        Imgproc.erode(env, env, ellipse(odd((k * 0.7).toInt(), 3)))
        Imgproc.medianBlur(env, env, odd((k * 0.5).toInt() * 2 + 1, 3))
        val envF = Mat()
        env.convertTo(envF, CvType.CV_32F)
        Imgproc.GaussianBlur(envF, envF, Size(0.0, 0.0), max(0.5, k * 0.15))
        sm.release(); env.release()

        val bigK = odd((n * 0.15).toInt(), 9)
        val big = Mat()
        Imgproc.morphologyEx(envF, big, Imgproc.MORPH_CLOSE, ellipse(bigK))
        Imgproc.GaussianBlur(big, big, Size(0.0, 0.0), bigK * 0.1)
        Core.max(big, envF, big)

        // ws = 1 - smoothstep(0.6, 0.8, env / big): 1 in deep shadow, 0 on paper and fills.
        val t = Mat()
        Core.max(big, Scalar(1.0), big)
        Core.divide(envF, big, t)
        t.convertTo(t, CvType.CV_32F, 5.0, -3.0)
        Core.min(t, Scalar(1.0), t)
        Core.max(t, Scalar(0.0), t)
        val ws = Mat()
        run {
            val t2 = Mat(); val u = Mat()
            Core.multiply(t, t, t2)
            t.convertTo(u, CvType.CV_32F, -2.0, 3.0)   // 3 - 2t
            Core.multiply(t2, u, ws)                      // smoothstep
            ws.convertTo(ws, CvType.CV_32F, -1.0, 1.0)  // 1 - smoothstep
            release(t2, u, t)
        }
        Imgproc.GaussianBlur(ws, ws, Size(0.0, 0.0), k.toDouble())
        // bg = big + (env - big) * ws
        val d = Mat()
        Core.subtract(envF, big, d)
        Core.multiply(d, ws, d)
        Core.add(big, d, big)
        Imgproc.GaussianBlur(big, big, Size(0.0, 0.0), max(0.5, k * 0.15))
        release(d, ws, envF)

        val big8 = Mat()
        big.convertTo(big8, CvType.CV_8U)
        big.release()
        val out = Mat()
        Imgproc.resize(big8, out, l.size(), 0.0, 0.0, Imgproc.INTER_CUBIC)
        big8.release()
        return out
    }

    private fun ellipse(k: Int): Mat = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))

    /** Paper colour: median at 8 % size so wide coloured marks don't count as paper. */
    private fun backgroundTint(c: Mat): Mat {
        val sm = Mat()
        Imgproc.resize(c, sm, Size(max(4.0, (c.cols() * 0.08).toInt().toDouble()), max(4.0, (c.rows() * 0.08).toInt().toDouble())), 0.0, 0.0, Imgproc.INTER_AREA)
        val k = odd((max(sm.cols(), sm.rows()) * 0.12).toInt(), 5)
        Imgproc.medianBlur(sm, sm, k)
        Imgproc.GaussianBlur(sm, sm, Size(0.0, 0.0), 2.0)
        val out = Mat()
        Imgproc.resize(sm, out, c.size(), 0.0, 0.0, Imgproc.INTER_CUBIC)
        sm.release()
        return out
    }

    /**
     * Ink gets the gamma (darker, bolder strokes); from x = 0.35 up the curve eases back to
     * linear by 0.85, so shaded boxes and pictures keep their light grey instead of going muddy.
     */
    private fun toneLut(lo: Double, hi: Double, gamma: Double, lift: Boolean): Mat = lut { v ->
        val x = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0)
        val g = x.pow(gamma)
        val y = if (lift) {
            val t = ((x - 0.35) / 0.5).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
            g * (1 - t) + x * t
        } else g
        y * 255.0
    }

    private fun inkLut(k: Double): Mat = lut { v -> min(v * k, 245.0) }

    /** 0 below 225, ramps to 255 at 250: "this is plain paper". */
    private val paperRamp: Mat by lazy { lut { v -> (v - 225.0) * 255.0 / 25.0 } }

    private fun lut(f: (Double) -> Double): Mat {
        val m = Mat(1, 256, CvType.CV_8U)
        m.put(0, 0, ByteArray(256) { f(it.toDouble()).roundToInt().coerceIn(0, 255).toByte() })
        return m
    }

    /** Value below which fraction [p] of an 8-bit single-channel image lies. */
    fun percentile(gray: Mat, p: Double): Double {
        val hist = Mat()
        Imgproc.calcHist(listOf(gray), MatOfInt(0), Mat(), hist, MatOfInt(256), MatOfFloat(0f, 256f))
        val total = gray.total().toDouble()
        var acc = 0.0
        var result = 255.0
        for (i in 0 until 256) {
            acc += hist.get(i, 0)[0]
            if (acc >= total * p) { result = i.toDouble(); break }
        }
        hist.release()
        return result
    }

    private fun odd(v: Int, lo: Int): Int = v.coerceAtLeast(lo).let { if (it % 2 == 0) it + 1 else it }
    private fun release(vararg m: Mat) = m.forEach { it.release() }
}
