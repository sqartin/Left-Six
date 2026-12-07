package com.pacenote.core.game

import com.pacenote.core.sim.CarSpec
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackPos
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max

/**
 * The run as seen from the device that is not driving. It builds the same road from the same
 * seed and never simulates a car of its own: it shows the real one a moment in the past,
 * blending between the two snapshots either side of that moment, so the car moves smoothly
 * however unevenly the snapshots arrive. If they stop arriving it coasts briefly on the last
 * known velocity and then holds still.
 *
 * The moment shown is in the driving device's own time (its simulation ticks), not in when
 * snapshots happened to arrive: over a public broker on mobile data they come in bunches and
 * gaps, and blending by arrival made the car surge, stall and even step back. A playhead runs
 * at real speed a little behind the newest snapshot; how far behind ([DELAY] at least) follows
 * how late the slowest recent snapshots were, and the playhead eases towards that rather than
 * jumping, so a change of delay shows as a few percent of speed, never as a jerk.
 */
class RemoteRun(
    override val stage: Stage,
    seed: Long,
    val conditions: Conditions = stage.conditions,
    override val car: CarSpec = Garage.cars[0],
) : RunView {

    override val track: Track = stage.buildTrack(seed)
    private val hit = BooleanArray(track.hazards.size)
    private val pos = TrackPos(track.startS, 0f)

    private var latest: Snapshot? = null
    override val phase get() = latest?.phase ?: Phase.COUNTDOWN
    override val paused get() = latest?.paused ?: false
    override var countdown = StageRun.COUNTDOWN_SECONDS
        private set
    override var carX = track.centerX(track.startS)
        private set
    override var carY = track.centerY(track.startS)
        private set
    override var heading = track.headingAt(track.startS)
        private set
    override val carS get() = pos.s
    override val carLat get() = pos.lat
    override var speed = 0f
        private set
    override var yawRate = 0f
        private set
    override var steer = 0f
        private set
    override val driftAngle get() = 0f
    override val slip get() = latest?.slip ?: 0f
    /**
     * The body's lean is not sent: it is worked out here from how the shown car turns and
     * changes speed, the way the driving device's suspension would lean it, so a camera in the
     * car sways with the corners.
     */
    override var roll = 0f
        private set
    override var pitch = 0f
        private set
    override val heave get() = 0f
    override val surface: Surface
        get() = if (offroad) Surface.GRASS else if (inWater) Surface.FORD else Conditions.surface(track.surfaceAt(pos.s), weather)
    override val offroad get() = latest?.offroad ?: false
    override val inWater get() = latest?.inWater ?: false
    override val braking get() = latest?.braking ?: false
    override val handbrake get() = latest?.handbrake ?: false
    override val damage get() = latest?.damage ?: 0f
    override var timeLeft = stage.startTime
        private set
    override var elapsed = 0f
        private set
    override val penalty get() = latest?.penalty ?: 0f
    override val impacts get() = latest?.impacts ?: 0
    override val checkpointsPassed get() = latest?.checkpointsPassed ?: 0
    override val callout get() = latest?.callout
    override var flareLeft = 0f
        private set
    override var flareCooldown = 0f
        private set
    override val time get() = conditions.time
    override val weather get() = latest?.weather ?: conditions.weather
    override val mud get() = latest?.mud ?: 0f
    override val rain get() = latest?.rain ?: 0f
    override val wipers get() = latest?.wipers ?: false
    override val doorOpen get() = latest?.doorOpen ?: false
    override val tabletDown get() = latest?.tabletDown ?: false
    override val tabletGrab get() = latest?.tabletGrab ?: 0f
    override val tabletHeld get() = latest?.tabletHeld ?: false
    override val tabletSlide get() = latest?.tabletSlide ?: 0f
    override val tabletShake get() = latest?.tabletShake ?: 0f
    override val doorPull get() = latest?.doorPull ?: 0f
    override val clutter get() = latest?.clutter ?: 0
    override val hornLeft get() = latest?.hornLeft ?: 0f
    override val animalId get() = latest?.animalId ?: -1
    override val animalLat get() = latest?.animalLat ?: 0f
    override val animalFleeing get() = latest?.animalFleeing ?: false
    override val animalHit get() = latest?.animalHit ?: false
    override var result: RunResult? = null
        private set

    /** Snapshots refused because they could not be real. For the connection readout and tests. */
    var rejected = 0
        private set

    // Ring of recent snapshots with the driving device's time of each (its ticks, in seconds).
    private val buffer = arrayOfNulls<Snapshot>(BUFFER)
    private val sentAt = FloatArray(BUFFER)
    private var count = 0
    private var head = 0
    private var clock = 0f

    // The local clock less the driving device's: the quickest recent snapshot's trip, and how
    // much later than that the slow ones have been coming (decaying back while they are not).
    private var offset = 0f
    private var lateness = 0f
    private var synced = false
    /** The driving device's time being shown. */
    private var playhead = 0f

    /** How far behind the newest snapshot the car is shown now, in seconds: [DELAY] or more on a jittery connection. */
    val delay: Float get() = (BASE_DELAY + lateness).coerceIn(DELAY, MAX_DELAY)

    override fun isHazardHit(id: Int) = hit[id]

    fun apply(s: Snapshot) {
        val last = latest
        // A paused run does not tick, so the snapshot that says it has paused (or been resumed
        // before its next step) carries the tick already seen and must still get through.
        if (last != null && (s.tick < last.tick || (s.tick == last.tick && s.paused == last.paused))) return
        if (!plausible(s)) {
            rejected++
            return
        }
        // A jump (the car was put back on the road) should not be blended through.
        if (last != null && hypot(s.x - last.x, s.y - last.y) > TELEPORT) count = 0
        latest = s
        val sent = s.tick * StageRun.TICK
        head = (head + 1) % BUFFER
        buffer[head] = s
        sentAt[head] = sent
        if (count < BUFFER) count++
        // A paused run's clock stands still while this one's runs on: start the timing afresh after it.
        if (s.paused) synced = false
        val trip = clock - sent
        if (!synced || trip - offset > RESYNC) {
            offset = trip
            lateness = 0f
            // Off a pause the car stands where it stopped: carry on from there, easing back to the delay.
            playhead = if (last?.paused == true) sent else sent - delay
            synced = !s.paused
        } else if (trip < offset) {
            offset = trip
        } else {
            // Let the quickest trip creep up if the connection as a whole has slowed.
            offset += (trip - offset) * OFFSET_DRIFT
            lateness = max(lateness, trip - offset)
        }
        countdown = s.countdown
        timeLeft = s.timeLeft
        elapsed = s.elapsed
        flareLeft = s.flareLeft
        flareCooldown = s.flareCooldown
        steer = s.steer
    }

    /** Refuses anything the driving device could not honestly have sent. */
    private fun plausible(s: Snapshot): Boolean {
        val numbers = floatArrayOf(s.x, s.y, s.heading, s.vx, s.vy, s.yawRate, s.damage, s.timeLeft, s.elapsed)
        for (n in numbers) if (!n.isFinite()) return false
        if (hypot(s.vx, s.vy) > MAX_SPEED) return false
        if (s.damage < 0f || s.damage > StageRun.WRECK_DAMAGE) return false
        if (s.animalId >= track.animals.size || s.clutter !in 0..StageRun.MAX_CLUTTER) return false
        // It has to be somewhere near the road.
        val near = TrackPos()
        track.project(s.x, s.y, latest?.let { pos.s } ?: track.startS, near, reach = track.length)
        // Measured to the nearest point of the road itself: off either end, the sideways offset
        // alone would call a point any distance straight ahead "on the centreline".
        val away = hypot(s.x - track.centerX(near.s), s.y - track.centerY(near.s))
        return away < track.halfWidthAt(near.s) + OFF_ROAD_LIMIT
    }

    fun onEvent(event: GameEvent) {
        if (event.type == EventType.IMPACT && event.arg in hit.indices) hit[event.arg] = true
    }

    fun onResult(result: RunResult) {
        this.result = result
    }

    /** Moves the shown car to where the real one was [delay] seconds before the newest snapshot. */
    fun advance(dt: Float) {
        clock += dt
        if (count == 0) return
        movePlayhead(dt)
        // Find the pair of snapshots that straddle the moment being shown.
        var newer = head
        var older = -1
        for (i in 0 until count) {
            val idx = (head - i + BUFFER) % BUFFER
            if (sentAt[idx] <= playhead) {
                older = idx
                break
            }
            newer = idx
        }
        val b = buffer[newer]!!
        if (older < 0) {
            show(b.x, b.y, b.heading, b)
        } else if (older == newer) {
            // Nothing newer has arrived: coast on what the car was doing, but not for long.
            val a = buffer[older]!!
            // A paused car is known to be standing where it was; there is nothing to coast on.
            val t = if (a.paused) 0f else (playhead - sentAt[older]).coerceAtMost(MAX_COAST)
            show(a.x + a.vx * t, a.y + a.vy * t, a.heading + a.yawRate * t, a)
        } else {
            val a = buffer[older]!!
            val span = sentAt[newer] - sentAt[older]
            val t = if (span > 1e-4f) ((playhead - sentAt[older]) / span).coerceIn(0f, 1f) else 1f
            show(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.heading + turn(a.heading, b.heading) * t, b)
            speed = hypot(a.vx + (b.vx - a.vx) * t, a.vy + (b.vy - a.vy) * t)
        }
        lean(dt)

        if (paused) return
        if (phase == Phase.RUNNING) {
            elapsed += dt
            timeLeft = max(0f, timeLeft - dt)
        } else if (phase == Phase.COUNTDOWN) {
            countdown = max(0f, countdown - dt)
        }
        flareLeft = max(0f, flareLeft - dt)
        flareCooldown = max(0f, flareCooldown - dt)
    }

    /**
     * Runs the playhead on at real speed and eases it towards [delay] behind the driving
     * device's present, by at most [MAX_BEND] of real speed; far off (a stall, a pause) it jumps.
     */
    private fun movePlayhead(dt: Float) {
        lateness = max(0f, lateness - dt * LATENESS_DECAY)
        if (latest?.paused == true) {
            playhead = sentAt[head]
            return
        }
        val target = clock - offset - delay
        playhead += dt
        val error = target - playhead
        if (abs(error) > SNAP) {
            playhead = target
        } else {
            val bend = MAX_BEND * dt
            playhead += (error * CATCH_UP * dt).coerceIn(-bend, bend)
        }
    }

    private var lastSpeed = 0f
    private var accel = 0f

    private fun lean(dt: Float) {
        if (dt <= 0f) return
        accel += (((speed - lastSpeed) / dt).coerceIn(-15f, 10f) - accel) * (1f - exp(-dt * 8f))
        lastSpeed = speed
        val k = 1f - exp(-dt * LEAN_RATE)
        // Turning left (yaw rate up) throws the body out to the right: right side down is positive.
        roll += ((speed * yawRate * ROLL_PER_ACCEL).coerceIn(-MAX_LEAN, MAX_LEAN) - roll) * k
        pitch += ((accel * PITCH_PER_ACCEL).coerceIn(-MAX_LEAN, MAX_LEAN) - pitch) * k
    }

    private fun show(x: Float, y: Float, h: Float, from: Snapshot) {
        carX = x
        carY = y
        heading = h
        speed = hypot(from.vx, from.vy)
        yawRate = from.yawRate
        track.project(x, y, pos.s, pos, reach = if (count <= 1) track.length else 40f)
    }

    /** Shortest way round from one heading to another. */
    private fun turn(from: Float, to: Float): Float {
        var d = (to - from) % TWO_PI
        if (d > PI) d -= TWO_PI
        if (d < -PI) d += TWO_PI
        return d
    }

    companion object {
        /** The least the car is shown behind the newest snapshot, in the driving device's time. Covers a snapshot gap or two. */
        const val DELAY = 0.12f
        /** Most it is ever shown behind: past this a late snapshot is coasted over instead of waited for. */
        const val MAX_DELAY = 0.3f
        /** The delay is this plus how late the slow snapshots have been coming lately. */
        private const val BASE_DELAY = 0.08f
        /** Seconds of lateness forgotten per second while snapshots come on time. */
        private const val LATENESS_DECAY = 0.04f
        /** Share of the gap between the quickest trip and a slower one that the quickest moves up by. */
        private const val OFFSET_DRIFT = 0.01f
        /** A snapshot this much later than the quickest ones starts the timing afresh (a stall). */
        private const val RESYNC = 1f
        /** The playhead is pulled towards where it should be at this rate per second of error... */
        private const val CATCH_UP = 1.5f
        /** ...changing the shown car's pace by no more than this share... */
        private const val MAX_BEND = 0.12f
        /** ...unless it is this far off, when it jumps. */
        private const val SNAP = 0.5f
        private const val MAX_COAST = 0.3f
        private const val BUFFER = 16
        private const val TELEPORT = 6f
        private const val MAX_SPEED = 90f
        private const val OFF_ROAD_LIMIT = 25f
        private const val TWO_PI = (2 * PI).toFloat()
        /** As the driving device's suspension leans the body, per m/s² (see `CarPhysics`). */
        private const val ROLL_PER_ACCEL = 0.0065f
        private const val PITCH_PER_ACCEL = 0.0045f
        private const val MAX_LEAN = 0.09f
        private const val LEAN_RATE = 7f
    }
}
