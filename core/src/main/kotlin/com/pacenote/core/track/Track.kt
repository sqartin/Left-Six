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

/** What the tyres are on. [grip] scales every tyre force; [drag] is rolling resistance in m/s² per m/s. */
enum class Surface(val grip: Float, val drag: Float, val rough: Float, val label: String) {
    ASPHALT(1.0f, 0.00f, 0.05f, "tarmac"),
    GRAVEL(0.78f, 0.02f, 0.45f, "gravel"),
    MUD(0.55f, 0.10f, 0.6f, "mud"),
    WET(0.72f, 0.01f, 0.05f, "wet tarmac"),
    SNOW(0.42f, 0.025f, 0.3f, "snow"),
    /** Off the road: the verge. Not a road surface a stage can be laid in. */
    GRASS(0.5f, 0.22f, 0.9f, "grass"),
    /** Standing water over whatever is underneath. */
    FORD(0.5f, 0.45f, 0.3f, "water"),
    /** Sheet ice: a road surface a stage can be laid in, and the slipperiest thing there is. */
    ICE(0.3f, 0.004f, 0.04f, "ice"),
}

/** What is beyond the shoulder on one side of the road. */
enum class Edge { BANK, WALL, CLIFF }

/** What the land beside the road looks like; the renderer dresses the stage from it. */
enum class Scenery { FIELDS, VILLAGE, FARM, ROCK, WOODS }

enum class AnimalKind(val halfSize: Float, val walk: Float) { SHEEP(0.6f, 1.6f), COW(1.0f, 1.1f), DEER(0.7f, 3.2f) }

/** An animal that starts across the road when the car gets near. [from] is the side it starts on. */
data class AnimalSpec(val id: Int, val kind: AnimalKind, val s: Float, val from: Side)

/** Where a point in the world sits relative to the road. */
class TrackPos(var s: Float = 0f, var lat: Float = 0f)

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
    private val elevations: FloatArray,
    private val surfaces: ByteArray,
    private val leftEdges: ByteArray,
    private val rightEdges: ByteArray,
    private val sceneries: ByteArray,
    /** Downward curvature of the road over each jump, per metre; zero everywhere else. */
    private val jumpBends: FloatArray,
    val animals: List<AnimalSpec>,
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

    fun elevationAt(s: Float): Float = lerp(elevations, s)

    /** Rise over run: positive is uphill in the direction of travel. */
    fun gradeAt(s: Float): Float {
        val i = index(s).coerceAtMost(elevations.size - 2)
        return (elevations[i + 1] - elevations[i]) / STEP
    }

    fun surfaceAt(s: Float): Surface = SURFACES[surfaces[index(s)].toInt()]
    fun edgeAt(s: Float, side: Side): Edge = EDGES[(if (side == Side.LEFT) leftEdges else rightEdges)[index(s)].toInt()]
    fun sceneryAt(s: Float): Scenery = SCENERIES[sceneries[index(s)].toInt()]

    /**
     * Share of the car's weight still on its tyres at [s] going [speed] m/s: 1 on the ground,
     * down to [AIRBORNE_LOAD] where a jump's brow throws it into the air. Only jumps do this;
     * an ordinary crest never lifts the car.
     */
    fun loadAt(s: Float, speed: Float): Float {
        val bend = lerp(jumpBends, s)
        if (bend <= 0f) return 1f
        return (1f - speed * speed * bend / GRAVITY).coerceIn(AIRBORNE_LOAD, 1f)
    }

    private fun index(s: Float): Int = (s / STEP + 0.5f).toInt().coerceIn(0, xs.size - 1)

    /**
     * Finds where world point ([x], [y]) is along and across the road, searching [reach] metres
     * either side of [hint]. A car only ever moves a few centimetres a tick, so the hint is its
     * last known distance.
     */
    fun project(x: Float, y: Float, hint: Float, out: TrackPos, reach: Float = 30f) {
        val from = ((hint - reach) / STEP).toInt().coerceIn(0, xs.size - 2)
        val to = ((hint + reach) / STEP).toInt().coerceIn(0, xs.size - 2)
        var best = Float.MAX_VALUE
        for (i in from..to) {
            val ax = xs[i]
            val ay = ys[i]
            val dx = xs[i + 1] - ax
            val dy = ys[i + 1] - ay
            val len2 = dx * dx + dy * dy
            val t = (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0f, 1f)
            val px = ax + dx * t - x
            val py = ay + dy * t - y
            val d2 = px * px + py * py
            if (d2 < best) {
                best = d2
                out.s = (i + t) * STEP
                // Right of travel is positive: the cross product of the road direction and the offset.
                out.lat = ((x - ax) * dy - (y - ay) * dx) / kotlin.math.sqrt(len2)
            }
        }
    }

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

        /** What is left on the tyres in the air: enough to keep the sums sane, not enough to steer. */
        const val AIRBORNE_LOAD = 0.12f
        private const val GRAVITY = 9.81f

        private val SURFACES = Surface.entries
        private val EDGES = Edge.entries
        private val SCENERIES = Scenery.entries
    }
}
