package com.example.floodwatch

import com.example.floodwatch.ml.WheelDetections

import org.junit.Assert.*
import org.junit.Test

class WheelDetectionsTest {
    @Test fun ignoresUnusedAndBackgroundScores() {
        val result = WheelDetections.decode(arrayOf(floatArrayOf(.5f,.5f,.2f,.2f)),
            arrayOf(floatArrayOf(10f,-10f,10f)))
        assertTrue(result.isEmpty())
    }
    @Test fun decodesNormalizedCenterBoxesAndSuppressesDuplicates() {
        val result = WheelDetections.decode(
            arrayOf(floatArrayOf(.5f,.5f,.2f,.4f), floatArrayOf(.5f,.5f,.2f,.4f), floatArrayOf(.1f,.1f,.1f,.1f)),
            arrayOf(floatArrayOf(-10f,2f,-10f),floatArrayOf(-10f,1f,-10f),floatArrayOf(-10f,1f,-10f)))
        assertEquals(2,result.size)
        assertEquals(.4f,result[0].left,.0001f)
        assertEquals(.3f,result[0].top,.0001f)
        assertEquals(.880797f,result[0].score,.0001f)
    }
    @Test fun rejectsInvalidBoxes() {
        assertTrue(WheelDetections.decode(arrayOf(floatArrayOf(Float.NaN,.5f,.2f,.2f)),
            arrayOf(floatArrayOf(0f,5f,0f))).isEmpty())
    }

    private fun box(x: Float, y: Float, w: Float = .1f, h: Float = .2f) =
        WheelDetections.Box(x-w/2, y-h/2, x+w/2, y+h/2, .9f)

    @Test fun singleReferenceNeedsTheSameWheelAfterReflection() {
        val wheel = box(.25f, .50f)
        val reflected = box(.75f, .50f)
        fun accepts(vararg mirrored: WheelDetections.Box) =
            WheelDetections.confirmedSingle(wheel, 640, 480) { mirrored.toList() }
        assertTrue(accepts(reflected))
        assertFalse(accepts(wheel))
        assertTrue(accepts(reflected.copy(score = .60f)))
        assertFalse(accepts(reflected.copy(score = .59f)))
        assertFalse(accepts(box(.74f, .50f).copy(score = .70f)))
        assertTrue(accepts(wheel, reflected))
        assertFalse(accepts())
    }

    @Test fun onlyOneUsableReferenceWinsEvenWithOtherVehicles() {
        val best = box(.25f, .50f)
        val weaker = box(.75f, .50f).copy(score = .82f)
        val clipped = best.copy(left = 0f, score = .95f)
        assertEquals(best, WheelDetections.selectOne(listOf(clipped, weaker, best), 640, 480))
        assertNull(WheelDetections.selectOne(listOf(best.copy(score = .55f)), 640, 480))
    }

    @Test fun weakOrClippedWheelsNeverBecomeSingleReferences() {
        val wheel = box(.25f, .50f)
        for (candidate in listOf(wheel.copy(left = 0f), wheel.copy(score = .79f), box(.5f, .5f, .02f, .03f))) {
            assertFalse(WheelDetections.confirmedSingle(candidate, 640, 480) { error("Unexpected reflection") })
        }
    }

    @Test fun loneOrOverlappingBoxesDoNotConfirmTires() {
        val a = box(.25f, .50f)
        assertTrue(WheelDetections.paired(listOf(a), 640, 480).isEmpty())
        assertTrue(WheelDetections.paired(listOf(a, box(.27f,.52f)), 640, 480).isEmpty())
    }

    @Test fun compatiblePairRetainsOrderAndIgnoresUnrelatedRegion() {
        val pair = listOf(box(.25f,.50f), box(.65f,.55f))
        val boxes = listOf(box(.5f,.12f)) + pair
        assertEquals(pair, WheelDetections.paired(boxes,640,480))
        assertEquals(pair, WheelDetections.paired(pair,480,640))
    }

    @Test fun clippedTinyMismatchedAndVerticalCandidatesAreRejected() {
        val a = box(.25f,.5f)
        for (b in listOf(box(.97f,.51f),box(.25f,.85f),box(.64f,.5f,.02f,.03f),
            box(.65f,.5f,.15f,.4f),box(.65f,.5f,.3f,.2f))) {
            assertTrue(WheelDetections.paired(listOf(a, b),640,480).isEmpty())
        }
    }

    private val body = WheelDetections.Box(.12f, .22f, .86f, .78f, .8f)
    private val left = box(.27f, .65f, .115f, .16f).copy(score = .77f)
    private val right = box(.70f, .65f, .115f, .16f)

    private fun match(wheels: List<WheelDetections.Box>, vararg bodies: WheelDetections.Box) =
        WheelDetections.sameVehicle(wheels, 800, 600) { bodies.toList() }

    @Test fun skipsVehicleDetectorUnlessThereIsPotentialPair() {
        val result = WheelDetections.sameVehicle(listOf(left), 800, 600) {
            error("A single candidate does not need a vehicle inference")
        }
        assertTrue(result.isEmpty())
    }

    @Test fun oneSideViewKeepsOnlyItsPairHighestConfidenceFirst() {
        val unrelated = box(.05f, .63f, .08f, .16f).copy(score = .99f)
        assertEquals(listOf(right, left), match(listOf(unrelated, left, right), body))
    }

    @Test fun alignedTiresOnTwoSeparateCarsCannotFormPair() {
        val wheels = listOf(left, right)
        assertEquals(2, WheelDetections.paired(wheels, 800, 600).size)
        assertTrue(match(wheels, body.copy(right = .48f), body.copy(left = .52f)).isEmpty())
    }

    @Test fun philippineTrafficRegressionRejectsTwoDifferentVehicles() {
        // Approximate normalized wheel boxes from p04_008 and two independent vehicle detections.
        val wheels = listOf(WheelDetections.Box(.249f, .583f, .337f, .782f, .8f),
            WheelDetections.Box(.801f, .531f, .904f, .792f, .924f))
        assertEquals(2, WheelDetections.paired(wheels, 2048, 1536).size)
        val result = WheelDetections.sameVehicle(wheels, 2048, 1536) {
            listOf(WheelDetections.Box(.088f, .248f, .344f, .714f, .5f),
                WheelDetections.Box(.795f, .275f, 1f, .776f, .5f))
        }
        assertTrue(result.isEmpty())
    }

    @Test fun uncertainOwnershipNeverFallsBackToGeometry() {
        val wheels = listOf(left, right)
        assertTrue(match(wheels).isEmpty())
        assertTrue(match(wheels, body.copy(score = .49f)).isEmpty())
        assertTrue(match(wheels, body, body.copy(right = .45f, score = .4f)).isEmpty())
        assertTrue(match(wheels, body, body).isEmpty())
        assertTrue(match(wheels + box(.5f, .65f, .11f, .16f), body).isEmpty())
    }

    @Test fun faceOnBodyAndWindowCandidatesAreNotSideViews() {
        assertTrue(match(listOf(left, right), body.copy(top = .05f, left = .20f, right = .76f)).isEmpty())
        // Two nearly level corners on a foreshortened vehicle, as in the footbridge scene.
        assertTrue(match(listOf(left, right.copy(top = .58f, bottom = .74f)),
            body.copy(left = .18f, right = .81f)).isEmpty())
        assertTrue(match(listOf(box(.27f, .36f), box(.70f, .36f)), body).isEmpty())
        assertTrue(match(listOf(box(.27f, .46f), box(.70f, .46f)), body).isEmpty())
    }

    @Test fun obliqueSideCanHaveOneHigherTireButStillNeedsOneOwner() {
        val car = WheelDetections.Box(.10f, .13f, .90f, .90f, .75f)
        val wheels = listOf(box(.24f, .44f, .12f, .26f), box(.61f, .73f, .12f, .26f))
        assertEquals(wheels, match(wheels, car))
        assertTrue(match(wheels, car.copy(right = .42f), car.copy(left = .43f)).isEmpty())
    }

    @Test fun multipleReferenceCarsAreAmbiguous() {
        val first = WheelDetections.Box(.02f, .20f, .48f, .50f, .92f)
        val second = first.copy(left = .52f, right = .98f)
        val tires = listOf(.10f, .38f, .60f, .88f).map { box(it, .43f, .07f, .12f) }
        assertEquals(2, match(tires.take(2), first).size)
        assertEquals(2, match(tires.takeLast(2), second).size)
        assertTrue(match(tires, first, second).isEmpty())
    }
}
