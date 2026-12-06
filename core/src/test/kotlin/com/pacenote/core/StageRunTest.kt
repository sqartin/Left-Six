package com.pacenote.core

import com.pacenote.core.game.Callout
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Light
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.sim.VehicleTuning
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StageRunTest {

    private val flatOut = DriverInput(throttle = true)
    private val idle = DriverInput()

    private fun stage(
        startTime: Float = 30f,
        tuning: VehicleTuning = VehicleTuning(),
        layout: TrackBuilder.() -> Unit = { straight(200f); checkpoint(bonus = 8f); straight(400f) },
    ) = Stage(
        index = 0, name = "Test", summary = "", light = Light.DUSK, visibility = 100f,
        startTime = startTime, goldTime = 20f, silverTime = 25f, bronzeTime = 30f,
        wrongWayPenalty = 5f, tuning = tuning,
        layout = { TrackBuilder("Test", 4.5f).apply(layout).finish() },
    )

    private val seen = ArrayList<GameEvent>()

    private fun StageRun.run(seconds: Float, input: DriverInput = flatOut) {
        repeat((seconds / StageRun.TICK).toInt()) {
            step(input)
            seen += events
            events.clear()
        }
    }

    private fun StageRun.runUntil(input: DriverInput = flatOut, limit: Float = 120f, done: StageRun.() -> Boolean) {
        var ticks = (limit / StageRun.TICK).toInt()
        while (!done() && ticks-- > 0) {
            step(input)
            seen += events
            events.clear()
        }
        assertTrue("condition never became true", done())
    }

    private fun StageRun.start() = runUntil { phase == Phase.RUNNING }

    @Test
    fun `the car is held on the line until the countdown ends`() {
        val run = StageRun(stage(), seed = 1)

        run.run(2.9f)
        assertEquals(Phase.COUNTDOWN, run.phase)
        assertEquals(0f, run.speed, 0f)

        run.run(0.2f)
        assertEquals(Phase.RUNNING, run.phase)
        assertTrue(run.speed > 0f)
        assertEquals(listOf(3, 2, 1), seen.filter { it.type == EventType.COUNT_TICK }.map { it.arg })
        assertEquals(1, seen.count { it.type == EventType.GO })
    }

    @Test
    fun `the clock only runs once the stage is live`() {
        val run = StageRun(stage(startTime = 30f), seed = 1)

        run.run(2f)
        assertEquals(30f, run.timeLeft, 0f)

        run.start()
        run.run(1f)
        assertEquals(29f, run.timeLeft, 0.02f)
        assertEquals(1f, run.elapsed, 0.02f)
    }

    @Test
    fun `passing a checkpoint adds its bonus and records the split`() {
        val run = StageRun(stage(), seed = 1)
        run.start()

        run.runUntil { checkpointsPassed == 1 }

        val event = seen.single { it.type == EventType.CHECKPOINT }
        assertEquals(8f, event.value, 0f)
        assertEquals(0, event.arg)
        assertEquals(30f - run.elapsed + 8f, run.timeLeft, 0.02f)
        assertEquals(run.elapsed, run.splits[0], 0.02f)
    }

    @Test
    fun `crossing the finish ends the stage with a time and a medal`() {
        val run = StageRun(stage(), seed = 1)
        run.start()

        run.runUntil { phase == Phase.ENDED }

        val result = run.result!!
        assertEquals(Outcome.FINISHED, result.outcome)
        assertEquals(run.elapsed, result.totalTime, 0.006f)
        assertTrue("about 600 m flat out should take 16 to 20 s, took ${result.totalTime}", result.totalTime in 16f..20f)
        assertEquals(Medal.GOLD, result.medal)
        assertEquals(1f, result.progress, 0.001f)
        assertEquals(Outcome.FINISHED.ordinal, seen.single { it.type == EventType.STAGE_END }.arg)
    }

    @Test
    fun `the clock stops at the finish`() {
        val run = StageRun(stage(), seed = 1)
        run.start()
        run.runUntil { phase == Phase.ENDED }
        val time = run.elapsed

        run.run(2f)

        assertEquals(time, run.elapsed, 0f)
    }

    @Test
    fun `running out of time fails the stage`() {
        val run = StageRun(stage(startTime = 4f), seed = 1)
        run.start()

        run.runUntil(idle) { phase == Phase.ENDED }

        val result = run.result!!
        assertEquals(Outcome.TIME_UP, result.outcome)
        assertEquals(Medal.NONE, result.medal)
        assertEquals(0f, run.timeLeft, 0f)
        assertTrue(result.progress < 0.1f)
    }

    @Test
    fun `a wrecked car fails the stage`() {
        val fragile = VehicleTuning(rockDamage = 60f)
        val run = StageRun(
            stage(tuning = fragile) {
                rock(ahead = 150f, lat = 0f, mirror = false)
                rock(ahead = 300f, lat = 0f, mirror = false)
                straight(600f)
            },
            seed = 1,
        )
        run.start()

        run.runUntil { phase == Phase.ENDED }

        assertEquals(Outcome.WRECKED, run.result!!.outcome)
        assertEquals(2, run.result!!.impacts)
        assertTrue(run.damage >= 100f)
    }

    @Test
    fun `the wrong fork branch costs a time penalty on top of the crash`() {
        val forked = stage { fork(ahead = 150f, length = 90f); straight(600f) }
        val run = StageRun(forked, seed = 1)
        val wrongSide = -run.track.forks.single().open.sign.toFloat()
        run.start()

        // Drift into the blocked branch, then hold the line.
        run.runUntil(DriverInput(steer = wrongSide, throttle = true)) { carLat * wrongSide > 3f }
        run.runUntil { seen.any { it.type == EventType.PENALTY } }

        assertEquals(5f, seen.single { it.type == EventType.PENALTY }.value, 0f)
        assertEquals(5f, run.penalty, 0f)
        assertEquals(30f - run.elapsed - 5f, run.timeLeft, 0.02f)

        run.runUntil { phase == Phase.ENDED }
        assertEquals(run.elapsed + 5f, run.result!!.totalTime, 0.006f)
        assertEquals(5f, run.result!!.penalty, 0f)
    }

    @Test
    fun `a callout shows for a moment and then clears`() {
        val run = StageRun(stage(), seed = 1)
        run.start()

        run.callout(Callout.BRAKE)
        run.run(0.5f)
        assertEquals(Callout.BRAKE, run.callout)
        assertEquals(Callout.BRAKE.ordinal, seen.single { it.type == EventType.CALLOUT }.arg)

        run.run(StageRun.CALLOUT_SECONDS)
        assertNull(run.callout)
    }

    @Test
    fun `a newer callout replaces the one on screen`() {
        val run = StageRun(stage(), seed = 1)
        run.start()

        run.callout(Callout.LEFT)
        run.run(0.2f)
        run.callout(Callout.RIGHT)
        run.run(0.2f)

        assertEquals(Callout.RIGHT, run.callout)
    }

    @Test
    fun `a flare burns for a few seconds and then has to recharge`() {
        val run = StageRun(stage(startTime = 90f), seed = 1)
        run.start()

        assertTrue(run.flare())
        assertTrue(run.flareLeft > 0f)
        assertFalse("no second flare while recharging", run.flare())

        run.run(StageRun.FLARE_SECONDS + 0.1f, idle)
        assertEquals(0f, run.flareLeft, 0f)
        assertFalse(run.flare())

        run.run(StageRun.FLARE_RECHARGE, idle)
        assertTrue(run.flare())
        assertEquals(2, (seen + run.events).count { it.type == EventType.FLARE })
    }

    @Test
    fun `navigator aids do nothing before the start`() {
        val run = StageRun(stage(), seed = 1)

        run.callout(Callout.LEFT)

        assertNull(run.callout)
        assertFalse(run.flare())
    }

    @Test
    fun `pausing freezes the car and the clock`() {
        val run = StageRun(stage(), seed = 1)
        run.start()
        run.run(2f)
        val s = run.carS
        val left = run.timeLeft

        run.paused = true
        run.run(3f)

        assertEquals(s, run.carS, 0f)
        assertEquals(left, run.timeLeft, 0f)

        run.paused = false
        run.run(0.5f)
        assertTrue(run.carS > s)
    }

    @Test
    fun `an impact holds the car for an instant while the clock keeps running`() {
        val run = StageRun(stage { rock(ahead = 150f, lat = 0f, mirror = false); straight(600f) }, seed = 1)
        run.start()
        run.runUntil { seen.any { it.type == EventType.IMPACT } }
        val s = run.carS
        val elapsed = run.elapsed

        run.run(0.04f)

        assertEquals(s, run.carS, 0f)
        assertEquals(elapsed + 0.04f, run.elapsed, 0.01f)

        run.run(0.5f)
        assertTrue(run.carS > s)
    }

    @Test
    fun `after the finish the car rolls to a stop on its own`() {
        val run = StageRun(stage(), seed = 1)
        run.start()
        run.runUntil { phase == Phase.ENDED }

        run.run(5f)

        assertEquals(0f, run.speed, 0f)
        assertTrue(run.carS < run.track.length)
    }

    @Test
    fun `medals follow the stage time thresholds`() {
        val stage = stage()

        assertEquals(Medal.GOLD, stage.medalFor(20f))
        assertEquals(Medal.SILVER, stage.medalFor(20.1f))
        assertEquals(Medal.BRONZE, stage.medalFor(29.9f))
        assertEquals(Medal.NONE, stage.medalFor(30.1f))
    }

    @Test
    fun `official figures are rounded to the hundredth`() {
        val run = StageRun(stage { rock(ahead = 150f, lat = 0f, mirror = false); straight(600f) }, seed = 1)
        run.start()
        run.runUntil { phase == Phase.ENDED }
        val result = run.result!!

        for (value in listOf(result.totalTime, result.damage) + result.splits) {
            assertEquals(value, Math.round(value * 100f) / 100f, 0f)
        }
    }

    @Test
    fun `a result is only available once the stage has ended`() {
        val run = StageRun(stage(), seed = 1)
        run.start()

        assertNull(run.result)
        run.runUntil { phase == Phase.ENDED }
        assertNotNull(run.result)
    }
}
