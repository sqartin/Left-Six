package com.pacenote.core.game

import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.sim.RallySim
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Track
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One attempt at a stage, on the device that owns it. Wraps the car simulation with the rules:
 * start countdown, the clock, checkpoints, penalties, the navigator's aids, and how it ends.
 *
 * Call [step] once per [TICK]; read and clear [events] afterwards.
 */
class StageRun(override val stage: Stage, val seed: Long) : RunView {

    override val track: Track = stage.buildTrack(seed)
    private val sim = RallySim(track, stage.tuning)

    override var phase = Phase.COUNTDOWN
        private set
    override var paused = false
    override var countdown = COUNTDOWN_SECONDS
        private set
    override var timeLeft = stage.startTime
        private set
    override var elapsed = 0f
        private set
    override var penalty = 0f
        private set
    override var impacts = 0
        private set
    override var checkpointsPassed = 0
        private set
    override var callout: Callout? = null
        private set
    override var flareLeft = 0f
        private set
    override var flareCooldown = 0f
        private set
    override var result: RunResult? = null
        private set

    /** Stage time at each checkpoint; entries beyond [checkpointsPassed] are zero. */
    val splits = FloatArray(track.checkpoints.size)

    val events = ArrayList<GameEvent>()

    var tick = 0
        private set

    private var calloutLeft = 0f
    private var hitstop = 0f
    private var countdownAnnounced = false

    override val carS get() = sim.s
    override val carLat get() = sim.lat
    override val speed get() = sim.speed
    override val steer get() = sim.steer
    override val slip get() = sim.slip
    override val offroad get() = sim.offroad
    override val inWater get() = sim.inWater
    override val braking get() = sim.braking
    override val damage get() = min(sim.damage, WRECK_DAMAGE)
    override fun isHazardHit(id: Int) = sim.isHit(id)

    fun step(input: DriverInput) {
        if (paused) return
        tick++
        val dt = TICK

        if (calloutLeft > 0f) {
            calloutLeft -= dt
            if (calloutLeft <= 0f) callout = null
        }
        flareLeft = max(0f, flareLeft - dt)
        flareCooldown = max(0f, flareCooldown - dt)

        when (phase) {
            Phase.COUNTDOWN -> stepCountdown(dt)
            Phase.RUNNING -> stepRunning(dt, input)
            // Stage over: the car brakes itself to a halt on the run-off.
            Phase.ENDED -> {
                sim.step(dt, 0f, throttle = false, brake = true)
                sim.events.clear()
            }
        }
    }

    /** The navigator flashes an instruction onto the driver's screen. */
    fun callout(what: Callout) {
        if (phase != Phase.RUNNING) return
        callout = what
        calloutLeft = CALLOUT_SECONDS
        events += GameEvent(EventType.CALLOUT, arg = what.ordinal)
    }

    /** The navigator lights up the hazards ahead for the driver. False while recharging. */
    fun flare(): Boolean {
        if (phase != Phase.RUNNING || flareCooldown > 0f) return false
        flareLeft = FLARE_SECONDS
        flareCooldown = FLARE_SECONDS + FLARE_RECHARGE
        events += GameEvent(EventType.FLARE)
        return true
    }

    fun snapshot() = Snapshot(
        tick, phase, paused, countdown, carS, carLat, speed, steer, slip, offroad, inWater, braking,
        damage, timeLeft, elapsed, penalty, impacts, checkpointsPassed, callout, flareLeft, flareCooldown,
    )

    private fun stepCountdown(dt: Float) {
        val before = ceil(countdown).toInt()
        if (!countdownAnnounced) {
            countdownAnnounced = true
            events += GameEvent(EventType.COUNT_TICK, arg = before)
        }
        countdown -= dt
        if (countdown <= 0f) {
            countdown = 0f
            phase = Phase.RUNNING
            events += GameEvent(EventType.GO)
        } else {
            val after = ceil(countdown).toInt()
            if (after < before) events += GameEvent(EventType.COUNT_TICK, arg = after)
        }
    }

    private fun stepRunning(dt: Float, input: DriverInput) {
        elapsed += dt
        timeLeft -= dt

        // A hit freezes the car for a few frames so it lands; the clock does not wait.
        if (hitstop > 0f) hitstop -= dt else sim.step(dt, input.steer, input.throttle, input.brake)

        for (i in sim.events.indices) {
            val e = sim.events[i]
            events += e
            if (e.type == EventType.IMPACT) {
                impacts++
                hitstop = HITSTOP_BASE + HITSTOP_PER_SEVERITY * e.value
                if (e.arg >= 0 && track.hazards[e.arg].type == HazardType.ROADBLOCK) penalise(stage.wrongWayPenalty)
            }
        }
        sim.events.clear()

        val checkpoints = track.checkpoints
        while (checkpointsPassed < checkpoints.size && sim.s >= checkpoints[checkpointsPassed].s) {
            val cp = checkpoints[checkpointsPassed]
            splits[checkpointsPassed] = elapsed + penalty
            timeLeft += cp.bonus
            events += GameEvent(EventType.CHECKPOINT, value = cp.bonus, arg = checkpointsPassed)
            checkpointsPassed++
        }

        when {
            sim.s >= track.finishS -> end(Outcome.FINISHED)
            sim.damage >= WRECK_DAMAGE -> end(Outcome.WRECKED)
            timeLeft <= 0f -> end(Outcome.TIME_UP)
        }
    }

    private fun penalise(seconds: Float) {
        penalty += seconds
        timeLeft -= seconds
        events += GameEvent(EventType.PENALTY, value = seconds)
    }

    private fun end(outcome: Outcome) {
        phase = Phase.ENDED
        timeLeft = max(0f, timeLeft)
        callout = null
        calloutLeft = 0f
        flareLeft = 0f
        // Official figures are to the hundredth, the same on both devices.
        val total = hundredths(elapsed + penalty)
        result = RunResult(
            outcome = outcome,
            totalTime = total,
            penalty = hundredths(penalty),
            impacts = impacts,
            damage = hundredths(damage),
            medal = if (outcome == Outcome.FINISHED) stage.medalFor(total) else Medal.NONE,
            splits = splits.take(checkpointsPassed).map { hundredths(it) },
            progress = if (outcome == Outcome.FINISHED) 1f else hundredths(progress),
        )
        events += GameEvent(EventType.STAGE_END, arg = outcome.ordinal)
    }

    private fun hundredths(value: Float): Float = (value * 100f).roundToInt() / 100f

    companion object {
        /** The simulation always advances in steps of this size, whatever the frame rate. */
        const val TICK = 1f / 120f

        const val COUNTDOWN_SECONDS = 3f
        const val CALLOUT_SECONDS = 1.6f
        const val FLARE_SECONDS = 4f
        const val FLARE_RECHARGE = 10f
        const val WRECK_DAMAGE = 100f

        private const val HITSTOP_BASE = 0.05f
        private const val HITSTOP_PER_SEVERITY = 0.09f
    }
}
