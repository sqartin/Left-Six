package com.pacenote.core

import com.pacenote.core.track.TrackBuilder
import com.pacenote.core.view.RoadCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadCameraTest {

    private val track = TrackBuilder("t", 4.5f).straight(600f).finish().build(1)
    private val camera = RoadCamera().apply {
        setViewport(left = 0f, top = 0f, width = 1000f, height = 600f)
        follow(track, carS = 100f, carLat = 0f)
    }

    private fun depth(s: Float, lat: Float) = camera.depth(track.worldX(s, lat), track.worldY(s, lat))
    private fun across(s: Float, lat: Float) = camera.across(track.worldX(s, lat), track.worldY(s, lat))

    @Test
    fun `the road ahead runs up the middle of the view towards the horizon`() {
        val near = camera.screenY(depth(110f, 0f))
        val far = camera.screenY(depth(200f, 0f))

        assertEquals(500f, camera.screenX(across(150f, 0f), depth(150f, 0f)), 0.5f)
        assertTrue(far < near)
        assertTrue(far > camera.horizonY)
    }

    @Test
    fun `things to the right of the road draw to the right`() {
        assertTrue(camera.screenX(across(150f, 3f), depth(150f, 3f)) > 500f)
        assertTrue(camera.screenX(across(150f, -3f), depth(150f, -3f)) < 500f)
    }

    @Test
    fun `the camera sits behind the car so the car itself is in view`() {
        val carDepth = depth(100f, 0f)

        assertTrue(carDepth > camera.near)
        val y = camera.screenY(carDepth)
        assertTrue("car should be in the lower part of the view, y=$y", y > 360f && y < 580f)
    }

    @Test
    fun `road well behind the car is behind the camera`() {
        assertTrue(depth(60f, 0f) < 0f)
    }

    @Test
    fun `tall things rise above their base`() {
        val d = depth(150f, 0f)

        assertTrue(camera.screenY(d, height = 2f) < camera.screenY(d))
    }

    @Test
    fun `the camera moves across the road with the car`() {
        camera.follow(track, carS = 100f, carLat = 3f)

        // The centreline is now to the camera's left.
        assertTrue(camera.screenX(across(150f, 0f), depth(150f, 0f)) < 500f)
        assertEquals(500f, camera.screenX(across(150f, 3f), depth(150f, 3f)), 0.5f)
    }

    @Test
    fun `apparent size falls off with distance`() {
        assertTrue(camera.scaleAt(depth(120f, 0f)) > camera.scaleAt(depth(200f, 0f)) * 2f)
    }
}
