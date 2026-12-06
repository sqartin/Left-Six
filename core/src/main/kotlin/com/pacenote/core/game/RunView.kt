package com.pacenote.core.game

import com.pacenote.core.track.Track

enum class Phase { COUNTDOWN, RUNNING, ENDED }

enum class Outcome { FINISHED, TIME_UP, WRECKED }

enum class Role {
    DRIVER, NAVIGATOR;

    fun other(): Role = if (this == DRIVER) NAVIGATOR else DRIVER
}

/** What the navigator can flash onto the driver's screen. */
enum class Callout { LEFT, RIGHT, CAUTION, BRAKE }

class DriverInput(var steer: Float = 0f, var throttle: Boolean = false, var brake: Boolean = false)

data class RunResult(
    val outcome: Outcome,
    /** Stage time including penalties. */
    val totalTime: Float,
    val penalty: Float,
    val impacts: Int,
    val damage: Float,
    val medal: Medal,
    /** Stage time at each checkpoint passed. */
    val splits: List<Float>,
    /** Share of the stage covered, 0..1. */
    val progress: Float,
)

/**
 * Everything a screen needs to draw a run in progress. The device doing the driving backs this
 * with the real simulation ([StageRun]); the other device backs it with a copy fed over the
 * network ([RemoteRun]). Renderers cannot tell which one they have.
 */
interface RunView {
    val stage: Stage
    val track: Track
    val phase: Phase
    val paused: Boolean
    /** Seconds until the start; zero once running. */
    val countdown: Float

    val carS: Float
    val carLat: Float
    val speed: Float
    val steer: Float
    val slip: Float
    val offroad: Boolean
    val inWater: Boolean
    val braking: Boolean
    val damage: Float

    val timeLeft: Float
    val elapsed: Float
    val penalty: Float
    val impacts: Int
    val checkpointsPassed: Int

    val callout: Callout?
    val flareLeft: Float
    /** Seconds until the navigator can fire another flare. */
    val flareCooldown: Float

    val result: RunResult?

    fun isHazardHit(id: Int): Boolean

    val gear: Int get() = gearFor(speed)

    val progress: Float
        get() = ((carS - track.startS) / (track.finishS - track.startS)).coerceIn(0f, 1f)

    companion object {
        private val GEAR_TOPS = floatArrayOf(9f, 17f, 26f, 36f)

        fun gearFor(speed: Float): Int {
            for (i in GEAR_TOPS.indices) if (speed < GEAR_TOPS[i]) return i + 1
            return GEAR_TOPS.size + 1
        }
    }
}

/** The state the driving device sends the other one, about 30 times a second. */
data class Snapshot(
    val tick: Int,
    val phase: Phase,
    val paused: Boolean,
    val countdown: Float,
    val carS: Float,
    val carLat: Float,
    val speed: Float,
    val steer: Float,
    val slip: Float,
    val offroad: Boolean,
    val inWater: Boolean,
    val braking: Boolean,
    val damage: Float,
    val timeLeft: Float,
    val elapsed: Float,
    val penalty: Float,
    val impacts: Int,
    val checkpointsPassed: Int,
    val callout: Callout?,
    val flareLeft: Float,
    val flareCooldown: Float,
)
