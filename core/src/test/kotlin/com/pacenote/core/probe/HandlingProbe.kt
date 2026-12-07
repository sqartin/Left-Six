package com.pacenote.core.probe

import com.pacenote.core.game.Garage
import com.pacenote.core.track.Surface
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import com.pacenote.core.probe.old.CarPhysics as OldPhysics
import com.pacenote.core.probe.old.CarSpec as OldSpec
import com.pacenote.core.sim.CarPhysics as NewPhysics

interface Body {
    fun step(dt: Float, steer: Float, thr: Float, brk: Float, hb: Boolean, s: Surface)
    val drift: Float; val yaw: Float; val heading: Float; val speed: Float
}

class HandlingProbe {
    private val dt = 1f / 120f
    private val north = (PI / 2).toFloat()
    private fun deg(r: Float) = r * 180f / PI.toFloat()

    private val oldSpecs = listOf(
        OldSpec(name = "Kestrel"),
        OldSpec(name = "Stoat", mass = 1050f, yawInertia = 1350f, power = 150_000f, maxDrive = 8_200f, driveRear = 1f, catchAssist = 0.25f, lockSlow = 0.6f),
        OldSpec(name = "Ox", mass = 1500f, yawInertia = 2400f, power = 215_000f, maxDrive = 11_500f, driveRear = 0.5f, catchAssist = 0.45f, brakeG = 1.05f),
    )

    private fun make(old: Boolean, i: Int, v0: Float): Body = if (old) {
        val c = OldPhysics(oldSpecs[i]).apply { place(0f, 0f, north, v0) }
        object : Body {
            override fun step(dt: Float, steer: Float, thr: Float, brk: Float, hb: Boolean, s: Surface) = c.step(dt, steer, thr, brk, hb, s, 0f)
            override val drift get() = c.driftAngle; override val yaw get() = c.yawRate
            override val heading get() = c.heading; override val speed get() = c.speed
        }
    } else {
        val c = NewPhysics(Garage.cars[i]).apply { place(0f, 0f, north, v0) }
        object : Body {
            override fun step(dt: Float, steer: Float, thr: Float, brk: Float, hb: Boolean, s: Surface) = c.step(dt, steer, thr, brk, hb, s, 0f)
            override val drift get() = c.driftAngle; override val yaw get() = c.yawRate
            override val heading get() = c.heading; override val speed get() = c.speed
        }
    }

    class M(var peakDrift: Float = 0f, var peakYaw: Float = 0f, var lateYaw: Float = 0f, var heading: Float = 0f, var spun: Boolean = false)

    private fun run(old: Boolean, i: Int, v0: Float, surface: Surface, phases: List<Triple<Float, FloatArray, Boolean>>, measureFrom: Int = 0): M {
        val c = make(old, i, v0)
        val m = M()
        val total = phases.sumOf { (it.first / dt).toInt() }
        var n = 0
        var lateSum = 0f; var lateN = 0
        phases.forEachIndexed { pi, (secs, inp, hb) ->
            repeat((secs / dt).toInt()) {
                c.step(dt, inp[0], inp[1], inp[2], hb, surface)
                n++
                if (pi >= measureFrom) {
                    m.peakDrift = maxOf(m.peakDrift, abs(c.drift))
                    m.peakYaw = maxOf(m.peakYaw, abs(c.yaw))
                    if (abs(c.drift) > 1.2f) m.spun = true
                }
                if (n > total - 120) { lateSum += abs(c.yaw); lateN++ }
            }
        }
        m.lateYaw = lateSum / lateN; m.heading = c.heading - north
        return m
    }

    @Test fun probe() {
        val sb = StringBuilder()
        for (i in 0..2) for (surface in listOf(Surface.ASPHALT, Surface.GRAVEL, Surface.MUD, Surface.SNOW)) {
            sb.append("== ${Garage.cars[i].name} on ${surface.name}   (before -> after)\n")
            fun both(label: String, f: (Boolean) -> String) = sb.append("  %-34s %s  ->  %s\n".format(label, f(true), f(false)))
            for (steer in listOf(0.5f, 1f)) both("step-steer $steer @25, gas") { old ->
                val m = run(old, i, 25f, surface, listOf(Triple(3f, floatArrayOf(steer, 1f, 0f), false)))
                "slip %5.1f° yaw pk %5.1f/late %5.1f°/s%s".format(deg(m.peakDrift), deg(m.peakYaw), deg(m.lateYaw), if (m.spun) " SPUN" else "")
            }
            both("lift-off mid-corner @22") { old ->
                val m = run(old, i, 22f, surface, listOf(Triple(2f, floatArrayOf(0.5f, 1f, 0f), false), Triple(1.5f, floatArrayOf(0.5f, 0f, 0f), false)), 1)
                "slip %5.1f°%s".format(deg(m.peakDrift), if (m.spun) " SPUN" else "")
            }
            both("brake mid-corner @22") { old ->
                val m = run(old, i, 22f, surface, listOf(Triple(2f, floatArrayOf(0.5f, 1f, 0f), false), Triple(1f, floatArrayOf(0.5f, 0f, 1f), false)), 1)
                "slip %5.1f°%s".format(deg(m.peakDrift), if (m.spun) " SPUN" else "")
            }
            both("full lock @38, gas") { old ->
                val m = run(old, i, 38f, surface, listOf(Triple(2f, floatArrayOf(1f, 1f, 0f), false)))
                "slip %5.1f°%s".format(deg(m.peakDrift), if (m.spun) " SPUN" else "")
            }
            both("slalom full lock 0.6 s @25") { old ->
                val m = run(old, i, 25f, surface, (0 until 6).map { Triple(0.6f, floatArrayOf(if (it % 2 == 0) 1f else -1f, 1f, 0f), false) })
                "slip %5.1f°%s".format(deg(m.peakDrift), if (m.spun) " SPUN" else "")
            }
            both("handbrake 0.7 s full lock @12") { old ->
                val hb = run(old, i, 12f, surface, listOf(Triple(0.7f, floatArrayOf(1f, 0f, 0f), true), Triple(1f, floatArrayOf(1f, 1f, 0f), false)))
                val no = run(old, i, 12f, surface, listOf(Triple(0.7f, floatArrayOf(1f, 0f, 0f), false), Triple(1f, floatArrayOf(1f, 1f, 0f), false)))
                "turned %5.1f° (no hb %5.1f°)".format(-deg(hb.heading), -deg(no.heading))
            }
        }
        java.io.File("/tmp/claude-0/s/620681595775/scratchpad/probe.txt").writeText(sb.toString())
    }
}
