package com.pacenote.core.game

import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.track.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The run as seen from the device that is not driving. It builds the same road from the same
 * seed, then follows the real run through snapshots, coasting the car forward between them so the
 * map scrolls smoothly at any frame rate.
 */
class RemoteRun(override val stage: Stage, seed: Long) : RunView {

    override val track: Track = stage.buildTrack(seed)
    private val hit = BooleanArray(track.hazards.size)

    override var phase = Phase.COUNTDOWN
        private set
    override var paused = false
        private set
    override var countdown = StageRun.COUNTDOWN_SECONDS
        private set
    override var carS = track.startS
        private set
    override var carLat = 0f
        private set
    override var speed = 0f
        private set
    override var steer = 0f
        private set
    override var slip = 0f
        private set
    override var offroad = false
        private set
    override var inWater = false
        private set
    override var braking = false
        private set
    override var damage = 0f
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

    private var lastTick = -1
    /** Distance the shown car still has to make up (or give back) to match the real one. */
    private var sError = 0f
    private var targetLat = 0f

    override fun isHazardHit(id: Int) = hit[id]

    fun apply(s: Snapshot) {
        if (s.tick < lastTick) return
        lastTick = s.tick
        phase = s.phase
        paused = s.paused
        countdown = s.countdown
        speed = s.speed
        steer = s.steer
        slip = s.slip
        offroad = s.offroad
        inWater = s.inWater
        braking = s.braking
        damage = s.damage
        timeLeft = s.timeLeft
        elapsed = s.elapsed
        penalty = s.penalty
        impacts = s.impacts
        checkpointsPassed = s.checkpointsPassed
        callout = s.callout
        flareLeft = s.flareLeft
        flareCooldown = s.flareCooldown

        targetLat = s.carLat
        sError = s.carS - carS
        if (abs(sError) > SNAP_DISTANCE) {
            carS = s.carS
            carLat = s.carLat
            sError = 0f
        }
    }

    fun onEvent(event: GameEvent) {
        if (event.type == EventType.IMPACT && event.arg in hit.indices) hit[event.arg] = true
    }

    fun onResult(result: RunResult) {
        this.result = result
    }

    /** Carries the last known motion forward by [dt] seconds. */
    fun advance(dt: Float) {
        if (paused) return
        val blend = min(1f, dt * CATCH_UP_RATE)
        val correction = sError * blend
        sError -= correction
        // Never roll the car backwards to fix a small overshoot; let the real one catch up.
        carS += max(0f, speed * dt + correction)
        carLat += (targetLat - carLat) * blend

        if (phase == Phase.RUNNING) {
            elapsed += dt
            timeLeft = max(0f, timeLeft - dt)
        } else if (phase == Phase.COUNTDOWN) {
            countdown = max(0f, countdown - dt)
        }
        flareLeft = max(0f, flareLeft - dt)
        flareCooldown = max(0f, flareCooldown - dt)
    }

    private companion object {
        const val SNAP_DISTANCE = 12f
        const val CATCH_UP_RATE = 10f
    }
}
