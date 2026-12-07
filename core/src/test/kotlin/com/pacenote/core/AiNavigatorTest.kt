package com.pacenote.core

import com.pacenote.core.game.Callout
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
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.nav.Personality
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.support.CrewBot
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

class AiNavigatorTest {

    private val idle = DriverInput()
    private val flatOut = DriverInput(throttle = true)

    private fun stage(
        weather: Weather = Weather.CLEAR,
        layout: TrackBuilder.() -> Unit,
    ) = Stage(
        index = 0, name = "Test", summary = "", environment = Environment.COUNTRYSIDE,
        conditions = Conditions(TimeOfDay.DAY, weather),
        startTime = 500f, goldTime = 20f, silverTime = 25f, bronzeTime = 30f,
        layout = { TrackBuilder("Test", 4.5f).apply(layout).finish() },
    )

    /** One thing the navigator did, with when and at what speed it happened. */
    private class Heard(val event: GameEvent, val time: Float, val speed: Float, val carS: Float)

    private inner class Crew(val run: StageRun, personality: Personality) {
        val nav = AiNavigator(personality)
        val heard = ArrayList<Heard>()
        var droppedAt = -1f

        fun step(input: DriverInput) {
            run.step(input)
            nav.update(run, StageRun.TICK)
            for (e in run.events) heard += Heard(e, run.elapsed, run.speed, run.carS)
            run.events.clear()
        }

        fun run(seconds: Float, input: DriverInput = idle) = repeat(Math.round(seconds / StageRun.TICK)) { step(input) }

        fun runUntil(input: DriverInput = idle, limit: Float = 60f, done: () -> Boolean) {
            var ticks = (limit / StageRun.TICK).toInt()
            while (!done() && ticks-- > 0) step(input)
            assertTrue("condition never became true", done())
        }

        val paces get() = heard.filter { it.event.type == EventType.PACE }
        val callouts get() = heard.filter { it.event.type == EventType.CALLOUT }.map { Callout.entries[it.event.arg] }
        fun cabin(code: Int) = heard.filter { it.event.type == EventType.CABIN && it.event.arg == code }
    }

    private fun crew(personality: Personality = Personality.MARTA, weather: Weather = Weather.CLEAR, layout: TrackBuilder.() -> Unit): Crew {
        val run = StageRun(stage(weather, layout), seed = 1)
        run.startNow()
        return Crew(run, personality)
    }

    /** A lone corner 800 m down a straight, approached at a steady [speed]. */
    private fun readingDistance(personality: Personality, speed: Float): Float {
        val c = crew(personality) { straight(800f); left(30f, 60f); straight(300f) }
        c.run.placeAt(300f, 0f, speed)
        // Feather the throttle to hold the speed.
        c.runUntil(limit = 90f) {
            c.step(DriverInput(throttle = c.run.speed < speed))
            c.paces.isNotEmpty()
        }
        return c.paces.single().event.value
    }

    // --- when a note is read ------------------------------------------------------------------

    @Test
    fun `a note is read its lead time ahead at the speed the car is doing`() {
        for (p in Personality.entries) {
            val distance = readingDistance(p, speed = 30f)
            assertEquals("${p.label} at 30 m/s", 30f * p.leadSeconds, distance, 2.5f)
        }
    }

    @Test
    fun `the faster the car the earlier the read`() {
        for (p in Personality.entries) {
            val slow = readingDistance(p, 22f)
            val fast = readingDistance(p, 40f)
            assertTrue("${p.label}: $slow m at 22 m/s, $fast m at 40 m/s", fast > slow + 15f)
        }
    }

    @Test
    fun `at a crawl a note is still read a fixed distance out`() {
        for (p in Personality.entries) {
            val distance = readingDistance(p, 5f)
            assertEquals(p.label, p.minLead, distance, 0.5f)
        }
    }

    @Test
    fun `each navigator reads at their own distance`() {
        val distances = Personality.entries.associateWith { readingDistance(it, 28f) }

        assertTrue("$distances", distances[Personality.DEDE]!! < distances[Personality.MARTA]!! - 20f)
        assertTrue("$distances", distances[Personality.MARTA]!! < distances[Personality.UNIT7]!! - 15f)
    }

    @Test
    fun `the event says which note and how far`() {
        val c = crew { straight(800f); left(30f, 60f); straight(300f) }
        c.run.placeAt(600f, 0f, 20f)

        c.runUntil { c.step(DriverInput(throttle = c.run.speed < 20f)); c.paces.isNotEmpty() }

        val heard = c.paces.single()
        val note = c.run.track.notes[heard.event.arg]
        assertEquals(NoteKind.TURN, note.kind)
        assertEquals(note.s - heard.carS, heard.event.value, 0.3f)
    }

    @Test
    fun `nothing is read during the countdown`() {
        val run = StageRun(stage { rock(ahead = 30f, lat = 3f, mirror = false); straight(600f) }, 1)
        val c = Crew(run, Personality.UNIT7)

        c.run(2.5f)

        assertEquals(Phase.COUNTDOWN, run.phase)
        assertTrue(c.paces.isEmpty())
        c.run(1f)
        assertEquals("and it is read as soon as the stage is live", 1, c.paces.size)
    }

    @Test
    fun `every note on a real stage is read once, in order, before the car gets there`() {
        for (p in Personality.entries) for (stage in Stages.all) {
            val run = StageRun(stage, seed = 3)
            val bot = CrewBot(run)
            val c = Crew(run, p)
            var tabletWasDown = false
            while (run.phase != Phase.ENDED && run.elapsed < 400f) {
                c.step(bot.drive())
                tabletWasDown = tabletWasDown || !c.nav.reading
            }
            assertEquals(Phase.ENDED, run.phase)
            val notes = run.track.notes
            val read = c.paces.map { it.event.arg }

            assertEquals("${p.label} on ${stage.name}: in order, no repeats", read.sorted().distinct(), read)
            for (h in c.paces) {
                val lead = max(p.minLead, h.speed * p.leadSeconds)
                assertTrue("${p.label} on ${stage.name}: note ${h.event.arg} read ${h.event.value} m out", h.event.value > 0f)
                assertTrue("${p.label} on ${stage.name}: read from ${h.event.value} m with a lead of $lead", h.event.value <= lead + 0.5f)
            }
            // The only notes not read on their own are the ones read as part of the corner before.
            val covered = HashSet<Int>(read)
            for (i in read) {
                val follow = PaceNotes.linked(run.track, i) ?: continue
                for (j in i + 1..notes.indexOf(follow)) covered += j
            }
            if (!tabletWasDown) {
                val missed = notes.indices.filter { it !in covered && notes[it].s > run.track.startS + 4f }
                assertTrue("${p.label} on ${stage.name} never read ${missed.map { notes[it].text }}", missed.isEmpty())
                assertTrue(NoteKind.FINISH in read.map { notes[it].kind })
            }
        }
    }

    @Test
    fun `with the notes in hand every read comes exactly on time`() {
        // On time means at the lead distance for the speed at that moment, not a tick later.
        for (p in Personality.entries) {
            val run = StageRun(Stages.all[1], seed = 1)
            val bot = CrewBot(run)
            val c = Crew(run, p)
            var tabletWasDown = false
            while (run.phase != Phase.ENDED && run.elapsed < 400f) {
                c.step(bot.drive())
                tabletWasDown = tabletWasDown || !c.nav.reading
            }
            assertFalse("the notes were out of reach for a while", tabletWasDown)

            for (h in c.paces) {
                if (h.carS < run.track.startS + 5f) continue
                val lead = max(p.minLead, h.speed * p.leadSeconds)
                assertEquals("${p.label}: ${run.track.notes[h.event.arg].text}", lead, h.event.value, 1.5f)
            }
            assertTrue(c.paces.size > 15)
        }
    }

    @Test
    fun `a linked corner is read with the one before and not again`() {
        val c = crew { straight(500f); right(50f, 60f); straight(20f); left(20f, 90f); straight(400f) }
        c.run.placeAt(300f, 0f, 14f)

        val bot = CrewBot(c.run)
        c.runUntil(limit = 120f) { c.step(bot.drive()); c.run.phase == Phase.ENDED }

        val read = c.paces.map { c.run.track.notes[it.event.arg] }
        assertEquals(listOf(NoteKind.TURN, NoteKind.FINISH), read.map { it.kind })
        assertEquals(Side.RIGHT, read[0].side)
    }

    // --- what is called out -------------------------------------------------------------------

    private fun calloutFor(speed: Float = 12f, layout: TrackBuilder.() -> Unit): List<Callout> {
        val c = crew(Personality.MARTA, layout = layout)
        c.run.placeAt(100f, 0f, speed)
        c.runUntil(limit = 60f) {
            c.step(DriverInput(throttle = c.run.speed < speed))
            c.paces.isNotEmpty()
        }
        c.run(StageRun.TICK * 2)
        return c.callouts
    }

    @Test
    fun `a corner worth slowing for gets its direction called`() {
        assertEquals(listOf(Callout.LEFT), calloutFor { straight(400f); left(30f, 60f); straight(300f) })
        assertEquals(listOf(Callout.RIGHT), calloutFor(speed = 7f) { straight(400f); right(12f, 170f); straight(300f) })
        assertEquals(listOf(Callout.RIGHT), calloutFor { straight(400f); right(50f, 60f); straight(300f) })
    }

    @Test
    fun `a fast corner taken at a sensible speed gets no callout`() {
        assertEquals(emptyList<Callout>(), calloutFor { straight(400f); left(80f, 40f); straight(300f) })
        assertEquals(emptyList<Callout>(), calloutFor(speed = 30f) { straight(400f); left(200f, 30f); straight(300f) })
    }

    @Test
    fun `arriving too fast for a corner gets BRAKE instead of the direction`() {
        assertEquals(listOf(Callout.BRAKE), calloutFor(speed = 30f) { straight(400f); left(30f, 60f); straight(300f) })
        assertEquals(listOf(Callout.BRAKE), calloutFor(speed = 40f) { straight(400f); left(80f, 40f); straight(300f) })
    }

    @Test
    fun `hazards with a side to take get that side and the rest get CAUTION`() {
        assertEquals(listOf(Callout.RIGHT), calloutFor { log(ahead = 400f, keep = Side.RIGHT, mirror = false); straight(700f) })
        assertEquals(listOf(Callout.LEFT), calloutFor { gate(ahead = 400f, keep = Side.LEFT, mirror = false); straight(700f) })
        assertEquals(listOf(Callout.CAUTION), calloutFor { gate(ahead = 400f, keep = Side.CENTER); straight(700f) })
        assertEquals(listOf(Callout.CAUTION), calloutFor { rock(ahead = 400f, lat = 3f); straight(700f) })
        assertEquals(listOf(Callout.CAUTION), calloutFor { animal(ahead = 400f, kind = AnimalKind.SHEEP); straight(700f) })
        assertEquals(listOf(Callout.CAUTION), calloutFor { straight(400f); width(3f); straight(300f) })
    }

    @Test
    fun `a fork is called by its open side`() {
        val c = crew(Personality.MARTA) { fork(ahead = 400f); straight(700f) }
        c.run.placeAt(100f, 0f, 12f)

        c.runUntil { c.step(DriverInput(throttle = c.run.speed < 12f)); c.paces.isNotEmpty() }
        c.run(StageRun.TICK * 2)

        val open = c.run.track.forks.single().open
        assertEquals(listOf(if (open == Side.LEFT) Callout.LEFT else Callout.RIGHT), c.callouts)
    }

    @Test
    fun `notes that ask nothing of the driver are read but not called out`() {
        assertEquals(emptyList<Callout>(), calloutFor { straight(400f); checkpoint(10f); straight(600f) })
        assertEquals(emptyList<Callout>(), calloutFor { straight(400f); surface(Surface.MUD); straight(600f) })
        assertEquals(emptyList<Callout>(), calloutFor { water(ahead = 400f, length = 20f); straight(900f) })
    }

    // --- the notes on the floor ---------------------------------------------------------------

    /** Hits a rock hard enough to drop the tablet, with a corner coming up that should be read. */
    private fun crashWithCornerAhead(p: Personality): Crew {
        val c = crew(p) { rock(ahead = 200f, lat = 0f, mirror = false); straight(245f); left(30f, 60f); straight(600f); right(30f, 60f); straight(300f) }
        c.run.placeAt(194f, 0f, 20f)
        c.runUntil { c.run.impacts == 1 }
        // Held, a knock like this no longer throws the tablet; make it fall as a harder one would.
        assertFalse("held through a medium knock", c.run.tabletDown)
        c.run.mess(tablet = true)
        c.droppedAt = c.run.elapsed
        return c
    }

    @Test
    fun `no notes are read while the tablet is on the floor`() {
        val c = crashWithCornerAhead(Personality.DEDE)
        val before = c.paces.size

        // The corner is under 50 m ahead, and the car creeps to within reading range of it.
        var readWhileDown = 0
        var ticksDown = 0
        while (c.run.tabletDown && ticksDown < 120 * 30) {
            c.step(DriverInput(throttle = c.run.speed < 3f))
            ticksDown++
            if (c.run.tabletDown) readWhileDown = c.paces.size - before
        }

        assertFalse(c.run.tabletDown)
        assertTrue("it was down for ${ticksDown * StageRun.TICK} s", ticksDown * StageRun.TICK > 3f)
        assertEquals(0, readWhileDown)
    }

    @Test
    fun `reading picks up where the road is once the tablet is back`() {
        val c = crashWithCornerAhead(Personality.DEDE)
        val before = c.paces.size
        c.runUntil { c.step(DriverInput(throttle = c.run.speed < 3f)); !c.run.tabletDown }

        c.run(0.1f)

        val next = c.paces.drop(before)
        assertEquals(1, next.size)
        val note = c.run.track.notes[next[0].event.arg]
        assertEquals(NoteKind.TURN, note.kind)
        assertTrue("the next thing ahead, not something already passed", note.s > c.run.carS)
        assertEquals(1, c.cabin(Cabin.TABLET_UP).size)
    }

    @Test
    fun `a note driven past while the tablet was down is never read late`() {
        val c = crashWithCornerAhead(Personality.DEDE)
        val corner = c.run.track.notes.first { it.kind == NoteKind.TURN }
        val before = c.paces.size
        // Drive on blind, past the corner's note.
        c.run.placeAt(corner.s + 30f, 0f, 5f)

        c.runUntil { c.step(DriverInput(throttle = c.run.speed < 5f)); !c.run.tabletDown }
        c.run(1f)

        val later = c.paces.drop(before).map { c.run.track.notes[it.event.arg] }
        assertTrue("read ${later.map { it.text }}", later.none { it === corner })
        assertTrue(c.paces.drop(before).all { it.event.value > 0f })
    }

    @Test
    fun `the tablet is picked up a grab at a time, quicker by the quicker navigator`() {
        fun timeToRecover(p: Personality): Float {
            val c = crashWithCornerAhead(p)
            val dropped = c.droppedAt
            c.runUntil { c.step(idle); !c.run.tabletDown }
            return c.cabin(Cabin.TABLET_UP).single().time - dropped
        }

        val unit7 = timeToRecover(Personality.UNIT7)
        val marta = timeToRecover(Personality.MARTA)
        val dede = timeToRecover(Personality.DEDE)
        assertTrue("Unit 7 $unit7 s, Marta $marta s, Dede $dede s", unit7 < marta && marta < dede)
        // Several grabs, each after a share of the reaction time.
        assertTrue("Unit 7 took $unit7 s", unit7 > Personality.UNIT7.reaction * 0.8f * 2.5f && unit7 < 2.5f)
        assertTrue("Dede took $dede s", dede > Personality.DEDE.reaction * 0.8f * 2.5f && dede < 15f)
    }

    // --- cabin chores -------------------------------------------------------------------------

    @Test
    fun `mud on the screen gets the wipers after the navigator's reaction time`() {
        for (p in Personality.entries) {
            val c = crew(p) { water(ahead = 200f, length = 20f); straight(900f) }
            c.run.placeAt(180f, 0f, 20f)

            c.runUntil(flatOut) { c.cabin(Cabin.WIPERS_ON).isNotEmpty() }

            val splash = c.cabin(Cabin.SPLASH).single().time
            val wipers = c.cabin(Cabin.WIPERS_ON).single().time
            assertEquals("${p.label} reached for the wipers", p.reaction, wipers - splash, 0.03f)
        }
    }

    @Test
    fun `the wipers are let go as soon as the screen is clear, to get back to the tablet`() {
        val c = crew(Personality.UNIT7) { water(ahead = 200f, length = 20f); straight(1500f) }
        c.run.placeAt(180f, 0f, 20f)

        c.runUntil(flatOut) { c.cabin(Cabin.WIPERS_OFF).isNotEmpty() }

        assertEquals(0f, c.run.mud, 0.03f)
        assertFalse(c.run.wipers)
        assertFalse(c.run.isHeld(Hold.WIPERS))
        assertTrue(c.run.tabletHeld)
        val on = c.cabin(Cabin.WIPERS_ON).single().time
        val off = c.cabin(Cabin.WIPERS_OFF).single().time
        // A splash takes about a second to clear, and the blades finish their sweep.
        assertTrue("wipers ran for ${off - on} s", off - on in 0.85f..2.5f)
        c.run(5f, flatOut)
        assertEquals("and they stay off", 1, c.cabin(Cabin.WIPERS_ON).size)
    }

    @Test
    fun `a clean screen is left alone`() {
        val c = crew(Personality.UNIT7) { straight(900f) }

        c.run(10f, flatOut)

        assertTrue(c.heard.none { it.event.type == EventType.CABIN })
    }

    @Test
    fun `in the rain the screen is never left to fill up`() {
        for (p in Personality.entries) {
            val c = crew(p, Weather.RAIN) { surface(Surface.ASPHALT); straight(3000f) }
            var worst = 0f
            repeat(120 * 40) {
                c.step(DriverInput(throttle = c.run.speed < 20f))
                worst = maxOf(worst, c.run.blinded)
            }
            assertTrue("${p.label} let the screen get to $worst", worst < 0.3f + p.reaction * 0.12f)
            assertTrue(c.cabin(Cabin.WIPERS_ON).isNotEmpty())
        }
    }

    @Test
    fun `an open door is pulled shut after the reaction time and a full pull`() {
        for (p in Personality.entries) {
            val c = crew(p) { rock(ahead = 200f, lat = 0f, mirror = false); straight(900f) }
            c.run.placeAt(194f, 0f, 28f)

            c.runUntil { c.cabin(Cabin.DOOR_SHUT).isNotEmpty() }

            val opened = c.cabin(Cabin.DOOR_OPEN).single().time
            val shut = c.cabin(Cabin.DOOR_SHUT).single().time
            assertEquals(p.label, p.reaction + StageRun.DOOR_HOLD_SECONDS, shut - opened, 0.03f)
            assertFalse(c.run.doorOpen)
        }
    }

    @Test
    fun `clutter is swept off the tablet at once`() {
        val c = crew(Personality.DEDE) { rock(ahead = 200f, lat = 0f, mirror = false); straight(900f) }
        c.run.placeAt(194f, 0f, 13f)

        c.runUntil { c.run.impacts == 1 }
        c.run(0.1f)

        assertEquals(1, c.cabin(Cabin.CLUTTER).size)
        assertEquals(1, c.cabin(Cabin.CLUTTER_CLEARED).size)
        assertEquals(0, c.run.clutter)
        assertTrue(c.cabin(Cabin.CLUTTER_CLEARED)[0].time - c.cabin(Cabin.CLUTTER)[0].time < 0.05f)
    }

    @Test
    fun `an animal in the road gets the horn after the reaction time, once`() {
        for (p in Personality.entries) {
            val c = crew(p) { animal(ahead = 400f, kind = AnimalKind.COW); straight(900f) }
            c.run.placeAt(300f, 0f, 10f)
            var appeared = -1f

            c.runUntil {
                if (appeared < 0f && c.run.animalId >= 0) appeared = c.run.elapsed
                c.cabin(Cabin.HORN).isNotEmpty()
            }
            c.run(3f)

            assertEquals(p.label, p.reaction, c.cabin(Cabin.HORN)[0].time - appeared, 0.03f)
            assertEquals("${p.label} leans on the horn once", 1, c.cabin(Cabin.HORN).size)
            assertTrue(c.run.animalFleeing || c.run.animalId < 0)
        }
    }

    @Test
    fun `with the horn sounded in time the animal is out of the way`() {
        fun hits(navigator: Boolean): Int {
            val run = StageRun(stage { animal(ahead = 400f, kind = AnimalKind.COW); straight(900f) }, 1)
            run.startNow()
            val c = Crew(run, Personality.UNIT7)
            // Timed so that an unhurried cow is in the middle of the road as the car gets there.
            run.placeAt(400f - 74f, 0f, 14f)
            while (run.carS < 430f) {
                run.step(DriverInput(throttle = run.speed < 14f))
                if (navigator) c.nav.update(run, StageRun.TICK)
                run.events.clear()
            }
            return run.impacts
        }

        assertEquals(1, hits(navigator = false))
        assertEquals(0, hits(navigator = true))
    }

    @Test
    fun `nothing is done once the stage has ended`() {
        val run = StageRun(stage { straight(200f) }, 1)
        run.startNow()
        val c = Crew(run, Personality.UNIT7)
        c.runUntil(flatOut) { run.phase == Phase.ENDED }
        val before = c.heard.size

        c.run(3f)

        assertEquals(before, c.heard.size)
        assertNull(run.callout)
        assertTrue(abs(run.speed) < 60f)
    }

    // --- two hands ------------------------------------------------------------------------------

    @Test
    fun `the computer keeps a hand on the tablet from the countdown on`() {
        val run = StageRun(stage { straight(600f) }, 1)
        val c = Crew(run, Personality.DEDE)
        c.run(0.1f)
        assertEquals(Phase.COUNTDOWN, run.phase)
        assertTrue(run.tabletHeld)
    }

    @Test
    fun `it lets go of the tablet to wipe and takes it back once the glass is clear`() {
        val c = crew(Personality.MARTA) { water(ahead = 200f, length = 20f); straight(900f) }
        c.run.placeAt(180f, 0f, 20f)

        c.runUntil(flatOut) { c.cabin(Cabin.WIPERS_ON).isNotEmpty() }
        assertTrue(c.run.isHeld(Hold.WIPERS))
        assertFalse(c.run.tabletHeld)
        c.runUntil(flatOut) { c.run.blinded < 0.05f }
        c.run(StageRun.TICK * 2, flatOut)

        assertFalse(c.run.isHeld(Hold.WIPERS))
        assertTrue(c.run.tabletHeld)
    }

    @Test
    fun `it lets go of the tablet to pull the door`() {
        val c = crew(Personality.UNIT7) { straight(900f) }
        c.run.mess(door = true)

        c.run(Personality.UNIT7.reaction + 0.2f)
        assertTrue(c.run.isHeld(Hold.DOOR))
        assertFalse(c.run.tabletHeld)
        assertTrue(c.run.doorPull > 0f)
        c.run(StageRun.DOOR_HOLD_SECONDS)

        assertFalse(c.run.doorOpen)
        assertTrue(c.run.tabletHeld)
    }

    @Test
    fun `a tablet left loose and sliding cannot be read`() {
        fun corner(grip: Boolean): Pair<Boolean, Boolean> {
            val run = StageRun(stage { surface(Surface.GRAVEL); straight(1200f); left(30f, 60f); straight(400f) }, 1)
            run.startNow()
            val nav = AiNavigator(Personality.MARTA, grip)
            run.placeAt(100f, 0f, 25f)
            var read = false
            var blind = false
            while (run.carS < 1150f) {
                run.step(DriverInput(steer = ((run.heading - run.track.headingAt(run.carS)) * 2f - run.carLat * 0.15f).coerceIn(-1f, 1f), throttle = run.forwardSpeed < 25f))
                nav.update(run, StageRun.TICK)
                if (run.events.any { it.type == EventType.PACE && run.track.notes[it.arg].kind == NoteKind.TURN }) read = true
                if (!nav.reading) blind = true
                run.events.clear()
            }
            return read to blind
        }

        assertEquals("held, the corner is read", true to false, corner(grip = true))
        val (read, blind) = corner(grip = false)
        assertTrue(blind)
        assertFalse("loose on the gravel, the corner went unread", read)
    }
}
