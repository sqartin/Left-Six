package com.pacenote.core

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Environment
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.AiNavigator
import com.pacenote.core.nav.Personality
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.support.CrewBot
import com.pacenote.core.track.Surface
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The navigator's two hands: the tablet that the car throws about, and the wiper switch and door
 * handle that can only be worked by letting go of it.
 */
class HoldTest {

    private val idle = DriverInput()
    private val seen = ArrayList<GameEvent>()

    private fun road(surface: Surface = Surface.GRAVEL, weather: Weather = Weather.CLEAR, layout: TrackBuilder.() -> Unit = {}): StageRun {
        val stage = Stage(
            index = 0, name = "Test", summary = "", environment = Environment.COUNTRYSIDE,
            conditions = Conditions(TimeOfDay.DAY, weather),
            startTime = 500f, goldTime = 20f, silverTime = 25f, bronzeTime = 30f,
            layout = { TrackBuilder("Test", 4.5f).surface(surface).apply(layout).straight(3000f).finish() },
        )
        return StageRun(stage, seed = 1).also { it.startNow() }
    }

    /** Holds [speed] down the middle of the road. */
    private fun StageRun.cruise(speed: Float) = DriverInput(
        steer = ((heading - track.headingAt(carS)) * 2f - carLat * 0.15f).coerceIn(-1f, 1f),
        throttle = forwardSpeed < speed,
    )

    private fun StageRun.run(seconds: Float, input: StageRun.() -> DriverInput = { idle }) {
        repeat(Math.round(seconds / StageRun.TICK)) {
            step(input())
            seen += events
            events.clear()
        }
    }

    private fun cabinCodes() = seen.filter { it.type == EventType.CABIN }.map { it.arg }

    // --- the tablet -----------------------------------------------------------------------------

    @Test
    fun `a loose tablet on a rough road slides off the knees and ends up on the floor`() {
        val run = road(Surface.GRAVEL)
        run.placeAt(100f, 0f, 25f)
        var mid = 0f

        run.run(4f) { cruise(25f) }
        mid = run.tabletSlide
        run.run(40f) { cruise(25f) }

        assertTrue("slid $mid after 4 s", mid > 0.08f)
        assertTrue(Cabin.TABLET_DROP in cabinCodes())
    }

    @Test
    fun `a held tablet shakes on the same road but stays put`() {
        val run = road(Surface.GRAVEL)
        run.hold(Hold.TABLET, true)
        run.placeAt(100f, 0f, 25f)
        var shook = 0f

        repeat(30) {
            run.run(1f) { cruise(25f) }
            shook = maxOf(shook, run.tabletShake)
        }

        assertTrue(run.tabletHeld)
        assertEquals(0f, run.tabletSlide, 0f)
        assertFalse(run.tabletDown)
        assertTrue("the screen should still jolt: $shook", shook > 0.2f)
    }

    @Test
    fun `on a smooth straight at a steady speed a loose tablet stays where it is`() {
        val run = road(Surface.ASPHALT)
        run.placeAt(100f, 0f, 20f)

        run.run(20f) { cruise(20f) }

        assertTrue("slid ${run.tabletSlide}", run.tabletSlide < 0.05f)
        assertFalse(run.tabletDown)
    }

    @Test
    fun `hard cornering and braking push a loose tablet even on tarmac`() {
        val run = road(Surface.ASPHALT) { straight(300f); right(30f, 120f); straight(300f) }
        run.placeAt(150f, 0f, 30f)
        var most = 0f

        repeat((12f / StageRun.TICK).toInt()) {
            val s = run.carS
            val inBend = s in 290f..370f
            // Late on the brakes, then through the bend on the limit.
            val input = DriverInput(
                steer = ((run.heading - run.track.headingAt(s + 6f)) * 2.4f - run.carLat * 0.2f).coerceIn(-1f, 1f),
                throttle = !inBend && s > 370f, brake = s in 240f..290f,
            )
            run.step(input)
            run.events.clear()
            most = maxOf(most, run.tabletSlide)
        }

        assertTrue("slid at most $most", most > 0.15f)
    }

    @Test
    fun `when the car is calm a loose tablet settles back, and a hand puts it right at once`() {
        val run = road(Surface.GRAVEL)
        run.placeAt(100f, 0f, 25f)
        run.run(4f) { cruise(25f) }
        val pushed = run.tabletSlide
        assertTrue("slid $pushed", pushed > 0.08f)

        // Stopped dead: nothing pushes it any more.
        run.placeAt(run.carS, 0f, 0f)
        run.run(2f)
        assertTrue("from $pushed to ${run.tabletSlide}", run.tabletSlide < pushed - 0.1f || run.tabletSlide == 0f)

        run.hold(Hold.TABLET, true)
        run.run(1f)
        assertEquals(0f, run.tabletSlide, 0f)
    }

    @Test
    fun `a knock that only nudges a held tablet throws a loose one`() {
        fun knocked(held: Boolean): StageRun {
            val run = road(Surface.ASPHALT) { rock(ahead = 200f, lat = 0f, mirror = false) }
            run.hold(Hold.TABLET, held)
            run.placeAt(194f, 0f, 20f)
            var ticks = 600
            while (run.impacts == 0 && ticks-- > 0) {
                run.step(idle)
                run.events.clear()
            }
            return run
        }

        assertTrue(knocked(held = false).tabletDown)
        val held = knocked(held = true)
        assertFalse(held.tabletDown)
        assertEquals(0f, held.tabletSlide, 0f)
    }

    @Test
    fun `a very hard hit knocks the tablet out of the hand`() {
        val run = road(Surface.ASPHALT) { rock(ahead = 200f, lat = 0f, mirror = false) }
        run.hold(Hold.TABLET, true)
        run.placeAt(190f, 0f, 36f)

        run.run(0.5f)

        assertTrue(run.impacts >= 1)
        assertTrue(run.tabletDown)
        assertFalse("nothing to hold on the floor", run.tabletHeld)
    }

    @Test
    fun `a tablet picked up while the hand is still on it is held at once`() {
        val run = road()
        run.hold(Hold.TABLET, true)
        run.mess(tablet = true)
        assertFalse(run.tabletHeld)

        repeat(3) { run.cabin(CabinAction.TABLET) }

        assertFalse(run.tabletDown)
        assertTrue(run.tabletHeld)
    }

    // --- both hands -----------------------------------------------------------------------------

    @Test
    fun `reaching for the wipers or the door lets go of the tablet`() {
        val run = road()
        run.hold(Hold.TABLET, true)
        assertTrue(run.tabletHeld)

        run.hold(Hold.WIPERS, true)
        assertFalse(run.tabletHeld)
        run.hold(Hold.WIPERS, false)
        assertTrue(run.tabletHeld)

        run.mess(door = true)
        run.hold(Hold.DOOR, true)
        assertFalse(run.tabletHeld)
        run.hold(Hold.DOOR, false)
        assertTrue(run.tabletHeld)
        // The hold on the tablet itself was never given up.
        assertTrue(run.isHeld(Hold.TABLET))
    }

    @Test
    fun `wiping on a rough road costs the tablet`() {
        val run = road(Surface.GRAVEL)
        run.hold(Hold.TABLET, true)
        run.hold(Hold.WIPERS, true)
        run.placeAt(100f, 0f, 25f)

        run.run(50f) { cruise(25f) }

        assertTrue(Cabin.TABLET_DROP in cabinCodes())
    }

    // --- the wipers ---------------------------------------------------------------------------

    @Test
    fun `the wipers run only while held and finish their sweep when let go`() {
        val run = road(weather = Weather.RAIN)
        run.run(1f)
        assertFalse(run.wipers)

        run.hold(Hold.WIPERS, true)
        run.run(StageRun.WIPER_STROKE * 2.5f)
        assertTrue(run.wipers)
        run.hold(Hold.WIPERS, false)
        assertTrue("still finishing the sweep", run.wipers)
        run.run(StageRun.WIPER_STROKE * 0.5f + StageRun.TICK)
        assertFalse("parked at the end of the third sweep", run.wipers)

        assertEquals(listOf(Cabin.WIPERS_ON, Cabin.WIPERS_OFF), cabinCodes())
    }

    @Test
    fun `a tap on the wipers is one sweep`() {
        val run = road(weather = Weather.RAIN)
        run.run(3f)
        val before = run.rain

        run.cabin(CabinAction.WIPERS)
        run.run(StageRun.WIPER_STROKE - StageRun.TICK * 2)
        assertTrue(run.wipers)
        run.run(StageRun.TICK * 3)

        assertFalse(run.wipers)
        assertTrue("one sweep took rain from $before to ${run.rain}", run.rain < before * 0.5f)
    }

    // --- the door -----------------------------------------------------------------------------

    @Test
    fun `the door shuts after being pulled for most of a second without letting go`() {
        val run = road()
        run.mess(door = true)

        run.hold(Hold.DOOR, true)
        run.run(StageRun.DOOR_HOLD_SECONDS * 0.5f)
        assertTrue(run.doorOpen)
        assertEquals(0.5f, run.doorPull, 0.02f)
        run.run(StageRun.DOOR_HOLD_SECONDS * 0.5f + StageRun.TICK)

        assertFalse(run.doorOpen)
        assertEquals(0f, run.doorPull, 0f)
        assertEquals(listOf(Cabin.DOOR_SHUT), cabinCodes())
    }

    @Test
    fun `letting go of the door early starts the pull again`() {
        val run = road()
        run.mess(door = true)

        run.hold(Hold.DOOR, true)
        run.run(StageRun.DOOR_HOLD_SECONDS * 0.7f)
        run.hold(Hold.DOOR, false)
        assertEquals(0f, run.doorPull, 0f)
        run.run(0.2f)
        run.hold(Hold.DOOR, true)
        run.run(StageRun.DOOR_HOLD_SECONDS * 0.7f)

        assertTrue("two short pulls do not make a full one", run.doorOpen)
        run.run(StageRun.DOOR_HOLD_SECONDS * 0.3f + StageRun.TICK * 2)
        assertFalse(run.doorOpen)
    }

    @Test
    fun `holding a shut door does nothing`() {
        val run = road()
        run.hold(Hold.DOOR, true)
        run.run(2f)

        assertEquals(0f, run.doorPull, 0f)
        assertTrue(cabinCodes().isEmpty())
    }

    // --- letting go of everything ---------------------------------------------------------------

    @Test
    fun `every hold is let go at the end of the stage and by a new run`() {
        val run = road()
        for (h in Hold.entries) run.hold(h, true)
        run.releaseHolds()
        for (h in Hold.entries) assertFalse(run.isHeld(h))

        val short = Stage(
            index = 0, name = "Short", summary = "", environment = Environment.COUNTRYSIDE,
            conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR), startTime = 60f, goldTime = 20f, silverTime = 25f,
            bronzeTime = 30f, layout = { TrackBuilder("Short", 4.5f).straight(150f).finish() },
        )
        val ending = StageRun(short, 1).also { it.startNow() }
        for (h in Hold.entries) ending.hold(h, true)
        ending.run(30f) { cruise(25f) }
        assertEquals(Phase.ENDED, ending.phase)
        for (h in Hold.entries) assertFalse(ending.isHeld(h))
        ending.hold(Hold.TABLET, true)
        assertFalse("nothing to hold once it is over", ending.isHeld(Hold.TABLET))

        for (h in Hold.entries) assertFalse(StageRun(short, 2).isHeld(h))
    }

    @Test
    fun `holds count in the countdown and while paused`() {
        val run = StageRun(Stages.all[0], 1)
        run.hold(Hold.TABLET, true)
        assertEquals(Phase.COUNTDOWN, run.phase)
        assertTrue(run.tabletHeld)
        run.paused = true
        run.hold(Hold.WIPERS, true)
        assertFalse(run.tabletHeld)
        assertTrue(run.snapshot().wipers)
    }

    // --- tuning: careless and careful navigators on the real stages ------------------------------

    private class Tally(var drops: Int = 0, var unread: Float = 0f)

    private fun tally(stage: Stage, seed: Long, grip: Boolean): Tally {
        val run = StageRun(stage, seed)
        val bot = CrewBot(run)
        val nav = AiNavigator(Personality.MARTA, grip)
        val t = Tally()
        var ticks = (600f / StageRun.TICK).toInt()
        while (run.phase != Phase.ENDED && ticks-- > 0) {
            run.step(bot.drive())
            nav.update(run, StageRun.TICK)
            t.drops += run.events.count { it.type == EventType.CABIN && it.arg == Cabin.TABLET_DROP }
            run.events.clear()
            if (!nav.reading) t.unread += StageRun.TICK
        }
        assertEquals(Phase.ENDED, run.phase)
        return t
    }

    @Test
    fun `a navigator who never holds the tablet loses it a few times a stage on loose roads`() {
        // Not the tarmac pass, and not on snow, where the car never pulls enough to shake it off.
        val loose = Stages.all.filter { it.index != 1 && it.conditions.weather != Weather.SNOW }
        var total = 0
        for (stage in loose) for (seed in 1L..2L) {
            val drops = tally(stage, seed, grip = false).drops
            assertTrue("${stage.name} seed $seed: dropped $drops times", drops in 1..10)
            total += drops
        }
        val average = total / (loose.size * 2f)
        assertTrue("on average $average a stage", average in 3f..8f)
        // The mountain is tarmac: only its corners work a loose tablet, and rarely to the floor.
        val pass = tally(Stages.all[1], 1, grip = false).drops
        assertTrue("Switchback Pass: dropped $pass times", pass <= 2)
    }

    @Test
    fun `a navigator who holds on to it almost never does`() {
        for (stage in Stages.all) for (seed in 1L..2L) {
            val t = tally(stage, seed, grip = true)
            assertEquals("${stage.name} seed $seed", 0, t.drops)
            assertTrue("${stage.name} seed $seed: notes out of reach for ${t.unread} s", t.unread < 2f)
        }
    }
}
