package com.pacenote.core

import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.RallySim
import com.pacenote.core.sim.VehicleTuning
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RallySimTest {

    private val dt = 1f / 120f
    private val tuning = VehicleTuning()

    private fun straight(length: Float = 2000f, build: TrackBuilder.() -> Unit = {}): Track =
        TrackBuilder("test", 4.5f).apply(build).straight(length).finish().build(seed = 1)

    private fun RallySim.run(seconds: Float, steer: Float = 0f, throttle: Boolean = false, brake: Boolean = false) {
        repeat((seconds / dt).toInt()) { step(dt, steer, throttle, brake) }
    }

    /** Drives until the car reaches [targetS], holding the given controls. */
    private fun RallySim.runTo(targetS: Float, steer: Float = 0f, throttle: Boolean = true) {
        var guard = 0
        while (s < targetS && guard++ < 120 * 120) step(dt, steer, throttle, false)
    }

    @Test
    fun `full throttle accelerates towards top speed without exceeding it`() {
        val sim = RallySim(straight(), tuning)

        sim.run(2f, throttle = true)
        val early = sim.speed
        sim.run(20f, throttle = true)

        assertTrue("should be moving after two seconds, was $early", early > 12f)
        assertTrue(sim.speed > tuning.maxSpeed * 0.95f)
        assertTrue(sim.speed <= tuning.maxSpeed)
    }

    @Test
    fun `braking brings the car to rest and never rolls it backwards`() {
        val sim = RallySim(straight(), tuning)
        sim.run(6f, throttle = true)
        val from = sim.s
        val speed = sim.speed

        sim.run(6f, brake = true)

        assertEquals(0f, sim.speed, 0f)
        val expected = speed * speed / (2f * tuning.brakeDecel)
        assertEquals(expected, sim.s - from, expected * 0.15f)
    }

    @Test
    fun `lifting off coasts down gently`() {
        val sim = RallySim(straight(), tuning)
        sim.run(6f, throttle = true)
        val speed = sim.speed

        sim.run(1f)

        assertTrue(sim.speed < speed)
        assertTrue(sim.speed > speed - 6f)
    }

    @Test
    fun `steering right moves the car to the right`() {
        val sim = RallySim(straight(), tuning)
        sim.run(3f, throttle = true)

        sim.run(0.3f, steer = 1f, throttle = true)

        assertTrue(sim.lat > 1f)
    }

    @Test
    fun `steering does nothing at a standstill`() {
        val sim = RallySim(straight(), tuning)

        sim.run(1f, steer = 1f)

        assertEquals(0f, sim.lat, 0.001f)
    }

    @Test
    fun `steering ramps in rather than snapping to full lock`() {
        val sim = RallySim(straight(), tuning)
        sim.run(3f, throttle = true)

        sim.step(dt, 1f, true, false)

        assertTrue(sim.steer > 0f && sim.steer < 0.5f)
    }

    @Test
    fun `a turn throws the car to the outside when the driver does nothing`() {
        val track = TrackBuilder("t", 4.5f).straight(250f).right(60f, 90f).straight(300f).finish().build(1)
        val sim = RallySim(track, tuning)

        sim.runTo(250f + 40f)

        assertTrue("right turn should push the car left, lat=${sim.lat}", sim.lat < -1f)
    }

    @Test
    fun `a hairpin can be held at a crawl but not at speed`() {
        val track = TrackBuilder("t", 4.5f).straight(300f).right(13f, 180f).straight(300f).finish().build(1)
        val arcEnd = 300f + 13f * Math.PI.toFloat()

        val slow = RallySim(track, tuning)
        while (slow.s < arcEnd) {
            // Hold about 40 km/h and steer to stay near the centreline.
            slow.step(dt, steer = if (slow.lat < 0f) 1f else -1f, throttle = slow.speed < 11f, brake = false)
        }

        val fast = RallySim(track, tuning)
        var leftRoad = false
        while (fast.s < arcEnd) {
            fast.step(dt, steer = 1f.takeIf { fast.s > 290f } ?: 0f, throttle = true, brake = false)
            if (fast.offroad) leftRoad = true
        }

        assertTrue("slow car should stay on the road, lat=${slow.lat}", abs(slow.lat) < 4.5f)
        assertTrue("flat-out car should slide off the outside", leftRoad)
    }

    @Test
    fun `the inside line through a turn is shorter`() {
        val track = TrackBuilder("t", 6f).straight(100f).right(40f, 90f).straight(300f).finish().build(1)
        fun progressAt(lat: Float): Float {
            val sim = RallySim(track, tuning.copy(centrifugal = 0f))
            sim.placeAt(110f, lat, 15f)
            sim.run(1f, throttle = false)
            return sim.s
        }

        assertTrue(progressAt(3f) > progressAt(-3f) + 1f)
    }

    @Test
    fun `sliding is reported when a turn asks for more grip than there is`() {
        val track = TrackBuilder("t", 4.5f).straight(300f).right(20f, 120f).straight(300f).finish().build(1)
        val sim = RallySim(track, tuning)

        sim.runTo(280f)
        assertEquals(0f, sim.slip, 0.01f)
        sim.runTo(297f)

        assertTrue(sim.slip > 0.5f)
    }

    @Test
    fun `hitting a rock costs speed and damage exactly once`() {
        val sim = RallySim(straight { rock(ahead = 300f, lat = 0f, mirror = false) }, tuning)

        sim.runTo(295f)
        val before = sim.speed
        sim.runTo(320f)

        val impacts = sim.events.filter { it.type == EventType.IMPACT }
        assertEquals(1, impacts.size)
        assertEquals(0, impacts.single().arg)
        assertTrue(sim.damage > 10f)
        assertTrue(sim.isHit(0))
        assertTrue("speed should have dropped hard", sim.speed < before * 0.8f)
    }

    @Test
    fun `a rock is missed with a car width of clearance`() {
        val sim = RallySim(straight { rock(ahead = 300f, lat = 2.5f, mirror = false) }, tuning)

        sim.runTo(320f)

        assertTrue(sim.events.isEmpty())
        assertEquals(0f, sim.damage, 0f)
    }

    @Test
    fun `slow impacts do less damage than fast ones`() {
        fun damageAt(speed: Float): Float {
            val sim = RallySim(straight { rock(ahead = 300f, lat = 0f, mirror = false) }, tuning)
            sim.placeAt(290f, 0f, speed)
            sim.run(2f, throttle = false)
            return sim.damage
        }

        assertTrue(damageAt(10f) < damageAt(40f) * 0.6f)
        assertTrue(damageAt(10f) > 0f)
    }

    @Test
    fun `a log blocks its side of the road and leaves the other open`() {
        val track = straight { log(ahead = 300f, keep = Side.RIGHT, mirror = false) }

        val blocked = RallySim(track, tuning).apply { placeAt(280f, -2f, 20f); run(2f) }
        val open = RallySim(track, tuning).apply { placeAt(280f, 3.2f, 20f); run(2f) }

        assertEquals(1, blocked.events.count { it.type == EventType.IMPACT })
        assertTrue(open.events.isEmpty())
    }

    @Test
    fun `a gate lets the car through its opening only`() {
        val track = straight { gate(ahead = 300f, keep = Side.CENTER, mirror = false) }

        val through = RallySim(track, tuning).apply { placeAt(280f, 0f, 20f); run(2f) }
        val clipped = RallySim(track, tuning).apply { placeAt(280f, 3.5f, 20f); run(2f) }

        assertTrue(through.events.isEmpty())
        assertEquals(1, clipped.events.count { it.type == EventType.IMPACT })
    }

    @Test
    fun `water slows the car and dulls the steering without damage`() {
        val track = straight { water(ahead = 300f, length = 40f) }
        val wet = RallySim(track, tuning).apply { placeAt(302f, 0f, 30f) }
        val dry = RallySim(track, tuning).apply { placeAt(402f, 0f, 30f) }

        wet.run(0.5f, steer = 1f, throttle = true)
        dry.run(0.5f, steer = 1f, throttle = true)

        assertTrue(wet.speed < dry.speed - 2f)
        assertTrue(wet.lat < dry.lat * 0.75f)
        assertEquals(0f, wet.damage, 0f)
        assertTrue(wet.events.isEmpty())
    }

    @Test
    fun `rough ground beside the road holds the car to a crawl`() {
        val sim = RallySim(straight(), tuning)
        sim.placeAt(100f, 6f, 0f)

        sim.run(8f, throttle = true)

        assertTrue(sim.offroad)
        assertTrue("off-road speed was ${sim.speed}", sim.speed < tuning.maxSpeed * 0.35f)
    }

    @Test
    fun `running wide into the bank is an impact and the car stays in bounds`() {
        val sim = RallySim(straight(), tuning)
        sim.run(4f, throttle = true)

        sim.run(2f, steer = 1f, throttle = true)

        val limit = 4.5f + Track.SHOULDER
        assertTrue(sim.lat <= limit)
        val impacts = sim.events.filter { it.type == EventType.IMPACT }
        assertTrue(impacts.isNotEmpty())
        assertEquals(RallySim.HIT_BANK, impacts.first().arg)
        assertTrue(sim.damage > 0f)
    }

    @Test
    fun `leaning on the bank at walking pace is a scrape, not another crash`() {
        val sim = RallySim(straight(), tuning)
        sim.placeAt(100f, 7.4f, 5f)

        sim.run(1.5f, steer = 1f, throttle = false)

        assertTrue(sim.events.none { it.type == EventType.IMPACT })
        assertEquals(0f, sim.damage, 0f)
    }

    @Test
    fun `entering a fork astride the median is an impact and shoves the car into a lane`() {
        val track = straight { fork(ahead = 300f, length = 90f) }
        val sim = RallySim(track, tuning)
        sim.placeAt(290f, 0.2f, 25f)

        sim.run(1f, throttle = true)

        val impact = sim.events.single { it.type == EventType.IMPACT }
        assertEquals(RallySim.HIT_MEDIAN, impact.arg)
        assertTrue(sim.lat >= Track.MEDIAN_HALF_WIDTH + tuning.carHalfWidth)
    }

    @Test
    fun `the median keeps the car in the branch it chose`() {
        val track = straight { fork(ahead = 300f, length = 90f) }
        val sim = RallySim(track, tuning)
        sim.placeAt(305f, 3f, 20f)

        // Steer hard left for a second and a half, all of it inside the fork.
        sim.run(1.5f, steer = -1f, throttle = true)

        assertTrue(sim.s < 390f)
        assertTrue("car crossed the median, lat=${sim.lat}", sim.lat >= Track.MEDIAN_HALF_WIDTH + tuning.carHalfWidth - 0.01f)
        assertTrue(sim.events.none { it.type == EventType.IMPACT })
        assertTrue(sim.events.any { it.type == EventType.SCRAPE })
    }

    @Test
    fun `the blocked branch of a fork ends in a roadblock`() {
        val track = straight { fork(ahead = 300f, length = 90f) }
        val fork = track.forks.single()
        val block = track.hazards.single { it.type == HazardType.ROADBLOCK }

        val wrong = RallySim(track, tuning).apply { placeAt(290f, -fork.open.sign * 3.5f, 25f) }
        val right = RallySim(track, tuning).apply { placeAt(290f, fork.open.sign * 3.5f, 25f) }
        wrong.runTo(400f)
        right.runTo(400f)

        assertEquals(block.id, wrong.events.single { it.type == EventType.IMPACT }.arg)
        assertTrue(right.events.none { it.type == EventType.IMPACT })
        assertFalse(right.isHit(block.id))
    }
}
