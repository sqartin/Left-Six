package com.pacenote.core.track

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Describes a stage as a run of straights and arcs with hazards hung along it.
 *
 * Hazards are placed [ahead] of the build cursor, i.e. the end of the road laid so far, so a
 * stage reads top to bottom in driving order:
 *
 * ```
 * TrackBuilder("Example", halfWidth = 4.5f)
 *     .rock(ahead = 120f, lat = 2f)   // 120 m into the straight below
 *     .straight(300f)
 *     .right(30f, 90f)
 *     .finish()
 *     .build(seed)
 * ```
 *
 * Anything marked `mirror` is flipped left/right by the seed, so the navigator has to read the
 * roadbook every run instead of the driver memorising the stage.
 */
class TrackBuilder(private val name: String, private val halfWidth: Float) {

    private class Section(
        val start: Float, val length: Float, val curvature: Float,
        val surface: Surface, val grade: Float, val halfWidth: Float,
        val left: Edge, val right: Edge, val scenery: Scenery,
    )
    private class AnimalPlan(val s: Float, val kind: AnimalKind)
    private class MarkSpec(val s: Float, val kind: NoteKind, val number: Int)
    private class TurnSpec(val s: Float, val dir: Side, val radius: Float, val angleDeg: Float)
    private class RockSpec(val s: Float, val lat: Float, val mirror: Boolean)
    private class SideSpec(val s: Float, val keep: Side, val mirror: Boolean)
    private class WaterSpec(val s: Float, val length: Float)
    private class ForkSpec(val s: Float, val length: Float)

    private val sections = ArrayList<Section>()
    private val turns = ArrayList<TurnSpec>()
    private val rocks = ArrayList<RockSpec>()
    private val logs = ArrayList<SideSpec>()
    private val gates = ArrayList<SideSpec>()
    private val waters = ArrayList<WaterSpec>()
    private val forkSpecs = ArrayList<ForkSpec>()
    private val checkpoints = ArrayList<Checkpoint>()
    private val animalPlans = ArrayList<AnimalPlan>()
    private val marks = ArrayList<MarkSpec>()
    private var cursor = 0f
    private var surface = Surface.GRAVEL
    private var grade = 0f
    private var width = halfWidth
    private var leftEdge = Edge.BANK
    private var rightEdge = Edge.BANK
    private var scenery = Scenery.FIELDS

    /** Everything laid after this is on [surface]. The navigator gets a note where it changes. */
    fun surface(surface: Surface) = apply {
        if (surface != this.surface && cursor > 0f) marks += MarkSpec(cursor, NoteKind.SURFACE, surface.ordinal)
        this.surface = surface
    }

    /** Slope of everything laid after this, in percent; positive climbs. */
    fun slope(percent: Float) = apply { grade = percent / 100f }

    /** Half width of everything laid after this; the road tapers to it. */
    fun width(halfWidth: Float) = apply {
        if (halfWidth < width - 0.7f) marks += MarkSpec(cursor, NoteKind.NARROW, 0)
        width = halfWidth
    }

    fun edges(left: Edge, right: Edge) = apply {
        leftEdge = left
        rightEdge = right
    }

    fun scenery(scenery: Scenery) = apply { this.scenery = scenery }

    /** An animal that wanders across the road as the car arrives; the seed picks its side. */
    fun animal(ahead: Float, kind: AnimalKind) = apply { animalPlans += AnimalPlan(cursor + ahead, kind) }
    private var finishS = -1f

    /** Distance laid so far; handy when tuning a stage. */
    val laid: Float get() = cursor

    fun straight(length: Float) = apply {
        sections += section(length, 0f)
        cursor += length
    }

    fun left(radius: Float, angleDeg: Float) = turn(Side.LEFT, radius, angleDeg)
    fun right(radius: Float, angleDeg: Float) = turn(Side.RIGHT, radius, angleDeg)

    fun turn(dir: Side, radius: Float, angleDeg: Float) = apply {
        require(dir != Side.CENTER) { "a turn goes left or right" }
        val length = radius * angleDeg * DEG_TO_RAD
        turns += TurnSpec(cursor, dir, radius, angleDeg)
        sections += section(length, dir.sign / radius)
        cursor += length
    }

    private fun section(length: Float, curvature: Float) =
        Section(cursor, length, curvature, surface, grade, width, leftEdge, rightEdge, scenery)

    fun rock(ahead: Float, lat: Float, mirror: Boolean = true) = apply {
        rocks += RockSpec(cursor + ahead, lat, mirror)
    }

    /** A fallen tree across most of the road; [keep] is the side left open. */
    fun log(ahead: Float, keep: Side, mirror: Boolean = true) = apply {
        require(keep != Side.CENTER) { "a log leaves the left or right open" }
        logs += SideSpec(cursor + ahead, keep, mirror)
    }

    /** Two barriers with one car-wide opening at [keep]. */
    fun gate(ahead: Float, keep: Side, mirror: Boolean = true) = apply {
        gates += SideSpec(cursor + ahead, keep, mirror)
    }

    /** Standing water across the whole road: slow and slippery, no damage. */
    fun water(ahead: Float, length: Float) = apply {
        waters += WaterSpec(cursor + ahead, length)
    }

    /** A split in the road; the seed decides which branch is blocked. */
    fun fork(ahead: Float, length: Float = 90f) = apply {
        forkSpecs += ForkSpec(cursor + ahead, length)
    }

    fun checkpoint(bonus: Float, ahead: Float = 0f) = apply {
        checkpoints += Checkpoint(cursor + ahead, bonus)
    }

    fun finish() = apply { finishS = cursor }

    fun build(seed: Long): Track {
        check(finishS > 0f) { "call finish() where the stage ends" }
        val length = maxOf(cursor, finishS + RUN_OFF)
        val count = ceil(length / Track.STEP).toInt() + 1

        val curvature = smoothedCurvature(count)
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        val headings = FloatArray(count)
        headings[0] = (PI / 2).toFloat()
        for (i in 0 until count - 1) {
            val mid = (curvature[i] + curvature[i + 1]) / 2f
            headings[i + 1] = headings[i] - mid * Track.STEP
            val h = (headings[i] + headings[i + 1]) / 2f
            xs[i + 1] = xs[i] + cos(h) * Track.STEP
            ys[i + 1] = ys[i] + sin(h) * Track.STEP
        }

        // One generator, consumed in a fixed order, so a seed always gives the same stage.
        val rng = SplitMix(seed)
        val forks = forkSpecs.sortedBy { it.s }.map {
            Fork(it.s, it.s + it.length, if (rng.nextBoolean()) Side.LEFT else Side.RIGHT)
        }
        val perSample = Array(count) { i -> sectionAt(i * Track.STEP) }
        val widths = smooth(FloatArray(count) { perSample[it].halfWidth }, WIDTH_EASE)
        val halfWidths = FloatArray(count) { i -> widths[i] + forkWidening(i * Track.STEP, forks) }
        val grades = smooth(FloatArray(count) { perSample[it].grade }, GRADE_EASE)
        val elevations = FloatArray(count)
        for (i in 1 until count) elevations[i] = elevations[i - 1] + grades[i] * Track.STEP

        val hazards = ArrayList<Hazard>()
        val notes = ArrayList<PaceNote>()

        for (t in turns) notes += PaceNote.forTurn(t.s, t.dir, t.radius, t.angleDeg)

        for (r in rocks.sortedBy { it.s }) {
            val lat = if (r.mirror && rng.nextBoolean()) -r.lat else r.lat
            hazards += Hazard(0, HazardType.ROCK, r.s, lat, ROCK_HALF, ROCK_HALF)
            val side = when {
                lat < -ROCK_SIDE_THRESHOLD -> Side.LEFT
                lat > ROCK_SIDE_THRESHOLD -> Side.RIGHT
                else -> Side.CENTER
            }
            notes += PaceNote(r.s, NoteKind.ROCK, side)
        }

        for (l in logs.sortedBy { it.s }) {
            val keep = if (l.mirror && rng.nextBoolean()) l.keep.mirrored() else l.keep
            val half = halfWidth * LOG_COVERAGE + Track.SHOULDER / 2f
            // Runs from beyond the blocked edge to part way across the road.
            val blockedEdge = -keep.sign * (halfWidth + Track.SHOULDER)
            hazards += Hazard(0, HazardType.LOG, l.s, blockedEdge + keep.sign * half, LOG_HALF_LENGTH, half)
            notes += PaceNote(l.s, NoteKind.LOG, keep)
        }

        for (g in gates.sortedBy { it.s }) {
            val keep = if (g.mirror && rng.nextBoolean()) g.keep.mirrored() else g.keep
            val centre = keep.sign * (halfWidth - GATE_OPENING / 2f - 0.4f)
            val outer = halfWidth + Track.SHOULDER
            val leftInner = centre - GATE_OPENING / 2f
            val rightInner = centre + GATE_OPENING / 2f
            hazards += barrier(g.s, -outer, leftInner)
            hazards += barrier(g.s, rightInner, outer)
            notes += PaceNote(g.s, NoteKind.GATE, keep)
        }

        for (w in waters) {
            hazards += Hazard(0, HazardType.WATER, w.s + w.length / 2f, 0f, w.length / 2f, halfWidth)
            notes += PaceNote(w.s, NoteKind.WATER)
        }

        for (f in forks) {
            val outer = halfWidth + FORK_EXTRA_WIDTH + Track.SHOULDER
            val blocked = -f.open.sign
            val inner = blocked * Track.MEDIAN_HALF_WIDTH
            val from = minOf(inner, blocked * outer)
            val to = maxOf(inner, blocked * outer)
            hazards += Hazard(
                0, HazardType.ROADBLOCK, f.end - ROADBLOCK_BEFORE_END,
                (from + to) / 2f, BARRIER_HALF_LENGTH, (to - from) / 2f,
            )
            notes += PaceNote(f.start, NoteKind.FORK, f.open)
        }

        for (m in marks) notes += PaceNote(m.s, m.kind, number = m.number)
        val animals = animalPlans.sortedBy { it.s }.mapIndexed { i, a ->
            notes += PaceNote(a.s, NoteKind.ANIMALS)
            AnimalSpec(i, a.kind, a.s, if (rng.nextBoolean()) Side.LEFT else Side.RIGHT)
        }

        val sortedCheckpoints = checkpoints.sortedBy { it.s }
        sortedCheckpoints.forEachIndexed { i, c -> notes += PaceNote(c.s, NoteKind.CHECKPOINT, number = i + 1) }
        notes += PaceNote(finishS, NoteKind.FINISH)

        val sortedHazards = hazards.sortedBy { it.startS }.mapIndexed { i, h -> h.copy(id = i) }
        for (h in sortedHazards) require(h.endS < length) { "${h.type} at ${h.s} is past the end of the stage" }

        return Track(
            name = name,
            length = (count - 1) * Track.STEP,
            startS = START_S,
            finishS = finishS,
            baseHalfWidth = halfWidth,
            xs = xs, ys = ys, headings = headings, curvatures = curvature, halfWidths = halfWidths,
            elevations = elevations,
            surfaces = ByteArray(count) { perSample[it].surface.ordinal.toByte() },
            leftEdges = ByteArray(count) { perSample[it].left.ordinal.toByte() },
            rightEdges = ByteArray(count) { perSample[it].right.ordinal.toByte() },
            sceneries = ByteArray(count) { perSample[it].scenery.ordinal.toByte() },
            animals = animals,
            hazards = sortedHazards,
            forks = forks,
            checkpoints = sortedCheckpoints,
            notes = notes.sortedBy { it.s },
        )
    }

    private fun barrier(s: Float, from: Float, to: Float) =
        Hazard(0, HazardType.BARRIER, s, (from + to) / 2f, BARRIER_HALF_LENGTH, (to - from) / 2f)

    /** Box-filters the section curvature so turns ease in and out over a few car lengths. */
    private fun smoothedCurvature(count: Int): FloatArray {
        val raw = FloatArray(count)
        var section = 0
        for (i in 0 until count) {
            val s = i * Track.STEP
            while (section < sections.size - 1 && s >= sections[section].start + sections[section].length) section++
            val sec = sections.getOrNull(section)
            raw[i] = if (sec != null && s >= sec.start && s < sec.start + sec.length) sec.curvature else 0f
        }
        val out = FloatArray(count)
        for (i in 0 until count) {
            var sum = 0f
            for (j in i - EASE_SAMPLES..i + EASE_SAMPLES) sum += raw[j.coerceIn(0, count - 1)]
            out[i] = sum / (2 * EASE_SAMPLES + 1)
        }
        return out
    }

    private fun sectionAt(s: Float): Section {
        for (sec in sections) if (s < sec.start + sec.length) return sec
        return sections.last()
    }

    private fun smooth(raw: FloatArray, radius: Int): FloatArray {
        val out = FloatArray(raw.size)
        for (i in raw.indices) {
            var sum = 0f
            for (j in i - radius..i + radius) sum += raw[j.coerceIn(0, raw.size - 1)]
            out[i] = sum / (2 * radius + 1)
        }
        return out
    }

    private fun forkWidening(s: Float, forks: List<Fork>): Float {
        var widest = 0f
        for (f in forks) {
            val t = when {
                s < f.start -> 1f - (f.start - s) / FORK_TAPER
                s > f.end -> 1f - (s - f.end) / FORK_TAPER
                else -> 1f
            }
            widest = maxOf(widest, t.coerceIn(0f, 1f))
        }
        return widest * FORK_EXTRA_WIDTH
    }

    companion object {
        private const val DEG_TO_RAD = (PI / 180.0).toFloat()
        private const val START_S = 12f
        private const val RUN_OFF = 90f
        private const val EASE_SAMPLES = 4
        private const val WIDTH_EASE = 6
        private const val GRADE_EASE = 10

        private const val ROCK_HALF = 0.9f
        private const val ROCK_SIDE_THRESHOLD = 1.2f
        private const val LOG_HALF_LENGTH = 0.5f
        /** Share of the road half-width, past the centreline, that a log reaches. */
        private const val LOG_COVERAGE = 0.62f
        private const val GATE_OPENING = 3.8f
        private const val BARRIER_HALF_LENGTH = 0.4f
        private const val FORK_EXTRA_WIDTH = 2.2f
        private const val FORK_TAPER = 24f
        private const val ROADBLOCK_BEFORE_END = 8f
    }
}
