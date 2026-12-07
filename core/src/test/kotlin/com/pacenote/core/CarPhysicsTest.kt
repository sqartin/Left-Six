package com.pacenote.core

import com.pacenote.core.game.Garage
import com.pacenote.core.sim.CarPhysics
import com.pacenote.core.sim.CarSpec
import com.pacenote.core.track.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class CarPhysicsTest {
    private val dt = 1f / 120f
    private val north = (PI / 2).toFloat()

    private fun car(speed: Float = 0f) = CarPhysics(CarSpec()).apply { place(0f, 0f, north, speed) }

    private fun CarPhysics.run(
        seconds: Float, steer: Float = 0f, throttle: Float = 0f, brake: Float = 0f,
        handbrake: Boolean = false, surface: Surface = Surface.ASPHALT, grade: Float = 0f,
    ) {
        repeat((seconds / dt).toInt()) { step(dt, steer, throttle, brake, handbrake, surface, grade) }
    }

    @Test fun `stays put with no input`() {
        val c = car()
        c.run(5f)
        assertEquals(0f, hypot(c.x, c.y), 0.01f)
        assertEquals(0f, c.speed, 0.01f)
        assertEquals(north, c.heading, 0.001f)
    }

    @Test fun `accelerates hard and tops out`() {
        val c = car()
        c.run(4f, throttle = 1f)
        assertTrue("0-4 s speed ${c.speed}", c.speed in 18f..32f)
        c.run(40f, throttle = 1f)
        assertTrue("top speed ${c.speed}", c.speed in 42f..52f)
        assertEquals(0f, c.x, 0.5f)
    }

    @Test fun `brakes from speed in a believable distance`() {
        val c = car(30f)
        c.run(6f, brake = 1f)
        assertTrue("stopped, moving at ${c.forwardSpeed}", abs(c.forwardSpeed) < 9f)
        val tarmac = car(30f)
        var d = 0f
        while (tarmac.forwardSpeed > 0.5f) { tarmac.step(dt, 0f, 0f, 1f, false, Surface.ASPHALT, 0f); d = tarmac.y }
        assertTrue("tarmac stop $d m", d in 32f..60f)
        val snow = car(30f)
        var ds = 0f
        while (snow.forwardSpeed > 0.5f) { snow.step(dt, 0f, 0f, 1f, false, Surface.SNOW, 0f); ds = snow.y }
        assertTrue("snow stop $ds m should be much longer than $d", ds > d * 1.7f)
    }

    @Test fun `brake from rest reverses slowly`() {
        val c = car()
        c.run(3f, brake = 1f)
        assertTrue(c.forwardSpeed < -2f && c.forwardSpeed > -9f)
        assertTrue(c.y < -3f)
    }

    @Test fun `steering right turns right`() {
        val c = car(15f)
        c.run(1.5f, steer = 0.6f, throttle = 0.4f)
        assertTrue("heading fell", c.heading < north - 0.3f)
        assertTrue("moved east", c.x > 2f)
    }

    @Test fun `cornering force is limited by the surface`() {
        fun peakLateralG(surface: Surface): Float {
            val c = car(22f)
            var peak = 0f
            repeat((3f / dt).toInt()) {
                c.step(dt, 1f, 0.5f, 0f, false, surface, 0f)
                peak = maxOf(peak, abs(c.lateralAccel) / 9.81f)
            }
            return peak
        }
        val tarmac = peakLateralG(Surface.ASPHALT)
        val gravel = peakLateralG(Surface.GRAVEL)
        val mud = peakLateralG(Surface.MUD)
        val snow = peakLateralG(Surface.SNOW)
        assertTrue("tarmac $tarmac g", tarmac in 0.8f..1.25f)
        assertTrue("gravel $gravel < tarmac $tarmac", gravel < tarmac * 0.9f)
        assertTrue("mud $mud < gravel $gravel", mud < gravel * 0.85f)
        assertTrue("snow $snow < mud $mud", snow < mud)
    }

    @Test fun `steering lock shrinks with speed`() {
        val slow = car(6f).apply { run(0.5f, steer = 1f) }
        val fast = car(40f).apply { run(0.5f, steer = 1f) }
        assertTrue(abs(fast.steerAngle) < abs(slow.steerAngle) * 0.5f)
    }

    @Test fun `handbrake swings the tail out and the car gathers itself up again`() {
        val plain = car(20f).apply { run(0.6f, steer = 0.7f, surface = Surface.GRAVEL) }
        val pulled = car(20f).apply { run(0.6f, steer = 0.7f, handbrake = true, surface = Surface.GRAVEL) }
        assertTrue("drift ${pulled.driftAngle} vs ${plain.driftAngle}", abs(pulled.driftAngle) > abs(plain.driftAngle) + 0.2f)
        assertTrue(pulled.slip > 0.5f)
        repeat(7) { pulled.run(0.5f, throttle = 0.6f, surface = Surface.GRAVEL) }
        assertTrue("recovered, drift ${pulled.driftAngle}", abs(pulled.driftAngle) < 0.12f)
        assertTrue("still rolling forwards", pulled.forwardSpeed > 5f)
    }

    @Test fun `weight goes forward under braking and outward in a turn`() {
        val c = car(30f)
        val restFront = c.frontLoad
        c.run(0.6f, brake = 1f)
        assertTrue(c.frontLoad > restFront * 1.15f)
        assertTrue("nose dips", c.pitch < -0.005f)
        val t = car(18f)
        t.run(1.2f, steer = 0.5f, throttle = 0.3f)
        assertTrue("turning right leans the body left, roll ${t.roll}", t.roll < -0.01f)
    }

    @Test fun `rolls back on a hill unless held on the brake`() {
        val free = car().apply { run(3f, grade = 0.12f) }
        assertTrue(free.forwardSpeed < -0.5f)
        val held = car().apply { run(3f, handbrake = true, grade = 0.12f) }
        assertEquals(0f, held.forwardSpeed, 0.05f)
    }

    @Test fun `a wall takes the speed into it and gives a little back`() {
        val c = car(20f)
        val into = c.bounce(0f, -1f, restitution = 0.3f, friction = 0.2f)
        assertEquals(20f, into, 0.01f)
        assertTrue(c.forwardSpeed < 0f && c.forwardSpeed > -7f)
    }

    @Test fun `never blows up`() {
        val c = car(45f)
        repeat(6000) { i ->
            c.step(dt, if (i % 90 < 45) 1f else -1f, 1f, if (i % 200 < 20) 1f else 0f, i % 300 < 60, Surface.entries[i / 1000 % 5], 0.1f)
            assertTrue(c.x.isFinite() && c.heading.isFinite() && c.speed < 70f)
        }
    }

    @Test fun `revs rise through each gear`() {
        val c = car()
        c.run(1f, throttle = 1f)
        val g1 = c.gear
        c.run(10f, throttle = 1f)
        assertTrue(c.gear > g1)
        assertTrue(c.rpm in 0f..1f)
    }

    // --- planted on a phone: what stamping on the controls does ---------------------------------

    /** Drives [phases] of (seconds, steer, throttle, brake, handbrake) and returns the largest body slide seen from phase [from] on. */
    private fun peakSlide(
        spec: CarSpec, speed: Float, surface: Surface, vararg phases: FloatArray, from: Int = 0,
    ): Float {
        val c = CarPhysics(spec).apply { place(0f, 0f, north, speed) }
        var peak = 0f
        phases.forEachIndexed { i, p ->
            repeat((p[0] / dt).toInt()) {
                c.step(dt, p[1], p[2], p[3], p[4] > 0f, surface, 0f)
                if (i >= from) peak = maxOf(peak, abs(c.driftAngle))
            }
        }
        return peak
    }

    private val roadSurfaces = listOf(Surface.ASPHALT, Surface.GRAVEL, Surface.MUD, Surface.SNOW)

    @Test fun `full steering at speed on gravel turns the car without letting the tail go`() {
        // Thumb slammed to full lock at 90 km/h with the gas held: the old car spun (83 degrees).
        val slide = peakSlide(CarSpec(), 25f, Surface.GRAVEL, floatArrayOf(3f, 1f, 1f, 0f, 0f))
        assertTrue("slid to ${Math.toDegrees(slide.toDouble())} degrees", slide < 0.3f)
        val c = car(25f).apply { run(3f, steer = 1f, throttle = 1f, surface = Surface.GRAVEL) }
        assertTrue("and it did turn", c.heading < north - 0.6f)
    }

    @Test fun `lifting off or braking mid-corner does not spin the car on any surface`() {
        for (surface in roadSurfaces) {
            val lift = peakSlide(CarSpec(), 22f, surface, floatArrayOf(2f, 0.5f, 1f, 0f, 0f), floatArrayOf(1.5f, 0.5f, 0f, 0f, 0f), from = 1)
            val brake = peakSlide(CarSpec(), 22f, surface, floatArrayOf(2f, 0.5f, 1f, 0f, 0f), floatArrayOf(1f, 0.5f, 0f, 1f, 0f), from = 1)
            assertTrue("$surface: lift-off slid to ${Math.toDegrees(lift.toDouble())} degrees", lift < 0.42f)
            assertTrue("$surface: braking slid to ${Math.toDegrees(brake.toDouble())} degrees", brake < 0.3f)
        }
    }

    @Test fun `full lock flat out is caught before it becomes a spin`() {
        for (surface in roadSurfaces) {
            val slide = peakSlide(CarSpec(), 38f, surface, floatArrayOf(2f, 1f, 1f, 0f, 0f))
            assertTrue("$surface: ${Math.toDegrees(slide.toDouble())} degrees", slide < 0.45f)
        }
    }

    @Test fun `no car in the garage spins in a full-lock slalom, though the light one slides most`() {
        val slalom = Array(6) { floatArrayOf(0.6f, if (it % 2 == 0) 1f else -1f, 1f, 0f, 0f) }
        val worst = Garage.cars.map { spec -> roadSurfaces.maxOf { peakSlide(spec, 25f, it, *slalom) } }
        for ((i, slide) in worst.withIndex()) {
            assertTrue("${Garage.cars[i].name}: ${Math.toDegrees(slide.toDouble())} degrees", slide < 0.5f)
        }
        assertEquals("the rear-driven Stoat is the lively one", worst.indices.maxBy { worst[it] }, 1)
    }

    @Test fun `loose ground still lets the car move about more than tarmac`() {
        val step = floatArrayOf(3f, 1f, 1f, 0f, 0f)
        val tarmac = peakSlide(CarSpec(), 25f, Surface.ASPHALT, step)
        val gravel = peakSlide(CarSpec(), 25f, Surface.GRAVEL, step)
        val mud = peakSlide(CarSpec(), 25f, Surface.MUD, step)
        assertTrue("tarmac $tarmac, gravel $gravel", gravel > tarmac * 1.5f)
        assertTrue("gravel $gravel, mud $mud", mud > gravel)
    }

    @Test fun `the handbrake still swings the car round a hairpin`() {
        fun turned(handbrake: Boolean, surface: Surface): Float {
            val c = car(12f)
            c.run(0.7f, steer = 1f, handbrake = handbrake, surface = surface)
            c.run(1f, steer = 1f, throttle = 1f, surface = surface)
            return Math.toDegrees((north - c.heading).toDouble()).toFloat()
        }
        val gravel = turned(true, Surface.GRAVEL)
        val gravelPlain = turned(false, Surface.GRAVEL)
        assertTrue("gravel: $gravel degrees with the handbrake, $gravelPlain without", gravel > 100f && gravel > gravelPlain + 45f)
        val tarmac = turned(true, Surface.ASPHALT)
        assertTrue("tarmac: $tarmac degrees", tarmac > 150f)
    }

    @Test fun `steering winds on more slowly at speed`() {
        val slow = car(3f).apply { step(dt * 6, 1f, 0f, 0f, false, Surface.ASPHALT, 0f) }
        val fast = car(38f).apply { step(dt * 6, 1f, 0f, 0f, false, Surface.ASPHALT, 0f) }
        assertTrue("slow ${slow.steer}, fast ${fast.steer}", fast.steer < slow.steer * 0.6f)
    }
}
