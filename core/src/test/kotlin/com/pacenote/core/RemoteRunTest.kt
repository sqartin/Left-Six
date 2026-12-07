package com.pacenote.core

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Environment
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RemoteRun
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.Snapshot
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.sim.Hit
import com.pacenote.core.support.CrewBot
import com.pacenote.core.track.Edge
import com.pacenote.core.track.Surface
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class RemoteRunTest {

    private val frame = 1f / 60f
    private val snapEvery = 6 // simulation ticks: 20 Hz

    private fun stage(layout: TrackBuilder.() -> Unit = { straight(3000f) }) = Stage(
        index = 0, name = "Test", summary = "", environment = Environment.COUNTRYSIDE,
        conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        startTime = 300f, goldTime = 20f, silverTime = 25f, bronzeTime = 30f,
        layout = { TrackBuilder("Test", 4.5f).apply(layout).finish() },
    )

    /**
     * The driving device and the watching one, joined by a wire that delivers each snapshot
     * after its own delay. Time moves in simulation ticks; the watcher draws at 60 Hz.
     */
    private inner class Feed(
        val real: StageRun,
        val remote: RemoteRun,
        private val delay: (Int) -> Float = { 0.03f },
        private val input: (StageRun) -> DriverInput = { DriverInput(throttle = true) },
    ) {
        private val inFlight = ArrayList<Pair<Float, Snapshot>>()
        private var now = 0f
        private var sent = 0
        var sending = true
        /** Where the real car was at each tick, for comparing with what is shown later. */
        val history = ArrayList<Float>()
        var onFrame: (() -> Unit)? = null

        fun run(seconds: Float) {
            repeat(Math.round(seconds / StageRun.TICK)) {
                real.step(input(real))
                for (e in real.events) remote.onEvent(e)
                real.events.clear()
                history += real.carS
                now += StageRun.TICK
                if (sending && real.tick % snapEvery == 0) inFlight += (now + delay(sent++)) to real.snapshot()
                val due = inFlight.filter { it.first <= now }
                inFlight.removeAll(due)
                for ((_, s) in due) remote.apply(s)
                if (real.tick % 2 == 0) {
                    remote.advance(frame)
                    onFrame?.invoke()
                }
            }
        }

        /** How far along the road the real car was [seconds] ago. */
        fun realS(seconds: Float): Float = history[(history.size - 1 - Math.round(seconds / StageRun.TICK)).coerceAtLeast(0)]
    }

    private fun feed(
        stage: Stage = stage(), seed: Long = 1,
        delay: (Int) -> Float = { 0.03f },
        input: (StageRun) -> DriverInput = { DriverInput(throttle = true) },
    ): Feed {
        val real = StageRun(stage, seed)
        real.startNow()
        return Feed(real, RemoteRun(stage, seed), delay, input)
    }

    /** Arrival delays between 20 and 60 ms, in an order that never repeats neatly. */
    private val jitter: (Int) -> Float = { i -> 0.02f + ((i * 7919) % 41) / 1000f }

    private fun snapshotAt(run: StageRun, s: Float, lat: Float = 0f, tick: Int, speed: Float = 0f): Snapshot {
        val t = run.track
        val h = t.headingAt(s)
        return run.snapshot().copy(
            tick = tick, phase = Phase.RUNNING, x = t.worldX(s, lat), y = t.worldY(s, lat), heading = h,
            vx = kotlin.math.cos(h) * speed, vy = kotlin.math.sin(h) * speed, yawRate = 0f,
        )
    }

    // --- before anything arrives ----------------------------------------------------------------

    @Test
    fun `before any snapshot the car waits on the start line`() {
        val s = stage()
        val remote = RemoteRun(s, 1)

        remote.advance(1f)

        assertEquals(Phase.COUNTDOWN, remote.phase)
        assertEquals(remote.track.startS, remote.carS, 0f)
        assertEquals(remote.track.centerX(remote.track.startS), remote.carX, 0f)
        assertEquals(0f, remote.speed, 0f)
        assertEquals(StageRun.COUNTDOWN_SECONDS, remote.countdown, 0f)
        assertEquals(300f, remote.timeLeft, 0f)
        assertFalse(remote.paused)
        assertNull(remote.result)
        assertNull(remote.callout)
        assertEquals(-1, remote.animalId)
        assertEquals(0, remote.rejected)
    }

    @Test
    fun `it builds the same road as the driving device`() {
        val forest = Stages.all[2]
        val real = StageRun(forest, 31)
        val remote = RemoteRun(forest, 31)

        assertEquals(real.track.notes, remote.track.notes)
        assertEquals(real.track.hazards, remote.track.hazards)
        assertEquals(real.track.forks, remote.track.forks)
        assertEquals(forest.conditions, remote.conditions)
        assertEquals(real.sight, remote.sight, 0f)
    }

    // --- following ------------------------------------------------------------------------------

    @Test
    fun `the shown car trails the real one by about the buffer delay`() {
        val f = feed(delay = jitter)
        f.run(6f)

        val errors = ArrayList<Float>()
        f.onFrame = {
            // What is on screen should be the car as it was DELAY ago, plus the trip over the wire.
            val shownAge = RemoteRun.DELAY + 0.04f
            errors += f.remote.carS - f.realS(shownAge)
        }
        f.run(3f)

        val speed = f.real.speed
        val behind = f.real.carS - f.remote.carS
        assertTrue("real car is at $speed m/s", speed > 25f)
        assertTrue("trails by $behind m at $speed m/s", behind > speed * (RemoteRun.DELAY + 0.01f) && behind < speed * (RemoteRun.DELAY + 0.09f))
        assertTrue("worst error against the delayed truth ${errors.maxOf { abs(it) }} m", errors.all { abs(it) < speed * 0.035f })
        assertEquals(f.real.speed, f.remote.speed, 1f)
    }

    @Test
    fun `with snapshots arriving evenly the shown car moves at the real car's pace`() {
        val f = feed(delay = { 0.03f })
        f.run(5f)

        var last = f.remote.carS
        var biggest = 0f
        var smallest = Float.MAX_VALUE
        f.onFrame = {
            val step = f.remote.carS - last
            biggest = maxOf(biggest, step)
            smallest = minOf(smallest, step)
            last = f.remote.carS
        }
        f.run(4f)

        val perFrame = f.real.speed * frame
        assertTrue("slowest frame $smallest m at $perFrame m per frame", smallest > perFrame * 0.7f)
        assertTrue("fastest frame $biggest m at $perFrame m per frame", biggest < perFrame * 1.3f)
    }

    /** The shown car's distance covered in each frame over [seconds], after [settle] seconds. */
    private fun steps(f: Feed, settle: Float = 5f, seconds: Float = 4f): List<Float> {
        f.run(settle)
        var last = f.remote.carS
        val steps = ArrayList<Float>()
        f.onFrame = {
            steps += f.remote.carS - last
            last = f.remote.carS
        }
        f.run(seconds)
        return steps
    }

    @Test
    fun `with snapshots arriving unevenly the shown car still moves at an even pace`() {
        val f = feed(delay = jitter)
        val steps = steps(f)
        // Timed by the driving device's clock, not by arrival: 20 to 60 ms of jitter does not
        // show. The car is still gathering speed, so each frame is held against the one before.
        val perFrame = f.real.speed * frame
        assertTrue("stepped back ${steps.min()} m", steps.min() > 0f)
        val change = steps.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue("pace changed by $change m from one frame to the next at $perFrame m per frame", change < perFrame * 0.05f)
    }

    @Test
    fun `over a slow connection that delivers in bursts the shown car neither stalls nor surges`() {
        // Mobile data through a public broker: 60 to 180 ms on the way, and every so often a
        // quarter-second hiccup that holds back the next few and then lets them through together.
        // In order, as the broker's connection delivers them.
        val rnd = java.util.Random(5)
        val d = FloatArray(400) { 0.06f + rnd.nextFloat() * 0.12f }
        for (i in d.indices) if (rnd.nextInt(25) == 0) d[i] += 0.25f
        for (i in 1 until d.size) d[i] = maxOf(d[i], d[i - 1] - snapEvery * StageRun.TICK + 0.002f)
        val f = feed(delay = { d[it] }, input = { DriverInput(throttle = it.speed < 22f) })
        val steps = steps(f, settle = 6f, seconds = 8f)

        val perFrame = f.real.speed * frame
        assertTrue("real car is at ${f.real.speed} m/s", f.real.speed > 20f)
        assertTrue("slowest frame ${steps.min()} m at $perFrame m per frame", steps.min() > perFrame * 0.8f)
        assertTrue("fastest frame ${steps.max()} m at $perFrame m per frame", steps.max() < perFrame * 1.2f)
        // Waiting out the slow snapshots costs some delay, but never more than the most allowed.
        val behind = f.real.carS - f.remote.carS
        assertTrue("trails by $behind m", behind < f.real.speed * (RemoteRun.MAX_DELAY + 0.2f))
    }

    @Test
    fun `the shown car leans out of the corners the way the real one does`() {
        val farm = Stages.all[0]
        val real = StageRun(farm, 4)
        val bot = CrewBot(real)
        val f = Feed(real, RemoteRun(farm, 4), jitter) { bot.drive() }
        var agree = 0
        var disagree = 0
        var biggest = 0f
        f.onFrame = {
            biggest = maxOf(biggest, abs(f.remote.roll), abs(f.remote.pitch))
            if (f.real.phase == Phase.RUNNING && abs(f.real.roll) > 0.02f) {
                if (f.remote.roll * f.real.roll > 0f) agree++ else disagree++
            }
        }

        f.run(50f)

        assertTrue("only ${agree + disagree} frames of real lean", agree + disagree > 100)
        assertTrue("leaned with the real car $agree times, against it $disagree", agree > disagree * 4)
        assertTrue("leaned $biggest rad", biggest < 0.1f)
    }

    @Test
    fun `it follows a real stage through its corners without leaving the road the car is on`() {
        val forest = Stages.all[2]
        val real = StageRun(forest, 4)
        val bot = CrewBot(real)
        val f = Feed(real, RemoteRun(forest, 4), jitter) { bot.drive() }
        var worstLat = 0f
        var worstBack = 0f
        var worstGap = 0f
        var last = f.remote.carS
        f.onFrame = {
            worstBack = minOf(worstBack, f.remote.carS - last)
            last = f.remote.carS
            if (f.real.phase == Phase.RUNNING && f.history.size > 60) {
                worstGap = maxOf(worstGap, abs(f.remote.carS - f.realS(RemoteRun.DELAY + 0.04f)))
                worstLat = maxOf(worstLat, abs(f.remote.carLat))
            }
        }

        f.run(60f)

        assertTrue("real car got to ${f.real.carS}", f.real.carS > 900f)
        assertTrue("stepped back $worstBack m", worstBack > -0.05f)
        assertTrue("strayed $worstGap m from the delayed truth", worstGap < 1.5f)
        assertTrue("shown ${worstLat} m off the centreline", worstLat < forest.buildTrack(4).baseHalfWidth + 2.5f)
        assertEquals(f.real.heading, f.remote.heading, 0.25f)
    }

    @Test
    fun `the heading turns the short way round`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        val a = snapshotAt(real, 100f, tick = 1).copy(heading = 3.1f)
        val b = snapshotAt(real, 100f, tick = 2).copy(heading = -3.1f)

        remote.apply(a)
        remote.advance(0.05f)
        remote.apply(b)
        var worst = 0f
        repeat(30) {
            remote.advance(0.01f)
            // Never swings back through zero on its way from just under pi to just over minus pi.
            worst = maxOf(worst, abs(abs(remote.heading) - 3.14f))
        }

        assertTrue("heading wandered $worst rad from pi", worst < 0.1f)
    }

    @Test
    fun `clock, countdown and flare tick on between snapshots`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        remote.apply(real.snapshot().copy(tick = 1, countdown = 2f))
        remote.advance(0.5f)
        assertEquals(1.5f, remote.countdown, 0.001f)
        assertEquals(300f, remote.timeLeft, 0f)

        remote.apply(real.snapshot().copy(tick = 2, phase = Phase.RUNNING, countdown = 0f, timeLeft = 200f, elapsed = 10f, flareLeft = 3f, flareCooldown = 13f))
        remote.advance(0.5f)

        assertEquals(199.5f, remote.timeLeft, 0.001f)
        assertEquals(10.5f, remote.elapsed, 0.001f)
        assertEquals(2.5f, remote.flareLeft, 0.001f)
        assertEquals(12.5f, remote.flareCooldown, 0.001f)
    }

    @Test
    fun `nothing ticks while the run is paused or over`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        remote.apply(real.snapshot().copy(tick = 1, phase = Phase.RUNNING, paused = true, timeLeft = 200f, elapsed = 10f))
        remote.advance(1f)
        assertTrue(remote.paused)
        assertEquals(200f, remote.timeLeft, 0f)
        assertEquals(10f, remote.elapsed, 0f)

        remote.apply(real.snapshot().copy(tick = 2, phase = Phase.ENDED, timeLeft = 150f, elapsed = 60f))
        remote.advance(1f)
        assertEquals(Phase.ENDED, remote.phase)
        assertEquals(150f, remote.timeLeft, 0f)
        assertEquals(60f, remote.elapsed, 0f)
    }

    @Test
    fun `the shown clock never runs below zero`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)

        remote.apply(real.snapshot().copy(tick = 1, phase = Phase.RUNNING, timeLeft = 0.2f))
        remote.advance(1f)

        assertEquals(0f, remote.timeLeft, 0f)
    }

    @Test
    fun `everything in the latest snapshot shows on the watching device`() {
        val s = stage { surface(Surface.ASPHALT); animal(ahead = 150f, kind = com.pacenote.core.track.AnimalKind.COW); straight(3000f) }
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        val snap = snapshotAt(real, 100f, tick = 9, speed = 20f).copy(
            paused = false, slip = 0.4f, offroad = false, inWater = true, braking = true, handbrake = true,
            damage = 33f, penalty = 4f, impacts = 2, checkpointsPassed = 0, callout = Callout.RIGHT,
            weather = Weather.RAIN, mud = 0.3f, rain = 0.6f, wipers = true, doorOpen = true, tabletDown = true,
            tabletGrab = 0.34f, clutter = 2, hornLeft = 0.5f, animalId = 0, animalLat = -2f, animalFleeing = true,
            animalHit = false, steer = -0.5f,
        )

        remote.apply(snap)
        remote.advance(frame)

        assertEquals(Phase.RUNNING, remote.phase)
        assertEquals(0.4f, remote.slip, 0f)
        assertTrue(remote.inWater && remote.braking && remote.handbrake)
        assertEquals(Surface.FORD, remote.surface)
        assertEquals(33f, remote.damage, 0f)
        assertEquals(4f, remote.penalty, 0f)
        assertEquals(2, remote.impacts)
        assertEquals(Callout.RIGHT, remote.callout)
        assertEquals(Weather.RAIN, remote.weather)
        assertEquals(0.3f, remote.mud, 0f)
        assertEquals(0.6f, remote.rain, 0f)
        assertEquals(0.33f, remote.blinded, 0.001f)
        assertTrue(remote.wipers && remote.doorOpen && remote.tabletDown)
        assertEquals(0.34f, remote.tabletGrab, 0f)
        assertEquals(2, remote.clutter)
        assertEquals(0.5f, remote.hornLeft, 0f)
        assertEquals(0, remote.animalId)
        assertEquals(-2f, remote.animalLat, 0f)
        assertTrue(remote.animalFleeing)
        assertFalse(remote.animalHit)
        assertEquals(-0.5f, remote.steer, 0f)
        assertEquals(20f, remote.speed, 0.01f)
        assertEquals(100f, remote.carS, 0.05f)
        assertEquals(240f * 0.7f, remote.sight, 0.01f)
    }

    @Test
    fun `the shown surface follows the road, the weather and the verge`() {
        val s = stage { straight(200f); surface(Surface.ASPHALT); straight(3000f) }
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)

        remote.apply(snapshotAt(real, 100f, tick = 1))
        remote.advance(frame)
        assertEquals(Surface.GRAVEL, remote.surface)

        remote.apply(snapshotAt(real, 400f, tick = 2).copy(weather = Weather.RAIN))
        remote.advance(frame)
        assertEquals(Surface.WET, remote.surface)

        remote.apply(snapshotAt(real, 401f, lat = 6f, tick = 3).copy(offroad = true))
        remote.advance(frame)
        assertEquals(Surface.GRASS, remote.surface)
    }

    @Test
    fun `hazards reported hit are marked and other impacts are not mistaken for them`() {
        val forest = Stages.all[2]
        val remote = RemoteRun(forest, 1)

        remote.onEvent(GameEvent(EventType.IMPACT, 0.5f, arg = 3))
        remote.onEvent(GameEvent(EventType.IMPACT, 0.5f, arg = Hit.BANK))
        remote.onEvent(GameEvent(EventType.IMPACT, 0.5f, arg = Hit.ANIMAL))
        remote.onEvent(GameEvent(EventType.IMPACT, 0.5f, arg = 9999))
        remote.onEvent(GameEvent(EventType.CHECKPOINT, 10f, arg = 1))

        assertEquals(listOf(3), remote.track.hazards.indices.filter { remote.isHazardHit(it) })
    }

    @Test
    fun `the result is shown once it is sent`() {
        val remote = RemoteRun(stage(), 1)
        val result = RunResult(Outcome.FINISHED, 99.5f, 0f, 1, 12f, Medal.SILVER, listOf(40f), 1f)

        remote.onResult(result)

        assertEquals(result, remote.result)
    }

    // --- being put back on the road -----------------------------------------------------------

    @Test
    fun `a car put back on the road appears there rather than sliding across the map`() {
        val s = stage { edges(left = Edge.BANK, right = Edge.CLIFF); straight(3000f) }
        val real = StageRun(s, 1)
        real.startNow()
        real.placeAt(400f, 0f, 24f)
        var reset = false
        val f = Feed(real, RemoteRun(s, 1), jitter) { run ->
            if (run.events.any { it.type == EventType.RESET }) reset = true
            DriverInput(steer = if (reset) 0f else 1f, throttle = true)
        }
        // Watch every drawn frame from before the fall until well after the car is back.
        val shown = ArrayList<Pair<Float, Float>>()
        var resetSeen = false
        f.onFrame = { shown += f.remote.carS to f.remote.carLat }
        var guard = 0
        while (!resetSeen && guard++ < 600) {
            f.run(StageRun.TICK)
            resetSeen = f.real.penalty > 0f
        }
        assertTrue("the real car went over", resetSeen)
        val backAt = f.real.carS
        val before = shown.size
        f.run(0.6f)

        val after = shown.drop(before)
        // Every frame shows the car either still out by the edge or back on the centreline:
        // never part way between the two.
        val between = after.filter { (s, lat) -> abs(lat) > 1f && abs(lat) < 4f && abs(s - backAt) < 11f }
        assertTrue("slid through $between", between.isEmpty())
        assertEquals(backAt, f.remote.carS, 0.5f)
        assertEquals(0f, f.remote.carLat, 0.3f)
        val jumps = after.zipWithNext().count { (a, b) -> a.first - b.first > 5f }
        assertEquals("one jump back, not a slide", 1, jumps)
    }

    @Test
    fun `a teleport is shown at once without waiting out the buffer delay`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        for (i in 1..5) {
            remote.apply(snapshotAt(real, 500f + i, tick = i, speed = 20f))
            remote.advance(0.05f)
        }
        assertTrue(remote.carS > 499f)

        remote.apply(snapshotAt(real, 480f, tick = 6))
        remote.advance(frame)

        assertEquals(480f, remote.carS, 0.1f)
        assertEquals(0f, remote.speed, 0f)
    }

    @Test
    fun `it finds a car that reappears anywhere on the stage`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        remote.apply(snapshotAt(real, 50f, tick = 1))
        remote.advance(frame)

        remote.apply(snapshotAt(real, 2000f, lat = 2f, tick = 2))
        remote.advance(frame)

        assertEquals(2000f, remote.carS, 0.1f)
        assertEquals(2f, remote.carLat, 0.05f)
    }

    // --- when snapshots stop --------------------------------------------------------------------

    @Test
    fun `when snapshots stop the car coasts briefly and then holds`() {
        val f = feed()
        f.run(6f)
        val speed = f.real.speed
        f.sending = false
        f.run(0.1f) // let what was in flight land
        val lastSent = f.remote.carS

        val positions = ArrayList<Float>()
        f.onFrame = { positions += f.remote.carS }
        f.run(3f)

        val coasted = positions.last() - lastSent
        assertTrue("carried on $coasted m at $speed m/s", coasted > speed * 0.15f && coasted < speed * 0.6f)
        assertTrue("never goes backwards", positions.zipWithNext().all { (a, b) -> b >= a })
        val settled = positions.takeLast(120)
        assertEquals("holds still", settled.first(), settled.last(), 0f)
        assertTrue("holding within a second", positions[60] == positions.last())
    }

    @Test
    fun `it picks the car up again when snapshots resume`() {
        val f = feed()
        f.run(5f)
        f.sending = false
        f.run(2f)
        val stuck = f.real.carS - f.remote.carS
        assertTrue("fell $stuck m behind while cut off", stuck > 30f)

        f.sending = true
        f.run(1f)

        val behind = f.real.carS - f.remote.carS
        assertTrue("back to trailing by $behind m", behind > 0f && behind < f.real.speed * 0.25f)
    }

    // --- what it will not believe ---------------------------------------------------------------

    @Test
    fun `an old or repeated snapshot changes nothing`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        remote.apply(snapshotAt(real, 200f, tick = 50).copy(damage = 10f, timeLeft = 100f))
        remote.advance(frame)

        remote.apply(snapshotAt(real, 150f, tick = 49).copy(damage = 5f, timeLeft = 120f))
        remote.apply(snapshotAt(real, 180f, tick = 50).copy(damage = 7f, timeLeft = 110f))
        remote.advance(0.3f)

        assertEquals(10f, remote.damage, 0f)
        assertEquals(200f, remote.carS, 0.1f)
        assertEquals(0, remote.rejected)
    }

    @Test
    fun `a pause is believed even though a paused run sends the tick it sent before`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        val moving = snapshotAt(real, 200f, tick = 50, speed = 20f)
        remote.apply(moving)
        remote.advance(frame)

        remote.apply(moving.copy(paused = true))
        remote.advance(frame)
        assertTrue(remote.paused)

        // Resumed and paused again before the next step: still the same tick.
        remote.apply(moving.copy(paused = false))
        remote.advance(frame)
        assertFalse(remote.paused)
        assertEquals(0, remote.rejected)
    }

    @Test
    fun `a paused car is shown where it stopped, not coasting on`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        for (i in 1..6) {
            remote.apply(snapshotAt(real, 200f + i, tick = i * 6, speed = 20f))
            remote.advance(0.05f)
        }

        remote.apply(snapshotAt(real, 206f, tick = 36, speed = 20f).copy(paused = true))
        repeat(120) { remote.advance(frame) }

        assertEquals(206f, remote.carS, 0.05f)
    }

    @Test
    fun `after a pause the car moves off from where it stopped, never back`() {
        val f = feed(delay = jitter)
        f.run(4f)
        f.real.paused = true
        f.run(2f)
        val stopped = f.remote.carS
        assertEquals("shown where it stopped", f.real.carS, stopped, 0.3f)
        var last = stopped
        var worst = 0f
        f.onFrame = {
            worst = minOf(worst, f.remote.carS - last)
            last = f.remote.carS
        }
        f.real.paused = false
        f.run(2f)
        assertTrue("stepped back $worst m", worst >= 0f)
        assertTrue(f.remote.carS > stopped + 10f)
    }

    @Test
    fun `snapshots that cannot be real are refused and counted`() {
        val s = stage { animal(ahead = 500f, kind = com.pacenote.core.track.AnimalKind.SHEEP); straight(3000f) }
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        val good = snapshotAt(real, 200f, tick = 10, speed = 20f).copy(damage = 10f)
        remote.apply(good)
        remote.advance(frame)
        var tick = 11

        val lies = listOf(
            good.copy(x = Float.NaN),
            good.copy(y = Float.POSITIVE_INFINITY),
            good.copy(heading = Float.NaN),
            good.copy(vx = Float.NaN),
            good.copy(yawRate = Float.NEGATIVE_INFINITY),
            good.copy(timeLeft = Float.NaN),
            good.copy(elapsed = Float.NaN),
            good.copy(damage = Float.NaN),
            good.copy(vx = 200f),
            good.copy(vx = 70f, vy = 70f),
            good.copy(damage = -1f),
            good.copy(damage = 100.5f),
            good.copy(x = good.x + 60f),
            good.copy(y = good.y + 100_000f),
            good.copy(animalId = 1),
            good.copy(animalId = 999),
            good.copy(clutter = -1),
            good.copy(clutter = StageRun.MAX_CLUTTER + 1),
        )
        for ((i, lie) in lies.withIndex()) {
            remote.apply(lie.copy(tick = tick++))
            assertEquals("lie $i was believed: $lie", i + 1, remote.rejected)
        }
        remote.advance(0.5f)

        assertEquals(10f, remote.damage, 0f)
        assertTrue("still by the last honest position: ${remote.carS}", remote.carS in 199f..212f)
        assertTrue(remote.carX.isFinite() && remote.carY.isFinite() && remote.heading.isFinite())
    }

    @Test
    fun `a refused snapshot does not block the honest ones that follow`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)
        remote.apply(snapshotAt(real, 200f, tick = 10))
        remote.apply(snapshotAt(real, 201f, tick = 500).copy(damage = 900f))

        remote.apply(snapshotAt(real, 201f, tick = 11).copy(damage = 20f))
        remote.advance(frame)

        assertEquals(1, remote.rejected)
        assertEquals(20f, remote.damage, 0f)
    }

    @Test
    fun `plausible extremes are accepted`() {
        val s = stage { animal(ahead = 500f, kind = com.pacenote.core.track.AnimalKind.SHEEP); straight(3000f) }
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)

        remote.apply(snapshotAt(real, 200f, lat = 7.4f, tick = 1, speed = 60f).copy(damage = 100f, clutter = 3, animalId = 0))
        remote.apply(snapshotAt(real, 203f, lat = -7.4f, tick = 2, speed = 0f).copy(damage = 0f, clutter = 0, animalId = -1))

        assertEquals(0, remote.rejected)
    }

    @Test
    fun `a very first snapshot far from the road is refused too`() {
        val s = stage()
        val real = StageRun(s, 1)
        val remote = RemoteRun(s, 1)

        remote.apply(snapshotAt(real, 1500f, lat = 80f, tick = 1))
        remote.advance(frame)

        assertEquals(1, remote.rejected)
        assertEquals(remote.track.startS, remote.carS, 0f)
    }

    @Test
    fun `the watcher mirrors a whole real run including its cabin`() {
        val s = stage { rock(ahead = 300f, lat = 0f, mirror = false); straight(3000f) }
        val real = StageRun(s, 1)
        real.startNow()
        var acted = false
        val f = Feed(real, RemoteRun(s, 1), jitter) { run ->
            if (run.impacts > 0 && !acted) {
                acted = true
                run.hold(Hold.WIPERS, true)
                run.callout(Callout.CAUTION)
            }
            DriverInput(throttle = true)
        }

        f.run(12f)

        assertTrue(f.real.impacts >= 1)
        assertEquals(f.real.impacts, f.remote.impacts)
        assertTrue(f.remote.isHazardHit(0))
        assertEquals(f.real.damage, f.remote.damage, 0f)
        assertEquals(f.real.doorOpen, f.remote.doorOpen)
        assertEquals(f.real.tabletDown, f.remote.tabletDown)
        assertEquals(f.real.clutter, f.remote.clutter)
        assertTrue(f.remote.wipers)
        assertEquals(f.real.tabletHeld, f.remote.tabletHeld)
        assertEquals(f.real.tabletSlide, f.remote.tabletSlide, 0.051f)
        assertEquals(f.real.timeLeft, f.remote.timeLeft, 0.12f)
        assertEquals(f.real.elapsed, f.remote.elapsed, 0.12f)
        assertEquals(0, f.remote.rejected)
    }
}
