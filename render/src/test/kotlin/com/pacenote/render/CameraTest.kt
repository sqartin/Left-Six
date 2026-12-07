package com.pacenote.render

import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraTest {
    // A flat run in, a 60 m crest 2.4 m high starting 100 m along, and flat again.
    private val track = TrackBuilder("crest", 4.5f).straight(100f).crest(length = 60f, height = 2.4f).straight(200f).finish().build(1L)
    private val camera = Camera()

    @Test fun flatRoadNeitherLiftsNorPresses() {
        assertEquals(0f, camera.lift(track, 50f, 30f), 0.01f)
        assertEquals(0f, camera.lift(track, 250f, 30f), 0.01f)
    }

    @Test fun theTopOfACrestLiftsAndItsFootPresses() {
        val top = camera.lift(track, 130f, 30f)
        assertTrue("over the top $top", top < -3f)
        val foot = camera.lift(track, 104f, 30f)
        assertTrue("into the rise $foot", foot > 2f)
    }

    @Test fun theEffectGrowsWithTheSquareOfSpeed() {
        val slow = camera.lift(track, 130f, 10f)
        val fast = camera.lift(track, 130f, 30f)
        assertEquals(9f, fast / slow, 0.01f)
    }
}
