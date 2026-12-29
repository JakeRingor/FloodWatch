package com.example.floodwatch.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.scale
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

object WheelAnalysis {
    data class Result(
        val preview: Bitmap,
        val description: String,
        val estimatedDepthCm: Float?,
        val wheelCount: Int,
        val highestConfidence: Float?,
        val submergedFraction: Float?
    )
    // Provisional display guard, not a calibrated probability of depth accuracy.
    fun allowDepth(floodDetected: Boolean, confidence: Float?): Boolean =
        floodDetected && confidence != null && confidence in 0.60f..1f

    private val lock = Mutex()
    // Shared only inside lock, after the preceding ONNX tensor has closed.
    private val pixels by lazy { IntArray(512 * 512) }
    private val values by lazy {
        ByteBuffer.allocateDirect(3 * pixels.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null

    private fun session(context: Context): OrtSession {
        session?.let { return it }
        // The APK stores ONNX uncompressed. Map only this asset, not the entire
        // APK, so upgrades always use the bundled model without a second file.
        val model = context.assets.openFd("wheel_detector.onnx").use { asset ->
            FileInputStream(asset.fileDescriptor).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
            }
        }
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            // Reports are occasional, not a continuous video stream. Do not
            // retain the CPU arena's high-water allocation between photos.
            options.setCPUArenaAllocator(false)
            environment.createSession(model, options).also { session = it }
        }
    }

    suspend fun analyze(context: Context, original: Bitmap, fullFloodScore: Float = 0f): Result = withContext(Dispatchers.Default) {
        lock.withLock {
            val inputBitmap = original.scale(512, 512, true)
            val rgb = pixels
            inputBitmap.getPixels(rgb, 0, 512, 0, 0, 512, 512)
            if (inputBitmap !== original) inputBitmap.recycle()
            // 512 pixels per row: toggling the low nine bits reverses x only.
            fun detect(mirror: Boolean): List<WheelDetections.Box> {
                val input = values
                input.clear()
                for (i in rgb.indices) {
                    val pixel = rgb[if (mirror) i xor 511 else i]
                    input.put(i, (Color.red(pixel) / 255f - .485f) / .229f)
                    input.put(rgb.size + i, (Color.green(pixel) / 255f - .456f) / .224f)
                    input.put(2 * rgb.size + i, (Color.blue(pixel) / 255f - .406f) / .225f)
                }
                val detector = session(context.applicationContext)
                return OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, 512, 512)).use { tensor ->
                    detector.run(mapOf("input" to tensor)).use { output ->
                        @Suppress("UNCHECKED_CAST")
                        val coordinates = (output.get("dets").get().value as Array<Array<FloatArray>>)[0]
                        @Suppress("UNCHECKED_CAST")
                        val logits = (output.get("labels").get().value as Array<Array<FloatArray>>)[0]
                        WheelDetections.decode(coordinates, logits)
                    }
                }
            }
            val best = WheelDetections.selectOne(detect(false), original.width, original.height)
            // A single wheel lacks pair corroboration. A borderline flood prompt alone
            // must not turn a road marking or shadow into a numeric depth.
            val measurable = best != null && fullFloodScore in .60f..1f &&
                WheelDetections.confirmedSingle(best, original.width, original.height) {
                    detect(true)
                }
            val preview = original.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(preview)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.GREEN
                style = Paint.Style.STROKE
                strokeWidth = maxOf(3f, original.width / 250f)
            }
            var estimatedDepthCm: Float? = null
            var submergedFraction: Float? = null
            val description = if (best == null) {
                "No clear wheel detected.\nSubmerged: unavailable\nDepth: unavailable"
            } else {
                canvas.drawRect(best.left * original.width, best.top * original.height,
                    best.right * original.width, best.bottom * original.height, paint)
                val heading = "Selected wheel: %.1f%% confidence".format(best.score * 100)
                val clipped = best.left <= 0f || best.top <= 0f || best.right >= 1f || best.bottom >= 1f
                val left = (best.left * original.width).toInt().coerceIn(0, original.width - 1)
                val top = (best.top * original.height).toInt().coerceIn(0, original.height - 1)
                val right = (best.right * original.width).toInt().coerceIn(left + 1, original.width)
                val bottom = (best.bottom * original.height).toInt().coerceIn(top + 1, original.height)
                val width = right - left
                val height = bottom - top
                val row = if (!measurable || clipped) null else {
                    // Read the original photo, before drawing boxes or the candidate waterline.
                    val cropPixels = IntArray(width * height)
                    original.getPixels(cropPixels, 0, width, left, top, width, height)
                    val gray = FloatArray(cropPixels.size)
                    val saturation = FloatArray(cropPixels.size)
                    val hsv = FloatArray(3)
                    for (i in cropPixels.indices) {
                        val pixel = cropPixels[i]
                        gray[i] = .299f * Color.red(pixel) + .587f * Color.green(pixel) + .114f * Color.blue(pixel)
                        Color.colorToHSV(pixel, hsv)
                        saturation[i] = hsv[1] * 255f
                    }
                    WheelWaterline.candidate(width, height, gray, saturation)
                }
                if (row == null) {
                    val reason = when {
                        !measurable -> "Wheel visible, but flood or wheel evidence is insufficient for depth."
                        clipped -> "Selected wheel is cut off by the image edge."
                        else -> "No clear waterline candidate on the selected wheel."
                    }
                    "$heading\nSubmerged: unavailable\nDepth: unavailable\n$reason"
                } else {
                    val waterY = top + row
                    val fraction = WheelWaterline.fraction(top.toFloat(), bottom.toFloat(), waterY.toFloat())!!
                    submergedFraction = fraction
                    estimatedDepthCm = fraction * 60f
                    paint.color = Color.YELLOW
                    canvas.drawLine(left.toFloat(), waterY.toFloat(), right.toFloat(), waterY.toFloat(), paint)
                    val label = "Est. %.1f cm".format(java.util.Locale.US, estimatedDepthCm)
                    val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = (original.width / 32f).coerceIn(12f, 72f)
                        isFakeBoldText = true
                    }
                    val pad = caption.textSize / 4f
                    val labelWidth = caption.measureText(label) + 2 * pad
                    val x = left.toFloat().coerceAtMost(original.width - labelWidth).coerceAtLeast(0f)
                    val y = (top - paint.strokeWidth).coerceAtLeast(caption.textSize + 2 * pad)
                    caption.color = Color.BLACK
                    canvas.drawRect(x, y - caption.textSize - 2 * pad, x + labelWidth, y, caption)
                    caption.color = Color.YELLOW
                    canvas.drawText(label, x + pad, y - pad, caption)
                    "%s\nEstimated submerged height: %.1f%%\nEstimated depth: %.1f cm\nExperimental: assumes a full wheel and a 60 cm tire diameter. Yellow line marks an unverified waterline candidate on the highest-confidence wheel. Confirm manually."
                        .format(heading, fraction * 100, estimatedDepthCm)
                }
            }
            Result(
                preview = preview,
                description = description,
                estimatedDepthCm = estimatedDepthCm,
                wheelCount = if (best == null) 0 else 1,
                highestConfidence = best?.score,
                submergedFraction = submergedFraction
            )
        }
    }
}
