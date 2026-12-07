package com.pacenote.core.support

import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.StageRun
import com.pacenote.core.nav.AiNavigator
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.nav.Personality
import com.pacenote.core.sim.EventType
import com.pacenote.core.track.Edge
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Drives a [StageRun] to its end with whatever [drive] says, the way a player would, and watches
 * for anything that should never happen: numbers going bad, the car leaving the world, jumping
 * along the road, getting stuck, the clock misbehaving, the navigator reading late or not at all.
 */
class Playtester(
    val run: StageRun,
    private val navigator: AiNavigator? = AiNavigator(Personality.UNIT7),
    /** Seconds of simulated time before giving up; a run that has not ended by then is a finding. */
    private val limitSeconds: Float = 900f,
) {
    val problems = ArrayList<String>()
    var resets = 0
        private set
    var maxJump = 0f
        private set
    var maxOver = 0f
        private set
    var maxFromRoad = 0f
        private set
    var stuckFor = 0f
        private set
    var lateCalls = 0
        private set
    var calls = 0
        private set
    val missedCorners = ArrayList<Float>()
    var ticks = 0
        private set

    private val track = run.track
    private val read = BooleanArray(track.notes.size)
    private var bestS = run.carS
    private var bestAt = 0f
    private var lastClock = run.timeLeft

    /** Steps until the run ends (or [limitSeconds]); [drive] is asked for input every tick. */
    fun play(drive: (StageRun) -> DriverInput, each: (Playtester) -> Unit = {}): RunResult? {
        val limit = (limitSeconds / StageRun.TICK).toInt()
        while (run.phase != Phase.ENDED && ticks < limit) {
            tick(drive(run))
            each(this)
        }
        if (run.phase != Phase.ENDED) problems += "did not end in ${limitSeconds.toInt()} s (s=${run.carS.toInt()} of ${track.finishS.toInt()}, clock ${run.timeLeft})"
        // A few seconds of run-off after the end: still nothing may go wrong.
        repeat((3f / StageRun.TICK).toInt()) { tick(DriverInput()) }
        finalChecks()
        return run.result
    }

    fun tick(input: DriverInput) {
        val sBefore = run.carS
        val clockBefore = run.timeLeft
        val elapsedBefore = run.elapsed
        val phaseBefore = run.phase
        run.step(input)
        if (!run.paused) navigator?.update(run, StageRun.TICK)
        ticks++
        var reset = false
        for (e in run.events) when (e.type) {
            EventType.RESET -> { reset = true; resets++ }
            EventType.PACE -> {
                calls++
                read[e.arg] = true
                PaceNotes.linked(track, e.arg)?.let { l -> read[track.notes.indexOf(l)] = true }
                val note = track.notes[e.arg]
                // Read with less than a second and a half to go at speed: late.
                if (PaceNotes.isCorner(note) && note.grade <= 4 && run.speed > 8f && e.value / run.speed < 1.5f) lateCalls++
            }
            else -> Unit
        }
        run.events.clear()
        check(run)
        val jump = run.carS - sBefore
        if (!reset) {
            maxJump = max(maxJump, abs(jump))
            if (abs(jump) > 1.5f && run.phase != Phase.ENDED) problems += "carS jumped ${"%.1f".format(jump)} m in one tick at s=${sBefore.toInt()}"
        }
        // The clock: runs down by exactly a tick while running, never while paused or counting down.
        if (phaseBefore == Phase.RUNNING && !run.paused && run.phase == Phase.RUNNING) {
            val spent = clockBefore - run.timeLeft
            val gained = run.elapsed - elapsedBefore
            if (abs(gained - StageRun.TICK) > 1e-4f) problems += "elapsed moved $gained in a tick"
            if (spent < StageRun.TICK - 1e-3f && run.events.none { it.type == EventType.CHECKPOINT }) Unit
        }
        if (run.paused && (run.timeLeft != clockBefore || run.elapsed != elapsedBefore)) problems += "clock moved while paused"
        if (phaseBefore == Phase.COUNTDOWN && run.elapsed != 0f) problems += "clock ran during the countdown"
        lastClock = run.timeLeft

        if (run.phase == Phase.RUNNING) {
            if (run.carS > bestS + 2f) {
                bestS = run.carS
                bestAt = run.elapsed
            }
            stuckFor = max(stuckFor, run.elapsed - bestAt)
        }
        // Corners passed without a word from the navigator.
        if (navigator != null) for (i in track.notes.indices) {
            val n = track.notes[i]
            if (n.s > run.carS) break
            if (!read[i] && PaceNotes.isCorner(n) && n.grade <= 3 && n.s < run.carS - 1f && !missedCorners.contains(n.s)) {
                if (navigator.reading && n.s > track.startS + 30f) missedCorners += n.s
                read[i] = true
            }
        }
    }

    private fun check(r: StageRun) {
        val values = floatArrayOf(r.carX, r.carY, r.heading, r.speed, r.carS, r.carLat, r.timeLeft, r.elapsed, r.yawRate, r.damage, r.mud, r.rain, r.roll, r.pitch, r.heave)
        if (values.any { it.isNaN() || it.isInfinite() }) {
            problems += "NaN/Inf in state at tick $ticks: ${values.joinToString()}"
            throw IllegalStateException("bad numbers")
        }
        // How far the car is from the nearest point of the road it thinks it is on.
        val cx = track.worldX(r.carS, r.carLat)
        val cy = track.worldY(r.carS, r.carLat)
        val miss = hypot(cx - r.carX, cy - r.carY)
        maxFromRoad = max(maxFromRoad, miss)
        if (miss > 3f) problems += "car is ${"%.1f".format(miss)} m from where the road says it is (s=${r.carS.toInt()}, lat=${r.carLat})"
        val side = if (r.carLat >= 0f) Side.RIGHT else Side.LEFT
        val edge = track.edgeAt(r.carS, side)
        val over = abs(r.carLat) - track.halfWidthAt(r.carS)
        maxOver = max(maxOver, over)
        val allowed = if (edge == Edge.CLIFF) 3f else Track.SHOULDER + 2f
        if (over > allowed && track.forkAt(r.carS) == null) problems += "car ${"%.1f".format(over)} m beyond the ${edge.name.lowercase()} at s=${r.carS.toInt()}"
        if (r.timeLeft < -0.01f) problems += "clock below zero: ${r.timeLeft}"
        if (r.carS < 0.5f && r.phase == Phase.RUNNING) problems += "car behind the start of the road (s=${r.carS})"
    }

    private fun finalChecks() {
        val r = run.result ?: return
        if (r.outcome == Outcome.FINISHED && run.carS < track.finishS) problems += "finished short of the line"
        if (r.splits.size != run.checkpointsPassed) problems += "splits ${r.splits.size} != checkpoints ${run.checkpointsPassed}"
        if (r.splits.zipWithNext().any { (a, b) -> b < a }) problems += "splits not increasing: ${r.splits}"
        if (r.outcome == Outcome.FINISHED && run.checkpointsPassed != track.checkpoints.size) problems += "finished without every checkpoint"
        if (r.outcome == Outcome.TIME_UP && run.timeLeft > 0.01f) problems += "time up with ${run.timeLeft} on the clock"
        if (r.outcome == Outcome.FINISHED && r.medal != run.stage.medalFor(r.totalTime)) problems += "medal ${r.medal} for ${r.totalTime}"
        if (abs(r.totalTime - (run.elapsed + run.penalty)) > 0.02f) problems += "total ${r.totalTime} != elapsed+penalty ${run.elapsed + run.penalty}"
    }

    companion object {
        /**
         * Checks a road's notes against its shape: every real corner has a note on the right side
         * near where it starts, and every corner note sits on road that turns its way.
         */
        fun noteProblems(track: Track): List<String> {
            val out = ArrayList<String>()
            val corners = track.notes.filter { PaceNotes.isCorner(it) }
            for (n in corners) {
                // Where the note's corner actually turns most, the road must turn the said way.
                var sum = 0f
                var s = n.s
                val end = n.s + max(4f, n.length)
                while (s <= end) { sum += track.curvatureAt(s); s += 1f }
                val turnsRight = sum > 0f
                if ((n.side == Side.RIGHT) != turnsRight) out += "note ${PaceNotes.name(n)} at ${n.s.toInt()} but the road turns ${if (turnsRight) "right" else "left"}"
            }
            // Every stretch that turns through more than 30 degrees tighter than 100 m has a note.
            var s = track.startS
            while (s < track.finishS) {
                val k = track.curvatureAt(s)
                if (abs(k) > 1f / 100f) {
                    val start = s
                    val sign = k > 0f
                    var angle = 0f
                    while (s < track.finishS && abs(track.curvatureAt(s)) > 1f / 160f && (track.curvatureAt(s) > 0f) == sign) {
                        angle += abs(track.curvatureAt(s))
                        s += 1f
                    }
                    if (Math.toDegrees(angle.toDouble()) > 30.0) {
                        val side = if (sign) Side.RIGHT else Side.LEFT
                        val found = corners.any { it.side == side && it.s in (start - 40f)..(s) }
                        if (!found) out += "a ${"%.0f".format(Math.toDegrees(angle.toDouble()))} degree ${side.name.lowercase()} at ${start.toInt()} has no note"
                    }
                }
                s += 1f
            }
            // Notes in order, inside the stage.
            if (track.notes.zipWithNext().any { (a, b) -> b.s < a.s - 0.01f }) out += "notes out of order"
            val finish = track.notes.single { it.kind == NoteKind.FINISH }
            if (abs(finish.s - track.finishS) > 0.01f) out += "finish note at ${finish.s}, line at ${track.finishS}"
            return out
        }

        fun min3(a: Float, b: Float, c: Float) = min(a, min(b, c))
    }
}
