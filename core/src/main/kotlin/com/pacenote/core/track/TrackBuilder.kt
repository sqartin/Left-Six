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
    private class CrestSpec(val s: Float, val length: Float, val height: Float, val jump: Boolean)

    private val sections = ArrayList<Section>()
    private val turns = ArrayList<TurnSpec>()
    private val rocks = ArrayList<RockSpec>()
    private val logs = ArrayList<SideSpec>()
    private val gates = ArrayList<SideSpec>()
    private val waters = ArrayList<WaterSpec>()
    private val forkSpecs = ArrayList<ForkSpec>()
    private val crests = ArrayList<CrestSpec>()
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

    /**
     * A rise and fall of [height] metres over [length] metres, starting [ahead] of the cursor,
     * on top of whatever slope the road has. A corner that starts on it, or just over the top,
     * is called "over crest".
     */
    fun crest(ahead: Float = 0f, length: Float = 60f, height: Float = 2.4f) = apply {
        require(length > 0f && height > 0f) { "a crest rises and falls" }
        crests += CrestSpec(cursor + ahead, length, height, jump = false)
    }

    /**
     * A short, steep crest whose brow throws a fast car into the air (see [Track.loadAt]): no
     * steering and no brakes until it lands. Called "Jump". Lay it on a straight, with road to
     * land on beyond it.
     */
    fun jump(ahead: Float = 0f, length: Float = 36f, height: Float = 2.6f) = apply {
        require(length > 0f && height > 0f) { "a jump rises and falls" }
        crests += CrestSpec(cursor + ahead, length, height, jump = true)
    }

    /**
     * A corner that starts at [radius] and closes up to [tightRadius]: called "tightens", and read
     * with the tighter part.
     */
    fun tightening(dir: Side, radius: Float, angleDeg: Float, tightRadius: Float, tightAngleDeg: Float) = apply {
        require(tightRadius < radius) { "a tightening corner closes up" }
        turn(dir, radius, angleDeg)
        turn(dir, tightRadius, tightAngleDeg)
    }

    /** Two corners the opposite way with [gap] metres between: "left 3 into right 3". */
    fun chicane(first: Side, radius: Float, angleDeg: Float, gap: Float = 0f, secondRadius: Float = radius, secondAngleDeg: Float = angleDeg) = apply {
        require(first != Side.CENTER) { "a chicane starts left or right" }
        turn(first, radius, angleDeg)
        if (gap > 0f) straight(gap)
        turn(first.mirrored(), secondRadius, secondAngleDeg)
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
        val jumpBends = FloatArray(count)
        for (c in crests) {
            // A smooth hump: a half cosine up and down, so the slope eases on and off.
            val k = 2f * PI.toFloat() / c.length
            for (i in 0 until count) {
                val u = (i * Track.STEP - c.s) / c.length
                if (u <= 0f || u >= 1f) continue
                elevations[i] += c.height * 0.5f * (1f - cos(2f * PI.toFloat() * u))
                // Over the brow the road falls away from under the car at h/2 k^2 cos(2 pi u).
                if (c.jump) jumpBends[i] = maxOf(jumpBends[i], -c.height * 0.5f * k * k * cos(2f * PI.toFloat() * u))
            }
        }

        val hazards = ArrayList<Hazard>()
        val notes = ArrayList<PaceNote>()

        // A crest with a corner on it is read with the corner ("over crest"); any other gets its own note.
        for (c in crests) {
            if (turns.any { it.s >= c.s && it.s <= c.s + c.length + CREST_REACH }) continue
            notes += PaceNote(c.s, if (c.jump) NoteKind.JUMP else NoteKind.CREST, length = c.length)
        }

        // A corner laid in two pieces (to change the surface half way round, say) is still one corner.
        val corners = ArrayList<TurnSpec>()
        for (t in turns) {
            val last = corners.lastOrNull()
            if (last != null && last.dir == t.dir && last.radius == t.radius &&
                abs(t.s - (last.s + last.radius * last.angleDeg * DEG_TO_RAD)) < 0.5f
            ) {
                corners[corners.lastIndex] = TurnSpec(last.s, last.dir, last.radius, last.angleDeg + t.angleDeg)
            } else {
                corners += t
            }
        }
        for ((i, t) in corners.withIndex()) {
            val note = PaceNote.forTurn(t.s, t.dir, t.radius, t.angleDeg)
            val end = t.s + note.length
            // Runs straight on into a tighter turn the same way: one corner that closes up.
            val after = corners.getOrNull(i + 1)
            val tightens = after != null && after.dir == t.dir && after.s - end < TIGHTEN_GAP &&
                PaceNote.gradeFor(after.radius) < note.grade
            val crest = crests.any { t.s >= it.s && t.s <= it.s + it.length + CREST_REACH }
            notes += if (tightens || crest) note.copy(tightens = tightens, crest = crest) else note
        }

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
            jumpBends = jumpBends,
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
        // Each sample takes the average curvature over the two metres around it, so a turn that
        // ends between samples still turns the road by exactly its angle.
        val raw = FloatArray(count)
        for (sec in sections) {
            if (sec.curvature == 0f) continue
            val end = sec.start + sec.length
            val first = ((sec.start / Track.STEP) - 0.5f).toInt().coerceAtLeast(0)
            val last = ceil(end / Track.STEP + 0.5f).toInt().coerceAtMost(count - 1)
            for (i in first..last) {
                val lo = (i - 0.5f) * Track.STEP
                val hi = (i + 0.5f) * Track.STEP
                val overlap = minOf(hi, end) - maxOf(lo, sec.start)
                if (overlap > 0f) raw[i] += sec.curvature * overlap / Track.STEP
            }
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
        /** Metres of straight between two turns the same way that still make one tightening corner. */
        private const val TIGHTEN_GAP = 2f
        /** A corner starting this far past the end of a crest is still called over it. */
        private const val CREST_REACH = 10f
        private const val RUN_OFF = 130f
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
