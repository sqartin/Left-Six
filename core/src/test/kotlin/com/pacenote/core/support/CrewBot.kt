package com.pacenote.core.support

import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.StageRun
import com.pacenote.core.nav.AiNavigator
import com.pacenote.core.nav.Personality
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
 * A stand-in crew for tests. It drives with the same inputs a player has: steering, and gas and
 * brake that are either on or off.
 *
 * With unlimited [sight] it behaves like a driver with a good navigator: it knows every turn,
 * hazard and fork well before it arrives. Limit [sight] to what the driver can see and it becomes
 * a driver on their own, who learns about each of those only when it comes into view.
 */
class CrewBot(private val run: StageRun, private val sight: Float = Float.MAX_VALUE) {

    private val track = run.track
    private val car = run.car
    private val input = DriverInput()

    fun drive(): DriverInput {
        val s = run.carS
        val lat = run.carLat
        val speed = run.speed
        val range = if (sight == Float.MAX_VALUE) PLANNING_RANGE else max(8f, sight * LEGIBLE_SHARE - speed * REACTION_SECONDS)

        val limit = speedLimit(s, min(range, PLANNING_RANGE))
        input.brake = run.forwardSpeed > limit
        input.throttle = !input.brake && run.forwardSpeed < limit - 0.5f
        // Pointing the wrong way after a hit: back out rather than push on into the bank.
        input.handbrake = false

        val ahead = LOOK_BASE + speed * LOOK_PER_SPEED
        val target = targetLat(s, lat, range)
        // Blend across towards the wanted line rather than cutting straight to it.
        val aimLat = lat + (target - lat).coerceIn(-MAX_SHIFT, MAX_SHIFT)
        val tx = track.worldX(s + ahead, aimLat)
        val ty = track.worldY(s + ahead, aimLat)
        var off = run.heading - atan2(ty - run.carY, tx - run.carX)
        while (off > PI) off -= (2 * PI).toFloat()
        while (off < -PI) off += (2 * PI).toFloat()
        input.steer = (off * STEER_GAIN).coerceIn(-1f, 1f)
        if (run.forwardSpeed < -0.5f) input.steer = -input.steer
        return input
    }

    /** The fastest the car may be going now and still make everything it knows is coming. */
    private fun speedLimit(s: Float, range: Float): Float {
        var limit = 60f
        var d = 0f
        while (d <= range) {
            val at = s + d
            val grip = gripAt(at)
            val decel = grip * CarPhysics.G * BRAKE_MARGIN
            val curvature = abs(track.curvatureAt(at))
            if (curvature > 1e-4f) {
                val corner = sqrt(grip * CarPhysics.G / curvature) * CORNER_MARGIN
                limit = min(limit, sqrt(corner * corner + 2f * decel * d))
            }
            // Go carefully where there is a drop.
            if (track.edgeAt(at, Side.LEFT) == Edge.CLIFF || track.edgeAt(at, Side.RIGHT) == Edge.CLIFF) {
                limit = min(limit, sqrt(CLIFF_SPEED * CLIFF_SPEED + 2f * decel * d))
            }
            d += 3f
        }
        for (h in track.hazards) {
            if (h.startS > s + range) break
            if (!h.type.solid || h.endS < s || run.isHazardHit(h.id) || h.type == HazardType.ROCK) continue
            val decel = gripAt(h.s) * CarPhysics.G * BRAKE_MARGIN
            limit = min(limit, sqrt(SQUEEZE_SPEED * SQUEEZE_SPEED + 2f * decel * max(0f, h.startS - s - 15f)))
        }
        if (run.animalId >= 0 && !run.animalHit) {
            val a = track.animals[run.animalId]
            if (abs(run.animalLat) < track.halfWidthAt(a.s) + 1f) {
                limit = min(limit, sqrt(36f + 2f * 5f * max(0f, a.s - s - 12f)))
            }
        }
        // Never outrun what can be seen: be able to stop within the visible road.
        return min(limit, sqrt(2f * 6f * range) + 6f)
    }

    private fun gripAt(s: Float): Float =
        com.pacenote.core.game.Conditions.surface(track.surfaceAt(s), run.weather).grip

    private fun targetLat(s: Float, lat: Float, range: Float): Float {
        val reach = min(range, DODGE_RANGE)
        val inner = Track.MEDIAN_HALF_WIDTH + car.halfWidth

        for (fork in track.forks) {
            if (fork.end < s || fork.start > s + reach) continue
            val lane = (inner + track.halfWidthAt(fork.start + 30f) - car.halfWidth) / 2f
            val blockS = track.hazards.first { it.type == HazardType.ROADBLOCK && it.s > fork.start && it.s < fork.end }.s
            // Knowing the open branch takes either a navigator or seeing the roadblock itself.
            val knowsOpenSide = sight == Float.MAX_VALUE || blockS <= s + range
            val side = if (knowsOpenSide) fork.open.sign else if (lat >= 0f) 1 else -1
            return side * lane
        }

        var groupStart = -1f
        for (h in track.hazards) {
            if (h.startS > s + reach) break
            if (h.type.solid && h.endS >= s - car.halfLength && !run.isHazardHit(h.id)) {
                groupStart = h.startS
                break
            }
        }
        if (groupStart < 0f) return 0f

        val halfWidth = track.halfWidthAt(groupStart) - car.halfWidth
        var best = 0f
        var bestCost = Float.MAX_VALUE
        var candidate = -halfWidth
        while (candidate <= halfWidth) {
            var clear = true
            for (h in track.hazards) {
                if (h.startS > groupStart + GROUP_LENGTH) break
                if (!h.type.solid || h.startS < groupStart || run.isHazardHit(h.id)) continue
                if (abs(candidate - h.lat) < h.halfWidth + car.halfWidth + DODGE_MARGIN) clear = false
            }
            if (clear) {
                val cost = abs(candidate - lat) + abs(candidate) * 0.3f
                if (cost < bestCost) {
                    bestCost = cost
                    best = candidate
                }
            }
            candidate += 0.25f
        }
        return best
    }

    companion object {
        private const val PLANNING_RANGE = 180f
        private const val DODGE_RANGE = 80f
        private const val DODGE_MARGIN = 0.6f
        private const val GROUP_LENGTH = 12f
        private const val CORNER_MARGIN = 0.78f
        private const val BRAKE_MARGIN = 0.55f
        private const val CLIFF_SPEED = 24f
        private const val SQUEEZE_SPEED = 16f
        private const val STEER_GAIN = 2.6f
        private const val LOOK_BASE = 6f
        private const val LOOK_PER_SPEED = 0.45f
        private const val MAX_SHIFT = 3.5f
        private const val LEGIBLE_SHARE = 0.65f
        private const val REACTION_SECONDS = 0.6f

        /** Drives a whole stage, with a tireless navigator doing the cabin jobs, and returns how it went. */
        fun attempt(run: StageRun, sight: Float = Float.MAX_VALUE, navigator: Boolean = true): RunResult {
            val bot = CrewBot(run, sight)
            val nav = if (navigator) AiNavigator(Personality.UNIT7) else null
            var ticks = (600f / StageRun.TICK).toInt()
            while (run.phase != Phase.ENDED && ticks-- > 0) {
                run.step(bot.drive())
                nav?.update(run, StageRun.TICK)
                run.events.clear()
            }
            return checkNotNull(run.result) { "stage did not end within ten minutes" }
        }
    }
}
