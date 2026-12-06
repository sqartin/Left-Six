package com.pacenote.core.track

import kotlin.math.cos
import kotlin.math.sin

/**
 * Conventions used across the whole game:
 *  - `s` is distance along the stage centreline in metres.
 *  - `lat` is lateral offset from the centreline in metres, positive to the RIGHT of travel.
 *  - curvature is 1/radius, positive when the road turns RIGHT.
 *  - world space is x east / y north, heading measured counter-clockwise from +x.
 */
enum class Side(val sign: Int) {
    LEFT(-1), CENTER(0), RIGHT(1);

    fun mirrored(): Side = when (this) {
        LEFT -> RIGHT
        RIGHT -> LEFT
        CENTER -> CENTER
    }
}

enum class HazardType(val solid: Boolean) {
    ROCK(true),
    LOG(true),
    BARRIER(true),
    ROADBLOCK(true),
    WATER(false),
}

/** An axis-aligned box in track space: centre ([s], [lat]) with half extents along and across the road. */
data class Hazard(
    val id: Int,
    val type: HazardType,
    val s: Float,
    val lat: Float,
    val halfLength: Float,
    val halfWidth: Float,
) {
    val startS: Float get() = s - halfLength
    val endS: Float get() = s + halfLength
}

/** A stretch where a median splits the road in two and only the [open] branch gets through. */
data class Fork(val start: Float, val end: Float, val open: Side)

data class Checkpoint(val s: Float, val bonus: Float)

class Track internal constructor(
    val name: String,
    val length: Float,
    val startS: Float,
    val finishS: Float,
    val baseHalfWidth: Float,
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val headings: FloatArray,
    private val curvatures: FloatArray,
    private val halfWidths: FloatArray,
    /** Sorted by [Hazard.startS]; a hazard's id is its index here. */
    val hazards: List<Hazard>,
    val forks: List<Fork>,
    val checkpoints: List<Checkpoint>,
    val notes: List<PaceNote>,
) {
    val sampleCount: Int get() = xs.size

    fun centerX(s: Float): Float = lerp(xs, s)
    fun centerY(s: Float): Float = lerp(ys, s)
    fun headingAt(s: Float): Float = lerp(headings, s)
    fun curvatureAt(s: Float): Float = lerp(curvatures, s)
    fun halfWidthAt(s: Float): Float = lerp(halfWidths, s)

    fun worldX(s: Float, lat: Float): Float = centerX(s) + sin(headingAt(s)) * lat
    fun worldY(s: Float, lat: Float): Float = centerY(s) - cos(headingAt(s)) * lat

    fun forkAt(s: Float): Fork? {
        for (i in forks.indices) {
            val f = forks[i]
            if (s >= f.start && s <= f.end) return f
        }
        return null
    }

    private fun lerp(a: FloatArray, s: Float): Float {
        val f = (s / STEP).coerceIn(0f, (a.size - 1).toFloat())
        val i = f.toInt().coerceAtMost(a.size - 2)
        val t = f - i
        return a[i] + (a[i + 1] - a[i]) * t
    }

    companion object {
        /** Spacing of the precomputed centreline samples, in metres. */
        const val STEP = 2f

        /** Half width of the solid median inside a fork. */
        const val MEDIAN_HALF_WIDTH = 0.6f

        /** Drivable rough ground either side of the road before the bank. */
        const val SHOULDER = 3f
    }
}
