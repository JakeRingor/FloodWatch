package com.example.floodwatch

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.ml.WheelAnalysis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WheelModelTest {
    @Test
    fun demoPhotosAreTestOnlyAndModelsRemainMappable() {
        val test = InstrumentationRegistry.getInstrumentation()
        val app = test.targetContext.assets
        assertTrue(app.list("flood_demo").isNullOrEmpty())
        assertFalse(test.context.assets.list("flood_demo/ba_side").isNullOrEmpty())
        for (file in listOf("wheel_detector.onnx", "floodwatch_model.tflite")) {
            app.openFd(file).use { assertTrue(it.length > 0L) }
        }
    }

    @Test
    fun residentFloodClassifierLoadsAndRunsWithBundledPhoto() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val photo = test.context.assets.open("flood_demo/ba_side/0.jpg").use {
            requireNotNull(BitmapFactory.decodeStream(it))
        }
        try {
            val score = com.example.floodwatch.ml.FloodClassifier.predict(context, photo)
            assertTrue(score.isFinite() && score in 0f..1f)
            assertEquals(score, com.example.floodwatch.ml.FloodClassifier.predict(context, photo), 0.0001f)
        } finally {
            photo.recycle()
        }
    }

    /** Smoke test for loading the packaged ONNX model, not a depth accuracy benchmark. */
    @Test
    fun analyzesBundledPhotosAndReturnsConsistentResults() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        for (name in listOf("ba_front/0.jpg", "ba_side/0.jpg")) {
            val bitmap = test.context.assets.open("flood_demo/" + name).use {
                requireNotNull(BitmapFactory.decodeStream(it))
            }
            val result = runBlocking { WheelAnalysis.analyze(context, bitmap) }
            assertTrue(result.description.isNotBlank())
            assertEquals(bitmap.width, result.preview.width)
            assertEquals(bitmap.height, result.preview.height)
            assertEquals(result.wheelCount > 0, result.highestConfidence != null)
            result.highestConfidence?.let { assertTrue(it in 0f..1f) }
            assertEquals(result.estimatedDepthCm != null, result.submergedFraction != null)
            result.submergedFraction?.let { assertTrue(it in 0f..1f) }
            result.estimatedDepthCm?.let { assertTrue(it in 0f..60f) }
            test.sendStatus(0, Bundle().apply {
                putString("stream", "\n" + name + ": wheels=" + result.wheelCount +
                    ", depth output=" + (result.estimatedDepthCm != null) + "\n")
            })
            result.preview.recycle()
            bitmap.recycle()
        }
    }
}
