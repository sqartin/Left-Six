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
     * Full lock is 80 pixels of slide. Most tests here steer by slide; the buttons have their own
     * section below.
     */
    private val pad = DriverPad().apply {
        steering = DriverPad.Steering.SLIDE
        setRegion(100f, 0f, 900f, 400f)
    }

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
    fun `buttons are the default way to steer`() {
        assertEquals(DriverPad.Steering.BUTTONS, DriverPad().steering)
        assertEquals(DriverPad.Sensitivity.NORMAL, DriverPad().sensitivity)
    }

    @Test
    fun `a held key is not moved by a stray pointer event`() {
        pad.press(1000, Zone.RIGHT)

        pad.pointerMove(1000, 650f, 300f)

        assertEquals(1f, pad.input.steer, 0f)
        assertFalse(pad.input.brake)
    }

    // --- steering buttons ---------------------------------------------------------------------

    /** The same pad with buttons: Left is x 100 to 300, Right 300 to 500. */
    private val buttons = DriverPad().apply { setRegion(100f, 0f, 900f, 400f) }
    private val frame = 1f / 60f

    private fun DriverPad.run(seconds: Float) = repeat(Math.round(seconds / frame)) { update(frame) }

    @Test
    fun `the steering area is a Left and a Right button`() {
        assertEquals(300f, buttons.buttonSplit, 0.01f)
        assertEquals(Zone.STEER_LEFT, buttons.zoneAt(100f, 0f))
        assertEquals(Zone.STEER_LEFT, buttons.zoneAt(299f, 399f))
        assertEquals(Zone.STEER_RIGHT, buttons.zoneAt(300f, 200f))
        assertEquals(Zone.STEER_RIGHT, buttons.zoneAt(499f, 200f))
        assertEquals(Zone.HANDBRAKE, buttons.zoneAt(500f, 0f))
        assertEquals(Zone.GAS, buttons.zoneAt(800f, 300f))

        buttons.setSplits(400f, 700f, 180f, buttons = 220f)
        assertEquals(Zone.STEER_LEFT, buttons.zoneAt(219f, 300f))
        assertEquals(Zone.STEER_RIGHT, buttons.zoneAt(220f, 300f))
    }

    @Test
    fun `holding a button winds the wheel on at the sensitivity's rate, to full lock`() {
        assertTrue(buttons.pointerDown(0, 400f, 300f))
        assertEquals("pressing alone does not jump the wheel", 0f, buttons.input.steer, 0f)
        assertTrue(buttons.isPressed(Zone.STEER_RIGHT))

        buttons.run(0.25f)
        assertEquals(2.6f * 0.25f, buttons.input.steer, 0.02f)
        buttons.run(0.25f)
        assertEquals("full lock in under half a second", 1f, buttons.input.steer, 0f)
        buttons.run(1f)
        assertEquals(1f, buttons.input.steer, 0f)
        assertEquals(1f, buttons.wheel, 0f)
    }

    @Test
    fun `letting go brings the wheel back to the centre, quicker than it wound on`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(2f)
        assertEquals(-1f, buttons.input.steer, 0f)

        buttons.pointerUp(0)
        assertEquals("the wheel does not snap back", -1f, buttons.input.steer, 0f)
        buttons.run(0.15f)
        assertEquals(-1f + 4.4f * 0.15f, buttons.input.steer, 0.02f)
        buttons.run(0.15f)
        assertEquals(0f, buttons.input.steer, 0f)
        buttons.run(1f)
        assertEquals("it stays in the centre", 0f, buttons.input.steer, 0f)
        assertTrue(buttons.sensitivity.returnPerSecond > buttons.sensitivity.windPerSecond)
    }

    @Test
    fun `both buttons held is the centre`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(0.3f)
        buttons.pointerDown(1, 400f, 300f)

        buttons.run(0.5f)

        assertEquals(0f, buttons.input.steer, 0f)
        buttons.pointerUp(0)
        buttons.run(0.3f)
        assertTrue("right on again once left is let go", buttons.input.steer > 0.4f)
    }

    @Test
    fun `a quick tap gives a small correction and comes back`() {
        // Down and up inside one frame, the shortest tap there is.
        buttons.pointerDown(0, 400f, 300f)
        buttons.pointerUp(0)

        var most = 0f
        repeat(60) {
            buttons.update(frame)
            most = maxOf(most, buttons.input.steer)
        }

        assertEquals(2.6f * DriverPad.MIN_TAP_SECONDS, most, 0.02f)
        assertTrue("small: $most", most in 0.1f..0.3f)
        assertEquals(0f, buttons.input.steer, 0f)
    }

    @Test
    fun `turning the other way unwinds at the quick rate first`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(2f)
        buttons.pointerUp(0)
        buttons.pointerDown(1, 400f, 300f)

        buttons.run(0.25f)
        // 4.4 a second unwinds the whole lock in 0.23 s, then the wheel winds right at 2.6 a second;
        // holding right from the centre would reach 0.65.
        assertEquals(0.06f, buttons.input.steer, 0.03f)
        buttons.run(0.5f)
        assertTrue(buttons.input.steer > 0.6f)
    }

    @Test
    fun `a steering thumb rolls between the buttons but never onto the pedals`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(0.5f)
        assertTrue(buttons.input.steer < -0.8f)

        buttons.pointerMove(0, 450f, 300f)
        assertTrue(buttons.isPressed(Zone.STEER_RIGHT))
        assertFalse(buttons.isPressed(Zone.STEER_LEFT))
        buttons.pointerMove(0, 800f, 300f)
        assertTrue("still steering right", buttons.isPressed(Zone.STEER_RIGHT))
        assertFalse(buttons.input.throttle || buttons.input.brake)
        buttons.run(1f)
        assertEquals(1f, buttons.input.steer, 0f)
    }

    @Test
    fun `buttons and pedals work together`() {
        buttons.pointerDown(3, 400f, 300f)
        buttons.pointerDown(5, 850f, 300f)
        buttons.run(0.3f)

        assertTrue(buttons.input.throttle)
        assertTrue(buttons.input.steer > 0.4f)
        buttons.pointerUp(5)
        buttons.run(0.3f)
        assertFalse(buttons.input.throttle)
        assertTrue(buttons.input.steer > 0.9f)
    }

    @Test
    fun `a pedal thumb that strays onto the buttons does not steer`() {
        buttons.pointerDown(0, 600f, 300f)
        buttons.pointerMove(0, 150f, 300f)
        buttons.run(0.5f)

        assertTrue(buttons.input.brake)
        assertEquals(0f, buttons.input.steer, 0f)
    }

    @Test
    fun `steering keys are still full lock at once, and give the buttons back when let go`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(0.2f)
        val wound = buttons.input.steer

        buttons.press(1000, Zone.RIGHT)
        assertEquals(1f, buttons.input.steer, 0f)
        buttons.pointerUp(1000)
        assertEquals(wound, buttons.input.steer, 0.001f)
    }

    @Test
    fun `cancel recentres the buttons at once`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(1f)

        buttons.cancelAll()

        assertEquals(0f, buttons.input.steer, 0f)
        buttons.run(0.5f)
        assertEquals(0f, buttons.input.steer, 0f)
    }

    @Test
    fun `switching the way of steering lets go of everything`() {
        buttons.pointerDown(0, 150f, 300f)
        buttons.run(1f)

        buttons.steering = DriverPad.Steering.SLIDE

        assertEquals(0f, buttons.input.steer, 0f)
        assertEquals(Zone.STEER, buttons.zoneAt(150f, 300f))
        buttons.pointerDown(0, 300f, 200f)
        buttons.pointerMove(0, 340f, 200f)
        assertEquals(0.5f, buttons.input.steer, 0.001f)
        buttons.run(1f)
        assertEquals("time does not move a slid wheel", 0.5f, buttons.input.steer, 0.001f)
    }

    // --- sensitivity --------------------------------------------------------------------------

    @Test
    fun `the five sensitivities run from gentle to quick in every way`() {
        val all = DriverPad.Sensitivity.entries
        assertEquals(5, all.size)
        assertEquals(DriverPad.Sensitivity.NORMAL, all[2])
        for (i in 1 until all.size) {
            assertTrue(all[i].windPerSecond > all[i - 1].windPerSecond)
            assertTrue(all[i].returnPerSecond > all[i - 1].returnPerSecond)
            assertTrue("a quicker slide is a shorter one", all[i].slideShare < all[i - 1].slideShare)
        }
        for (s in all) assertTrue("$s returns quicker than it winds", s.returnPerSecond > s.windPerSecond)
        assertEquals(1.2f, all.first().windPerSecond, 0f)
        assertEquals(4.6f, all.last().windPerSecond, 0f)
        assertEquals(2.6f, DriverPad.Sensitivity.NORMAL.windPerSecond, 0f)
        assertEquals(0.25f, all.first().slideShare, 0f)
        assertEquals(0.08f, all.last().slideShare, 0f)
    }

    @Test
    fun `the sensitivity sets how long the buttons take to reach full lock`() {
        val seconds = DriverPad.Sensitivity.entries.map { s ->
            val pad = DriverPad().apply { setRegion(100f, 0f, 900f, 400f); sensitivity = s }
            pad.pointerDown(0, 400f, 300f)
            var t = 0f
            while (pad.input.steer < 1f) {
                pad.update(frame)
                t += frame
            }
            t
        }
        assertEquals(1f / 1.2f, seconds.first(), 0.03f)
        assertEquals(1f / 2.6f, seconds[2], 0.03f)
        assertEquals(1f / 4.6f, seconds.last(), 0.03f)
    }
}
