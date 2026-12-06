package com.pacenote.core

import com.pacenote.core.track.Edge
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder
import com.pacenote.core.track.TrackPos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class TrackTest {

    private fun builder() = TrackBuilder("test", halfWidth = 4.5f)
    private val north = (PI / 2).toFloat()

    /** A bit of everything: straights, both directions of turn, one of them tight. */
    private fun wiggly(): Track = builder()
        .straight(120f).right(40f, 90f).straight(80f).left(20f, 120f).straight(60f).right(14f, 160f)
        .straight(150f).finish().build(seed = 1)

    @Test
    fun `a straight heads north from the origin`() {
        val track = builder().straight(200f).finish().build(seed = 1)

        assertEquals(0f, track.centerX(100f), 0.01f)
        assertEquals(100f, track.centerY(100f), 0.01f)
        assertEquals(north, track.headingAt(100f), 0.0001f)
        assertEquals(0f, track.curvatureAt(100f), 0.0001f)
    }

    @Test
    fun `positive lateral offset is to the right of travel`() {
        val track = builder().straight(200f).finish().build(seed = 1)

        // Heading north, so right is east (+x).
        assertEquals(3f, track.worldX(50f, 3f), 0.01f)
        assertEquals(50f, track.worldY(50f, 3f), 0.01f)
        assertEquals(-3f, track.worldX(50f, -3f), 0.01f)
    }

    @Test
    fun `a right turn has positive curvature and swings the heading clockwise`() {
        val track = builder().straight(60f).right(40f, 90f).straight(100f).finish().build(seed = 1)
        val midTurn = 60f + 40f * (PI.toFloat() / 2f) / 2f

        assertEquals(1f / 40f, track.curvatureAt(midTurn), 0.002f)
        // After a 90 degree right from north we travel east.
        val end = track.finishS
        assertEquals(0f, track.headingAt(end), 0.06f)
        assertTrue(track.centerX(end) > track.centerX(end - 20f) + 19f)
        assertEquals(track.centerY(end - 20f), track.centerY(end), 1.3f)
    }

    @Test
    fun `a left turn has negative curvature and swings the heading anticlockwise`() {
        val track = builder().straight(60f).left(30f, 60f).straight(100f).finish().build(seed = 1)
        val midTurn = 60f + 30f * (PI.toFloat() / 3f) / 2f

        assertEquals(-1f / 30f, track.curvatureAt(midTurn), 0.003f)
        assertEquals(north + PI.toFloat() / 3f, track.headingAt(track.finishS), 0.07f)
    }

    @Test
    fun `curvature eases in rather than stepping at a turn entry`() {
        val track = builder().straight(100f).right(20f, 120f).straight(100f).finish().build(seed = 1)

        val atEntry = track.curvatureAt(100f)
        assertTrue("entry should be part way to full lock, was $atEntry", atEntry > 0.01f && atEntry < 0.04f)
        assertEquals(0f, track.curvatureAt(85f), 0.0001f)
    }

    @Test
    fun `a turn ends up where an arc of that radius would`() {
        // A half circle of radius 50 to the right from north ends 100 m east, heading south.
        val track = builder().straight(100f).right(50f, 180f).straight(100f).finish().build(seed = 1)
        val exit = 100f + 50f * PI.toFloat()

        assertEquals(100f, track.centerX(exit + 20f), 3f)
        assertEquals(-north, track.headingAt(exit + 20f), 0.05f)
        assertEquals(80f, track.centerY(exit + 20f), 3f)
    }

    @Test
    fun `the centreline is sampled every step and distances along it are true`() {
        val track = wiggly()
        var s = 0f
        while (s + 1f < track.length) {
            val d = hypot(track.centerX(s + 1f) - track.centerX(s), track.centerY(s + 1f) - track.centerY(s))
            assertEquals("at $s", 1f, d, 0.01f)
            s += 1f
        }
        assertEquals(track.length, (track.sampleCount - 1) * Track.STEP, 0.001f)
    }

    @Test
    fun `queries beyond either end are held at the end`() {
        val track = builder().straight(200f).finish().build(seed = 1)

        assertEquals(track.centerY(0f), track.centerY(-50f), 0f)
        assertEquals(track.centerY(track.length), track.centerY(track.length + 500f), 0f)
        assertEquals(Surface.GRAVEL, track.surfaceAt(-10f))
        assertEquals(Surface.GRAVEL, track.surfaceAt(track.length + 10f))
    }

    @Test
    fun `projecting a point on the road gives back where it was put`() {
        val track = wiggly()
        val out = TrackPos()
        var s = 10f
        while (s < track.finishS) {
            for (lat in floatArrayOf(-4f, -1.5f, 0f, 2f, 4f)) {
                track.project(track.worldX(s, lat), track.worldY(s, lat), s, out)
                assertEquals("s at $s / $lat", s, out.s, 0.45f)
                assertEquals("lat at $s / $lat", lat, out.lat, 0.12f)
            }
            s += 3.7f
        }
    }

    @Test
    fun `projection is exact on a straight`() {
        val track = builder().straight(300f).finish().build(seed = 1)
        val out = TrackPos()

        track.project(-2.5f, 141.3f, 140f, out)

        assertEquals(141.3f, out.s, 0.001f)
        assertEquals(-2.5f, out.lat, 0.001f)
    }

    @Test
    fun `projection finds the car from a hint that is a little out of date`() {
        val track = wiggly()
        val out = TrackPos()
        val s = 200f

        track.project(track.worldX(s, 2f), track.worldY(s, 2f), s - 25f, out)
        assertEquals(s, out.s, 0.45f)

        track.project(track.worldX(s, 2f), track.worldY(s, 2f), s + 25f, out)
        assertEquals(s, out.s, 0.45f)
    }

    @Test
    fun `projection only looks near the hint unless told to look further`() {
        val track = builder().straight(600f).finish().build(seed = 1)
        val out = TrackPos()

        track.project(0f, 500f, 100f, out)
        assertTrue("found ${out.s} from a hint 400 m away", out.s < 135f)

        track.project(0f, 500f, 100f, out, reach = track.length)
        assertEquals(500f, out.s, 0.01f)
    }

    @Test
    fun `a point off the road projects to its distance from the centreline`() {
        val track = wiggly()
        val out = TrackPos()
        // Outside of the tight right-hander: left of travel.
        val s = 120f + 40f * PI.toFloat() / 2f + 80f + 20f * (2f * PI.toFloat() / 3f) + 60f + 14f
        track.project(track.worldX(s, -12f), track.worldY(s, -12f), s, out)

        assertEquals(-12f, out.lat, 0.3f)
        assertEquals(s, out.s, 1.5f)
    }

    @Test
    fun `a slope raises the road by its percentage`() {
        val track = builder().slope(5f).straight(400f).finish().build(seed = 1)

        assertEquals(5f, track.elevationAt(300f) - track.elevationAt(200f), 0.05f)
        assertEquals(0.05f, track.gradeAt(250f), 0.001f)
    }

    @Test
    fun `a negative slope descends and flat road stays level`() {
        val track = builder().straight(200f).slope(-8f).straight(200f).slope(0f).straight(200f).finish().build(1)

        assertEquals(0f, track.elevationAt(150f), 0.01f)
        assertEquals(0f, track.gradeAt(100f), 0.0001f)
        assertEquals(-0.08f, track.gradeAt(300f), 0.001f)
        assertEquals(-16f, track.elevationAt(500f), 0.5f)
        assertEquals(track.elevationAt(480f), track.elevationAt(560f), 0.01f)
    }

    @Test
    fun `slopes ease into each other`() {
        val track = builder().straight(200f).slope(10f).straight(200f).finish().build(1)

        val atChange = track.gradeAt(200f)
        assertTrue("grade at the change was $atChange", atChange > 0.02f && atChange < 0.08f)
    }

    @Test
    fun `each stretch of road remembers its surface`() {
        val track = builder()
            .straight(100f).surface(Surface.ASPHALT).straight(100f).surface(Surface.MUD).right(30f, 90f)
            .surface(Surface.SNOW).straight(100f).finish().build(1)

        assertEquals(Surface.GRAVEL, track.surfaceAt(50f))
        assertEquals(Surface.ASPHALT, track.surfaceAt(150f))
        assertEquals(Surface.MUD, track.surfaceAt(220f))
        assertEquals(Surface.SNOW, track.surfaceAt(300f))
    }

    @Test
    fun `each side of the road has its own edge`() {
        val track = builder()
            .straight(100f).edges(left = Edge.WALL, right = Edge.CLIFF).straight(100f)
            .edges(left = Edge.CLIFF, right = Edge.BANK).straight(100f).finish().build(1)

        assertEquals(Edge.BANK, track.edgeAt(50f, Side.LEFT))
        assertEquals(Edge.BANK, track.edgeAt(50f, Side.RIGHT))
        assertEquals(Edge.WALL, track.edgeAt(150f, Side.LEFT))
        assertEquals(Edge.CLIFF, track.edgeAt(150f, Side.RIGHT))
        assertEquals(Edge.CLIFF, track.edgeAt(250f, Side.LEFT))
        assertEquals(Edge.BANK, track.edgeAt(250f, Side.RIGHT))
    }

    @Test
    fun `scenery follows the road section by section`() {
        val track = builder()
            .straight(100f).scenery(Scenery.VILLAGE).straight(100f).scenery(Scenery.WOODS).straight(100f)
            .finish().build(1)

        assertEquals(Scenery.FIELDS, track.sceneryAt(50f))
        assertEquals(Scenery.VILLAGE, track.sceneryAt(150f))
        assertEquals(Scenery.WOODS, track.sceneryAt(250f))
    }

    @Test
    fun `the run-off past the finish keeps the last section's dressing`() {
        val track = builder()
            .straight(100f).surface(Surface.ASPHALT).scenery(Scenery.ROCK).edges(Edge.WALL, Edge.WALL).straight(100f)
            .finish().build(1)
        val runOff = track.finishS + 40f

        assertEquals(Surface.ASPHALT, track.surfaceAt(runOff))
        assertEquals(Scenery.ROCK, track.sceneryAt(runOff))
        assertEquals(Edge.WALL, track.edgeAt(runOff, Side.RIGHT))
    }

    @Test
    fun `forkAt finds the fork the car is inside`() {
        val track = builder().fork(ahead = 100f, length = 90f).straight(300f).finish().build(seed = 3)

        assertNull(track.forkAt(99f))
        assertNotNull(track.forkAt(100f))
        assertNotNull(track.forkAt(190f))
        assertNull(track.forkAt(191f))
    }

    @Test
    fun `width narrows where the builder says and tapers there`() {
        val track = builder().straight(200f).width(3f).straight(200f).finish().build(1)

        assertEquals(4.5f, track.halfWidthAt(100f), 0.001f)
        assertEquals(3f, track.halfWidthAt(300f), 0.001f)
        val atChange = track.halfWidthAt(200f)
        assertTrue("half width at the change was $atChange", atChange > 3.2f && atChange < 4.3f)
        var s = 150f
        while (s < 250f) {
            assertTrue("no steps in the taper at $s", abs(track.halfWidthAt(s + 2f) - track.halfWidthAt(s)) < 0.2f)
            s += 2f
        }
    }
}
