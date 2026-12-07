package com.pacenote.core

import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.HazardType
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class TrackBuilderTest {

    private fun builder() = TrackBuilder("test", halfWidth = 4.5f)

    @Test
    fun `the stage is as long as the pieces laid`() {
        val b = builder().straight(100f).right(40f, 90f).left(20f, 45f).straight(50f)
        val expected = 100f + 40f * PI.toFloat() / 2f + 20f * PI.toFloat() / 4f + 50f

        assertEquals(expected, b.laid, 0.01f)
        assertEquals(expected, b.finish().build(1).finishS, 0.01f)
    }

    @Test
    fun `the car starts a little way in and the name is kept`() {
        val track = builder().straight(300f).finish().build(seed = 1)

        assertEquals("test", track.name)
        assertEquals(4.5f, track.baseHalfWidth, 0f)
        assertTrue(track.startS > 5f && track.startS < 30f)
    }

    @Test
    fun `the finish sits before a run-off so the car has road to stop on`() {
        val track = builder().straight(300f).finish().build(seed = 1)

        assertEquals(300f, track.finishS, 0.01f)
        assertTrue(track.length >= track.finishS + 60f)
    }

    @Test
    fun `road laid after the finish is kept as the run-off`() {
        val track = builder().straight(300f).finish().straight(200f).build(seed = 1)

        assertEquals(300f, track.finishS, 0.01f)
        assertTrue(track.length >= 500f)
    }

    @Test
    fun `a stage with no finish cannot be built`() {
        assertThrows(IllegalStateException::class.java) { builder().straight(300f).build(1) }
    }

    @Test
    fun `a turn has to go one way or the other`() {
        assertThrows(IllegalArgumentException::class.java) { builder().turn(Side.CENTER, 30f, 90f) }
        assertThrows(IllegalArgumentException::class.java) { builder().log(ahead = 10f, keep = Side.CENTER) }
    }

    @Test
    fun `a hazard past the end of the road is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            builder().rock(ahead = 900f, lat = 0f).straight(300f).finish().build(1)
        }
    }

    @Test
    fun `hazards are placed ahead of the build cursor and sorted along the stage`() {
        val track = builder()
            .straight(100f)
            .rock(ahead = 80f, lat = 2f, mirror = false)
            .rock(ahead = 20f, lat = -1f, mirror = false)
            .straight(200f)
            .finish()
            .build(seed = 1)

        assertEquals(listOf(120f, 180f), track.hazards.map { it.s })
        assertEquals(listOf(-1f, 2f), track.hazards.map { it.lat })
        assertEquals(listOf(0, 1), track.hazards.map { it.id })
        assertTrue(track.hazards.all { it.type == HazardType.ROCK })
    }

    @Test
    fun `hazard ids are their place in the list whatever the mix`() {
        val track = builder()
            .gate(ahead = 250f, keep = Side.LEFT).water(ahead = 60f, length = 20f).rock(ahead = 150f, lat = 1f)
            .log(ahead = 200f, keep = Side.RIGHT).fork(ahead = 300f).straight(500f).finish().build(seed = 4)

        assertEquals(track.hazards.indices.toList(), track.hazards.map { it.id })
        assertEquals(track.hazards.map { it.startS }.sorted(), track.hazards.map { it.startS })
    }

    @Test
    fun `mirrored hazards change side with the seed but stay put along the stage`() {
        fun lats(seed: Long) = builder()
            .rock(ahead = 50f, lat = 2f).rock(ahead = 90f, lat = 2f).rock(ahead = 130f, lat = 2f)
            .rock(ahead = 170f, lat = 2f).rock(ahead = 210f, lat = 2f).rock(ahead = 250f, lat = 2f)
            .straight(300f).finish().build(seed).hazards.map { it.lat }

        val seen = (1L..12L).map { lats(it) }.toSet()
        assertTrue("different seeds should give different layouts", seen.size > 3)
        assertTrue(seen.flatten().all { abs(it) == 2f })
        assertEquals(lats(7), lats(7))
    }

    @Test
    fun `small seeds do not all block the same side`() {
        fun first(seed: Long) = builder().rock(ahead = 50f, lat = 2f).straight(300f).finish().build(seed).hazards[0].lat

        assertEquals(setOf(-2f, 2f), (0L..9L).map { first(it) }.toSet())
    }

    @Test
    fun `a rock is a small solid box and water is not solid`() {
        val track = builder()
            .rock(ahead = 100f, lat = 1f, mirror = false).water(ahead = 150f, length = 20f)
            .straight(300f).finish().build(1)
        val (rock, water) = track.hazards

        assertTrue(rock.type.solid)
        assertTrue(rock.halfWidth in 0.5f..1.5f && rock.halfLength in 0.5f..1.5f)
        assertEquals(HazardType.WATER, water.type)
        assertFalse(water.type.solid)
        assertEquals(150f, water.startS, 0.01f)
        assertEquals(170f, water.endS, 0.01f)
        assertEquals(0f, water.lat, 0f)
        assertTrue("water covers the road", water.halfWidth >= 4.5f)
    }

    @Test
    fun `a log leaves the named side of the road open`() {
        val track = builder().log(ahead = 100f, keep = Side.RIGHT, mirror = false).straight(200f).finish().build(1)
        val log = track.hazards.single()

        assertEquals(HazardType.LOG, log.type)
        // Covers the left edge and shoulder, stops short of the right edge by more than a car width.
        assertTrue(log.lat - log.halfWidth <= -(4.5f + Track.SHOULDER) + 0.01f)
        assertTrue("reaches past the middle", log.lat + log.halfWidth > 0f)
        assertTrue(4.5f - (log.lat + log.halfWidth) > 2.6f)
    }

    @Test
    fun `a log kept left is the mirror image of one kept right`() {
        fun log(keep: Side) = builder().log(ahead = 100f, keep = keep, mirror = false).straight(200f).finish().build(1).hazards.single()

        assertEquals(log(Side.RIGHT).lat, -log(Side.LEFT).lat, 0.001f)
        assertEquals(log(Side.RIGHT).halfWidth, log(Side.LEFT).halfWidth, 0.001f)
    }

    @Test
    fun `a gate is two barriers with a car-sized opening on the named side`() {
        val track = builder().gate(ahead = 100f, keep = Side.LEFT, mirror = false).straight(200f).finish().build(1)
        val (a, b) = track.hazards

        assertTrue(track.hazards.all { it.type == HazardType.BARRIER })
        val gapLeft = a.lat + a.halfWidth
        val gapRight = b.lat - b.halfWidth
        assertTrue("opening should be on the left half", (gapLeft + gapRight) / 2f < 0f)
        assertTrue("opening wide enough for the car", gapRight - gapLeft >= 3.4f)
        assertTrue("opening is inside the road", gapLeft >= -4.5f)
        assertTrue("barriers reach the banks", a.lat - a.halfWidth <= -7.4f && b.lat + b.halfWidth >= 7.4f)
    }

    @Test
    fun `a middle gate opens on the centreline`() {
        val track = builder().gate(ahead = 100f, keep = Side.CENTER).straight(200f).finish().build(1)
        val (a, b) = track.hazards

        assertEquals(0f, (a.lat + a.halfWidth + b.lat - b.halfWidth) / 2f, 0.001f)
        assertEquals("Gate, middle", track.notes.first { it.kind == NoteKind.GATE }.text)
    }

    @Test
    fun `mirrored logs and gates swap sides with the seed and their notes follow`() {
        fun build(seed: Long) = builder()
            .log(ahead = 100f, keep = Side.LEFT).gate(ahead = 200f, keep = Side.LEFT).straight(300f).finish().build(seed)

        val logSides = HashSet<Side>()
        val gateSides = HashSet<Side>()
        for (seed in 1L..16L) {
            val track = build(seed)
            val logNote = track.notes.first { it.kind == NoteKind.LOG }
            val log = track.hazards.first { it.type == HazardType.LOG }
            // The log lies on the side that is not kept.
            assertEquals(-logNote.side.sign, if (log.lat > 0f) 1 else -1)
            val gateNote = track.notes.first { it.kind == NoteKind.GATE }
            val barriers = track.hazards.filter { it.type == HazardType.BARRIER }
            val opening = (barriers[0].lat + barriers[0].halfWidth + barriers[1].lat - barriers[1].halfWidth) / 2f
            assertEquals(gateNote.side.sign, if (opening > 0f) 1 else -1)
            logSides += logNote.side
            gateSides += gateNote.side
        }
        assertEquals(setOf(Side.LEFT, Side.RIGHT), logSides)
        assertEquals(setOf(Side.LEFT, Side.RIGHT), gateSides)
    }

    @Test
    fun `a fork widens the road and blocks one branch near its end`() {
        val track = builder().fork(ahead = 100f, length = 90f).straight(300f).finish().build(seed = 3)
        val fork = track.forks.single()

        assertEquals(100f, fork.start, 0.01f)
        assertEquals(190f, fork.end, 0.01f)
        assertNotNull(track.forkAt(150f))
        assertNull(track.forkAt(50f))
        assertTrue(track.halfWidthAt(150f) > track.halfWidthAt(20f) + 1.5f)
        assertEquals(4.5f, track.halfWidthAt(250f), 0.01f)

        val block = track.hazards.single { it.type == HazardType.ROADBLOCK }
        assertTrue(block.s > fork.end - 15f && block.s < fork.end)
        // The block sits on the side that is not open and fills it from the median to the bank.
        assertEquals(-fork.open.sign, if (block.lat > 0) 1 else -1)
        assertEquals(Track.MEDIAN_HALF_WIDTH, abs(block.lat) - block.halfWidth, 0.001f)
        assertTrue(abs(block.lat) + block.halfWidth >= track.halfWidthAt(block.s) + Track.SHOULDER - 0.01f)
    }

    @Test
    fun `fork open side varies with the seed`() {
        fun open(seed: Long) = builder().fork(ahead = 100f).straight(300f).finish().build(seed).forks.single().open

        assertEquals(setOf(Side.LEFT, Side.RIGHT), (1L..16L).map { open(it) }.toSet())
    }

    @Test
    fun `checkpoints are recorded in order with their time bonus`() {
        val track = builder()
            .straight(200f).checkpoint(bonus = 12f)
            .straight(200f).checkpoint(bonus = 9f)
            .straight(100f).finish().build(1)

        assertEquals(listOf(200f, 400f), track.checkpoints.map { it.s })
        assertEquals(listOf(12f, 9f), track.checkpoints.map { it.bonus })
        assertEquals(
            listOf("Checkpoint 1", "Checkpoint 2", "Finish"),
            track.notes.map { it.text },
        )
    }

    @Test
    fun `pacenotes grade turns by radius and call hairpins by name`() {
        val track = builder()
            .straight(100f).right(120f, 30f)
            .straight(100f).left(30f, 80f)
            .straight(100f).right(12f, 180f)
            .straight(100f).finish().build(1)
        val turns = track.notes.filter { it.kind == NoteKind.TURN || it.kind == NoteKind.HAIRPIN }

        assertEquals(listOf("Right 6", "Left 3", "Hairpin right"), turns.map { it.text })
        assertEquals(100f, turns[0].s, 0.01f)
        assertEquals(listOf(Side.RIGHT, Side.LEFT, Side.RIGHT), turns.map { it.side })
    }

    @Test
    fun `grades run from one for the tightest radius to six for flat out`() {
        assertEquals(
            listOf(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6),
            listOf(8f, 15.9f, 16f, 25f, 26f, 39f, 40f, 61f, 62f, 99f, 100f, 400f).map { PaceNote.gradeFor(it) },
        )
    }

    @Test
    fun `a tight turn is only a hairpin if it comes most of the way round`() {
        assertEquals(NoteKind.TURN, PaceNote.forTurn(0f, Side.LEFT, 12f, 100f).kind)
        assertEquals(NoteKind.HAIRPIN, PaceNote.forTurn(0f, Side.LEFT, 12f, 140f).kind)
        assertEquals(NoteKind.TURN, PaceNote.forTurn(0f, Side.LEFT, 20f, 170f).kind)
    }

    @Test
    fun `a turn note knows how long the turn is so a map can label its apex`() {
        val track = builder().straight(100f).right(40f, 90f).straight(100f).finish().build(1)
        val note = track.notes.first { it.kind == NoteKind.TURN }

        assertEquals(40f * PI.toFloat() / 2f, note.length, 0.01f)
        assertEquals(90f, note.angleDeg, 0f)
        assertEquals(0f, track.notes.first { it.kind == NoteKind.FINISH }.length, 0f)
    }

    @Test
    fun `long turns are called long`() {
        val track = builder().straight(50f).left(45f, 130f).straight(50f).finish().build(1)

        assertEquals("Left 4 long", track.notes.first { it.kind == NoteKind.TURN }.text)
    }

    @Test
    fun `pacenotes tell the navigator which side to use for each hazard`() {
        val track = builder()
            .rock(ahead = 40f, lat = -2.5f, mirror = false)
            .rock(ahead = 60f, lat = 0.3f, mirror = false)
            .log(ahead = 80f, keep = Side.LEFT, mirror = false)
            .gate(ahead = 100f, keep = Side.CENTER, mirror = false)
            .water(ahead = 120f, length = 16f)
            .straight(200f).checkpoint(10f)
            .straight(100f).finish().build(1)

        assertEquals(
            listOf("Rock left", "Rock middle", "Log, keep left", "Gate, middle", "Water", "Checkpoint 1", "Finish"),
            track.notes.map { it.text },
        )
    }

    @Test
    fun `notes are in driving order`() {
        val track = builder()
            .straight(100f).checkpoint(5f).rock(ahead = 150f, lat = 1f).fork(ahead = 30f, length = 60f)
            .animal(ahead = 120f, kind = AnimalKind.COW).straight(200f).left(30f, 90f).straight(100f).finish().build(2)

        assertEquals(track.notes.map { it.s }.sorted(), track.notes.map { it.s })
        assertEquals(NoteKind.FINISH, track.notes.last().kind)
    }

    @Test
    fun `a fork note names the open branch`() {
        val track = builder().fork(ahead = 100f).straight(300f).finish().build(seed = 5)
        val note = track.notes.first { it.kind == NoteKind.FORK }

        assertEquals(track.forks.single().open, note.side)
        assertEquals(100f, note.s, 0.01f)
        assertEquals("Fork, take ${track.forks.single().open.name.lowercase()}", note.text)
        assertFalse(track.notes.any { it.kind == NoteKind.ROCK })
    }

    @Test
    fun `a change of surface is noted where it happens but not at the start line`() {
        val track = builder()
            .surface(Surface.ASPHALT).straight(100f).surface(Surface.MUD).straight(100f)
            .surface(Surface.MUD).straight(100f).surface(Surface.ASPHALT).straight(100f).finish().build(1)
        val notes = track.notes.filter { it.kind == NoteKind.SURFACE }

        assertEquals(listOf(100f, 300f), notes.map { it.s })
        assertEquals(listOf("Onto mud", "Onto tarmac"), notes.map { it.text })
        assertTrue(notes.none { it.demandsAction })
    }

    @Test
    fun `a narrowing is noted and a widening is not`() {
        val track = builder()
            .straight(200f).width(3.2f).straight(200f).width(4.5f).straight(200f).finish().build(1)
        val notes = track.notes.filter { it.kind == NoteKind.NARROW }

        assertEquals(listOf(200f), notes.map { it.s })
        assertEquals("Narrows", notes[0].text)
        assertTrue(notes[0].demandsAction)
        assertEquals(3.2f, track.halfWidthAt(300f), 0.001f)
        assertEquals(4.5f, track.halfWidthAt(500f), 0.001f)
    }

    @Test
    fun `a slight narrowing is not worth a note`() {
        val track = builder().straight(200f).width(4f).straight(200f).finish().build(1)

        assertTrue(track.notes.none { it.kind == NoteKind.NARROW })
        assertEquals(4f, track.halfWidthAt(300f), 0.001f)
    }

    @Test
    fun `animals are listed in road order with a note each`() {
        val track = builder()
            .straight(100f).animal(ahead = 150f, kind = AnimalKind.COW).animal(ahead = 50f, kind = AnimalKind.DEER)
            .straight(300f).finish().build(1)

        assertEquals(listOf(150f, 250f), track.animals.map { it.s })
        assertEquals(listOf(AnimalKind.DEER, AnimalKind.COW), track.animals.map { it.kind })
        assertEquals(listOf(0, 1), track.animals.map { it.id })
        val notes = track.notes.filter { it.kind == NoteKind.ANIMALS }
        assertEquals(listOf(150f, 250f), notes.map { it.s })
        assertTrue(notes.all { it.text == "Caution, animals" && it.demandsAction })
        assertTrue("animals are not hazards on the map", track.hazards.isEmpty())
    }

    @Test
    fun `the seed picks which side an animal comes from`() {
        fun from(seed: Long) = builder().animal(ahead = 100f, kind = AnimalKind.SHEEP).straight(300f).finish()
            .build(seed).animals.single().from

        assertEquals(setOf(Side.LEFT, Side.RIGHT), (1L..16L).map { from(it) }.toSet())
        assertEquals(from(9), from(9))
    }

    @Test
    fun `only the notes a driver must act on demand action`() {
        fun note(kind: NoteKind, grade: Int = 0) = PaceNote(0f, kind, Side.LEFT, grade)

        assertTrue(note(NoteKind.TURN, 1).demandsAction)
        assertTrue(note(NoteKind.TURN, 3).demandsAction)
        assertFalse(note(NoteKind.TURN, 4).demandsAction)
        assertTrue(note(NoteKind.HAIRPIN, 1).demandsAction)
        assertTrue(note(NoteKind.ROCK).demandsAction)
        assertTrue(note(NoteKind.FORK).demandsAction)
        assertTrue(note(NoteKind.WATER).demandsAction)
        assertFalse(note(NoteKind.CHECKPOINT).demandsAction)
        assertFalse(note(NoteKind.FINISH).demandsAction)
    }

    @Test
    fun `the same seed builds the same stage and another seed a different one`() {
        fun build(seed: Long) = builder()
            .rock(ahead = 50f, lat = 2f).log(ahead = 100f, keep = Side.LEFT).gate(ahead = 150f, keep = Side.RIGHT)
            .fork(ahead = 200f).animal(ahead = 320f, kind = AnimalKind.SHEEP).rock(ahead = 340f, lat = 1.5f)
            .straight(400f).right(30f, 90f).straight(100f).finish().build(seed)

        val a = build(42)
        val b = build(42)
        assertEquals(a.hazards, b.hazards)
        assertEquals(a.forks, b.forks)
        assertEquals(a.notes, b.notes)
        assertEquals(a.animals, b.animals)
        assertEquals(a.length, b.length, 0f)
        var s = 0f
        while (s < a.length) {
            assertEquals(a.centerX(s), b.centerX(s), 0f)
            assertEquals(a.centerY(s), b.centerY(s), 0f)
            s += 7f
        }

        val variants = (1L..20L).map { seed -> build(seed).let { Triple(it.hazards, it.forks, it.animals) } }.toSet()
        assertTrue("only ${variants.size} variants in 20 seeds", variants.size >= 10)
    }

    @Test
    fun `the seed changes what is on the road but never the road itself`() {
        fun build(seed: Long) = builder()
            .rock(ahead = 50f, lat = 2f).fork(ahead = 100f).straight(300f).left(25f, 100f).straight(100f).finish().build(seed)

        val a = build(1)
        val b = build(2)
        assertEquals(a.finishS, b.finishS, 0f)
        assertEquals(a.centerX(a.finishS), b.centerX(b.finishS), 0f)
        assertEquals(a.hazards.map { it.s }, b.hazards.map { it.s })
    }

    // --- rally figures ------------------------------------------------------------------------

    @Test
    fun `a corner that runs on into a tighter one the same way is called as tightening`() {
        val track = builder().straight(100f).tightening(Side.RIGHT, 60f, 30f, 20f, 70f).straight(100f)
            .right(60f, 30f).straight(10f).right(20f, 70f).straight(100f).finish().build(1)
        val turns = track.notes.filter { it.kind == NoteKind.TURN }

        assertEquals(listOf("Right 4 tightens", "Right 2", "Right 4", "Right 2"), turns.map { it.text })
        assertTrue(turns[0].tightens)
        assertFalse("a straight between makes them two corners", turns[2].tightens)
    }

    @Test
    fun `opening out or turning the other way is not tightening`() {
        val track = builder().straight(100f).right(20f, 60f).right(60f, 30f).straight(100f)
            .right(60f, 30f).left(20f, 60f).straight(100f).finish().build(1)

        assertTrue(track.notes.none { it.tightens })
    }

    @Test
    fun `a chicane is two corners the opposite way, back to back or with a gap`() {
        val tight = builder().straight(100f).chicane(Side.LEFT, 30f, 50f).straight(100f).finish().build(1)
        val spaced = builder().straight(100f).chicane(Side.RIGHT, 30f, 50f, gap = 12f, secondRadius = 45f).straight(100f).finish().build(1)

        assertEquals(listOf("Left 3", "Right 3"), tight.notes.filter { it.kind == NoteKind.TURN }.map { it.text })
        assertEquals(listOf("Right 3", "Left 4"), spaced.notes.filter { it.kind == NoteKind.TURN }.map { it.text })
        val turns = spaced.notes.filter { it.kind == NoteKind.TURN }
        assertEquals(12f, turns[1].s - (turns[0].s + turns[0].length), 0.01f)
        // Back on the heading it started with.
        assertEquals(tight.headingAt(50f), tight.headingAt(tight.finishS), 0.001f)
    }

    @Test
    fun `a crest lifts the road and drops it again, and the corner on it is called over it`() {
        val track = builder().straight(200f).slope(0f).crest(ahead = 140f, length = 60f, height = 3f).straight(200f)
            .right(30f, 60f).straight(100f).left(30f, 60f).straight(100f).finish().build(1)
        val turns = track.notes.filter { it.kind == NoteKind.TURN }

        assertEquals(0f, track.elevationAt(330f), 0.01f)
        assertEquals(3f, track.elevationAt(370f), 0.05f)
        assertEquals(0f, track.elevationAt(410f), 0.01f)
        assertTrue("climbs into it", track.gradeAt(355f) > 0.05f)
        assertTrue("and drops away", track.gradeAt(385f) < -0.05f)
        assertEquals(listOf("Right 3 over crest", "Left 3"), turns.map { it.text })
    }

    @Test
    fun `a tight corner turned most of the way round over a crest is still a hairpin`() {
        val track = builder().straight(150f).crest(ahead = 120f, length = 40f).straight(150f)
            .left(12f, 160f).straight(150f).finish().build(1)
        val note = track.notes.single { it.kind == NoteKind.HAIRPIN }

        assertEquals("Hairpin left over crest", note.text)
        assertEquals(1, note.grade)
    }

    // --- crests, jumps and ice ----------------------------------------------------------------

    @Test
    fun `a crest on a straight gets its own note and a jump is called as a jump`() {
        val track = builder().straight(400f).crest(ahead = -300f, length = 60f, height = 2f)
            .jump(ahead = -150f, length = 36f, height = 2.6f).straight(200f).finish().build(1)
        val brows = track.notes.filter { it.kind == NoteKind.CREST || it.kind == NoteKind.JUMP }

        assertEquals(listOf("Crest", "Jump"), brows.map { it.text })
        assertEquals(listOf(100f, 250f), brows.map { it.s })
        assertEquals(listOf(60f, 36f), brows.map { it.length })
        assertFalse("a crest is information", brows[0].demandsAction)
        assertTrue("a jump has to be set up for", brows[1].demandsAction)
        assertEquals(2.6f, track.elevationAt(268f), 0.05f)
    }

    @Test
    fun `a crest with a corner on it is not called twice`() {
        val track = builder().straight(200f).crest(ahead = -40f, length = 50f).right(30f, 60f).straight(200f).finish().build(1)

        assertTrue(track.notes.none { it.kind == NoteKind.CREST })
        assertEquals("Right 3 over crest", track.notes.single { it.kind == NoteKind.TURN }.text)
    }

    @Test
    fun `a crest is read with the corner just beyond it`() {
        val track = builder().straight(300f).crest(ahead = -80f, length = 50f).straight(10f)
            .left(20f, 70f).straight(200f).finish().build(1)
        val i = track.notes.indexOfFirst { it.kind == NoteKind.CREST }
        val linked = PaceNotes.linked(track, i)

        assertNotNull("the corner after the brow", linked)
        assertEquals(NoteKind.TURN, linked!!.kind)
        assertEquals(Side.LEFT, linked.side)
        assertEquals("Crest, 100 metres, into sharp left", PaceNotes.call(track, i, 100f, 10f))
    }

    @Test
    fun `a jump throws a fast car into the air and lets a slow one roll over it`() {
        val track = builder().straight(400f).jump(ahead = -200f, length = 36f, height = 2.6f)
            .crest(ahead = -100f, length = 36f, height = 2.6f).straight(200f).finish().build(1)
        val brow = 200f + 18f

        assertTrue("slowly it stays on its wheels", track.loadAt(brow, 8f) > 0.5f)
        assertEquals(1f, track.loadAt(170f, 30f), 0f)
        assertEquals(Track.AIRBORNE_LOAD, track.loadAt(brow, 30f), 0f)
        assertTrue(track.loadAt(brow, 17f) < 0.5f)
        assertEquals("before the brow it is on the ground", 1f, track.loadAt(203f, 30f), 0f)
        assertEquals("an ordinary crest never lifts it", 1f, track.loadAt(318f, 40f), 0f)
    }

    @Test
    fun `ice is the slipperiest road there is and is called when the road turns to it`() {
        val track = builder().surface(Surface.SNOW).straight(200f).surface(Surface.ICE).straight(100f)
            .surface(Surface.SNOW).straight(200f).finish().build(1)
        val notes = track.notes.filter { it.kind == NoteKind.SURFACE }.map { it.text }

        assertEquals(listOf("Onto ice", "Onto snow"), notes)
        assertTrue(Surface.entries.filter { it != Surface.ICE }.all { it.grip > Surface.ICE.grip })
        assertEquals(Surface.ICE, track.surfaceAt(250f))
    }

    @Test
    fun `a corner that turns to ice half way round is still one corner, and the call says so`() {
        val track = builder().surface(Surface.SNOW).straight(200f).left(45f, 40f).surface(Surface.ICE).left(45f, 40f)
            .surface(Surface.SNOW).straight(200f).finish().build(1)
        val corners = track.notes.filter { PaceNotes.isCorner(it) }
        val i = track.notes.indexOf(corners.single())

        assertEquals("Left 4", corners.single().text)
        assertEquals(80f, corners.single().angleDeg, 0.01f)
        assertEquals("Easy left, 60 metres, onto ice", PaceNotes.call(track, i, 60f, 5f))
    }
}
