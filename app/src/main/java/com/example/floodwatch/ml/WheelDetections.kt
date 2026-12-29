package com.example.floodwatch.ml

import kotlin.math.exp

internal object WheelDetections {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float, val score: Float)

    // COCO annotations use category 1. Slot 0 is unused; slot 2 is background.
    fun decode(coordinates: Array<FloatArray>, logits: Array<FloatArray>): List<Box> {
        require(coordinates.size == logits.size)
        val candidates = coordinates.indices.mapNotNull { i ->
            val b = coordinates[i]
            require(b.size == 4 && logits[i].size == 3)
            val score = (1.0 / (1.0 + exp(-logits[i][1].toDouble()))).toFloat()
            if (!score.isFinite() || score < .4f || b.any { !it.isFinite() } || b[2] <= 0 || b[3] <= 0) return@mapNotNull null
            val box = Box((b[0] - b[2]/2).coerceIn(0f,1f), (b[1] - b[3]/2).coerceIn(0f,1f),
                (b[0] + b[2]/2).coerceIn(0f,1f), (b[1] + b[3]/2).coerceIn(0f,1f), score)
            box.takeIf { it.right > it.left && it.bottom > it.top }
        }.sortedByDescending { it.score }
        val kept = mutableListOf<Box>()
        for (box in candidates) if (kept.none { iou(it, box) > .5f }) kept.add(box)
        return kept
    }

    /**
     * Cheap prefilter only. Similar sizes and alignment do not establish ownership.
     * Geometry is in original image pixels.
     */
    fun paired(boxes: List<Box>, width: Int, height: Int): List<Box> {
        require(width > 0 && height > 0)
        fun Box.h() = (bottom - top) * height
        fun Box.w() = (right - left) * width
        val usable = boxes.filter {
            it.left > 0f && it.top > 0f && it.right < 1f && it.bottom < 1f &&
                it.h() >= 16f && it.w() >= 16f && it.w() / it.h() in 0.25f..1.4f
        }
        return usable.filter { a ->
            usable.any { b ->
                if (a === b) return@any false
                val span = maxOf(a.h(), b.h())
                if (span > 1.6f * minOf(a.h(), b.h())) return@any false
                val dx = kotlin.math.abs((a.left + a.right) - (b.left + b.right)) * width / 2f
                val dy = kotlin.math.abs((a.top + a.bottom) - (b.top + b.bottom)) * height / 2f
                dx in (0.8f * span)..(5.5f * span) && dx >= (a.w() + b.w()) / 2f &&
                    dy <= minOf(dx, 1.25f * span)
            }
        }
    }

    /**
     * Never measure across different vehicles. Only invoke the second model if a
     * pair is possible. Boxes are normalized to the same unannotated image.
     * Vehicle containment is evidence, not a guarantee of identity or tire size.
     */
    fun sameVehicle(
        boxes: List<Box>, width: Int, height: Int, detectVehicles: () -> List<Box>
    ): List<Box> {
        val candidates = paired(boxes, width, height)
        if (candidates.size < 2) return emptyList()
        val vehicles = detectVehicles()
        val groups = candidates.mapNotNull { wheel ->
            // Even a weaker overlapping detection makes the assignment ambiguous.
            val owner = vehicles.singleOrNull { it.supports(wheel) } ?: return@mapNotNull null
            if (owner.score !in .50f..1f) return@mapNotNull null
            owner to wheel
        }.groupBy({ it.first }, { it.second })

        val matches = groups.mapNotNull { (vehicle, wheels) ->
            // A prefiltered wheel might have been compatible only with a wheel
            // on another car. Recheck geometry within this exact group.
            if (wheels.size != 2 || paired(wheels, width, height).size != 2) return@mapNotNull null
            val (a, b) = wheels
            val dx = kotlin.math.abs(a.cx - b.cx)
            val dy = kotlin.math.abs(a.cy - b.cy)
            if (dx / (vehicle.right - vehicle.left) !in 0.30f..0.85f) return@mapNotNull null
            // In elevated/oblique shots the far tire may project above mid-height.
            // Require the pair as a whole to be in the lower part of the body.
            val bodyHeight = vehicle.bottom - vehicle.top
            if ((a.cy + b.cy) * .5f < vehicle.top + .55f * bodyHeight) return@mapNotNull null
            // Avoid two level front/rear corners in a head-on view. A narrower
            // car can still show its side at an angle with offset wheel centers.
            val aspect = (vehicle.right - vehicle.left) * width / (bodyHeight * height)
            if (aspect < 1f || (aspect < 1.6f && dy * height < .20f * dx * width)) return@mapNotNull null
            wheels.sortedByDescending { it.score }
        }
        // Do not silently select between multiple plausible reference vehicles.
        return matches.singleOrNull().orEmpty()
    }

    private fun Box.usable(width: Int, height: Int): Boolean {
        val w = (right - left) * width
        val h = (bottom - top) * height
        return left > 0 && top > 0 && right < 1 && bottom < 1 &&
            minOf(w, h) >= 40f && w / h in .65f..1.35f
    }

    // Show just one box. Prefer a usable reference over a clipped preview-only wheel.
    fun selectOne(boxes: List<Box>, width: Int, height: Int): Box? {
        val visible = boxes.filter { it.score in .60f..1f }
        return visible.filter { it.usable(width, height) }.maxByOrNull { it.score }
            ?: visible.maxByOrNull { it.score }
    }

    /** Confirm the selected wheel at the same position, never against a different tire. */
    fun confirmedSingle(wheel: Box, width: Int, height: Int, mirrored: () -> List<Box>): Boolean {
        if (wheel.score !in .80f..1f || !wheel.usable(width, height)) return false
        return mirrored().any { other ->
            if (other.score !in .60f..1f || !other.usable(width, height)) return@any false
            val overlap = iou(wheel, other.copy(left = 1f - other.right, right = 1f - other.left))
            // A weaker mirror requires substantially tighter spatial agreement.
            overlap >= (if (other.score >= .80f) .75f else .90f)
        }
    }

    private val Box.cx get() = (left + right) * .5f
    private val Box.cy get() = (top + bottom) * .5f

    private fun Box.supports(wheel: Box): Boolean {
        val height = bottom - top
        if (height <= 0 || wheel.cx !in left..right) return false
        if ((wheel.cy - top) / height !in (1f / 3f)..1f) return false
        if ((wheel.bottom - wheel.top) / height !in 0.10f..0.65f) return false
        // A tire can extend past the predicted body, but not mostly outside it.
        val overlapW = minOf(right, wheel.right) - maxOf(left, wheel.left)
        val overlapH = minOf(bottom, wheel.bottom) - maxOf(top, wheel.top)
        return overlapW * overlapH >= .5f * (wheel.right - wheel.left) * (wheel.bottom - wheel.top)
    }

    private fun iou(a: Box, b: Box): Float {
        val intersection = (minOf(a.right,b.right)-maxOf(a.left,b.left)).coerceAtLeast(0f) *
            (minOf(a.bottom,b.bottom)-maxOf(a.top,b.top)).coerceAtLeast(0f)
        return intersection / ((a.right-a.left)*(a.bottom-a.top)+(b.right-b.left)*(b.bottom-b.top)-intersection)
    }
}
