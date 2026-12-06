package com.pacenote.core

import com.pacenote.core.game.Readout
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadoutTest {

    @Test
    fun `the running clock shows minutes, seconds and tenths`() {
        assertEquals("0:07.4", Readout.clock(7.44f))
        assertEquals("1:02.0", Readout.clock(62.04f))
        assertEquals("0:00.0", Readout.clock(0f))
        assertEquals("12:00.5", Readout.clock(720.5f))
    }

    @Test
    fun `the running clock never shows a negative or rounded-up time`() {
        assertEquals("0:00.0", Readout.clock(-3f))
        assertEquals("0:09.9", Readout.clock(9.99f))
        assertEquals("0:59.9", Readout.clock(59.99f))
    }

    @Test
    fun `official times show hundredths`() {
        assertEquals("1:37.25", Readout.stageTime(97.25f))
        assertEquals("0:05.00", Readout.stageTime(5f))
        assertEquals("0:59.99", Readout.stageTime(59.99f))
    }

    @Test
    fun `speed is shown in whole kilometres an hour`() {
        assertEquals(0, Readout.kmh(0f))
        assertEquals(36, Readout.kmh(10f))
        assertEquals(166, Readout.kmh(46f))
    }

    @Test
    fun `distance to a note is rounded the way a co-driver would say it`() {
        assertEquals("now", Readout.distance(8f))
        assertEquals("20 m", Readout.distance(22f))
        assertEquals("95 m", Readout.distance(96f))
        assertEquals("130 m", Readout.distance(134f))
        assertEquals("1.2 km", Readout.distance(1240f))
    }
}
