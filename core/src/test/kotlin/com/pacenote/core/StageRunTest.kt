package com.pacenote.core

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Environment
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunView
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.sim.Hit
import com.pacenote.core.sim.VehicleTuning
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Edge
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StageRunTest {

    private val flatOut = DriverInput(throttle = true)
    private val idle = DriverInput()
    private val halfWidth = 4.5f

    private fun stage(
        startTime: Float = 30f,
        tuning: VehicleTuning = VehicleTuning(),
        conditions: Conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        weatherTurn: Weather? = null,
        weatherTurnAt: Float = 0.5f,
        layout: TrackBuilder.() -> Unit = { straight(200f); checkpoint(bonus = 8f); straight(400f) },
    ) = Stage(
        index = 0, name = "Test", summary = "", environment = Environment.COUNTRYSIDE, conditions = conditions,
        startTime = startTime, goldTime = 24f, silverTime = 30f, bronzeTime = 36f,
        weatherTurn = weatherTurn, weatherTurnAt = weatherTurnAt,
        wrongWayPenalty = 5f, tuning = tuning,
        layout = { TrackBuilder("Test", halfWidth).apply(layout).finish() },
    )

    /** A long plain road with whatever [layout] hangs on it, and no clock to worry about. */
    private fun road(
        tuning: VehicleTuning = VehicleTuning(),
        conditions: Conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        seed: Long = 1,
        layout: TrackBuilder.() -> Unit = {},
    ): StageRun {
        val run = StageRun(stage(startTime = 500f, tuning = tuning, conditions = conditions) { layout(); straight(3000f) }, seed, conditions)
        run.startNow()
        return run
    }

    private val seen = ArrayList<GameEvent>()

    private fun StageRun.run(seconds: Float, input: DriverInput = flatOut) {
        repeat(Math.round(seconds / StageRun.TICK)) {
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

    private fun cabinCodes() = seen.filter { it.type == EventType.CABIN }.map { it.arg }
    private fun impactsSeen() = seen.filter { it.type == EventType.IMPACT }

    // --- start, clock, end --------------------------------------------------------------------

    @Test
    fun `the car is held on the line until the countdown ends`() {
        val run = StageRun(stage(), seed = 1)
        assertEquals(StageRun.COUNTDOWN_SECONDS, run.countdown, 0f)

        run.run(2.9f)
        assertEquals(Phase.COUNTDOWN, run.phase)
        assertEquals(0f, run.speed, 0f)
        assertEquals(run.track.startS, run.carS, 0f)
        assertEquals(0.1f, run.countdown, 0.02f)

        run.run(0.2f)
        assertEquals(Phase.RUNNING, run.phase)
        assertEquals(0f, run.countdown, 0f)
        assertTrue(run.speed > 0f)
        assertEquals(listOf(3, 2, 1), seen.filter { it.type == EventType.COUNT_TICK }.map { it.arg })
        assertEquals(1, seen.count { it.type == EventType.GO })
    }

    @Test
    fun `the countdown is announced on the very first tick and GO comes after the ones`() {
        val run = StageRun(stage(), seed = 1)

        run.run(StageRun.TICK)
        assertEquals(listOf(GameEvent(EventType.COUNT_TICK, arg = 3)), seen)

        run.start()
        assertEquals(EventType.GO, seen.last().type)
        assertEquals(4, seen.size)
    }

    @Test
    fun `the car sits on the start line pointing down the road`() {
        val run = StageRun(stage(), seed = 1)

        assertEquals(run.track.centerX(run.track.startS), run.carX, 0f)
        assertEquals(run.track.centerY(run.track.startS), run.carY, 0f)
        assertEquals(run.track.headingAt(run.track.startS), run.heading, 0f)
        assertEquals(0f, run.carLat, 0f)
        assertEquals(0f, run.progress, 0f)
    }

    @Test
    fun `the clock only runs once the stage is live`() {
        val run = StageRun(stage(startTime = 30f), seed = 1)

        run.run(2f)
        assertEquals(30f, run.timeLeft, 0f)
        assertEquals(0f, run.elapsed, 0f)

        run.start()
        run.run(1f)
        assertEquals(29f, run.timeLeft, 0.02f)
        assertEquals(1f, run.elapsed, 0.02f)
    }

    @Test
    fun `startNow skips the countdown`() {
        val run = StageRun(stage(), seed = 1)

        run.startNow()
        run.run(0.5f)

        assertEquals(Phase.RUNNING, run.phase)
        assertTrue(run.speed > 1f)
        assertTrue(seen.none { it.type == EventType.COUNT_TICK || it.type == EventType.GO })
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
        assertTrue(run.carS >= 200f && run.carS < 201f)
    }

    @Test
    fun `each checkpoint is counted once and in order`() {
        val run = StageRun(stage(startTime = 60f) { straight(150f); checkpoint(5f); straight(150f); checkpoint(7f); straight(200f) }, 1)
        run.start()

        run.runUntil { phase == Phase.ENDED }

        val events = seen.filter { it.type == EventType.CHECKPOINT }
        assertEquals(listOf(0, 1), events.map { it.arg })
        assertEquals(listOf(5f, 7f), events.map { it.value })
        assertEquals(2, run.checkpointsPassed)
        assertTrue(run.splits[0] > 0f && run.splits[1] > run.splits[0])
        assertEquals(run.splits.toList().map { Math.round(it * 100f) / 100f }, run.result!!.splits)
    }

    @Test
    fun `crossing the finish ends the stage with a time and a medal`() {
        val run = StageRun(stage(), seed = 1)
        run.start()

        run.runUntil { phase == Phase.ENDED }

        val result = run.result!!
        assertEquals(Outcome.FINISHED, result.outcome)
        assertEquals(run.elapsed, result.totalTime, 0.006f)
        assertTrue("about 590 m flat out from rest took ${result.totalTime}", result.totalTime in 15f..24f)
        assertEquals(Medal.GOLD, result.medal)
        assertEquals(1f, result.progress, 0.001f)
        assertEquals(0f, result.penalty, 0f)
        assertEquals(0, result.impacts)
        assertEquals(0f, result.damage, 0f)
        assertEquals(1, result.splits.size)
        assertEquals(Outcome.FINISHED.ordinal, seen.single { it.type == EventType.STAGE_END }.arg)
    }

    @Test
    fun `the clock stops at the finish and the car pulls itself up`() {
        val run = StageRun(stage(), seed = 1)
        run.start()
        run.runUntil { phase == Phase.ENDED }
        val left = run.timeLeft
        val elapsed = run.elapsed
        val result = run.result

        run.run(8f, flatOut)

        assertEquals(left, run.timeLeft, 0f)
        assertEquals(elapsed, run.elapsed, 0f)
        assertEquals(0f, run.speed, 0.05f)
        val stoppedAt = run.carS
        run.run(5f, flatOut)
        assertEquals("and stays put", stoppedAt, run.carS, 0.05f)
        assertTrue(run.result === result)
        assertEquals(1, seen.count { it.type == EventType.STAGE_END })
    }

    @Test
    fun `a slower finish earns a lesser medal or none`() {
        val s = stage()

        assertEquals(Medal.GOLD, s.medalFor(24f))
        assertEquals(Medal.SILVER, s.medalFor(24.01f))
        assertEquals(Medal.SILVER, s.medalFor(30f))
        assertEquals(Medal.BRONZE, s.medalFor(36f))
        assertEquals(Medal.NONE, s.medalFor(36.01f))
    }

    @Test
    fun `running out of time ends the stage where the car is`() {
        val run = StageRun(stage(startTime = 4f), seed = 1)
        run.start()

        run.runUntil { phase == Phase.ENDED }

        val result = run.result!!
        assertEquals(Outcome.TIME_UP, result.outcome)
        assertEquals(Medal.NONE, result.medal)
        assertEquals(0f, run.timeLeft, 0f)
        assertEquals(4f, result.totalTime, 0.02f)
        assertTrue("progress ${result.progress}", result.progress > 0.02f && result.progress < 0.3f)
        assertTrue(result.splits.isEmpty())
        assertEquals(Outcome.TIME_UP.ordinal, seen.single { it.type == EventType.STAGE_END }.arg)
    }

    @Test
    fun `added time goes on the clock`() {
        val run = StageRun(stage(startTime = 4f), seed = 1)

        run.addTime(10f)

        assertEquals(14f, run.timeLeft, 0f)
    }

    @Test
    fun `a car damaged past its limit is wrecked`() {
        val run = road(tuning = VehicleTuning(rockDamage = 150f)) { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.placeAt(150f, 0f, 30f)

        run.runUntil(idle) { phase == Phase.ENDED }

        val result = run.result!!
        assertEquals(Outcome.WRECKED, result.outcome)
        assertEquals(StageRun.WRECK_DAMAGE, result.damage, 0f)
        assertEquals(StageRun.WRECK_DAMAGE, run.damage, 0f)
        assertEquals(Medal.NONE, result.medal)
        assertEquals(1, result.impacts)
        assertTrue(result.progress < 0.2f)
    }

    @Test
    fun `nothing the navigator does matters once the stage is over`() {
        val run = StageRun(stage(), seed = 1)
        run.start()
        run.runUntil { phase == Phase.ENDED }
        seen.clear()

        run.callout(Callout.LEFT)
        val fired = run.flare()
        run.cabin(CabinAction.WIPERS)
        run.cabin(CabinAction.HORN)
        run.run(0.1f)

        assertNull(run.callout)
        assertFalse(fired)
        assertFalse(run.wipers)
        assertEquals(0f, run.hornLeft, 0f)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `a paused run does not advance`() {
        val run = StageRun(stage(), seed = 1)
        run.start()
        run.run(2f)
        val before = run.snapshot()

        run.paused = true
        run.run(3f)

        assertEquals(before.copy(paused = true), run.snapshot())
        run.paused = false
        run.run(0.5f)
        assertTrue(run.carS > before.elapsed)
        assertEquals(before.elapsed + 0.5f, run.elapsed, 0.01f)
    }

    @Test
    fun `a paused countdown waits too`() {
        val run = StageRun(stage(), seed = 1)
        run.run(1f)

        run.paused = true
        run.run(5f)

        assertEquals(Phase.COUNTDOWN, run.phase)
        assertEquals(2f, run.countdown, 0.02f)
    }

    // --- navigator aids -----------------------------------------------------------------------

    @Test
    fun `a callout shows for a moment and then clears`() {
        val run = road()

        run.callout(Callout.BRAKE)
        run.run(StageRun.CALLOUT_SECONDS - 0.1f)
        assertEquals(Callout.BRAKE, run.callout)
        assertEquals(listOf(GameEvent(EventType.CALLOUT, arg = Callout.BRAKE.ordinal)), seen.filter { it.type == EventType.CALLOUT })

        run.run(0.2f)
        assertNull(run.callout)
    }

    @Test
    fun `a newer callout replaces the one showing`() {
        val run = road()

        run.callout(Callout.LEFT)
        run.run(1f)
        run.callout(Callout.RIGHT)
        run.run(1f)

        assertEquals(Callout.RIGHT, run.callout)
    }

    @Test
    fun `there are no callouts or flares during the countdown`() {
        val run = StageRun(stage(), seed = 1)

        run.callout(Callout.CAUTION)

        assertNull(run.callout)
        assertFalse(run.flare())
        assertEquals(0f, run.flareLeft, 0f)
    }

    @Test
    fun `a flare burns for a while and then has to recharge`() {
        val run = road()

        assertTrue(run.flare())
        assertEquals(StageRun.FLARE_SECONDS, run.flareLeft, 0f)
        assertFalse("no second flare while the first burns", run.flare())

        run.run(StageRun.FLARE_SECONDS + 0.1f)
        assertEquals(0f, run.flareLeft, 0f)
        assertTrue(run.flareCooldown > 0f)
        assertFalse(run.flare())

        run.run(StageRun.FLARE_RECHARGE)
        assertEquals(0f, run.flareCooldown, 0f)
        assertTrue(run.flare())
        run.run(StageRun.TICK)
        assertEquals(2, seen.count { it.type == EventType.FLARE })
    }

    // --- hazards ------------------------------------------------------------------------------

    @Test
    fun `hitting a rock hurts, slows the car and marks the rock`() {
        val run = road { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.placeAt(180f, 0f, 30f)

        run.runUntil(idle) { impacts == 1 }

        val impact = impactsSeen().single()
        assertEquals(0, impact.arg)
        assertTrue(run.isHazardHit(0))
        assertTrue("damage ${run.damage}", run.damage in 19f..22.1f)
        assertTrue("severity ${impact.value}", impact.value in 0.7f..0.81f)
        assertTrue("speed after ${run.speed}", run.speed in 6f..10f)
        assertTrue("the nose reached it at ${run.carS}", run.carS > 196f && run.carS < 200f)
    }

    @Test
    fun `a rock is only ever hit once`() {
        val run = road { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.placeAt(180f, 0f, 30f)

        run.runUntil(idle) { impacts == 1 }
        run.run(1f, idle)
        // Back over the same spot: it has already been knocked aside.
        run.placeAt(190f, 0f, 20f)
        run.run(2f, idle)

        assertEquals(1, run.impacts)
        assertEquals(1, impactsSeen().size)
    }

    @Test
    fun `the faster the hit the more it hurts`() {
        fun damageAt(speed: Float): Float {
            val run = road { rock(ahead = 200f, lat = 0f, mirror = false) }
            run.placeAt(192f, 0f, speed)
            run.runUntil { impacts == 1 }
            return run.damage
        }

        val slow = damageAt(12f)
        val fast = damageAt(24f)
        assertTrue("12 m/s did $slow, 24 m/s did $fast", fast > slow * 1.7f && fast < slow * 2.3f)
        // Reference speed does the listed damage; beyond it damage is capped.
        assertTrue("flat out did ${damageAt(45f)}", damageAt(45f) in 22f..27.6f)
    }

    @Test
    fun `even a crawl into a rock does some damage`() {
        val run = road { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.placeAt(196f, 0f, 2f)

        run.runUntil { impacts == 1 }

        assertTrue("damage ${run.damage}", run.damage in 5f..8f)
    }

    @Test
    fun `a rock off to the side is missed`() {
        val run = road { rock(ahead = 200f, lat = 2.5f, mirror = false) }
        run.placeAt(180f, 0f, 30f)

        run.runUntil(idle) { carS > 230f }

        assertEquals(0, run.impacts)
        assertEquals(0f, run.damage, 0f)
        assertFalse(run.isHazardHit(0))
    }

    @Test
    fun `clipping a rock with the side of the car counts`() {
        val run = road { rock(ahead = 200f, lat = 1.5f, mirror = false) }
        run.placeAt(180f, 0f, 30f)

        run.runUntil(idle) { carS > 230f || impacts > 0 }

        assertEquals(1, run.impacts)
    }

    @Test
    fun `clipping a rock swings the car round it`() {
        val run = road { rock(ahead = 200f, lat = 1.5f, mirror = false) }
        run.placeAt(180f, 0f, 25f)

        run.runUntil(idle) { impacts == 1 }

        val mirrored = road { rock(ahead = 200f, lat = -1.5f, mirror = false) }
        mirrored.placeAt(180f, 0f, 25f)
        mirrored.runUntil(idle) { impacts == 1 }
        assertTrue("yaw rate ${run.yawRate}", abs(run.yawRate) > 0.3f)
        assertEquals("a rock on the other side spins it the other way", -run.yawRate, mirrored.yawRate, 0.05f)
    }

    @Test
    fun `a hit holds the car still for a moment while the clock runs on`() {
        val run = road { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.placeAt(180f, 0f, 30f)
        run.runUntil(idle) { impacts == 1 }
        val s = run.carS
        val elapsed = run.elapsed

        run.run(0.08f)

        assertEquals(s, run.carS, 0f)
        assertEquals(elapsed + 0.08f, run.elapsed, 0.01f)
        run.run(0.3f)
        assertTrue("moving again", run.carS > s + 0.5f)
    }

    @Test
    fun `a log blocks its side and leaves the other open`() {
        fun through(lat: Float): StageRun {
            val run = road { log(ahead = 200f, keep = Side.RIGHT, mirror = false) }
            run.placeAt(180f, lat, 20f)
            run.runUntil(idle) { carS > 215f || impacts > 0 }
            return run
        }

        assertEquals(0, through(3f).impacts)
        val hit = through(-2f)
        assertEquals(1, hit.impacts)
        assertTrue("damage ${hit.damage}", hit.damage in 10f..12.5f)
    }

    @Test
    fun `a gate can be threaded through its opening and nowhere else`() {
        fun through(lat: Float): StageRun {
            val run = road { gate(ahead = 200f, keep = Side.LEFT, mirror = false) }
            run.placeAt(180f, lat, 20f)
            run.runUntil(idle) { carS > 215f || impacts > 0 }
            return run
        }

        assertEquals(0, through(-2.2f).impacts)
        assertEquals(1, through(2f).impacts)
        assertEquals(1, through(-4.4f).impacts)
        assertTrue("barrier damage ${through(2f).damage}", through(2f).damage in 8f..10.5f)
    }

    @Test
    fun `water slows the car without hurting it`() {
        val wet = road { water(ahead = 200f, length = 30f) }
        val dry = road()
        wet.placeAt(180f, 0f, 25f)
        dry.placeAt(180f, 0f, 25f)

        wet.runUntil(idle) { carS > 215f }
        assertTrue(wet.inWater)
        assertEquals(Surface.FORD, wet.surface)
        wet.runUntil(idle) { carS > 240f }
        dry.runUntil(idle) { carS > 240f }

        assertFalse(wet.inWater)
        assertEquals(0f, wet.damage, 0f)
        assertEquals(0, wet.impacts)
        assertTrue("wet ${wet.speed} dry ${dry.speed}", wet.speed < dry.speed - 4f)
    }

    // --- forks --------------------------------------------------------------------------------

    private fun forkRoad(seed: Long = 3) = road(seed = seed) { fork(ahead = 200f, length = 90f) }

    @Test
    fun `driving into the point of a fork hits the median`() {
        val run = forkRoad()
        run.placeAt(185f, 0f, 20f)

        run.runUntil(idle) { impacts == 1 }

        val impact = impactsSeen().single()
        assertEquals(Hit.MEDIAN, impact.arg)
        assertTrue("damage ${run.damage}", run.damage in 8f..10f)
        assertTrue("pushed into a lane, lat ${run.carLat}", abs(run.carLat) >= Track.MEDIAN_HALF_WIDTH + run.car.halfWidth - 0.01f)
        assertEquals(0f, run.penalty, 0f)
    }

    @Test
    fun `choosing a branch cleanly costs nothing`() {
        val run = forkRoad()
        val open = run.track.forks.single().open
        run.placeAt(185f, open.sign * 3f, 20f)

        run.runUntil(idle) { carS > 300f || speed < 0.5f }

        assertTrue(run.carS > 300f)
        assertEquals(0, run.impacts)
        assertEquals(0f, run.penalty, 0f)
    }

    @Test
    fun `the blocked branch ends in a roadblock and a time penalty`() {
        val run = forkRoad()
        val open = run.track.forks.single().open
        val block = run.track.hazards.single { it.type == HazardType.ROADBLOCK }
        run.placeAt(185f, -open.sign * 3f, 24f)
        val before = run.timeLeft

        run.runUntil { impacts == 1 }

        assertEquals(block.id, impactsSeen().single().arg)
        assertTrue(run.isHazardHit(block.id))
        assertEquals(5f, run.penalty, 0f)
        assertEquals(5f, seen.single { it.type == EventType.PENALTY }.value, 0f)
        assertEquals(before - run.elapsed - 5f, run.timeLeft, 0.02f)
        assertTrue("roadblock damage ${run.damage}", run.damage > 15f)
        assertTrue("nearly stopped: ${run.speed}", run.speed < 6f)
    }

    @Test
    fun `the penalty is part of the official time`() {
        val s = stage(startTime = 200f) { fork(ahead = 100f, length = 90f); straight(400f) }
        val run = StageRun(s, seed = 3)
        run.startNow()
        run.placeAt(90f, -run.track.forks.single().open.sign * 3f, 20f)

        run.runUntil { phase == Phase.ENDED }

        val result = run.result!!
        assertEquals(Outcome.FINISHED, result.outcome)
        assertEquals(5f, result.penalty, 0f)
        assertEquals(run.elapsed + 5f, result.totalTime, 0.011f)
    }

    @Test
    fun `the median keeps a car in the branch it chose`() {
        val run = forkRoad()
        val open = run.track.forks.single().open
        run.placeAt(185f, open.sign * 3f, 14f)
        run.runUntil(idle) { carS > 205f }
        // Now steer for the other branch.
        val across = DriverInput(steer = -open.sign.toFloat(), throttle = true)

        var closest = Float.MAX_VALUE
        while (run.carS < 285f && run.speed > 0.5f) {
            run.run(StageRun.TICK, across)
            if (run.track.forkAt(run.carS) != null) closest = minOf(closest, run.carLat * open.sign)
        }

        assertTrue("got to ${closest} m from the middle", closest >= Track.MEDIAN_HALF_WIDTH + run.car.halfWidth - 0.05f)
        assertTrue("rubbing the median is a scrape", seen.any { it.type == EventType.SCRAPE })
    }

    // --- the edges of the road ----------------------------------------------------------------

    @Test
    fun `off the road is grass and it drags`() {
        val run = road()
        run.placeAt(100f, halfWidth + 1.5f, 20f)

        run.run(0.1f, idle)

        assertTrue(run.offroad)
        assertEquals(Surface.GRASS, run.surface)
        val onRoad = road().apply { placeAt(100f, 0f, 20f) }
        onRoad.run(2f, idle)
        run.run(1.9f, idle)
        assertFalse(onRoad.offroad)
        assertEquals(Surface.GRAVEL, onRoad.surface)
        assertTrue("grass ${run.speed} road ${onRoad.speed}", run.speed < onRoad.speed - 3f)
    }

    @Test
    fun `a bank stops the car leaving the shoulder`() {
        val run = road()
        run.placeAt(100f, 0f, 22f)
        val right = DriverInput(steer = 1f, throttle = true)

        var widest = 0f
        repeat((4f / StageRun.TICK).toInt()) {
            run.run(StageRun.TICK, right)
            widest = maxOf(widest, run.carLat)
        }

        assertTrue("got $widest m out", widest > halfWidth + 2f)
        assertTrue("got $widest m out", widest <= halfWidth + Track.SHOULDER + 0.01f)
    }

    @Test
    fun `hitting a bank hard hurts and throws the car back`() {
        val run = road()
        run.placeAt(100f, 0f, 22f)
        val right = DriverInput(steer = 1f, throttle = true)

        run.runUntil(right, limit = 6f) { impacts > 0 }

        val impact = impactsSeen().first()
        assertEquals(Hit.BANK, impact.arg)
        assertTrue("damage ${run.damage}", run.damage > 1.5f && run.damage < 12f)
        assertTrue(run.carLat <= halfWidth + Track.SHOULDER)
    }

    @Test
    fun `brushing a bank gently only scrapes`() {
        val run = road()
        run.placeAt(100f, halfWidth + Track.SHOULDER - 0.4f, 8f)
        val drift = DriverInput(steer = 0.12f, throttle = true)

        run.run(3f, drift)

        assertEquals("damage ${run.damage}", 0, run.impacts)
        assertEquals(0f, run.damage, 0f)
        assertTrue("it did reach the bank", seen.any { it.type == EventType.SCRAPE })
        assertTrue(run.carLat <= halfWidth + Track.SHOULDER + 0.01f)
    }

    @Test
    fun `the bank works the same on the left`() {
        val run = road()
        run.placeAt(100f, 0f, 22f)
        val left = DriverInput(steer = -1f, throttle = true)

        var widest = 0f
        repeat((4f / StageRun.TICK).toInt()) {
            run.run(StageRun.TICK, left)
            widest = minOf(widest, run.carLat)
        }

        assertTrue("got $widest m out", widest < -(halfWidth + 2f) && widest >= -(halfWidth + Track.SHOULDER + 0.01f))
        assertTrue(impactsSeen().any { it.arg == Hit.BANK })
    }

    @Test
    fun `a wall stands right at the roadside`() {
        val run = road { edges(left = Edge.BANK, right = Edge.WALL) }
        run.placeAt(100f, 0f, 22f)
        val right = DriverInput(steer = 1f, throttle = true)

        var widest = 0f
        repeat((4f / StageRun.TICK).toInt()) {
            run.run(StageRun.TICK, right)
            widest = maxOf(widest, run.carLat)
        }

        assertTrue("got $widest m out", widest > halfWidth)
        assertTrue("got $widest m out", widest <= halfWidth + 1f)
        assertTrue(impactsSeen().any { it.arg == Hit.BANK })
        assertTrue(seen.none { it.type == EventType.RESET })
    }

    @Test
    fun `going over a cliff puts the car back on the road at a cost`() {
        val run = road { edges(left = Edge.BANK, right = Edge.CLIFF) }
        run.placeAt(300f, 0f, 22f)
        val right = DriverInput(steer = 1f, throttle = true)
        val clock = run.timeLeft
        var furthest = 0f

        while (seen.none { it.type == EventType.RESET } && run.elapsed < 6f) {
            furthest = maxOf(furthest, run.carS)
            run.run(StageRun.TICK, right)
        }

        assertEquals(1, seen.count { it.type == EventType.RESET })
        assertEquals(0f, run.carLat, 0.01f)
        assertEquals(0f, run.speed, 0.01f)
        assertTrue("put back at ${run.carS} having reached $furthest", run.carS < furthest - 5f && run.carS > furthest - 25f)
        assertEquals(run.track.headingAt(run.carS), run.heading, 0.001f)
        assertEquals(12f, run.damage, 0.001f)
        assertEquals(4f, run.penalty, 0f)
        assertEquals(4f, seen.single { it.type == EventType.PENALTY }.value, 0f)
        assertEquals(clock - run.elapsed - 4f, run.timeLeft, 0.02f)
        assertEquals(1, run.impacts)
    }

    @Test
    fun `the car sits for a moment after being put back`() {
        val run = road { edges(left = Edge.BANK, right = Edge.CLIFF) }
        run.placeAt(300f, 0f, 22f)
        run.runUntil(DriverInput(steer = 1f, throttle = true), limit = 6f) { seen.any { it.type == EventType.RESET } }
        val s = run.carS

        run.run(0.5f, flatOut)
        assertEquals("still being put back", s, run.carS, 0f)

        run.run(1.5f, flatOut)
        assertTrue("and then drives on", run.carS > s + 2f)
    }

    @Test
    fun `a cliff near the start never puts the car behind the line`() {
        val run = road { edges(left = Edge.CLIFF, right = Edge.CLIFF) }
        run.placeAt(run.track.startS + 3f, halfWidth + 1.2f, 6f)

        run.runUntil(DriverInput(steer = 1f, throttle = true), limit = 6f) { seen.any { it.type == EventType.RESET } }

        assertEquals(run.track.startS, run.carS, 0.01f)
    }

    @Test
    fun `the verge before a cliff edge can be used`() {
        val run = road { edges(left = Edge.CLIFF, right = Edge.CLIFF) }
        run.placeAt(100f, halfWidth + 1f, 15f)

        run.run(1f, idle)

        assertTrue(run.offroad)
        assertTrue(seen.none { it.type == EventType.RESET })
    }

    // --- surfaces and weather -----------------------------------------------------------------

    @Test
    fun `the weather changes what the road is made of`() {
        assertEquals(Surface.WET, Conditions.surface(Surface.ASPHALT, Weather.RAIN))
        assertEquals(Surface.MUD, Conditions.surface(Surface.GRAVEL, Weather.RAIN))
        assertEquals(Surface.MUD, Conditions.surface(Surface.MUD, Weather.RAIN))
        for (road in listOf(Surface.ASPHALT, Surface.GRAVEL, Surface.MUD)) {
            assertEquals(Surface.SNOW, Conditions.surface(road, Weather.SNOW))
            assertEquals(road, Conditions.surface(road, Weather.CLEAR))
            assertEquals(road, Conditions.surface(road, Weather.FOG))
        }
    }

    @Test
    fun `the car feels the surface the weather has made`() {
        fun surfaceIn(weather: Weather, road: Surface): Surface {
            val run = road(conditions = Conditions(TimeOfDay.DAY, weather)) { surface(road) }
            run.placeAt(100f, 0f, 10f)
            run.run(0.1f)
            return run.surface
        }

        assertEquals(Surface.ASPHALT, surfaceIn(Weather.CLEAR, Surface.ASPHALT))
        assertEquals(Surface.WET, surfaceIn(Weather.RAIN, Surface.ASPHALT))
        assertEquals(Surface.MUD, surfaceIn(Weather.RAIN, Surface.GRAVEL))
        assertEquals(Surface.SNOW, surfaceIn(Weather.SNOW, Surface.ASPHALT))
        assertEquals(Surface.GRAVEL, surfaceIn(Weather.FOG, Surface.GRAVEL))
    }

    @Test
    fun `in snow the verge is snow too`() {
        val run = road(conditions = Conditions(TimeOfDay.DAY, Weather.SNOW))
        run.placeAt(100f, halfWidth + 1.5f, 10f)

        run.run(0.1f)

        assertTrue(run.offroad)
        assertEquals(Surface.SNOW, run.surface)
    }

    @Test
    fun `braking distances grow in the wet`() {
        fun stopFrom(weather: Weather): Float {
            val run = road(conditions = Conditions(TimeOfDay.DAY, weather)) { surface(Surface.ASPHALT) }
            run.placeAt(100f, 0f, 30f)
            run.runUntil(DriverInput(brake = true)) { forwardSpeed < 0.5f }
            return run.carS - 100f
        }

        val dry = stopFrom(Weather.CLEAR)
        val wet = stopFrom(Weather.RAIN)
        val snow = stopFrom(Weather.SNOW)
        assertTrue("dry $dry wet $wet snow $snow", wet > dry * 1.2f && snow > wet * 1.3f)
    }

    @Test
    fun `sight shrinks with dark, weather and closed-in stages but never to nothing`() {
        assertEquals(240f, Conditions.sight(TimeOfDay.DAY, Weather.CLEAR, 1f), 0.01f)
        assertEquals(150f * 0.7f, Conditions.sight(TimeOfDay.DUSK, Weather.RAIN, 1f), 0.01f)
        assertEquals(240f * 0.28f * 0.8f, Conditions.sight(TimeOfDay.DAY, Weather.FOG, 0.8f), 0.01f)
        assertEquals(Conditions.MIN_SIGHT, Conditions.sight(TimeOfDay.NIGHT, Weather.FOG, 1f), 0f)

        val run = road(conditions = Conditions(TimeOfDay.NIGHT, Weather.CLEAR))
        assertEquals(62f, run.sight, 0.01f)
        assertEquals(TimeOfDay.NIGHT, run.time)
    }

    @Test
    fun `the weather turns part way through a stage run in its usual weather`() {
        val fog = Conditions(TimeOfDay.DAY, Weather.FOG)
        val s = stage(startTime = 500f, conditions = fog, weatherTurn = Weather.RAIN, weatherTurnAt = 0.5f) { straight(1000f) }
        val run = StageRun(s, seed = 1)
        run.startNow()
        val half = run.track.startS + (run.track.finishS - run.track.startS) * 0.5f

        run.placeAt(half - 30f, 0f, 20f)
        run.run(0.5f)
        assertEquals(Weather.FOG, run.weather)
        assertEquals(Surface.GRAVEL, run.surface)

        run.runUntil { carS > half + 5f }
        assertEquals(Weather.RAIN, run.weather)
        assertEquals(Surface.MUD, run.surface)
        assertEquals(240f * 0.7f, run.sight, 0.01f)
        assertEquals(Weather.RAIN, run.snapshot().weather)
    }

    @Test
    fun `a stage run in weather the crew picked keeps it all the way`() {
        val fog = Conditions(TimeOfDay.DAY, Weather.FOG)
        val s = stage(startTime = 500f, conditions = fog, weatherTurn = Weather.RAIN, weatherTurnAt = 0.5f) { straight(1000f) }
        val run = StageRun(s, seed = 1, conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR))
        run.startNow()

        run.placeAt(800f, 0f, 20f)
        run.run(1f)

        assertEquals(Weather.CLEAR, run.weather)
    }

    @Test
    fun `a stage with no turn in the weather keeps what it started with`() {
        val run = road(conditions = Conditions(TimeOfDay.DAY, Weather.FOG))

        run.placeAt(2500f, 0f, 20f)
        run.run(1f)

        assertEquals(Weather.FOG, run.weather)
    }

    // --- the windscreen -----------------------------------------------------------------------

    @Test
    fun `mud road cakes the windscreen as the metres go by`() {
        val run = road { surface(Surface.MUD) }
        run.placeAt(50f, 0f, 15f)

        run.runUntil { carS > 150f }

        assertEquals(Surface.MUD, run.surface)
        assertTrue("mud ${run.mud} after 100 m", run.mud in 0.3f..0.5f)
        assertEquals(run.mud, run.blinded, 0f)
        run.runUntil { carS > 450f }
        assertEquals(1f, run.mud, 0f)
    }

    @Test
    fun `a clean road leaves the windscreen clean`() {
        val run = road()

        run.runUntil { carS > 300f }

        assertEquals(0f, run.mud, 0f)
        assertEquals(0f, run.rain, 0f)
        assertEquals(0f, run.blinded, 0f)
    }

    @Test
    fun `a ford taken at speed throws mud over the screen`() {
        val run = road { water(ahead = 200f, length = 20f) }
        run.placeAt(180f, 0f, 20f)

        run.runUntil(idle) { carS > 225f }

        assertTrue("mud ${run.mud}", run.mud in 0.4f..0.5f)
        assertEquals(1, cabinCodes().count { it == Cabin.SPLASH })
    }

    @Test
    fun `a ford taken at a crawl does not splash`() {
        val run = road { water(ahead = 200f, length = 20f) }
        run.placeAt(197f, 0f, 4f)

        run.runUntil(idle) { inWater }
        run.run(0.5f, idle)

        assertEquals(0f, run.mud, 0f)
        assertTrue(Cabin.SPLASH !in cabinCodes())
    }

    @Test
    fun `wipers clear the mud and say so`() {
        val run = road { water(ahead = 200f, length = 20f) }
        run.placeAt(180f, 0f, 20f)
        run.runUntil(idle) { mud > 0.4f }

        run.hold(Hold.WIPERS, true)
        assertTrue(run.wipers)
        run.run(1.5f)

        assertEquals(0f, run.mud, 0f)
        run.hold(Hold.WIPERS, false)
        run.run(StageRun.WIPER_STROKE + StageRun.TICK)
        assertFalse(run.wipers)
        assertEquals(listOf(Cabin.SPLASH, Cabin.WIPERS_ON, Cabin.WIPERS_OFF), cabinCodes())
    }

    @Test
    fun `without wipers the mud stays`() {
        val run = road { water(ahead = 200f, length = 20f) }
        run.placeAt(180f, 0f, 20f)
        run.runUntil(idle) { mud > 0.4f }
        val mud = run.mud

        run.run(10f)

        assertEquals(mud, run.mud, 0f)
    }

    @Test
    fun `rain builds on the screen until the wipers go on and they keep it down`() {
        val run = road(conditions = Conditions(TimeOfDay.DAY, Weather.RAIN)) { surface(Surface.ASPHALT) }

        run.run(3f)
        assertTrue("rain ${run.rain} after 3 s", run.rain in 0.4f..0.7f)
        assertEquals(0f, run.mud, 0f)
        assertEquals(run.rain * 0.55f, run.blinded, 0.001f)
        run.run(10f)
        assertEquals(1f, run.rain, 0f)

        run.hold(Hold.WIPERS, true)
        run.run(2f)
        assertTrue("rain ${run.rain} with wipers on", run.rain < 0.05f)
        run.run(20f)
        assertTrue("rain ${run.rain} with wipers on", run.rain < 0.05f)

        run.hold(Hold.WIPERS, false)
        run.run(3f + StageRun.WIPER_STROKE)
        assertTrue("it comes back when they stop: ${run.rain}", run.rain > 0.4f)
    }

    @Test
    fun `snow settles on the screen like rain and fog does not`() {
        val snow = road(conditions = Conditions(TimeOfDay.DAY, Weather.SNOW))
        val fog = road(conditions = Conditions(TimeOfDay.DAY, Weather.FOG))

        snow.run(3f)
        fog.run(3f)

        assertTrue(snow.rain > 0.4f)
        assertEquals(0f, fog.rain, 0f)
    }

    // --- the cabin ----------------------------------------------------------------------------

    /** A run that has just hit a rock at [speed]; severity is speed / 37.5. */
    private fun crashed(speed: Float, tuning: VehicleTuning = VehicleTuning()): StageRun {
        val run = road(tuning) { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.placeAt(194f, 0f, speed)
        run.runUntil(idle) { impacts == 1 }
        return run
    }

    @Test
    fun `a hard hit throws the door open, drops the tablet and scatters things`() {
        val run = crashed(28f)

        assertTrue(run.doorOpen)
        assertTrue(run.tabletDown)
        assertEquals(1, run.clutter)
        assertEquals(setOf(Cabin.DOOR_OPEN, Cabin.TABLET_DROP, Cabin.CLUTTER), cabinCodes().toSet())
    }

    @Test
    fun `a medium hit drops the tablet but the door holds`() {
        val run = crashed(20f)

        assertFalse(run.doorOpen)
        assertTrue(run.tabletDown)
        assertEquals(1, run.clutter)
    }

    @Test
    fun `a light hit only scatters things and a tap leaves the cabin alone`() {
        val light = crashed(13f)
        assertFalse(light.doorOpen)
        assertFalse(light.tabletDown)
        assertEquals(1, light.clutter)

        val tap = crashed(6f)
        assertEquals(0, tap.clutter)
        assertFalse(tap.tabletDown)
        assertTrue(cabinCodes().count { it == Cabin.CLUTTER } == 1)
    }

    /** Flat out, steering just enough to stay in the middle of the road. */
    private fun holdingTheRoad(run: StageRun) = DriverInput(
        steer = ((run.heading - run.track.headingAt(run.carS)) * 2f - run.carLat * 0.15f).coerceIn(-1f, 1f),
        throttle = true,
    )

    @Test
    fun `an open door holds the car back until it is shut`() {
        fun topSpeed(shut: Boolean): Float {
            val run = crashed(28f)
            assertTrue(run.doorOpen)
            if (shut) run.cabin(CabinAction.DOOR)
            run.run(1f, idle)
            run.placeAt(300f, 0f, 20f)
            repeat((30f / StageRun.TICK).toInt()) { run.run(StageRun.TICK, holdingTheRoad(run)) }
            return run.forwardSpeed
        }

        val open = topSpeed(shut = false)
        val closed = topSpeed(shut = true)
        assertTrue("door open $open, shut $closed", open < closed - 5f)
        assertTrue("still drivable with it open: $open", open > 15f)
    }

    @Test
    fun `an open door pulls the car off line`() {
        val run = crashed(28f)
        run.run(1f, idle)
        val shut = crashed(28f).apply { cabin(CabinAction.DOOR); run(1f, idle) }
        run.placeAt(300f, 0f, 20f)
        shut.placeAt(300f, 0f, 20f)

        run.run(2.5f)
        shut.run(2.5f)

        assertTrue("drifted to ${run.carLat}", abs(run.carLat) > 0.5f)
        assertEquals("a shut door leaves it straight", 0f, shut.carLat, 0.05f)
    }

    @Test
    fun `shutting the door is announced once`() {
        val run = crashed(28f)
        seen.clear()

        run.cabin(CabinAction.DOOR)
        run.cabin(CabinAction.DOOR)
        run.run(StageRun.DOOR_HOLD_SECONDS + StageRun.TICK * 3)

        assertFalse(run.doorOpen)
        assertEquals(listOf(Cabin.DOOR_SHUT), cabinCodes())
    }

    @Test
    fun `the tablet takes several grabs to pick up`() {
        val run = crashed(20f)
        seen.clear()

        run.cabin(CabinAction.TABLET)
        assertTrue(run.tabletDown)
        assertEquals(StageRun.TABLET_GRAB_STEP, run.tabletGrab, 0.001f)
        run.cabin(CabinAction.TABLET)
        assertTrue(run.tabletDown)
        run.cabin(CabinAction.TABLET)

        assertFalse(run.tabletDown)
        assertEquals(0f, run.tabletGrab, 0f)
        run.run(StageRun.TICK)
        assertEquals(listOf(Cabin.TABLET_UP), cabinCodes())
    }

    @Test
    fun `a slow hand lets the tablet slip back`() {
        val run = crashed(20f)

        run.cabin(CabinAction.TABLET)
        run.run(1f)
        assertTrue("grab ${run.tabletGrab}", run.tabletGrab in 0.1f..0.3f)
        run.run(3f)
        assertEquals(0f, run.tabletGrab, 0f)

        // Dawdling between grabs means it takes more of them.
        var grabs = 0
        while (run.tabletDown && grabs < 20) {
            run.cabin(CabinAction.TABLET)
            grabs++
            run.run(1f)
        }
        assertFalse(run.tabletDown)
        assertTrue("took $grabs grabs", grabs > 3)
    }

    @Test
    fun `grabbing at a tablet that is not on the floor does nothing`() {
        val run = road()

        run.cabin(CabinAction.TABLET)
        run.cabin(CabinAction.DOOR)
        run.cabin(CabinAction.CLUTTER)
        run.run(StageRun.TICK)

        assertEquals(0f, run.tabletGrab, 0f)
        assertEquals(0, run.clutter)
        assertTrue(cabinCodes().isEmpty())
    }

    @Test
    fun `clutter piles up hit after hit to a limit and is cleared a piece at a time`() {
        val run = road {
            for (i in 0 until 5) rock(ahead = 200f + i * 100f, lat = 0f, mirror = false)
        }
        for (i in 0 until 5) {
            run.placeAt(194f + i * 100f, 0f, 13f)
            run.runUntil(idle) { impacts == i + 1 }
        }

        assertEquals(StageRun.MAX_CLUTTER, run.clutter)
        seen.clear()
        repeat(5) { run.cabin(CabinAction.CLUTTER) }
        run.run(StageRun.TICK)

        assertEquals(0, run.clutter)
        assertEquals(List(StageRun.MAX_CLUTTER) { Cabin.CLUTTER_CLEARED }, cabinCodes())
    }

    @Test
    fun `the horn sounds for a moment`() {
        val run = road()

        run.cabin(CabinAction.HORN)
        assertEquals(StageRun.HORN_SECONDS, run.hornLeft, 0f)
        run.run(StageRun.HORN_SECONDS + 0.05f)

        assertEquals(0f, run.hornLeft, 0f)
        assertEquals(listOf(Cabin.HORN), cabinCodes())
        assertFalse(run.animalFleeing)
    }

    // --- animals ------------------------------------------------------------------------------

    private fun animalRoad(kind: AnimalKind = AnimalKind.COW, seed: Long = 1) = road(seed = seed) { animal(ahead = 300f, kind = kind) }

    @Test
    fun `an animal sets off across the road as the car comes near`() {
        val run = animalRoad()
        val animal = run.track.animals.single()
        run.placeAt(100f, 0f, 15f)

        run.run(0.5f)
        assertEquals(-1, run.animalId)

        run.runUntil { animalId == 0 }
        assertTrue("it starts when the car is ${animal.s - run.carS} m away", animal.s - run.carS in 60f..76f)
        val startLat = run.animalLat
        assertEquals(animal.from.sign * (halfWidth + 1.5f), startLat, 0.05f)

        run.run(1f, idle)
        assertEquals(startLat - animal.from.sign * AnimalKind.COW.walk, run.animalLat, 0.05f)
        assertFalse(run.animalFleeing)
        assertFalse(run.animalHit)
    }

    @Test
    fun `the horn sends the animal running`() {
        val run = animalRoad()
        val animal = run.track.animals.single()
        run.placeAt(250f, 0f, 0f)
        run.run(0.5f, idle)
        assertEquals(0, run.animalId)
        val before = run.animalLat

        run.cabin(CabinAction.HORN)
        assertTrue(run.animalFleeing)
        run.run(1f, idle)

        val moved = abs(run.animalLat - before)
        assertTrue("moved $moved m in a second", moved > AnimalKind.COW.walk * 2.5f)
        assertEquals("it keeps going the way it was headed", -animal.from.sign, if (run.animalLat < before) -1 else 1)
        assertTrue(run.snapshot().animalFleeing)
    }

    @Test
    fun `driving into an animal costs a little and it stays where it fell`() {
        val run = animalRoad()
        val animal = run.track.animals.single()
        run.placeAt(250f, 0f, 0f)
        // Wait for it to wander into the middle of the road.
        run.runUntil(DriverInput(handbrake = true)) { animalId == 0 && abs(animalLat) < 0.3f }
        run.placeAt(animal.s - 12f, 0f, 20f)

        run.runUntil(idle) { animalHit }

        val impact = impactsSeen().single()
        assertEquals(Hit.ANIMAL, impact.arg)
        assertEquals(1, run.impacts)
        assertTrue("damage ${run.damage}", run.damage in 3f..7f)
        assertTrue("speed ${run.speed}", run.speed in 11f..16f)
        val lat = run.animalLat
        run.run(0.5f, idle)
        assertEquals(lat, run.animalLat, 0f)
        assertEquals(1, run.impacts)
    }

    @Test
    fun `passing behind an animal is free`() {
        val run = animalRoad()
        val animal = run.track.animals.single()
        run.placeAt(250f, 0f, 0f)
        run.runUntil(DriverInput(handbrake = true)) { animalId == 0 && abs(animalLat) < 0.3f }
        run.placeAt(animal.s - 12f, 3.2f, 20f)

        run.runUntil(idle) { carS > animal.s + 10f }

        assertEquals(0, run.impacts)
        assertFalse(run.animalHit)
    }

    @Test
    fun `the animal is forgotten once the car is well past`() {
        val run = animalRoad()
        val animal = run.track.animals.single()
        run.placeAt(animal.s - 40f, 3f * animal.from.sign * -1f, 25f)
        run.run(0.2f)
        assertEquals(0, run.animalId)

        run.runUntil { carS > animal.s + 30f }

        assertEquals(-1, run.animalId)
        assertEquals(0, run.impacts)
    }

    @Test
    fun `a horn with no animal about scares nothing`() {
        val run = animalRoad()
        run.placeAt(50f, 0f, 0f)

        run.cabin(CabinAction.HORN)
        run.run(0.2f, idle)

        assertEquals(-1, run.animalId)
        assertFalse(run.animalFleeing)
    }

    // --- damage -------------------------------------------------------------------------------

    @Test
    fun `a damaged car has lost power`() {
        fun reach(run: StageRun): Float {
            run.cabin(CabinAction.DOOR)
            run.placeAt(400f, 0f, 20f)
            run.run(8f)
            return run.forwardSpeed
        }

        val fresh = reach(road())
        val hurt = crashed(30f, VehicleTuning(rockDamage = 80f))
        assertEquals(80f, hurt.damage, 3f)
        hurt.run(1f, idle)
        val limping = reach(hurt)
        assertTrue("fresh $fresh m/s, damaged $limping m/s", limping < fresh - 2f)
        assertTrue("it still goes: $limping", limping > 25f)
    }

    @Test
    fun `damage never reads above a wreck`() {
        val run = crashed(30f, VehicleTuning(rockDamage = 500f))

        assertEquals(100f, run.damage, 0f)
    }

    // --- what the other device is told --------------------------------------------------------

    @Test
    fun `a snapshot carries the state of the run`() {
        val run = road(conditions = Conditions(TimeOfDay.DAY, Weather.RAIN)) {
            rock(ahead = 200f, lat = 0f, mirror = false)
            animal(ahead = 240f, kind = AnimalKind.SHEEP)
        }
        run.placeAt(190f, 0f, 28f)
        run.runUntil(idle) { impacts == 1 }
        run.callout(Callout.CAUTION)
        run.flare()
        run.cabin(CabinAction.WIPERS)
        run.cabin(CabinAction.HORN)
        run.cabin(CabinAction.TABLET)
        run.run(0.5f, DriverInput(steer = 0.5f, brake = true, handbrake = true))

        val s = run.snapshot()

        assertEquals(run.tick, s.tick)
        assertEquals(Phase.RUNNING, s.phase)
        assertFalse(s.paused)
        assertEquals(0f, s.countdown, 0f)
        assertEquals(run.carX, s.x, 0f)
        assertEquals(run.carY, s.y, 0f)
        assertEquals(run.heading, s.heading, 0f)
        assertEquals(run.speed, kotlin.math.hypot(s.vx, s.vy), 0.001f)
        assertEquals(run.yawRate, s.yawRate, 0f)
        assertEquals(run.steer, s.steer, 0f)
        assertTrue(s.steer > 0.3f)
        assertEquals(run.slip, s.slip, 0f)
        assertTrue(s.braking && s.handbrake)
        assertEquals(run.damage, s.damage, 0f)
        assertTrue(s.damage > 15f)
        assertEquals(run.timeLeft, s.timeLeft, 0f)
        assertEquals(run.elapsed, s.elapsed, 0f)
        assertEquals(1, s.impacts)
        assertEquals(Callout.CAUTION, s.callout)
        assertEquals(run.flareLeft, s.flareLeft, 0f)
        assertTrue(s.flareLeft > 3f && s.flareCooldown > s.flareLeft)
        assertEquals(Weather.RAIN, s.weather)
        assertTrue(s.wipers && s.doorOpen && s.tabletDown)
        assertEquals(run.tabletGrab, s.tabletGrab, 0f)
        assertTrue(s.tabletGrab > 0.1f)
        assertEquals(1, s.clutter)
        assertEquals(run.hornLeft, s.hornLeft, 0f)
        assertEquals(0, s.animalId)
        assertEquals(run.animalLat, s.animalLat, 0f)
        assertTrue(s.animalFleeing)
        assertFalse(s.animalHit)
        assertEquals(run.mud, s.mud, 0f)
        assertEquals(run.rain, s.rain, 0f)
    }

    @Test
    fun `a snapshot of a fresh run is the start line`() {
        val run = StageRun(stage(), seed = 1)

        val s = run.snapshot()

        assertEquals(0, s.tick)
        assertEquals(Phase.COUNTDOWN, s.phase)
        assertEquals(3f, s.countdown, 0f)
        assertEquals(30f, s.timeLeft, 0f)
        assertEquals(0f, s.vx, 0f)
        assertEquals(0f, s.vy, 0f)
        assertNull(s.callout)
        assertEquals(-1, s.animalId)
        assertFalse(s.offroad || s.inWater || s.braking || s.handbrake || s.wipers || s.doorOpen || s.tabletDown)
    }

    @Test
    fun `ticks count simulation steps`() {
        val run = StageRun(stage(), seed = 1)

        run.run(1f)

        assertEquals(120, run.tick)
    }

    // --- bits and pieces ----------------------------------------------------------------------

    @Test
    fun `progress runs from the start line to the finish`() {
        val run = StageRun(stage(), seed = 1)
        run.startNow()
        val t = run.track

        run.placeAt((t.startS + t.finishS) / 2f, 0f, 0f)
        assertEquals(0.5f, run.progress, 0.001f)
        run.placeAt(t.finishS + 20f, 0f, 0f)
        assertEquals(1f, run.progress, 0f)
    }

    @Test
    fun `the car picked in the garage is the one that runs`() {
        val stoat = Garage.cars[1]
        val run = StageRun(stage(), seed = 1, car = stoat)

        assertEquals("Stoat", run.car.name)
        assertEquals(Garage.cars[0], StageRun(stage(), seed = 1).car)
        assertEquals(Garage.cars.last(), Garage.car(99))
        assertEquals(Garage.cars.first(), Garage.car(-3))
        assertEquals(Garage.cars.size, Garage.blurbs.size)
    }

    @Test
    fun `the garage's cars really do drive differently`() {
        fun speedAfter(seconds: Float, car: Int): Float {
            val run = StageRun(stage(startTime = 1000f) { straight(3000f) }, 1, car = Garage.cars[car])
            run.startNow()
            run.run(seconds)
            return run.speed
        }

        val speeds = Garage.cars.indices.map { speedAfter(5f, it) }
        assertEquals("all different: $speeds", speeds.size, speeds.toSet().size)
        assertTrue("all get going: $speeds", speeds.all { it > 14f })
    }

    @Test
    fun `gear and revs can be worked out from speed alone for the other device`() {
        assertEquals(1, RunView.gearFor(0f))
        assertEquals(2, RunView.gearFor(12f))
        assertEquals(5, RunView.gearFor(50f))
        assertEquals(5, RunView.gearFor(80f))
        assertTrue(RunView.rpmFor(9.5f) > RunView.rpmFor(2f))
        assertTrue(RunView.rpmFor(10.5f) < RunView.rpmFor(9.5f))
        for (v in 0..80) assertTrue(RunView.rpmFor(v.toFloat()) in 0.12f..1f)
    }

    @Test
    fun `a run uses the stage's own conditions unless told otherwise`() {
        val dusk = Conditions(TimeOfDay.DUSK, Weather.SNOW)
        val run = StageRun(stage(conditions = dusk), seed = 1)

        assertEquals(dusk, run.conditions)
        assertEquals(Weather.SNOW, run.weather)
        assertEquals(TimeOfDay.DUSK, run.time)
        assertNotNull(run.track)
    }

    @Test
    fun `uphill is slower than down`() {
        fun speedOn(percent: Float): Float {
            val run = StageRun(stage(startTime = 1000f) { slope(percent); straight(3000f) }, 1)
            run.startNow()
            run.run(8f)
            return run.speed
        }

        val up = speedOn(9f)
        val flat = speedOn(0f)
        val down = speedOn(-9f)
        assertTrue("up $up flat $flat down $down", up < flat - 1f && flat < down - 1f)
    }

    // --- jumps and ice ------------------------------------------------------------------------

    /** Heading change from steering hard left for [seconds] once the car reaches [from], at [speed]. */
    private fun turnAt(from: Float, speed: Float, seconds: Float, layout: TrackBuilder.() -> Unit): Pair<Float, Boolean> {
        val run = road(layout = layout)
        run.placeAt(from, 0f, speed)
        val before = run.heading
        var flew = false
        repeat(Math.round(seconds / StageRun.TICK)) {
            run.step(DriverInput(steer = -1f, throttle = true))
            flew = flew || run.airborne
            run.events.clear()
        }
        return abs(run.heading - before) to flew
    }

    @Test
    fun `flat out over a jump the car flies and cannot be steered until it lands`() {
        val (inAir, flew) = turnAt(205f, 30f, 0.35f) { straight(200f); jump(length = 36f, height = 2.6f); straight(200f) }
        val (onGround, rolled) = turnAt(205f, 30f, 0.35f) { straight(200f); crest(length = 36f, height = 2.6f); straight(200f) }

        assertTrue("took off", flew)
        assertFalse("a plain crest keeps it on the road", rolled)
        assertTrue("turned $inAir in the air against $onGround on the ground", inAir < onGround * 0.6f)
    }

    @Test
    fun `taken slowly a jump is just a bump`() {
        val (_, flew) = turnAt(200f, 9f, 1.5f) { straight(200f); jump(length = 36f, height = 2.6f); straight(200f) }

        assertFalse(flew)
    }

    @Test
    fun `ice stays ice in the snow and in the rain`() {
        for (weather in listOf(Weather.CLEAR, Weather.SNOW, Weather.RAIN)) {
            val conditions = Conditions(TimeOfDay.DAY, weather)
            val run = road(conditions = conditions) { surface(Surface.ICE) }
            run.run(0.5f)
            assertEquals(weather.name, Surface.ICE, run.surface)
        }
    }
}
