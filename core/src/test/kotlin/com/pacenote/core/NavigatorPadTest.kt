package com.pacenote.core

import com.pacenote.core.input.NavigatorPad
import com.pacenote.core.input.NavigatorPad.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorPadTest {

    private val pad = NavigatorPad().apply { setRegion(100f, 500f, 600f, 600f) }

    @Test
    fun `the row is five equal buttons in reading order`() {
        assertEquals(Action.LEFT, pad.actionAt(150f, 550f))
        assertEquals(Action.RIGHT, pad.actionAt(250f, 550f))
        assertEquals(Action.CAUTION, pad.actionAt(350f, 550f))
        assertEquals(Action.BRAKE, pad.actionAt(450f, 550f))
        assertEquals(Action.FLARE, pad.actionAt(550f, 550f))
    }

    @Test
    fun `every point of the row belongs to a button`() {
        var x = 100f
        while (x <= 600f) {
            assertTrue("dead glass at x=$x", pad.actionAt(x, 501f) != null)
            x += 0.5f
        }
    }

    @Test
    fun `touches outside the row are not buttons`() {
        assertNull(pad.actionAt(99f, 550f))
        assertNull(pad.actionAt(601f, 550f))
        assertNull(pad.actionAt(300f, 499f))
        assertNull(pad.actionAt(300f, 601f))
    }

    @Test
    fun `each button reports the edges it is drawn between`() {
        assertEquals(100f, pad.leftOf(Action.LEFT), 0f)
        assertEquals(200f, pad.rightOf(Action.LEFT), 0f)
        assertEquals(500f, pad.leftOf(Action.FLARE), 0f)
        assertEquals(600f, pad.rightOf(Action.FLARE), 0f)
        assertEquals(500f, pad.top, 0f)
        assertEquals(600f, pad.bottom, 0f)
    }
}
