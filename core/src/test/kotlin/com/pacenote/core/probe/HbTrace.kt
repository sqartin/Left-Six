package com.pacenote.core.probe

import com.pacenote.core.game.Garage
import com.pacenote.core.sim.CarPhysics
import com.pacenote.core.track.Surface
import org.junit.Test
import kotlin.math.PI

class HbTrace {
    @Test fun trace() {
        val sb = StringBuilder()
        for (spec in Garage.cars) for (v0 in listOf(9f, 12f)) {
            val c = CarPhysics(spec).apply { place(0f, 0f, (PI / 2).toFloat(), v0) }
            sb.append("${spec.name} v0=$v0\n")
            for (i in 0 until 204) {
                val hb = i < 84
                c.step(1f / 120f, 1f, if (hb) 0f else 1f, 0f, hb, Surface.GRAVEL, 0f)
                if (i % 12 == 11) sb.append("  t=%.2f rot=%6.1f yaw=%6.1f drift=%6.1f v=%5.1f steerAng=%5.2f\n".format((i + 1) / 120f, -(c.heading - PI / 2) * 180 / PI, -c.yawRate * 180 / PI, c.driftAngle * 180 / PI, c.speed, c.steerAngle))
            }
        }
        java.io.File("/tmp/claude-0/s/620681595775/scratchpad/hbtrace.txt").writeText(sb.toString())
    }
}
