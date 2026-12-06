package com.pacenote.core

import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Side
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class TrackBuilderTest {

    private fun builder() = TrackBuilder("test", halfWidth = 4.5f)

    @Test
    fun `a straight heads north from the origin`() {
        val track = builder().straight(200f).finish().build(seed = 1)

        assertEquals(0f, track.centerX(100f), 0.01f)
        assertEquals(100f, track.centerY(100f), 0.01f)
        assertEquals(0f, track.curvatureAt(100f), 0.0001f)
    }

    @Test
    fun `positive lateral offset is to the right of travel`() {
        val track = builder().straight(200f).finish().build(seed = 1)

        // Heading north, so right is east (+x).
        assertEquals(3f, track.worldX(50f, 3f), 0.01f)
        assertEquals(50f, track.worldY(50f, 3f), 0.01f)
    }

    @Test
    fun `a right turn has positive curvature and swings the heading clockwise`() {
        val track = builder().straight(60f).right(40f, 90f).straight(100f).finish().build(seed = 1)
        val midTurn = 60f + 40f * (PI.toFloat() / 2f) / 2f

        assertEquals(1f / 40f, track.curvatureAt(midTurn), 0.002f)
        // After a 90 degree right from north we travel east: x grows, y stays put.
        val end = track.finishS
        assertTrue(track.centerX(end) > track.centerX(end - 20f) + 19f)
        assertEquals(track.centerY(end - 20f), track.centerY(end), 0.6f)
    }

    @Test
    fun `a left turn has negative curvature`() {
        val track = builder().straight(60f).left(30f, 60f).straight(100f).finish().build(seed = 1)
        val midTurn = 60f + 30f * (PI.toFloat() / 3f) / 2f

        assertEquals(-1f / 30f, track.curvatureAt(midTurn), 0.003f)
    }

    @Test
    fun `curvature eases in rather than stepping at a turn entry`() {
        val track = builder().straight(100f).right(20f, 120f).straight(100f).finish().build(seed = 1)

        val atEntry = track.curvatureAt(100f)
        assertTrue("entry should be part way to full lock, was $atEntry", atEntry > 0.01f && atEntry < 0.04f)
    }

    @Test
    fun `the finish sits before a run-off so the car has road to stop on`() {
        val track = builder().straight(300f).finish().build(seed = 1)

        assertEquals(300f, track.finishS, 0.01f)
        assertTrue(track.length >= track.finishS + 60f)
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
    fun `a log leaves the named side of the road open`() {
        val track = builder().log(ahead = 100f, keep = Side.RIGHT, mirror = false).straight(200f).finish().build(1)
        val log = track.hazards.single()

        assertEquals(HazardType.LOG, log.type)
        // Covers the left edge, stops short of the right edge by more than a car width.
        assertTrue(log.lat - log.halfWidth <= -4.5f)
        assertTrue(4.5f - (log.lat + log.halfWidth) > 2.6f)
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

        val block = track.hazards.single { it.type == HazardType.ROADBLOCK }
        assertTrue(block.s > fork.end - 15f && block.s < fork.end)
        // The block sits on the side that is not open.
        assertEquals(-fork.open.sign, if (block.lat > 0) 1 else -1)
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
    }

    @Test
    fun `a turn note knows how long the turn is so a map can label its apex`() {
        val track = builder().straight(100f).right(40f, 90f).straight(100f).finish().build(1)
        val note = track.notes.first { it.kind == NoteKind.TURN }

        assertEquals(40f * PI.toFloat() / 2f, note.length, 0.01f)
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
    fun `a fork note names the open branch`() {
        val track = builder().fork(ahead = 100f).straight(300f).finish().build(seed = 5)
        val note = track.notes.first { it.kind == NoteKind.FORK }

        assertEquals(track.forks.single().open, note.side)
        assertEquals("Fork, take ${track.forks.single().open.name.lowercase()}", note.text)
        assertFalse(track.notes.any { it.kind == NoteKind.ROCK })
    }
}
