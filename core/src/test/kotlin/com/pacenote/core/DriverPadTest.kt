package com.pacenote.core

import com.pacenote.core.input.DriverPad
import com.pacenote.core.input.DriverPad.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverPadTest {

    /**
     * A pad 800 wide starting at x = 100: steering is the left half (to x = 500), brake and
     * handbrake share the next quarter (handbrake above y = 180), gas is the last quarter.
     * Full lock is 80 pixels of slide.
     */
    private val pad = DriverPad().apply { setRegion(100f, 0f, 900f, 400f) }

    @Test
    fun `the zones tile the whole region with no gaps`() {
        assertEquals(Zone.STEER, pad.zoneAt(100f, 0f))
        assertEquals(Zone.STEER, pad.zoneAt(499f, 399f))
        assertEquals(Zone.HANDBRAKE, pad.zoneAt(500f, 0f))
        assertEquals(Zone.HANDBRAKE, pad.zoneAt(699f, 179f))
        assertEquals(Zone.BRAKE, pad.zoneAt(500f, 180f))
        assertEquals(Zone.BRAKE, pad.zoneAt(699f, 400f))
        assertEquals(Zone.GAS, pad.zoneAt(700f, 0f))
        assertEquals(Zone.GAS, pad.zoneAt(900f, 400f))
    }

    @Test
    fun `the layout scales with the region it is given`() {
        pad.setRegion(0f, 100f, 2000f, 1100f)

        assertEquals(1000f, pad.steerSplit, 0.01f)
        assertEquals(1500f, pad.pedalSplit, 0.01f)
        assertEquals(550f, pad.handSplit, 0.01f)
        assertEquals(200f, pad.steerRange, 0.01f)
        assertEquals(0f, pad.left, 0f)
        assertEquals(100f, pad.top, 0f)
        assertEquals(2000f, pad.right, 0f)
        assertEquals(1100f, pad.bottom, 0f)
    }

    // --- steering -----------------------------------------------------------------------------

    @Test
    fun `a thumb landing in the steering area does not turn the wheel by itself`() {
        assertTrue(pad.pointerDown(0, 180f, 300f))

        assertEquals(0f, pad.input.steer, 0f)
        assertTrue(pad.steerHeld)
        assertTrue(pad.isPressed(Zone.STEER))
    }

    @Test
    fun `sliding the thumb turns the wheel in proportion`() {
        pad.pointerDown(0, 300f, 200f)

        pad.pointerMove(0, 320f, 200f)
        assertEquals(0.25f, pad.input.steer, 0.001f)
        pad.pointerMove(0, 340f, 200f)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        pad.pointerMove(0, 260f, 200f)
        assertEquals(-0.5f, pad.input.steer, 0.001f)
        pad.pointerMove(0, 300f, 200f)
        assertEquals(0f, pad.input.steer, 0.001f)
    }

    @Test
    fun `the slide to full lock can be lengthened`() {
        pad.setSteerRange(160f)
        pad.pointerDown(0, 300f, 200f)
        pad.pointerMove(0, 380f, 200f)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        pad.pointerMove(0, 460f, 200f)
        assertEquals(1f, pad.input.steer, 0.001f)
    }

    @Test
    fun `steering clamps at full lock`() {
        pad.pointerDown(0, 300f, 200f)

        pad.pointerMove(0, 380f, 200f)
        assertEquals(1f, pad.input.steer, 0.001f)
        pad.pointerMove(0, 460f, 200f)
        assertEquals(1f, pad.input.steer, 0f)
        pad.pointerMove(0, -500f, 200f)
        assertEquals(-1f, pad.input.steer, 0f)
    }

    @Test
    fun `the centre of the wheel is wherever the thumb lands`() {
        pad.pointerDown(0, 140f, 350f)
        pad.pointerMove(0, 180f, 350f)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertEquals(140f, pad.anchorX, 0f)
        assertEquals(350f, pad.anchorY, 0f)
        assertEquals(180f, pad.thumbX, 0f)

        pad.pointerUp(0)
        pad.pointerDown(0, 450f, 20f)
        assertEquals(0f, pad.input.steer, 0f)
        assertEquals(450f, pad.anchorX, 0f)
        pad.pointerMove(0, 410f, 20f)
        assertEquals(-0.5f, pad.input.steer, 0.001f)
    }

    @Test
    fun `moving the thumb up or down does not steer`() {
        pad.pointerDown(0, 300f, 200f)

        pad.pointerMove(0, 300f, 20f)
        pad.pointerMove(0, 300f, 390f)

        assertEquals(0f, pad.input.steer, 0f)
    }

    @Test
    fun `letting go recentres the wheel`() {
        pad.pointerDown(0, 300f, 200f)
        pad.pointerMove(0, 360f, 200f)

        pad.pointerUp(0)

        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.steerHeld)
        assertFalse(pad.isPressed(Zone.STEER))
    }

    @Test
    fun `the steering thumb keeps the wheel wherever it wanders`() {
        pad.pointerDown(0, 480f, 200f)

        // Across the pedals and off the edge of the pad.
        pad.pointerMove(0, 600f, 300f)
        assertEquals(1f, pad.input.steer, 0f)
        assertFalse(pad.input.brake)
        pad.pointerMove(0, 800f, 300f)
        assertFalse(pad.input.throttle)
        pad.pointerMove(0, 1200f, -50f)
        assertEquals(1f, pad.input.steer, 0f)
        pad.pointerMove(0, 460f, 300f)

        assertEquals(-0.25f, pad.input.steer, 0.001f)
        assertFalse(pad.input.brake || pad.input.throttle || pad.input.handbrake)
    }

    @Test
    fun `a second thumb in the steering area does not fight the first`() {
        pad.pointerDown(0, 300f, 200f)
        pad.pointerMove(0, 340f, 200f)

        assertTrue("the touch is still the driver's", pad.pointerDown(1, 150f, 100f))
        pad.pointerMove(1, 100f, 100f)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertEquals(300f, pad.anchorX, 0f)

        pad.pointerUp(1)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertTrue(pad.steerHeld)
    }

    // --- pedals -------------------------------------------------------------------------------

    @Test
    fun `each pedal does its own job`() {
        pad.pointerDown(0, 800f, 300f)
        assertTrue(pad.input.throttle)
        assertFalse(pad.input.brake || pad.input.handbrake)
        pad.pointerUp(0)

        pad.pointerDown(0, 600f, 300f)
        assertTrue(pad.input.brake)
        assertFalse(pad.input.throttle || pad.input.handbrake)
        pad.pointerUp(0)

        pad.pointerDown(0, 600f, 100f)
        assertTrue(pad.input.handbrake)
        assertFalse(pad.input.throttle || pad.input.brake)
        pad.pointerUp(0)

        assertFalse(pad.input.throttle || pad.input.brake || pad.input.handbrake)
        assertEquals(0f, pad.input.steer, 0f)
    }

    @Test
    fun `a pedal thumb rolls between gas, brake and handbrake without lifting`() {
        pad.pointerDown(0, 800f, 300f)
        assertTrue(pad.input.throttle)

        pad.pointerMove(0, 650f, 300f)
        assertTrue(pad.input.brake)
        assertFalse(pad.input.throttle)

        pad.pointerMove(0, 650f, 100f)
        assertTrue(pad.input.handbrake)
        assertFalse(pad.input.brake)

        pad.pointerMove(0, 750f, 100f)
        assertTrue(pad.input.throttle)
        assertFalse(pad.input.handbrake)
    }

    @Test
    fun `a pedal thumb that strays into the steering area never becomes the steering thumb`() {
        pad.pointerDown(0, 600f, 300f)

        pad.pointerMove(0, 300f, 300f)
        assertTrue("still on the nearest pedal", pad.input.brake)
        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.steerHeld)

        pad.pointerMove(0, 200f, 50f)
        assertTrue(pad.input.handbrake)
        assertFalse(pad.input.brake)
        assertEquals(0f, pad.input.steer, 0f)

        // And a real steering thumb can still land.
        pad.pointerDown(1, 250f, 200f)
        pad.pointerMove(1, 290f, 200f)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertTrue(pad.input.handbrake)
    }

    @Test
    fun `a pedal thumb that drifts off the edge keeps hold of the nearest pedal`() {
        pad.pointerDown(0, 850f, 300f)

        pad.pointerMove(0, 1200f, 300f)

        assertTrue(pad.input.throttle)
    }

    @Test
    fun `brake wins when both pedals are down`() {
        pad.pointerDown(0, 600f, 300f)
        pad.pointerDown(1, 850f, 300f)

        assertTrue(pad.input.brake)
        assertFalse(pad.input.throttle)
        assertTrue(pad.isPressed(Zone.GAS))

        pad.pointerUp(0)
        assertTrue("gas comes back when the brake is released", pad.input.throttle)
    }

    @Test
    fun `the handbrake can be pulled with the power on`() {
        pad.pointerDown(0, 600f, 100f)
        pad.pointerDown(1, 850f, 300f)

        assertTrue(pad.input.handbrake)
        assertTrue(pad.input.throttle)
    }

    // --- more than one finger -----------------------------------------------------------------

    @Test
    fun `steering and pedals work together and independently`() {
        assertTrue(pad.pointerDown(0, 300f, 300f))
        assertTrue(pad.pointerDown(1, 850f, 300f))
        pad.pointerMove(0, 260f, 300f)

        assertEquals(-0.5f, pad.input.steer, 0.001f)
        assertTrue(pad.input.throttle)

        pad.pointerMove(1, 650f, 300f)
        assertEquals(-0.5f, pad.input.steer, 0.001f)
        assertTrue(pad.input.brake)

        pad.pointerMove(0, 380f, 300f)
        assertEquals(1f, pad.input.steer, 0f)
        assertTrue(pad.input.brake)
    }

    @Test
    fun `lifting one thumb leaves the other alone`() {
        pad.pointerDown(0, 300f, 300f)
        pad.pointerMove(0, 340f, 300f)
        pad.pointerDown(1, 850f, 300f)

        pad.pointerUp(0)
        assertEquals(0f, pad.input.steer, 0f)
        assertTrue(pad.input.throttle)

        pad.pointerDown(0, 200f, 300f)
        pad.pointerMove(0, 240f, 300f)
        pad.pointerUp(1)
        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertFalse(pad.input.throttle)
    }

    @Test
    fun `pointer ids are what is tracked, not the order of touches`() {
        pad.pointerDown(7, 850f, 300f)
        pad.pointerDown(3, 300f, 300f)

        pad.pointerMove(3, 340f, 300f)
        pad.pointerMove(7, 650f, 300f)

        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertTrue(pad.input.brake)
    }

    @Test
    fun `three fingers can hold three things`() {
        pad.pointerDown(0, 300f, 300f)
        pad.pointerDown(1, 850f, 300f)
        pad.pointerDown(2, 600f, 100f)
        pad.pointerMove(0, 380f, 300f)

        assertEquals(1f, pad.input.steer, 0f)
        assertTrue(pad.input.throttle && pad.input.handbrake)
    }

    @Test
    fun `there is room for every finger and no more`() {
        for (id in 0 until 10) assertTrue("finger $id", pad.pointerDown(id, 850f, 300f))

        assertFalse(pad.pointerDown(10, 600f, 300f))
        assertFalse(pad.input.brake)

        pad.pointerUp(4)
        assertTrue(pad.pointerDown(10, 600f, 300f))
        assertTrue(pad.input.brake)
    }

    // --- touches that are not the driver's ----------------------------------------------------

    @Test
    fun `a touch that starts outside the region is not the driver's`() {
        assertFalse(pad.pointerDown(0, 950f, 200f))
        assertFalse(pad.pointerDown(1, 50f, 200f))
        assertFalse(pad.pointerDown(2, 300f, 450f))
        assertFalse(pad.pointerDown(3, 300f, -1f))

        pad.pointerMove(0, 800f, 200f)
        pad.pointerMove(1, 300f, 200f)

        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.input.throttle || pad.input.brake || pad.input.handbrake)
        assertFalse(pad.steerHeld)
    }

    @Test
    fun `touches on the very edge of the region count`() {
        assertTrue(pad.pointerDown(0, 100f, 0f))
        assertTrue(pad.pointerDown(1, 900f, 400f))

        assertTrue(pad.steerHeld)
        assertTrue(pad.input.throttle)
    }

    @Test
    fun `moves and lifts for touches the pad never took are ignored`() {
        pad.pointerDown(0, 300f, 300f)
        pad.pointerMove(0, 340f, 300f)

        pad.pointerMove(7, 150f, 300f)
        pad.pointerUp(7)

        assertEquals(0.5f, pad.input.steer, 0.001f)
        assertTrue(pad.steerHeld)
    }

    @Test
    fun `cancel releases everything`() {
        pad.pointerDown(0, 300f, 300f)
        pad.pointerMove(0, 380f, 300f)
        pad.pointerDown(1, 850f, 300f)
        pad.pointerDown(2, 600f, 100f)
        pad.press(1000, Zone.LEFT)

        pad.cancelAll()

        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.input.throttle || pad.input.brake || pad.input.handbrake)
        assertFalse(pad.steerHeld)
        for (zone in Zone.entries) assertFalse("$zone still held", pad.isPressed(zone))
        // The cancelled touches are forgotten: their late moves do nothing.
        pad.pointerMove(0, 200f, 300f)
        pad.pointerMove(1, 600f, 300f)
        assertEquals(0f, pad.input.steer, 0f)
        assertFalse(pad.input.brake)
    }

    // --- keys ---------------------------------------------------------------------------------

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
        pad.pointerUp(1001)
        assertFalse(pad.input.throttle)
    }

    @Test
    fun `arrow keys are full lock and cancel out when both are held`() {
        pad.press(1000, Zone.LEFT)
        assertEquals(-1f, pad.input.steer, 0f)

        pad.press(1001, Zone.RIGHT)
        assertEquals(0f, pad.input.steer, 0f)

        pad.pointerUp(1000)
        assertEquals(1f, pad.input.steer, 0f)
    }

    @Test
    fun `keys for the pedals follow the same rules as thumbs`() {
        pad.press(1000, Zone.GAS)
        pad.press(1001, Zone.BRAKE)
        pad.press(1002, Zone.HANDBRAKE)

        assertTrue(pad.input.brake && pad.input.handbrake)
        assertFalse(pad.input.throttle)

        pad.pointerUp(1001)
        assertTrue(pad.input.throttle)
    }

    @Test
    fun `holding a key twice is the same as holding it once`() {
        pad.press(1000, Zone.GAS)
        pad.press(1000, Zone.GAS)

        pad.pointerUp(1000)

        assertFalse(pad.input.throttle)
        assertFalse(pad.isPressed(Zone.GAS))
    }

    @Test
    fun `a steering key overrides the thumb while it is held`() {
        pad.pointerDown(0, 300f, 300f)
        pad.pointerMove(0, 320f, 300f)

        pad.press(1000, Zone.LEFT)
        assertEquals(-1f, pad.input.steer, 0f)

        pad.pointerUp(1000)
        assertEquals(0.25f, pad.input.steer, 0.001f)
    }

    @Test
    fun `a held key is not moved by a stray pointer event`() {
        pad.press(1000, Zone.RIGHT)

        pad.pointerMove(1000, 650f, 300f)

        assertEquals(1f, pad.input.steer, 0f)
        assertFalse(pad.input.brake)
    }
}
