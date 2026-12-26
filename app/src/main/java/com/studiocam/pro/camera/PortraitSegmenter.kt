package com.studiocam.pro.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real-time AI Portrait Segmentation wrapper powered by Google ML Kit Selfie Segmentation.
 * Runs asynchronously in STREAM_MODE and outputs an alpha-channel mask bitmap for GPU bokeh.
 */
class PortraitSegmenter {

    private val options = SelfieSegmenterOptions.Builder()
        .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
        .enableRawSizeMask()
        .build()

    private val segmenter = Segmentation.getClient(options)
    private val busy = AtomicBoolean(false)

    @Volatile var latestMask: Bitmap? = null
        private set

    fun processImage(image: Image, rotationDegrees: Int, mirrorHorizontally: Boolean) {
        if (!busy.compareAndSet(false, true)) return
        val input = try {
            InputImage.fromMediaImage(image, rotationDegrees)
        } catch (_: Exception) {
            busy.set(false)
            return
        }

        segmenter.process(input)
            .addOnSuccessListener { mask ->
                try {
                    val w = mask.width
                    val h = mask.height
                    val buf: ByteBuffer = mask.buffer
                    buf.rewind()
                    val pixels = IntArray(w * h)
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            val conf = buf.float.coerceIn(0f, 1f)
                            val c = (conf * 255f).toInt()
                            val dstX = if (mirrorHorizontally) (w - 1 - x) else x
                            pixels[y * w + dstX] = Color.rgb(c, c, c)
                        }
                    }
                    val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                    latestMask = bmp
                } catch (_: Exception) {
                } finally {
                    busy.set(false)
                }
            }
            .addOnFailureListener {
                busy.set(false)
            }
    }

    fun close() {
        runCatching { segmenter.close() }
        latestMask = null
    }
}
