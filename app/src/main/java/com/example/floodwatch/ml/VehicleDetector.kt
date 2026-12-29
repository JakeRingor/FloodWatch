package com.example.floodwatch.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import com.example.floodwatch.ml.WheelDetections.Box
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Offline EfficientDet-Lite0. Invoked only after the wheel geometry prefilter. */
internal object VehicleDetector {
    private const val MODEL = "efficientdet_lite0.tflite"
    private const val SIDE = 320
    private var mapped: ByteBuffer? = null

    @Synchronized
    private fun model(context: Context): ByteBuffer {
        val bytes = mapped ?: context.assets.openFd(MODEL).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
            }
        }.also { mapped = it }
        return bytes.duplicate().order(ByteOrder.nativeOrder())
    }

    fun detect(context: Context, photo: Bitmap): List<Box> {
        // Letterbox the unannotated photo. Return coordinates in the original wheel-box space.
        val scale = SIDE.toFloat() / maxOf(photo.width, photo.height)
        val w = photo.width * scale
        val h = photo.height * scale
        val x = (SIDE - w) * .5f
        val y = (SIDE - h) * .5f
        val pixels = IntArray(SIDE * SIDE)
        val scaled = createBitmap(SIDE, SIDE)
        try {
            scaled.eraseColor(Color.GRAY)
            Canvas(scaled).drawBitmap(photo, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            scaled.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        } finally {
            scaled.recycle()
        }
        val input = ByteBuffer.allocateDirect(pixels.size * 3).order(ByteOrder.nativeOrder())
        for (p in pixels) {
            input.put((p ushr 16).toByte()).put((p ushr 8).toByte()).put(p.toByte())
        }
        input.rewind()
        Interpreter(model(context), Interpreter.Options().setNumThreads(2)).use { interpreter ->
            val tensor = interpreter.getInputTensor(0)
            check(tensor.dataType() == DataType.UINT8 && tensor.shape().contentEquals(intArrayOf(1, SIDE, SIDE, 3)))
            val n = interpreter.getOutputTensor(0).shape()[1]
            val locations = Array(1) { Array(n) { FloatArray(4) } }
            val classes = Array(1) { FloatArray(n) }
            val scores = Array(1) { FloatArray(n) }
            val count = FloatArray(1)
            interpreter.runForMultipleInputsOutputs(
                arrayOf(input), mutableMapOf<Int, Any>(0 to locations, 1 to classes, 2 to scores, 3 to count)
            )
            return buildList {
                for (i in 0 until count[0].toInt().coerceIn(0, n)) {
                    // Zero-based indices from the embedded labelmap: car, bus, truck.
                    val label = classes[0][i]
                    if (label != 2f && label != 5f && label != 7f) continue
                    val score = scores[0][i]
                    if (score !in .35f..1f) continue
                    val r = locations[0][i] // ymin, xmin, ymax, xmax
                    if (r.any { !it.isFinite() }) continue
                    val left = ((r[1] * SIDE - x) / w).coerceIn(0f, 1f)
                    val top = ((r[0] * SIDE - y) / h).coerceIn(0f, 1f)
                    val right = ((r[3] * SIDE - x) / w).coerceIn(0f, 1f)
                    val bottom = ((r[2] * SIDE - y) / h).coerceIn(0f, 1f)
                    if (right > left && bottom > top) add(Box(left, top, right, bottom, score))
                }
            }
        }
    }
}
