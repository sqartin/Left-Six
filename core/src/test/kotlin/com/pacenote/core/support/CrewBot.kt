package com.pacenote.core.support

import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.StageRun
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A stand-in crew for tests. It drives with the same on/off inputs a player has.
 *
 * With unlimited [sight] it behaves like a driver with a good navigator: it knows every turn,
 * hazard and fork well before it arrives. Limit [sight] to the stage visibility and it becomes a
 * driver on their own, who learns about each of those only when the headlights reach it.
 */
class CrewBot(private val run: StageRun, private val sight: Float = Float.MAX_VALUE) {

    private val track = run.track
    private val tuning = run.stage.tuning
    private val input = DriverInput()

    fun drive(): DriverInput {
        val s = run.carS
        val lat = run.carLat
        val speed = run.speed
        // A lone driver cannot read the faint far end of the visible road, and needs a moment to
        // act on what they do make out.
        val range = if (sight == Float.MAX_VALUE) PLANNING_RANGE else max(8f, sight * LEGIBLE_SHARE - speed * REACTION_SECONDS)

        val limit = speedLimit(s, min(range, PLANNING_RANGE))
        input.brake = speed > limit
        input.throttle = !input.brake && speed < limit - 0.5f

        val targetLat = targetLat(s, lat, range)
        val grip = if (run.offroad) tuning.offroadGrip else if (run.inWater) tuning.waterGrip else 1f
        val authority = tuning.steerLatSpeed * min(1f, speed / tuning.steerRefSpeed) * grip
        val push = track.curvatureAt(s) * speed * speed * tuning.centrifugal
        val wanted = ((targetLat - lat) * STEER_GAIN).coerceIn(-authority, authority) + push
        val demand = if (authority > 0.01f) wanted / authority else 0f
        input.steer = when {
            demand > STEER_DEADBAND -> 1f
            demand < -STEER_DEADBAND -> -1f
            else -> 0f
        }
        return input
    }

    /** The fastest the car may be going now and still make everything it knows is coming. */
    private fun speedLimit(s: Float, range: Float): Float {
        var limit = tuning.maxSpeed
        var d = 0f
        while (d <= range) {
            val curvature = abs(track.curvatureAt(s + d))
            if (curvature > 1e-4f) {
                val corner = sqrt(tuning.steerLatSpeed * CORNER_MARGIN / (curvature * tuning.centrifugal))
                limit = min(limit, sqrt(corner * corner + 2f * tuning.brakeDecel * BRAKE_MARGIN * d))
            }
            d += 3f
        }
        // Never outrun what can be seen: be able to stop within the visible road.
        return min(limit, sqrt(2f * tuning.brakeDecel * BRAKE_MARGIN * range) + 6f)
    }

    private fun targetLat(s: Float, lat: Float, range: Float): Float {
        val reach = min(range, DODGE_RANGE)
        val inner = Track.MEDIAN_HALF_WIDTH + tuning.carHalfWidth

        for (fork in track.forks) {
            if (fork.end < s || fork.start > s + reach) continue
            val lane = (inner + track.halfWidthAt(fork.start + 30f) - tuning.carHalfWidth) / 2f
            val blockS = track.hazards.first { it.type == HazardType.ROADBLOCK && it.s > fork.start && it.s < fork.end }.s
            // Knowing the open branch takes either a navigator or seeing the roadblock itself.
            val knowsOpenSide = sight == Float.MAX_VALUE || blockS <= s + range
            val side = if (knowsOpenSide) fork.open.sign else if (lat >= 0f) 1 else -1
            return side * lane
        }

        // Deal with the next obstacle, and whatever stands with it, one group at a time.
        var groupStart = -1f
        for (h in track.hazards) {
            if (h.startS > s + reach) break
            if (h.type.solid && h.endS >= s - tuning.carHalfLength && !run.isHazardHit(h.id)) {
                groupStart = h.startS
                break
            }
        }
        if (groupStart < 0f) return 0f

        val halfWidth = track.halfWidthAt(s) - tuning.carHalfWidth
        var best = 0f
        var bestCost = Float.MAX_VALUE
        var candidate = -halfWidth
        while (candidate <= halfWidth) {
            var clear = true
            for (h in track.hazards) {
                if (h.startS > groupStart + GROUP_LENGTH) break
                if (!h.type.solid || h.startS < groupStart || run.isHazardHit(h.id)) continue
                if (abs(candidate - h.lat) < h.halfWidth + tuning.carHalfWidth + DODGE_MARGIN) clear = false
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
        private const val PLANNING_RANGE = 160f
        private const val DODGE_RANGE = 70f
        private const val DODGE_MARGIN = 0.5f
        private const val GROUP_LENGTH = 12f
        private const val CORNER_MARGIN = 0.8f
        private const val BRAKE_MARGIN = 0.8f
        private const val STEER_GAIN = 8f
        private const val STEER_DEADBAND = 0.25f
        private const val LEGIBLE_SHARE = 0.65f
        private const val REACTION_SECONDS = 0.6f

        /** Drives a whole stage and returns how it went. */
        fun attempt(run: StageRun, sight: Float = Float.MAX_VALUE): RunResult {
            val bot = CrewBot(run, sight)
            var ticks = (600f / StageRun.TICK).toInt()
            while (run.phase != Phase.ENDED && ticks-- > 0) {
                run.step(bot.drive())
                run.events.clear()
            }
            return checkNotNull(run.result) { "stage did not end within ten minutes" }
        }
    }
}
