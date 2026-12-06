package com.pacenote.render

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStateTest {
    @Test
    fun captureCopiesTheRunAndCopyFromCopiesTheCapture() {
        val run = StageRun(Stages.all[2], 1L, Conditions(TimeOfDay.DUSK, Weather.RAIN))
        run.startNow()
        val input = DriverInput(steer = 0.6f, throttle = true)
        repeat(400) { run.step(input); run.events.clear() }
        val a = FrameState()
        a.capture(run)
        assertEquals(run.carX, a.carX, 0f); assertEquals(run.carY, a.carY, 0f); assertEquals(run.carZ, a.carZ, 0f)
        assertEquals(run.heading, a.heading, 0f); assertEquals(run.carS, a.carS, 0f); assertEquals(run.carLat, a.carLat, 0f)
        assertEquals(run.speed, a.speed, 0f); assertEquals(run.steer, a.steer, 0f); assertEquals(run.slip, a.slip, 0f)
        assertEquals(run.roll, a.roll, 0f); assertEquals(run.pitch, a.pitch, 0f); assertEquals(run.heave, a.heave, 0f)
        assertEquals(run.driftAngle, a.driftAngle, 0f); assertEquals(run.steerAngle, a.steerAngle, 0f)
        assertEquals(run.wheelspin, a.wheelspin, 0f)
        assertEquals(run.surface, a.surface); assertEquals(run.weather, a.weather); assertEquals(TimeOfDay.DUSK, a.time)
        assertEquals(run.sight, a.sight, 0f); assertEquals(run.phase, a.phase)
        assertTrue("speed ${a.speed} steerAngle ${a.steerAngle}", a.speed > 3f && kotlin.math.abs(a.steerAngle) > 0.02f)
        val travel = FloatArray(4); run.wheelTravel(travel)
        assertArrayEquals(travel, a.wheelTravel, 0f)
        assertEquals(run.track.hazards.size, a.hazardCount)

        val b = FrameState()
        b.copyFrom(a)
        assertEquals(a.carX, b.carX, 0f); assertEquals(a.heading, b.heading, 0f); assertEquals(a.steerAngle, b.steerAngle, 0f)
        assertEquals(a.surface, b.surface); assertEquals(a.weather, b.weather); assertEquals(a.time, b.time); assertEquals(a.sight, b.sight, 0f)
        assertArrayEquals(a.wheelTravel, b.wheelTravel, 0f)
        assertEquals(a.hazardCount, b.hazardCount)
        assertEquals(a.animalId, b.animalId); assertEquals(a.phase, b.phase); assertEquals(a.doorOpen, b.doorOpen)
    }

    @Test
    fun hitHazardsAreCarriedById() {
        val run = StageRun(Stages.all[2], 1L)
        run.startNow()
        val rock = run.track.hazards.first { it.type.solid }
        run.placeAt(rock.s - 8f, rock.lat, 12f)
        val input = DriverInput(throttle = true)
        var n = 0
        while (!run.isHazardHit(rock.id) && n++ < 600) { run.step(input); run.events.clear() }
        assertTrue(run.isHazardHit(rock.id))
        val f = FrameState()
        f.capture(run)
        for (h in run.track.hazards) assertEquals(run.isHazardHit(h.id), f.isHazardHit(h.id))
        val g = FrameState()
        g.copyFrom(f)
        assertTrue(g.isHazardHit(rock.id))
        assertTrue(!g.isHazardHit(9999))
    }
}
