package com.pacenote.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineNoteTest {

    private val dt = 1f / 60f

    private fun EngineNote.run(seconds: Float, rpm: Float, gas: Boolean, speed: Float, gear: Int): Int {
        var all = 0
        repeat((seconds / dt).toInt()) { all = all or update(dt, rpm, gas, speed, gear) }
        return all
    }

    @Test fun followsTheCarWhenDriving() {
        val n = EngineNote()
        n.run(1f, 0.5f, gas = true, speed = 20f, gear = 3)
        assertEquals(0.5f, n.rpm, 0.02f)
        assertEquals(1f, n.throttle, 0.01f)
    }

    @Test fun revsUpStandingStillWithGasAndFallsBackWhenLetGo() {
        val n = EngineNote()
        n.run(0.6f, 0.15f, gas = true, speed = 0f, gear = 1)
        assertTrue("free rev ${n.rpm}", n.rpm > 0.6f)
        n.run(1.5f, 0.15f, gas = false, speed = 0f, gear = 1)
        assertTrue("back to idle ${n.rpm}", n.rpm < 0.25f)
    }

    @Test fun anUpshiftUnderPowerCutsTheThrottleBrieflyAndSaysSo() {
        val n = EngineNote()
        n.run(0.5f, 0.95f, gas = true, speed = 17f, gear = 2)
        val events = n.update(dt, 0.6f, true, 18.5f, 3)
        assertTrue(events and EngineNote.SHIFT != 0)
        assertTrue("cut ${n.throttle}", n.throttle < 0.5f)
        n.run(0.4f, 0.6f, gas = true, speed = 19f, gear = 3)
        assertEquals(1f, n.throttle, 0.01f)
    }

    @Test fun aDownshiftIsNotAnUpshift() {
        val n = EngineNote()
        n.run(0.5f, 0.3f, gas = false, speed = 17f, gear = 3)
        assertEquals(0, n.update(dt, 0.9f, false, 16f, 2) and EngineNote.SHIFT)
    }

    @Test fun liftingOffFromHighRevsPopsAndFromLowRevsDoesNot() {
        val high = EngineNote()
        high.run(0.6f, 0.85f, gas = true, speed = 30f, gear = 4)
        assertTrue(high.run(0.4f, 0.8f, gas = false, speed = 30f, gear = 4) and EngineNote.BACKFIRE != 0)

        val low = EngineNote()
        low.run(0.6f, 0.3f, gas = true, speed = 10f, gear = 2)
        assertFalse(low.run(0.4f, 0.3f, gas = false, speed = 10f, gear = 2) and EngineNote.BACKFIRE != 0)
    }

    @Test fun aQuickBlipDoesNotPop() {
        val n = EngineNote()
        n.run(0.08f, 0.85f, gas = true, speed = 30f, gear = 4)
        assertFalse(n.run(0.4f, 0.85f, gas = false, speed = 30f, gear = 4) and EngineNote.BACKFIRE != 0)
    }

    @Test fun bouncesOffTheLimiter() {
        val n = EngineNote()
        var lowest = 1f
        var highest = 0f
        repeat(60) {
            n.update(dt, 1f, true, 60f, 5)
            if (it > 20) { lowest = minOf(lowest, n.rpm); highest = maxOf(highest, n.rpm) }
        }
        assertTrue("limiter swing $lowest..$highest", highest - lowest > 0.02f)
        assertTrue(highest <= 1f)
    }

    @Test fun resetForgetsEverything() {
        val n = EngineNote()
        n.run(0.6f, 0.9f, gas = true, speed = 30f, gear = 4)
        n.reset()
        assertEquals(0, n.update(dt, 0.2f, false, 0f, 1))
        assertEquals(0.2f, n.rpm, 0.01f)
    }

    @Test fun backfireAndShiftAreShots() {
        // The mixer has a sound for each thing the note reports.
        Shot.valueOf("BACKFIRE")
        Shot.valueOf("SHIFT")
    }
}
