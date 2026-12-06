package com.pacenote.core.sim

import com.pacenote.core.track.Fork
import com.pacenote.core.track.Hazard
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Track
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * The car and everything it can run into. Works entirely in track space ([s] along the stage,
 * [lat] across it), knows nothing about clocks, checkpoints, screens or networking, and is
 * advanced one fixed tick at a time by [step].
 */
class RallySim(val track: Track, val tuning: VehicleTuning = VehicleTuning()) {

    var s = track.startS
        private set
    var lat = 0f
        private set
    var speed = 0f
        private set

    /** Smoothed steering actually applied, -1 (full left) to 1 (full right). */
    var steer = 0f
        private set

    /** 0 when the tyres are coping, 1 when the turn is asking for far more than they have. */
    var slip = 0f
        private set
    var offroad = false
        private set
    var inWater = false
        private set
    var braking = false
        private set
    var damage = 0f
        private set

    /** Filled by [step]; the owner reads and clears it. */
    val events = ArrayList<GameEvent>()

    private val hazards = track.hazards
    private val hit = BooleanArray(hazards.size)
    private var firstLive = 0
    private var fork: Fork? = null
    private var forkLane = 0
    private var bankCooldown = 0f
    private var scrapeCooldown = 0f

    fun isHit(hazardId: Int): Boolean = hit[hazardId]

    /** Drops the car somewhere else. For tests and tuning sessions. */
    fun placeAt(s: Float, lat: Float, speed: Float) {
        this.s = s
        this.lat = lat
        this.speed = speed
        firstLive = 0
        fork = null
        forkLane = 0
    }

    fun step(dt: Float, steer: Float, throttle: Boolean, brake: Boolean) {
        val t = tuning
        bankCooldown -= dt
        scrapeCooldown -= dt

        val target = steer.coerceIn(-1f, 1f)
        val unwinding = abs(target) < abs(this.steer) || target * this.steer < 0f
        this.steer = approach(this.steer, target, (if (unwinding) t.steerReturnRate else t.steerRate) * dt)

        // What the tyres are standing on right now.
        val halfWidth = track.halfWidthAt(s)
        offroad = abs(lat) > halfWidth
        inWater = overWater()
        val grip = when {
            offroad -> t.offroadGrip
            inWater -> t.waterGrip
            else -> 1f
        }
        val drag = (if (offroad) t.offroadDrag else 0f) + (if (inWater) t.waterDrag else 0f)

        // Along the road.
        braking = brake
        var accel = when {
            brake -> -t.brakeDecel
            throttle -> t.accel * (1f - speed / t.maxSpeed)
            else -> -t.coastDecel
        }
        accel -= (drag + t.slideScrub * slip) * speed
        speed = (speed + accel * dt).coerceIn(0f, t.maxSpeed)

        // Across the road: steering against the turn throwing the car outwards.
        val curvature = track.curvatureAt(s)
        val authority = t.steerLatSpeed * min(1f, speed / t.steerRefSpeed) * grip
        val push = curvature * speed * speed * t.centrifugal
        lat += (this.steer * authority - push) * dt
        slip = if (authority > 0.01f) ((abs(push) / authority - SLIP_ONSET) / SLIP_RANGE).coerceIn(0f, 1f) else 0f

        // A car on the inside of a turn covers the stage faster than one on the outside.
        s += speed * dt / (1f - curvature * lat).coerceIn(0.6f, 1.6f)

        collideWithHazards()
        keepInLane()
        keepOffTheBank()
    }

    private fun overWater(): Boolean {
        var i = firstLive
        while (i < hazards.size) {
            val h = hazards[i]
            if (h.startS > s) break
            if (h.type == HazardType.WATER && h.endS >= s && abs(lat - h.lat) < h.halfWidth) return true
            i++
        }
        return false
    }

    private fun collideWithHazards() {
        val t = tuning
        val rear = s - t.carHalfLength
        val nose = s + t.carHalfLength
        while (firstLive < hazards.size && hazards[firstLive].endS < rear) firstLive++
        var i = firstLive
        while (i < hazards.size) {
            val h = hazards[i]
            if (h.startS > nose) break
            if (h.type.solid && !hit[i] && h.endS >= rear && abs(lat - h.lat) < h.halfWidth + t.carHalfWidth) {
                hit[i] = true
                strike(h)
            }
            i++
        }
    }

    private fun strike(h: Hazard) {
        val t = tuning
        when (h.type) {
            HazardType.ROCK -> impact(t.rockDamage, t.rockSpeedKept, h.id)
            HazardType.LOG -> impact(t.logDamage, t.logSpeedKept, h.id)
            HazardType.BARRIER -> impact(t.barrierDamage, t.barrierSpeedKept, h.id)
            HazardType.ROADBLOCK -> impact(t.roadblockDamage, t.roadblockSpeedKept, h.id)
            HazardType.WATER -> Unit
        }
    }

    private fun impact(baseDamage: Float, speedKept: Float, what: Int) {
        val force = (speed / tuning.damageRefSpeed).coerceIn(MIN_FORCE, MAX_FORCE)
        damage += baseDamage * force
        speed *= speedKept
        events += GameEvent(EventType.IMPACT, value = (force / MAX_FORCE), arg = what)
    }

    /** Inside a fork the median is a wall: pick a branch on the way in and stay in it. */
    private fun keepInLane() {
        val here = track.forkAt(s)
        if (here == null) {
            fork = null
            forkLane = 0
            return
        }
        val inner = Track.MEDIAN_HALF_WIDTH + tuning.carHalfWidth
        if (here !== fork) {
            fork = here
            forkLane = if (lat >= 0f) 1 else -1
            if (abs(lat) < inner) impact(tuning.medianDamage, tuning.medianSpeedKept, HIT_MEDIAN)
        }
        if (lat * forkLane < inner) {
            lat = forkLane * inner
            speed *= 1f - SCRAPE_SCRUB
            if (scrapeCooldown <= 0f && speed > 1f) {
                scrapeCooldown = SCRAPE_INTERVAL
                events += GameEvent(EventType.SCRAPE)
            }
        }
    }

    private fun keepOffTheBank() {
        val limit = track.halfWidthAt(s) + Track.SHOULDER
        if (abs(lat) <= limit) return
        lat = sign(lat) * (limit - BANK_REBOUND)
        if (bankCooldown > 0f) return
        bankCooldown = BANK_INTERVAL
        if (speed >= BANK_MIN_IMPACT_SPEED) {
            impact(tuning.bankDamage, tuning.bankSpeedKept, HIT_BANK)
        } else if (speed > 1f) {
            events += GameEvent(EventType.SCRAPE)
        }
    }

    private fun approach(from: Float, to: Float, maxDelta: Float): Float =
        if (abs(to - from) <= maxDelta) to else from + sign(to - from) * maxDelta

    companion object {
        /** [GameEvent.arg] of an impact that was not a numbered hazard. */
        const val HIT_BANK = -1
        const val HIT_MEDIAN = -2

        private const val SLIP_ONSET = 0.8f
        private const val SLIP_RANGE = 0.5f
        private const val MIN_FORCE = 0.3f
        private const val MAX_FORCE = 1.25f
        private const val BANK_REBOUND = 0.4f
        private const val BANK_INTERVAL = 0.7f
        /** Below this the bank only rubs; a car pinned against it is not crashing over and over. */
        private const val BANK_MIN_IMPACT_SPEED = 8f
        private const val SCRAPE_SCRUB = 0.004f
        private const val SCRAPE_INTERVAL = 0.25f
    }
}
