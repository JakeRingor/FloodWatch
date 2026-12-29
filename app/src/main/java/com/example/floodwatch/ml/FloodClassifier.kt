package com.example.floodwatch.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.FileInputStream
import java.nio.channels.FileChannel

object FloodClassifier {
    const val THRESHOLD = 0.4f
    private const val LOCAL_THRESHOLD = 0.60f
    // Limits extra inference on low-scoring scenes. Not a positive or depth threshold.
    private const val EXTENDED_REVIEW_FLOOR = 0.10f
    private const val SIDE = 224

    /** A corroborated crop is only a prompt to review the scene, never a depth authorization. */
    data class Assessment(val fullScore: Float, val localScore: Float? = null) {
        val supportsDepth get() = fullScore in THRESHOLD..1f
        val possibleFlood get() = supportsDepth || (localScore != null && localScore in LOCAL_THRESHOLD..1f)
    }

    private var mappedModel: ByteBuffer? = null

    // Map once; give each interpreter its own cursor over immutable model bytes.
    @Synchronized
    private fun model(context: Context): ByteBuffer {
        val buffer = mappedModel ?: context.assets.openFd("floodwatch_model.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
            }
        }.also { mappedModel = it }
        return buffer.duplicate().order(ByteOrder.nativeOrder())
    }

    fun predict(context: Context, bitmap: Bitmap): Float = evaluate(context, bitmap, false).fullScore

    fun assess(context: Context, bitmap: Bitmap): Assessment = evaluate(context, bitmap, true)

    /** Ordered for early exit. The two original views always have first priority. */
    internal fun reviewRegions(w: Int, h: Int, fullScore: Float): List<Rect> {
        val side = minOf(w, h) / 2
        if (side < 96 || fullScore !in 0f..1f || fullScore >= THRESHOLD) return emptyList()
        val x = (w - side) / 2
        return buildList {
            add(Rect(0, h / 3, w, h))
            add(Rect(x, h - side, x + side, h))
            if (fullScore < EXTENDED_REVIEW_FLOOR) return@buildList

            // Traffic can hide the road center. Look beside it and a little above
            // the foreground, where a gate, dashboard or curb may obscure water.
            add(Rect(0, h - side, side, h))
            add(Rect(w - side, h - side, w, h))
            val y = (h - side) * 3 / 4
            add(Rect(x, y, x + side, y + side))
            if (w > h) {
                // Keep the street and building frontage together without stretching them.
                add(Rect(0, 0, h, h))
                add(Rect(w - h, 0, w, h))
            }
        }
    }

    internal fun corroborated(direct: Float, mirror: () -> Float): Float? {
        if (direct !in LOCAL_THRESHOLD..1f) return null
        val reflected = mirror()
        return if (reflected in LOCAL_THRESHOLD..1f) minOf(direct, reflected) else null
    }

    // Portrait alleys: the waterline may be above the small bottom crops.
    // Two overlapping squares on ONE side must both pass in both orientations.
    internal fun portraitHint(w: Int, h: Int, full: Float, agreement: (Rect) -> Float?): Float? {
        if (h <= w || w < 192 || full !in 0.20f..<THRESHOLD) return null
        val size = w * 3 / 5
        val room = h - size
        for (x in intArrayOf((w - size) / 4, (w - size) * 3 / 4)) {
            fun strong(y: Int) = agreement(Rect(x, y, x + size, y + size))
                ?.takeIf { it in 0.70f..1f }
            val mid = strong(room / 2) ?: continue
            val upper = strong(room * 3 / 8) ?: continue
            return minOf(mid, upper)
        }
        return null
    }

    private fun evaluate(context: Context, bitmap: Bitmap, checkRoad: Boolean): Assessment {
        Interpreter(model(context), Interpreter.Options().setNumThreads(2)).use { interpreter ->
            require(interpreter.getInputTensor(0).shape().contentEquals(intArrayOf(1, SIDE, SIDE, 3)))
            require(interpreter.getInputTensor(0).dataType() == DataType.FLOAT32)
            require(interpreter.getOutputTensor(0).shape().contentEquals(intArrayOf(1, 1)))
            require(interpreter.getOutputTensor(0).dataType() == DataType.FLOAT32)
            val pixels = IntArray(SIDE * SIDE)
            val input = ByteBuffer.allocateDirect(pixels.size * 3 * 4).order(ByteOrder.nativeOrder())
            val output = arrayOf(FloatArray(1))
            fun score(mirror: Boolean = false): Float {
                input.clear()
                // This model already rescales raw RGB internally.
                for (y in 0 until SIDE) for (x in 0 until SIDE) {
                    val pixel = pixels[y * SIDE + if (mirror) SIDE - 1 - x else x]
                    input.putFloat(((pixel shr 16) and 255).toFloat())
                    input.putFloat(((pixel shr 8) and 255).toFloat())
                    input.putFloat((pixel and 255).toFloat())
                }
                input.rewind()
                interpreter.run(input, output)
                return output[0][0].also { require(it.isFinite() && it in 0f..1f) }
            }
            val resized = bitmap.scale(SIDE, SIDE, true)
            resized.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
            if (resized !== bitmap) resized.recycle()
            val full = score()
            if (!checkRoad || full >= THRESHOLD) return Assessment(full)

            // A wide scene can dilute foreground water. Require both orientations of
            // the same region to agree. Render directly to the input size, not a full-size crop.
            val regions = reviewRegions(bitmap.width, bitmap.height, full)
            if (regions.isEmpty()) return Assessment(full)
            val roi = createBitmap(SIDE, SIDE)
            try {
                val canvas = Canvas(roi)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                val dst = Rect(0, 0, SIDE, SIDE)
                fun agreement(src: Rect): Float? {
                    roi.eraseColor(0)
                    canvas.drawBitmap(bitmap, src, dst, paint)
                    roi.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
                    return corroborated(score()) { score(mirror = true) }
                }
                for (src in regions) {
                    val local = agreement(src) ?: continue
                    return Assessment(full, local)
                }
                return Assessment(full, portraitHint(bitmap.width, bitmap.height, full, ::agreement))
            } finally {
                roi.recycle()
            }
        }
    }
}
