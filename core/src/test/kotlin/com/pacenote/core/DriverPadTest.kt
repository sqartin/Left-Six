package com.pacenote.core

import com.pacenote.core.input.DriverPad
import com.pacenote.core.input.DriverPad.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverPadTest {

    /** A pad 800 wide starting at x = 100, so each of the four zones is 200 wide. */
    private val pad = DriverPad().apply { setRegion(100f, 0f, 900f, 400f) }

    @Test
    fun `the four zones tile the whole region with no gaps`() {
        assertEquals(Zone.LEFT, pad.zoneAt(100f))
        assertEquals(Zone.LEFT, pad.zoneAt(299f))
        assertEquals(Zone.RIGHT, pad.zoneAt(300f))
        assertEquals(Zone.RIGHT, pad.zoneAt(499f))
        assertEquals(Zone.BRAKE, pad.zoneAt(500f))
        assertEquals(Zone.BRAKE, pad.zoneAt(699f))
        assertEquals(Zone.GAS, pad.zoneAt(700f))
        assertEquals(Zone.GAS, pad.zoneAt(900f))
    }

    @Test
    fun `zone boundaries can follow where the on-screen pads are drawn`() {
        // Small pads hugging each edge: the two outer zones are narrow, the inner two take the rest.
        pad.setSplits(steer = 220f, middle = 500f, pedals = 780f)

        assertEquals(Zone.LEFT, pad.zoneAt(219f))
        assertEquals(Zone.RIGHT, pad.zoneAt(220f))
        assertEquals(Zone.RIGHT, pad.zoneAt(499f))
        assertEquals(Zone.BRAKE, pad.zoneAt(500f))
        assertEquals(Zone.BRAKE, pad.zoneAt(779f))
        assertEquals(Zone.GAS, pad.zoneAt(780f))
    }

    @Test
    fun `a thumb on each side steers and accelerates together`() {
        assertTrue(pad.pointerDown(0, 150f, 300f))
        assertTrue(pad.pointerDown(1, 850f, 300f))

        assertEquals(-1f, pad.input.steer, 0f)
        assertTrue(pad.input.throttle)
        assertFalse(pad.input.brake)
    }

    @Test
    fun `touches anywhere top to bottom count`() {
        pad.pointerDown(0, 350f, 5f)

        assertEquals(1f, pad.input.steer, 0f)
    }

    @Test
    fun `a touch that starts outside the region is not the driver's`() {
        assertFalse(pad.pointerDown(0, 950f, 200f))
        assertFalse(pad.pointerDown(1, 50f, 200f))

        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.input.throttle)
    }

    @Test
    fun `sliding a thumb across changes zone without lifting`() {
        pad.pointerDown(0, 150f, 300f)
        pad.pointerMove(0, 350f, 300f)

        assertEquals(1f, pad.input.steer, 0f)
        assertFalse(pad.isPressed(Zone.LEFT))
        assertTrue(pad.isPressed(Zone.RIGHT))
    }

    @Test
    fun `a thumb that drifts off the edge keeps hold of the nearest zone`() {
        pad.pointerDown(0, 850f, 300f)
        pad.pointerMove(0, 1200f, 300f)
        assertTrue(pad.input.throttle)

        pad.pointerDown(1, 150f, 300f)
        pad.pointerMove(1, -40f, 300f)
        assertEquals(-1f, pad.input.steer, 0f)
    }

    @Test
    fun `lifting one thumb leaves the other pressed`() {
        pad.pointerDown(0, 150f, 300f)
        pad.pointerDown(1, 850f, 300f)

        pad.pointerUp(0)

        assertEquals(0f, pad.input.steer, 0f)
        assertTrue(pad.input.throttle)
    }

    @Test
    fun `both steering zones at once cancel out`() {
        pad.pointerDown(0, 150f, 300f)
        pad.pointerDown(1, 350f, 300f)

        assertEquals(0f, pad.input.steer, 0f)
    }

    @Test
    fun `brake wins when both pedals are down`() {
        pad.pointerDown(0, 550f, 300f)
        pad.pointerDown(1, 850f, 300f)

        assertTrue(pad.input.brake)
        assertFalse(pad.input.throttle)
    }

    @Test
    fun `moves and lifts for touches the pad never took are ignored`() {
        pad.pointerMove(7, 150f, 300f)
        pad.pointerUp(7)

        assertEquals(0f, pad.input.steer, 0f)
    }

    @Test
    fun `cancel releases everything`() {
        pad.pointerDown(0, 150f, 300f)
        pad.pointerDown(1, 850f, 300f)

        pad.cancelAll()

        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.input.throttle)
        assertFalse(pad.isPressed(Zone.GAS))
    }

    @Test
    fun `a key can hold a zone without touching the screen`() {
        val pad = DriverPad()

        pad.press(id = 1000, zone = Zone.RIGHT)
        pad.press(id = 1001, zone = Zone.GAS)

        assertEquals(1f, pad.input.steer, 0f)
        assertTrue(pad.input.throttle)

        pad.pointerUp(1000)
        assertEquals(0f, pad.input.steer, 0f)
        assertTrue(pad.input.throttle)
    }
}
