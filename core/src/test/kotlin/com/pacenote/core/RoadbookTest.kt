package com.pacenote.core

import com.pacenote.core.track.TrackBuilder
import com.pacenote.core.view.Roadbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadbookTest {

    private val track = TrackBuilder("test", 4.5f)
        .straight(100f).right(30f, 90f)
        .rock(ahead = 60f, lat = 2f, mirror = false)
        .straight(200f).checkpoint(10f)
        .straight(100f).finish().build(1)

    private fun texts(carS: Float, max: Int = 5) = Roadbook.upcoming(track, carS, max).map { it.text }

    @Test
    fun `lists what is ahead, nearest first`() {
        assertEquals(listOf("Right 3", "Rock right", "Checkpoint 1", "Finish"), texts(carS = 20f))
    }

    @Test
    fun `shows no more rows than asked for`() {
        assertEquals(listOf("Right 3", "Rock right"), texts(carS = 20f, max = 2))
    }

    @Test
    fun `a note stays on top until the car is just past where it starts`() {
        assertEquals("Right 3", texts(carS = 103f).first())
        assertEquals("Rock right", texts(carS = 100f + Roadbook.KEEP_BEHIND + 1f).first())
    }

    @Test
    fun `is empty once everything is behind the car`() {
        assertTrue(texts(carS = track.finishS + 30f).isEmpty())
    }

    @Test
    fun `finds the first note ahead by its place in the roadbook`() {
        assertEquals(0, Roadbook.firstAhead(track, carS = 20f))
        assertEquals(1, Roadbook.firstAhead(track, carS = 150f))
        assertEquals(track.notes.size, Roadbook.firstAhead(track, carS = track.finishS + 30f))
    }
}
