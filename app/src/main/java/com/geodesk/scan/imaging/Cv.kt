package com.geodesk.scan.imaging

import android.util.Log
import org.opencv.android.OpenCVLoader
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Loads OpenCV's native library on a background thread at app start, so the first screen
 * doesn't wait for it. Every OpenCV entry point calls [await] first (instant once loaded).
 */
object Cv {
    private val ready = CountDownLatch(1)
    @Volatile var loaded = false
        private set

    fun initAsync() {
        thread(name = "opencv-init", priority = Thread.NORM_PRIORITY) {
            try {
                loaded = OpenCVLoader.initLocal()
                if (!loaded) Log.e("Cv", "OpenCV failed to load")
            } catch (t: Throwable) {
                Log.e("Cv", "OpenCV failed to load", t)
            } finally {
                ready.countDown()
            }
        }
    }

    fun await() {
        ready.await()
        check(loaded) { "Image processing isn't available on this device" }
    }
}
