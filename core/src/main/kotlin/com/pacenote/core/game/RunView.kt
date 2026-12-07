package com.pacenote.core.game

import com.pacenote.core.sim.CarPhysics
import com.pacenote.core.sim.CarSpec
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track

enum class Phase { COUNTDOWN, RUNNING, ENDED }

enum class Outcome { FINISHED, TIME_UP, WRECKED }

enum class Role {
    DRIVER, NAVIGATOR;

    fun other(): Role = if (this == DRIVER) NAVIGATOR else DRIVER
}

/** What the navigator can flash onto the driver's screen. */
enum class Callout { LEFT, RIGHT, CAUTION, BRAKE }

/**
 * Things the navigator can do in the cabin. None of them steer the car. TABLET, CLUTTER and HORN
 * are taps; WIPERS and DOOR are really held ([Hold]) and asked for here they are a short hold.
 */
enum class CabinAction { WIPERS, DOOR, TABLET, CLUTTER, HORN }

/** What the navigator can keep a hand on. They have two hands, and the tablet needs one of them. */
enum class Hold { TABLET, WIPERS, DOOR }

class DriverInput(
    var steer: Float = 0f, var throttle: Boolean = false, var brake: Boolean = false,
    var handbrake: Boolean = false,
)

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
    val car: CarSpec
    val phase: Phase
    val paused: Boolean
    /** Seconds until the start; zero once running. */
    val countdown: Float

    // Where the car is in the world, and along and across the road.
    val carX: Float
    val carY: Float
    val heading: Float
    val carS: Float
    val carLat: Float
    val speed: Float
    val driftAngle: Float
    val yawRate: Float
    val steer: Float
    val slip: Float
    val roll: Float
    val pitch: Float
    val heave: Float
    val surface: Surface
    val offroad: Boolean
    val inWater: Boolean
    val braking: Boolean
    val handbrake: Boolean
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

    // The cabin.
    val weather: Weather
    /** Mud on the windscreen, 0 clean to 1 blind. */
    val mud: Float
    /** Rain or snow on the windscreen, 0..1. */
    val rain: Float
    val wipers: Boolean
    val doorOpen: Boolean
    /** The navigator's tablet is on the floor. */
    val tabletDown: Boolean
    /** How far the navigator has got picking it up, 0..1. */
    val tabletGrab: Float
    /** The navigator has a hand on the tablet (and not on the wipers or the door). */
    val tabletHeld: Boolean
    /** How far the loose tablet has slid towards the floor, 0..1; it falls at 1. */
    val tabletSlide: Float
    /** How hard the cabin is being shaken right now, 0..1, for the navigator's screen to jitter. */
    val tabletShake: Float
    /** How far the navigator has pulled the open door towards shut, 0..1. */
    val doorPull: Float
    /** Loose things lying on the tablet. */
    val clutter: Int
    val hornLeft: Float

    /** The animal on or near the road right now: index into [Track.animals], or -1. */
    val animalId: Int
    val animalLat: Float
    val animalFleeing: Boolean
    val animalHit: Boolean

    val result: RunResult?

    fun isHazardHit(id: Int): Boolean

    /** How far the driver can see, in metres. */
    val sight: Float get() = Conditions.sight(time, weather, stage.sightScale)

    /** How much of the windscreen is hidden, 0..1. */
    val blinded: Float get() = maxOf(mud, rain * 0.55f).coerceIn(0f, 1f)

    val carZ: Float get() = track.elevationAt(carS)
    val gear: Int get() = gearFor(speed)
    val rpm: Float get() = rpmFor(speed)
    val time: TimeOfDay

    val progress: Float
        get() = ((carS - track.startS) / (track.finishS - track.startS)).coerceIn(0f, 1f)

    companion object {
        fun gearFor(speed: Float): Int {
            val tops = CarPhysics.GEAR_TOPS
            for (i in tops.indices) if (speed < tops[i]) return i + 1
            return tops.size
        }

        fun rpmFor(speed: Float): Float {
            val tops = CarPhysics.GEAR_TOPS
            val g = gearFor(speed) - 1
            val low = if (g == 0) 0f else tops[g - 1] * 0.72f
            return (((speed - low) / (tops[g] - low)) * 0.85f + 0.15f).coerceIn(0.12f, 1f)
        }
    }
}

/** The state the driving device sends the other one, about 20 times a second. */
data class Snapshot(
    val tick: Int,
    val phase: Phase,
    val paused: Boolean,
    val countdown: Float,
    val x: Float,
    val y: Float,
    val heading: Float,
    val vx: Float,
    val vy: Float,
    val yawRate: Float,
    val steer: Float,
    val slip: Float,
    val offroad: Boolean,
    val inWater: Boolean,
    val braking: Boolean,
    val handbrake: Boolean,
    val damage: Float,
    val timeLeft: Float,
    val elapsed: Float,
    val penalty: Float,
    val impacts: Int,
    val checkpointsPassed: Int,
    val callout: Callout?,
    val flareLeft: Float,
    val flareCooldown: Float,
    val weather: Weather,
    val mud: Float,
    val rain: Float,
    val wipers: Boolean,
    val doorOpen: Boolean,
    val tabletDown: Boolean,
    val tabletGrab: Float,
    val clutter: Int,
    val hornLeft: Float,
    val animalId: Int,
    val animalLat: Float,
    val animalFleeing: Boolean,
    val animalHit: Boolean,
    val tabletHeld: Boolean = false,
    val tabletSlide: Float = 0f,
    val tabletShake: Float = 0f,
    val doorPull: Float = 0f,
)
