package com.example.floodwatch

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.floodwatch.ml.FloodClassifier
import com.example.floodwatch.ml.VehicleDetector
import com.example.floodwatch.ml.WheelAnalysis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WheelModelTest {
    @Test fun portraitReviewRequiresTwoMirroredViewsOnOneSide() {
        val full = .28864f
        // A strong middle view on the left and upper view on the right are not a pair.
        assertNull(FloodClassifier.portraitHint(500, 667, full) { box ->
            if ((box.left == 50) == (box.top == 183)) .90f else .69f
        })
        assertNull(FloodClassifier.portraitHint(500, 667, full) {
            FloodClassifier.corroborated(.91f) { .69f }
        })
        val hint = FloodClassifier.portraitHint(500, 667, full) { box ->
            assertTrue(Rect(0, 0, 500, 667).contains(box))
            if (box.left == 150) FloodClassifier.corroborated(.85f) { .71f } else null
        }
        assertEquals(.71f, requireNotNull(hint), .0001f)
        val review = FloodClassifier.Assessment(full, hint)
        assertTrue(review.possibleFlood)
        assertFalse(review.supportsDepth)
        assertFalse(WheelAnalysis.allowDepth(review.supportsDepth, .99f))
    }

    @Test fun portraitReviewSkipsUnrelatedFrames() {
        for (full in listOf(.199f, .40f, Float.NaN)) {
            assertNull(FloodClassifier.portraitHint(500, 667, full) { error("Unexpected crop") })
        }
        for ((w, h) in listOf(667 to 500, 500 to 500, 191 to 500)) {
            assertNull(FloodClassifier.portraitHint(w, h, .25f) { error("Unexpected crop") })
        }
    }

    @Test
    fun dryRoadDoesNotPublishWheelDepth() {
        val test = InstrumentationRegistry.getInstrumentation()
        val photo = test.context.assets.open("flood_demo/ba_side/0.jpg").use {
            requireNotNull(BitmapFactory.decodeStream(it))
        }
        val score = com.example.floodwatch.ml.FloodClassifier.predict(test.targetContext, photo)
        val detected = score >= com.example.floodwatch.ml.FloodClassifier.THRESHOLD
        val wheel = runBlocking { WheelAnalysis.analyze(test.targetContext, photo, score) }
        assertNull(wheel.estimatedDepthCm)
        test.sendStatus(0, Bundle().apply {
            putString("stream", "flood=$score wheel=" + wheel.highestConfidence + " raw=" + wheel.estimatedDepthCm)
        })
        assertFalse(WheelAnalysis.allowDepth(detected, wheel.highestConfidence))
        wheel.preview.recycle()
        photo.recycle()
    }

    @Test
    fun displayRequiresPositiveFloodAndSufficientWheelConfidence() {
        assertFalse(WheelAnalysis.allowDepth(false, 0.99f))
        assertFalse(WheelAnalysis.allowDepth(true, null))
        assertFalse(WheelAnalysis.allowDepth(true, 0.538f))
        assertFalse(WheelAnalysis.allowDepth(true, 0.599f))
        assertFalse(WheelAnalysis.allowDepth(true, Float.NaN))
        assertFalse(WheelAnalysis.allowDepth(true, 1.1f))
        assertTrue(WheelAnalysis.allowDepth(true, 0.60f))
        assertTrue(WheelAnalysis.allowDepth(true, 0.90f))
    }

    @Test
    fun demoPhotosAreTestOnlyAndModelsRemainMappable() {
        val test = InstrumentationRegistry.getInstrumentation()
        val app = test.targetContext.assets
        assertTrue(app.list("flood_demo").isNullOrEmpty())
        assertFalse(test.context.assets.list("flood_demo/ba_side").isNullOrEmpty())
        for (file in listOf("wheel_detector.onnx", "floodwatch_model.tflite", "efficientdet_lite0.tflite")) {
            app.openFd(file).use { assertTrue(it.length > 0L) }
        }
    }

    @Test fun vehicleModelFindsRightHandTrafficInWidePhoto() {
        val test = InstrumentationRegistry.getInstrumentation()
        val photo = test.context.assets.open("flood_demo/tudela/0.jpg").use {
            requireNotNull(BitmapFactory.decodeStream(it))
        }
        try {
            val bodies = VehicleDetector.detect(test.targetContext, photo)
            assertTrue("Expected a vehicle on the right: $bodies", bodies.any { it.left > .60f })
            for (body in bodies) {
                assertTrue(body.left >= 0f && body.left < body.right && body.right <= 1f)
                assertTrue(body.top >= 0f && body.top < body.bottom && body.bottom <= 1f)
            }
        } finally { photo.recycle() }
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
            val score = FloodClassifier.assess(context, bitmap).fullScore
            val result = runBlocking { WheelAnalysis.analyze(context, bitmap, score) }
            assertTrue(result.description.isNotBlank())
            assertEquals(bitmap.width, result.preview.width)
            assertEquals(bitmap.height, result.preview.height)
            assertTrue(result.wheelCount in 0..1)
            if (score < .60f) assertNull(result.estimatedDepthCm)
            if (result.wheelCount > 0) assertFalse(bitmap.sameAs(result.preview))
            if (result.wheelCount == 1 && result.estimatedDepthCm != null) {
                assertTrue(requireNotNull(result.highestConfidence) >= .80f)
            }
            assertEquals(result.wheelCount > 0, result.highestConfidence != null)
            if (result.wheelCount == 0) {
                assertNull(result.estimatedDepthCm)
                assertNull(result.submergedFraction)
                assertTrue(bitmap.sameAs(result.preview))
            }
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

    @Test fun cropOnlyEvidenceCannotEnableDepth() {
        val local = com.example.floodwatch.ml.FloodClassifier.Assessment(.12f, .91f)
        assertTrue(local.possibleFlood)
        assertFalse(local.supportsDepth)
        assertFalse(WheelAnalysis.allowDepth(local.supportsDepth, .99f))
        assertFalse(com.example.floodwatch.ml.FloodClassifier.Assessment(.1f, .2f).possibleFlood)
        assertTrue(com.example.floodwatch.ml.FloodClassifier.Assessment(.8f).supportsDepth)
    }

    @Test fun regionalReviewKeepsLegacyViewsFirstAndStaysInBounds() {
        val legacy = listOf(Rect(0, 160, 640, 480), Rect(200, 240, 440, 480))
        assertEquals(legacy, FloodClassifier.reviewRegions(640, 480, .099f))
        val extended = FloodClassifier.reviewRegions(640, 480, .10f)
        assertEquals(legacy, extended.take(2))
        assertEquals(listOf(Rect(0, 240, 240, 480), Rect(400, 240, 640, 480),
            Rect(200, 180, 440, 420), Rect(0, 0, 480, 480), Rect(160, 0, 640, 480)),
            extended.drop(2))
        for ((w, h) in listOf(192 to 192, 501 to 667, 2048 to 971, 501 to 501)) {
            val regions = FloodClassifier.reviewRegions(w, h, .25f)
            assertEquals(if (w > h) 7 else 5, regions.size)
            assertEquals(regions.size, regions.distinct().size)
            assertTrue(regions.all { !it.isEmpty && Rect(0, 0, w, h).contains(it) })
        }
        assertTrue(FloodClassifier.reviewRegions(191, 500, .25f).isEmpty())
        assertTrue(FloodClassifier.reviewRegions(640, 480, .4f).isEmpty())
        assertTrue(FloodClassifier.reviewRegions(640, 480, Float.NaN).isEmpty())
    }

    @Test fun eachRegionRequiresItsOwnMirrorAndNeverAuthorizesDepth() {
        assertNull(FloodClassifier.corroborated(.5999f) { error("Unnecessary mirror") })
        assertNull(FloodClassifier.corroborated(.98f) { .5999f })
        assertNull(FloodClassifier.corroborated(.99f) { Float.NaN })
        val local = FloodClassifier.corroborated(.96f) { .60f }
        assertEquals(.60f, requireNotNull(local), .0001f)
        val review = FloodClassifier.Assessment(.3999f, local)
        assertTrue(review.possibleFlood)
        assertFalse(review.supportsDepth)
        assertFalse(WheelAnalysis.allowDepth(review.supportsDepth, 1f))
        assertTrue(FloodClassifier.Assessment(.4f).supportsDepth)
    }

    @Test fun demoDryReferencesDoNotTriggerFloodOrCm() {
        val test = InstrumentationRegistry.getInstrumentation()
        for (group in listOf("ba_front", "ba_side", "tudela")) {
            val photo = test.context.assets.open("flood_demo/$group/0.jpg").use {
                requireNotNull(BitmapFactory.decodeStream(it))
            }
            try {
                val a = com.example.floodwatch.ml.FloodClassifier.assess(test.targetContext, photo)
                assertFalse(group, a.possibleFlood)
                assertFalse(group, a.supportsDepth)
            } finally { photo.recycle() }
        }
    }
}
