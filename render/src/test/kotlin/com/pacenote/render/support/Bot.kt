package com.pacenote.render.support

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.StageRun
import com.pacenote.core.sim.CarPhysics
import com.pacenote.core.track.Edge
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A scripted driver for posing shots: the all-knowing half of core's test CrewBot (it is not on
 * this module's classpath). Steers at a point down the road, dodges hazards, takes the open
 * branch of forks, and brakes for corners.
 */
class Bot(private val run: StageRun) {
    private val track = run.track
    private val car = run.car
    private val input = DriverInput()

    fun drive(): DriverInput {
        val s = run.carS
        val lat = run.carLat
        val speed = run.speed
        val limit = speedLimit(s, 180f)
        input.brake = run.forwardSpeed > limit
        input.throttle = !input.brake && run.forwardSpeed < limit - 0.5f
        input.handbrake = false
        val ahead = 6f + speed * 0.45f
        val target = targetLat(s, lat)
        val aimLat = lat + (target - lat).coerceIn(-3.5f, 3.5f)
        val tx = track.worldX(s + ahead, aimLat)
        val ty = track.worldY(s + ahead, aimLat)
        var off = run.heading - atan2(ty - run.carY, tx - run.carX)
        while (off > PI) off -= (2 * PI).toFloat()
        while (off < -PI) off += (2 * PI).toFloat()
        input.steer = (off * 2.6f).coerceIn(-1f, 1f)
        if (run.forwardSpeed < -0.5f) input.steer = -input.steer
        return input
    }

    private fun speedLimit(s: Float, range: Float): Float {
        var limit = 60f
        var d = 0f
        while (d <= range) {
            val at = s + d
            val grip = Conditions.surface(track.surfaceAt(at), run.weather).grip
            val decel = grip * CarPhysics.G * 0.55f
            val curvature = abs(track.curvatureAt(at))
            if (curvature > 1e-4f) {
                val corner = sqrt(grip * CarPhysics.G / curvature) * 0.78f
                limit = min(limit, sqrt(corner * corner + 2f * decel * d))
            }
            if (track.edgeAt(at, Side.LEFT) == Edge.CLIFF || track.edgeAt(at, Side.RIGHT) == Edge.CLIFF) {
                limit = min(limit, sqrt(24f * 24f + 2f * decel * d))
            }
            d += 3f
        }
        for (h in track.hazards) {
            if (h.startS > s + range) break
            if (!h.type.solid || h.endS < s || run.isHazardHit(h.id) || h.type == HazardType.ROCK) continue
            val decel = Conditions.surface(track.surfaceAt(h.s), run.weather).grip * CarPhysics.G * 0.55f
            limit = min(limit, sqrt(16f * 16f + 2f * decel * max(0f, h.startS - s - 15f)))
        }
        if (run.animalId >= 0 && !run.animalHit) {
            val a = track.animals[run.animalId]
            if (abs(run.animalLat) < track.halfWidthAt(a.s) + 1f) limit = min(limit, sqrt(36f + 2f * 5f * max(0f, a.s - s - 12f)))
        }
        return limit
    }

    private fun targetLat(s: Float, lat: Float): Float {
        val inner = Track.MEDIAN_HALF_WIDTH + car.halfWidth
        for (fork in track.forks) {
            if (fork.end < s || fork.start > s + 80f) continue
            val lane = (inner + track.halfWidthAt(fork.start + 30f) - car.halfWidth) / 2f
            return fork.open.sign * lane
        }
        var groupStart = -1f
        for (h in track.hazards) {
            if (h.startS > s + 80f) break
            if (h.type.solid && h.endS >= s - car.halfLength && !run.isHazardHit(h.id)) { groupStart = h.startS; break }
        }
        if (groupStart < 0f) return 0f
        val halfWidth = track.halfWidthAt(groupStart) - car.halfWidth
        var best = 0f
        var bestCost = Float.MAX_VALUE
        var candidate = -halfWidth
        while (candidate <= halfWidth) {
            var clear = true
            for (h in track.hazards) {
                if (h.startS > groupStart + 12f) break
                if (!h.type.solid || h.startS < groupStart || run.isHazardHit(h.id)) continue
                if (abs(candidate - h.lat) < h.halfWidth + car.halfWidth + 0.6f) clear = false
            }
            if (clear) {
                val cost = abs(candidate - lat) + abs(candidate) * 0.3f
                if (cost < bestCost) { bestCost = cost; best = candidate }
            }
            candidate += 0.25f
        }
        return best
    }
}
