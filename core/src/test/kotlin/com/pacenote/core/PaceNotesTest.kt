package com.pacenote.core

import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.nav.Personality
import com.pacenote.core.sim.Cabin
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.PaceNote
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceNotesTest {

    private fun builder() = TrackBuilder("test", halfWidth = 4.5f)

    private fun Track.indexOf(kind: NoteKind, nth: Int = 0): Int =
        notes.indices.filter { notes[it].kind == kind }[nth]

    private fun turn(side: Side, radius: Float, angle: Float) = PaceNote.forTurn(0f, side, radius, angle)

    // --- names --------------------------------------------------------------------------------

    @Test
    fun `corners are named by severity and side`() {
        assertEquals("Square left", PaceNotes.name(turn(Side.LEFT, 12f, 90f)))
        assertEquals("Sharp right", PaceNotes.name(turn(Side.RIGHT, 20f, 90f)))
        assertEquals("Medium left", PaceNotes.name(turn(Side.LEFT, 30f, 60f)))
        assertEquals("Easy right", PaceNotes.name(turn(Side.RIGHT, 50f, 60f)))
        assertEquals("Fast left", PaceNotes.name(turn(Side.LEFT, 80f, 40f)))
        assertEquals("Flat right", PaceNotes.name(turn(Side.RIGHT, 150f, 30f)))
    }

    @Test
    fun `a corner that goes on is called long`() {
        assertEquals("Long easy left", PaceNotes.name(turn(Side.LEFT, 45f, 130f)))
        assertEquals("Long sharp right", PaceNotes.name(turn(Side.RIGHT, 20f, 110f)))
        assertEquals("Easy left", PaceNotes.name(turn(Side.LEFT, 45f, 109f)))
    }

    @Test
    fun `hairpins are called by name`() {
        assertEquals("Left hairpin", PaceNotes.name(turn(Side.LEFT, 12f, 180f)))
        assertEquals("Right hairpin", PaceNotes.name(turn(Side.RIGHT, 13f, 150f)))
    }

    @Test
    fun `everything else is named as the roadbook has it`() {
        val track = builder()
            .rock(ahead = 100f, lat = -3f, mirror = false).log(ahead = 150f, keep = Side.RIGHT, mirror = false)
            .gate(ahead = 200f, keep = Side.CENTER).water(ahead = 250f, length = 20f)
            .animal(ahead = 300f, kind = AnimalKind.COW).straight(400f).surface(Surface.MUD).checkpoint(10f)
            .width(3f).straight(200f).finish().build(1)

        assertEquals(
            listOf("Rock left", "Log, keep right", "Gate, middle", "Water", "Caution, animals", "Onto mud", "Narrows", "Checkpoint 1", "Finish").sorted(),
            track.notes.map { PaceNotes.name(it) }.sorted(),
        )
    }

    // --- distances ----------------------------------------------------------------------------

    @Test
    fun `distances are read to the nearest ten, or fifty once they are long`() {
        assertEquals(80, PaceNotes.roundDistance(84f))
        assertEquals(90, PaceNotes.roundDistance(86f))
        assertEquals(20, PaceNotes.roundDistance(15f))
        assertEquals(140, PaceNotes.roundDistance(144f))
        assertEquals(150, PaceNotes.roundDistance(149f))
        assertEquals(150, PaceNotes.roundDistance(150f))
        assertEquals(150, PaceNotes.roundDistance(170f))
        assertEquals(200, PaceNotes.roundDistance(180f))
        assertEquals(350, PaceNotes.roundDistance(340f))
        assertEquals(1000, PaceNotes.roundDistance(1010f))
    }

    @Test
    fun `anything right under the nose has no distance`() {
        assertEquals(0, PaceNotes.roundDistance(14.9f))
        assertEquals(0, PaceNotes.roundDistance(0f))
        assertEquals(0, PaceNotes.roundDistance(-20f))
    }

    // --- whole calls --------------------------------------------------------------------------

    private val simple: Track = builder().straight(300f).left(30f, 60f).straight(300f).finish().build(1)

    @Test
    fun `a call is the corner and how far`() {
        val i = simple.indexOf(NoteKind.TURN)

        assertEquals("Medium left, 80 metres", PaceNotes.call(simple, i, distance = 80f, speed = 10f))
        assertEquals("Medium left, 80 metres", PaceNotes.call(simple, i, distance = 76f, speed = 10f))
        assertEquals("Medium left, 200 metres", PaceNotes.call(simple, i, distance = 212f, speed = 10f))
    }

    @Test
    fun `a corner that is right here is just named`() {
        val i = simple.indexOf(NoteKind.TURN)

        assertEquals("Medium left", PaceNotes.call(simple, i, distance = 8f, speed = 10f))
    }

    @Test
    fun `prepare to brake is only said when the car is too fast for the corner`() {
        val i = simple.indexOf(NoteKind.TURN)
        val safe = PaceNotes.safeSpeed(simple.notes[i], 0.8f)

        assertEquals("Medium left, 80 metres", PaceNotes.call(simple, i, 80f, speed = safe))
        assertEquals("Medium left, 80 metres", PaceNotes.call(simple, i, 80f, speed = safe * 1.2f))
        assertEquals("Medium left, 80 metres, prepare to brake", PaceNotes.call(simple, i, 80f, speed = safe * 1.3f))
        assertEquals("Medium left, 80 metres, prepare to brake", PaceNotes.call(simple, i, 80f, speed = 40f))
    }

    @Test
    fun `less grip means the warning comes at a lower speed`() {
        val i = simple.indexOf(NoteKind.TURN)
        val speed = PaceNotes.safeSpeed(simple.notes[i], 0.8f) * 1.1f

        assertFalse(PaceNotes.call(simple, i, 80f, speed, grip = 0.8f).endsWith("prepare to brake"))
        assertTrue(PaceNotes.call(simple, i, 80f, speed, grip = 0.42f).endsWith("prepare to brake"))
    }

    @Test
    fun `a flat corner needs no warning even flat out`() {
        val track = builder().straight(300f).right(160f, 30f).straight(300f).finish().build(1)

        assertEquals("Flat right, 100 metres", PaceNotes.call(track, track.indexOf(NoteKind.TURN), 100f, speed = 30f))
    }

    @Test
    fun `things that are not corners never get a brake warning`() {
        val track = builder().rock(ahead = 200f, lat = 3f, mirror = false).fork(ahead = 300f).straight(600f).finish().build(2)

        assertEquals("Rock right, 60 metres", PaceNotes.call(track, track.indexOf(NoteKind.ROCK), 60f, speed = 50f))
        val fork = track.indexOf(NoteKind.FORK)
        assertEquals("Fork, take ${track.notes[fork].side.name.lowercase()}, 100 metres", PaceNotes.call(track, fork, 100f, speed = 50f))
        assertEquals("Finish, 150 metres", PaceNotes.call(track, track.indexOf(NoteKind.FINISH), 160f, speed = 50f))
    }

    // --- linked corners -----------------------------------------------------------------------

    @Test
    fun `a corner that runs straight into another is read with it`() {
        val track = builder().straight(300f).right(50f, 60f).straight(20f).left(20f, 90f).straight(300f).finish().build(1)
        val first = track.indexOf(NoteKind.TURN, 0)
        val second = track.indexOf(NoteKind.TURN, 1)

        assertEquals("Easy right, 100 metres, into sharp left", PaceNotes.call(track, first, 100f, speed = 10f))
        assertSame(track.notes[second], PaceNotes.linked(track, first))
        assertEquals("Sharp left, 30 metres", PaceNotes.call(track, second, 30f, speed = 5f))
        assertNull(PaceNotes.linked(track, second))
    }

    @Test
    fun `the warning comes after the link`() {
        val track = builder().straight(300f).right(50f, 60f).left(20f, 90f).straight(300f).finish().build(1)

        assertEquals(
            "Easy right, 100 metres, into sharp left, prepare to brake",
            PaceNotes.call(track, track.indexOf(NoteKind.TURN), 100f, speed = 45f),
        )
    }

    @Test
    fun `a corner into a hairpin says so`() {
        val track = builder().straight(300f).left(70f, 40f).straight(30f).right(12f, 170f).straight(300f).finish().build(1)

        assertEquals("Fast left, 60 metres, into right hairpin", PaceNotes.call(track, track.indexOf(NoteKind.TURN), 60f, 10f))
    }

    @Test
    fun `corners with a proper straight between them are read apart`() {
        val track = builder().straight(300f).right(50f, 60f).straight(60f).left(20f, 90f).straight(300f).finish().build(1)

        assertNull(PaceNotes.linked(track, track.indexOf(NoteKind.TURN)))
        assertEquals("Easy right, 100 metres", PaceNotes.call(track, track.indexOf(NoteKind.TURN), 100f, 10f))
    }

    @Test
    fun `the gap is measured from where the first corner ends`() {
        // A long first corner: its note is far from the next one, its exit is not.
        val track = builder().straight(300f).right(60f, 120f).straight(40f).left(30f, 60f).straight(300f).finish().build(1)

        assertNotNull(PaceNotes.linked(track, track.indexOf(NoteKind.TURN)))
    }

    @Test
    fun `something else on the road between two corners does not unlink them`() {
        val track = builder()
            .straight(300f).right(50f, 60f).checkpoint(5f, ahead = 10f).straight(30f).left(20f, 90f).straight(300f)
            .finish().build(1)
        val first = track.indexOf(NoteKind.TURN)

        assertEquals(NoteKind.CHECKPOINT, track.notes[first + 1].kind)
        assertEquals("Sharp left", PaceNotes.linked(track, first)?.let { PaceNotes.name(it) })
    }

    @Test
    fun `only corners link`() {
        val track = builder().rock(ahead = 290f, lat = 3f, mirror = false).straight(300f).right(50f, 60f).straight(300f).finish().build(1)

        assertNull(PaceNotes.linked(track, track.indexOf(NoteKind.ROCK)))
        assertNull(PaceNotes.linked(track, track.notes.lastIndex))
    }

    // --- the sums behind it -------------------------------------------------------------------

    @Test
    fun `a note gives back the radius its turn was built with`() {
        assertEquals(30f, PaceNotes.radius(turn(Side.LEFT, 30f, 60f)), 0.01f)
        assertEquals(12f, PaceNotes.radius(turn(Side.RIGHT, 12f, 180f)), 0.01f)
        assertEquals(Float.MAX_VALUE, PaceNotes.radius(PaceNote(0f, NoteKind.ROCK)), 0f)
    }

    @Test
    fun `safe speed rises with radius and with grip and is a believable number`() {
        val tight = turn(Side.LEFT, 15f, 90f)
        val open = turn(Side.LEFT, 60f, 90f)

        assertEquals(PaceNotes.safeSpeed(tight, 0.8f) * 2f, PaceNotes.safeSpeed(open, 0.8f), 0.01f)
        assertTrue(PaceNotes.safeSpeed(tight, 1f) > PaceNotes.safeSpeed(tight, 0.5f) * 1.3f)
        // A 30 m radius on gravel: somewhere around 45 km/h.
        assertTrue(PaceNotes.safeSpeed(turn(Side.LEFT, 30f, 60f), 0.78f) in 10f..15f)
    }

    @Test
    fun `corners are turns and hairpins and nothing else`() {
        for (kind in NoteKind.entries) {
            assertEquals(kind == NoteKind.TURN || kind == NoteKind.HAIRPIN, PaceNotes.isCorner(PaceNote(0f, kind, Side.LEFT, 1)))
        }
        assertEquals(Side.RIGHT, PaceNotes.side(turn(Side.RIGHT, 30f, 60f)))
        assertEquals(Side.CENTER, PaceNotes.side(PaceNote(0f, NoteKind.WATER)))
    }

    // --- how each navigator says it -----------------------------------------------------------

    @Test
    fun `Marta says it as written`() {
        assertEquals("Medium left, 80 metres", Personality.MARTA.say("Medium left, 80 metres", urgent = false))
        assertEquals("Medium left, 80 metres", Personality.MARTA.say("Medium left, 80 metres", urgent = true))
    }

    @Test
    fun `Dede shouts, and shouts twice when it matters`() {
        assertEquals("Medium left, 80 metres!", Personality.DEDE.say("Medium left, 80 metres", urgent = false))
        assertEquals("Medium left! MEDIUM LEFT, 80 METRES!", Personality.DEDE.say("Medium left, 80 metres", urgent = true))
        assertEquals("Water! WATER!", Personality.DEDE.say("Water", urgent = true))
    }

    @Test
    fun `Unit 7 speaks in full stops`() {
        assertEquals("Medium left. 80 metres.", Personality.UNIT7.say("Medium left, 80 metres", urgent = false))
        assertEquals(
            "Easy right. 100 metres. into sharp left. prepare to brake.",
            Personality.UNIT7.say("Easy right, 100 metres, into sharp left, prepare to brake", urgent = true),
        )
        assertEquals("Finish.", Personality.UNIT7.say("Finish", urgent = false))
    }

    @Test
    fun `each navigator has their own words for trouble in the cabin`() {
        for (code in listOf(Cabin.TABLET_DROP, Cabin.TABLET_UP, Cabin.DOOR_OPEN, Cabin.SPLASH)) {
            val remarks = Personality.entries.map { it.remark(code) }
            assertTrue(remarks.all { !it.isNullOrBlank() })
            assertEquals("code $code: $remarks", 3, remarks.toSet().size)
        }
        for (code in listOf(Cabin.DOOR_SHUT, Cabin.CLUTTER, Cabin.CLUTTER_CLEARED, Cabin.WIPERS_ON, Cabin.WIPERS_OFF, Cabin.HORN, 99)) {
            for (p in Personality.entries) assertNull(p.remark(code))
        }
    }

    @Test
    fun `the navigators differ in how early they read and how fast they react`() {
        val (marta, dede, unit7) = Triple(Personality.MARTA, Personality.DEDE, Personality.UNIT7)

        assertTrue(dede.leadSeconds < marta.leadSeconds && marta.leadSeconds < unit7.leadSeconds)
        assertTrue(dede.minLead < marta.minLead && marta.minLead < unit7.minLead)
        assertTrue(unit7.reaction < marta.reaction && marta.reaction < dede.reaction)
        assertEquals(3, Personality.entries.map { it.label }.toSet().size)
        assertTrue(Personality.entries.all { it.blurb.isNotBlank() && it.pitch > 0.5f && it.rate > 0.5f })
    }

    @Test
    fun `tightening corners and crests are said after the corner`() {
        val track = builder().straight(300f).crest(ahead = -30f, length = 50f).tightening(Side.LEFT, 60f, 30f, 20f, 80f)
            .straight(100f).right(12f, 160f).straight(200f).finish().build(1)
        val first = track.indexOf(NoteKind.TURN)

        assertEquals("Easy left tightens over crest", PaceNotes.name(track.notes[first]))
        assertEquals("Easy left tightens over crest, 80 metres, into sharp left", PaceNotes.call(track, first, 80f, speed = 10f))
        assertEquals("Right hairpin", PaceNotes.name(track.notes[track.indexOf(NoteKind.HAIRPIN)]))
    }
}
