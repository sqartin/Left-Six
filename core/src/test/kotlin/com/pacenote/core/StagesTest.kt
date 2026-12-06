package com.pacenote.core

import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.support.CrewBot
import com.pacenote.core.support.StagePreview
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class StagesTest {

    private val seeds = listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L)

    @Test
    fun `there are three stages, numbered in order`() {
        assertEquals(listOf(0, 1, 2), Stages.all.map { it.index })
    }

    @Test
    fun `the first stage is open road with nothing tighter than a three`() {
        val track = Stages.all[0].buildTrack(1)
        val turns = track.notes.filter { it.kind == NoteKind.TURN || it.kind == NoteKind.HAIRPIN }

        assertTrue(turns.size >= 8)
        assertTrue(turns.all { it.grade >= 3 })
        assertTrue(track.forks.isEmpty())
    }

    @Test
    fun `the second stage is built around hairpins`() {
        val track = Stages.all[1].buildTrack(1)

        assertTrue(track.notes.count { it.kind == NoteKind.HAIRPIN } >= 5)
    }

    @Test
    fun `the third stage has every kind of hazard and several forks`() {
        val track = Stages.all[2].buildTrack(1)

        assertEquals(HazardType.entries.toSet(), track.hazards.map { it.type }.toSet())
        assertTrue(track.forks.size >= 3)
    }

    @Test
    fun `each stage gets harder to see down`() {
        val sight = Stages.all.map { it.visibility }

        assertEquals(sight.sortedDescending(), sight)
    }

    @Test
    fun `no stage doubles back over itself`() {
        for (stage in Stages.all) {
            val track = stage.buildTrack(1)
            // Leaves a plot of each stage in core/build/preview for whoever is editing layouts.
            StagePreview.write(track, File(System.getProperty("preview.dir"), "stage-${stage.index + 1}.png"))
            val clearance = 2f * (track.baseHalfWidth + Track.SHOULDER) + 2f
            val step = 4f
            val n = (track.length / step).toInt()
            for (i in 0 until n) for (j in i + 1 until n) {
                if ((j - i) * step < 70f) continue
                val d = hypot(
                    track.centerX(i * step) - track.centerX(j * step),
                    track.centerY(i * step) - track.centerY(j * step),
                )
                assertTrue("${stage.name}: ${i * step} m and ${j * step} m are only $d m apart", d > clearance)
            }
        }
    }

    @Test
    fun `hazards sit on straights, clear of the start and of each checkpoint`() {
        for (stage in Stages.all) for (seed in seeds) {
            val track = stage.buildTrack(seed)
            for (h in track.hazards) {
                assertTrue("${stage.name}: ${h.type} at ${h.s} is too close to the start", h.startS > track.startS + 80f)
                assertTrue("${stage.name}: ${h.type} at ${h.s} is beyond the finish", h.endS < track.finishS - 30f)
                if (h.type.solid) {
                    assertTrue(
                        "${stage.name}: ${h.type} at ${h.s} sits in a turn",
                        abs(track.curvatureAt(h.s)) < 0.004f,
                    )
                }
            }
        }
    }

    @Test
    fun `a crew that knows the road finishes every stage with a medal and a healthy car`() {
        for (stage in Stages.all) for (seed in seeds) {
            val result = CrewBot.attempt(StageRun(stage, seed))

            assertEquals("${stage.name} seed $seed", Outcome.FINISHED, result.outcome)
            assertTrue("${stage.name} seed $seed: damage ${result.damage}", result.damage < 15f)
            assertTrue("${stage.name} seed $seed: ${result.medal} in ${result.totalTime}", result.medal >= Medal.SILVER)
        }
    }

    @Test
    fun `the clock leaves a careful crew some slack at every checkpoint`() {
        for (stage in Stages.all) {
            val run = StageRun(stage, seed = 1)
            val bot = CrewBot(run)
            var lowest = Float.MAX_VALUE
            while (run.result == null) {
                run.step(bot.drive())
                run.events.clear()
                lowest = minOf(lowest, run.timeLeft)
            }
            assertTrue("${stage.name}: clock dropped to $lowest s", lowest > 8f)
        }
    }

    @Test
    fun `the first stage can be driven on sight`() {
        val stage = Stages.all[0]

        val result = CrewBot.attempt(StageRun(stage, seed = 1), sight = stage.visibility)

        assertEquals(Outcome.FINISHED, result.outcome)
        assertTrue(result.medal >= Medal.BRONZE)
    }

    @Test
    fun `driving on sight alone costs time in the dark and far more in the fog`() {
        val (night, fog) = Stages.all[1] to Stages.all[2]

        assertTrue(loneAverage(night) > crewAverage(night) * 1.05)
        assertTrue(loneAverage(fog) > crewAverage(fog) * 1.25)
    }

    @Test
    fun `forks catch a lone driver out about half the time`() {
        val stage = Stages.all[2]
        val penalties = seeds.sumOf { CrewBot.attempt(StageRun(stage, it), sight = stage.visibility).penalty.toDouble() }
        val forks = seeds.sumOf { stage.buildTrack(it).forks.size }

        val wrong = penalties / stage.wrongWayPenalty
        assertTrue("$wrong wrong branches out of $forks", wrong >= forks * 0.25 && wrong <= forks * 0.75)
    }

    private fun crewAverage(stage: Stage) = seeds.map { CrewBot.attempt(StageRun(stage, it)).totalTime }.average()

    /** A failed run counts as well outside the medals. */
    private fun loneAverage(stage: Stage) = seeds.map { seed ->
        val result = CrewBot.attempt(StageRun(stage, seed), sight = stage.visibility)
        if (result.outcome == Outcome.FINISHED) result.totalTime else stage.bronzeTime * 1.5f
    }.average()
}
