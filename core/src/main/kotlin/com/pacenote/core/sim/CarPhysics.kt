package com.pacenote.core.sim

import com.pacenote.core.track.Surface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Every number that shapes how a car drives. Units are SI. To make a car feel different, start
 * with [power] and [mass] (pace), [driveRear] (how much it wants to power-slide), and
 * [tyreStiffLoose] (how sharply grip arrives and leaves on loose ground).
 */
data class CarSpec(
    val name: String = "Kestrel",
    val mass: Float = 1250f,
    /** Resistance to spinning about the vertical axis; lower turns in and snaps faster. */
    val yawInertia: Float = 1750f,
    /** Centre of gravity to front and rear axles. */
    val frontAxle: Float = 1.2f,
    val rearAxle: Float = 1.4f,
    val cgHeight: Float = 0.52f,
    val trackWidth: Float = 1.56f,

    val power: Float = 185_000f,
    /** Most the driven wheels can push, before grip gets a say. */
    val maxDrive: Float = 9_500f,
    /** Share of drive sent to the rear axle. */
    val driveRear: Float = 0.6f,
    val aeroDrag: Float = 1.9f,
    val brakeG: Float = 1.15f,
    val brakeFront: Float = 0.62f,
    val reverseSpeed: Float = 7f,

    /** Front wheel lock in radians when crawling: the most the road wheels ever turn. */
    val lockSlow: Float = 0.62f,
    /** The least full lock leaves at any speed, in radians. */
    val lockFast: Float = 0.14f,
    /**
     * Full lock at speed, as a share of the front tyres' peak slip angle on the surface (see
     * [lockAt]): 1 turns the wheels to about where the tyres grip hardest.
     */
    val lockGrip: Float = 1.2f,
    /**
     * Share of the engine's drive held back at full lock (with the square of the lock in between),
     * so a thumb held on the gas through a hairpin does not spend the front tyres' grip on pulling
     * and push the car straight on. 0 is none.
     */
    val turnDriveCut: Float = 0.5f,
    /** Speed at which the wheel winds on at [steerRateFast]. */
    val lockFadeSpeed: Float = 38f,
    /** How fast the wheel winds on when crawling, and flat out (full lock per second). */
    val steerRate: Float = 5.5f,
    val steerRateFast: Float = 2.2f,
    val steerReturnRate: Float = 8f,
    /** How much the front wheels turn into a slide on their own; 0 is none. */
    val catchAssist: Float = 0.45f,

    /**
     * Rear tyres' sideways grip and stiffness against the fronts'. Above 1 the car runs out of
     * front grip first (it pushes wide) instead of the tail letting go: planted, predictable.
     */
    val rearGrip: Float = 1.02f,
    val rearStiff: Float = 1.15f,
    /**
     * Share of each axle's grip the engine and brakes may use while cornering hard (traction
     * control and brake proportioning); the rest is kept for holding the line, so a stamp on
     * either pedal mid-corner never lets the tail go on its own. In a straight line they get
     * nearly all of it.
     */
    val frontLimit: Float = 0.92f,
    val rearLimit: Float = 0.72f,
    /**
     * Strength of the stability assist that leans against a slide growing past what the surface
     * allows, and damps the spin. 0 is off. Never acts while the handbrake is held.
     */
    val stability: Float = 1f,

    /** Tyre curve: stiffness sets where grip peaks, shape how much is left once sliding. */
    val tyreStiffTarmac: Float = 10f,
    val tyreStiffLoose: Float = 6.5f,
    val tyreShape: Float = 1.35f,

    val halfWidth: Float = 0.9f,
    val halfLength: Float = 2f,
) {
    val wheelbase: Float get() = frontAxle + rearAxle

    /** Tyre stiffness on [surface]: tarmac's on anything that grips like tarmac, loose ground's otherwise. */
    fun tyreStiff(surface: Surface): Float = if (surface.grip > 0.9f) tyreStiffTarmac else tyreStiffLoose

    /** Slip angle, in radians, at which the front tyres grip hardest on [surface]. */
    fun peakSlip(surface: Surface): Float = tan(HALF_PI / tyreShape) / tyreStiff(surface)

    /**
     * Full lock in radians at [speed] (m/s, either way) on [surface]. At a crawl it is [lockSlow].
     * As speed builds it comes down to what the tyres can use, not by a fixed fade: the angle a
     * grip-limited circle needs at that speed (wheelbase over its radius) plus the front tyres'
     * peak slip angle ([lockGrip] of it, less on slippery ground). Past that the tyres only scrub
     * and the car slides more without turning more. Never below [lockFast].
     */
    fun lockAt(speed: Float, surface: Surface): Float = lockFor(speed, surface.grip, peakSlip(surface))

    /** [lockAt] for a surface of [grip] whose tyres peak at [peakSlip] radians. */
    internal fun lockFor(speed: Float, grip: Float, peakSlip: Float): Float {
        val mu = min(1f, grip)
        val circle = wheelbase * mu * CarPhysics.G / max(speed * speed, 1f)
        // On slippery ground the body is already drifting into the turn, so the front tyres reach
        // their peak with less lock (measured: about 0.65 of it on snow, 0.9 on gravel).
        return (circle + lockGrip * peakSlip * sqrt(mu)).coerceIn(lockFast, lockSlow)
    }

    /**
     * Road-wheel angle in radians (right positive) for a steering input of [steer] (-1..1) at
     * [speed] on [surface], before the wheels catch a slide on their own. For drawing the wheels
     * and the steering wheel of a car whose physics runs elsewhere; [CarPhysics.steerAngle] is
     * the exact angle on the device that drives.
     */
    fun roadWheelAngle(steer: Float, speed: Float, surface: Surface): Float =
        steer.coerceIn(-1f, 1f) * lockAt(speed, surface)
}

private const val HALF_PI = (PI / 2).toFloat()

/**
 * The car as a rigid body on the ground plane: position, heading, velocity and spin, pushed
 * around by four tyres whose grip depends on the load on them and what they are standing on.
 * Knows nothing about roads, stages or screens. Advance it with [step] at a fixed rate.
 *
 * World axes are x east, y north; [heading] is counter-clockwise from east. Steering and all
 * sideways quantities are positive to the right.
 */
class CarPhysics(val spec: CarSpec) {
    var x = 0f; private set
    var y = 0f; private set
    var heading = 0f; private set
    private var vx = 0f
    private var vy = 0f
    /** Counter-clockwise, radians per second. */
    var yawRate = 0f; private set

    /** Smoothed steering input, -1..1. */
    var steer = 0f; private set
    /** Front wheel angle in radians, right positive: [steer] times [lock], plus any catch of a slide. */
    var steerAngle = 0f; private set
    /** Full lock right now, in radians: [CarSpec.lockAt] for this speed and surface. */
    var lock = spec.lockSlow; private set
    /** The surface full lock is worked out for, eased across a change of surface. */
    private var lockPeak = Float.NaN
    private var lockGrip = 1f

    val speed: Float get() = hypot(vx, vy)
    val forwardSpeed: Float get() = vx * cos(heading) + vy * sin(heading)
    val sideSpeed: Float get() = vx * sin(heading) - vy * cos(heading)
    /** Angle between where the car points and where it is going; right positive. */
    val driftAngle: Float get() = if (speed < 1.5f) 0f else atan2(sideSpeed, abs(forwardSpeed))
    val velocityX: Float get() = vx
    val velocityY: Float get() = vy

    var forwardAccel = 0f; private set
    var lateralAccel = 0f; private set
    var frontLoad = spec.mass * G * spec.rearAxle / spec.wheelbase; private set
    var rearLoad = spec.mass * G * spec.frontAxle / spec.wheelbase; private set

    /** 0 gripping, 1 fully sliding or spinning the wheels. Drives dust, noise and the HUD. */
    var slip = 0f; private set
    var wheelspin = 0f; private set
    /** Body lean in radians: positive rolls the right side down, positive pitch lifts the nose. */
    var roll = 0f; private set
    var pitch = 0f; private set
    var heave = 0f; private set
    private var rollRate = 0f
    private var pitchRate = 0f
    private var heaveRate = 0f
    private var travelled = 0f
    /** 0 right after the handbrake is let go, back to 1 as the stability assist returns. */
    private var assist = 1f

    var gear = 1; private set
    /** 0 idle to 1 redline. */
    var rpm = 0f; private set

    fun place(x: Float, y: Float, heading: Float, speed: Float) {
        this.x = x
        this.y = y
        this.heading = heading
        vx = cos(heading) * speed
        vy = sin(heading) * speed
        yawRate = 0f
        forwardAccel = 0f
        lateralAccel = 0f
    }

    /** Applies a snapshot from another device; the suspension keeps running locally. */
    fun adopt(x: Float, y: Float, heading: Float, vx: Float, vy: Float, yawRate: Float, steer: Float) {
        this.x = x; this.y = y; this.heading = heading
        this.vx = vx; this.vy = vy; this.yawRate = yawRate; this.steer = steer
    }

    fun shift(dx: Float, dy: Float) {
        x += dx
        y += dy
    }

    fun scaleSpeed(kept: Float) {
        vx *= kept
        vy *= kept
    }

    fun kick(yaw: Float) {
        yawRate += yaw
    }

    /**
     * Hits a surface whose normal ([nx], [ny]) points back at the car. Returns the speed the car
     * was carrying into it, which is what decides how much the hit hurts.
     */
    fun bounce(nx: Float, ny: Float, restitution: Float, friction: Float): Float {
        val into = -(vx * nx + vy * ny)
        if (into <= 0f) return 0f
        // Remove the closing speed, give some back, and scrub along the surface.
        vx += nx * into * (1f + restitution)
        vy += ny * into * (1f + restitution)
        val tx = -ny
        val ty = nx
        val along = vx * tx + vy * ty
        vx -= tx * along * friction
        vy -= ty * along * friction
        return into
    }

    fun step(
        dt: Float, steerInput: Float, throttle: Float, brake: Float, handbrake: Boolean,
        surface: Surface, grade: Float, power: Float = 1f, extraDrag: Float = 0f,
        /** Share of the car's weight on its tyres: below 1 over the brow of a jump. */
        load: Float = 1f,
    ) {
        val p = spec
        val fx = cos(heading)
        val fy = sin(heading)
        val vF = vx * fx + vy * fy
        val vR = vx * fy - vy * fx
        val v = hypot(vF, vR)

        assist = if (handbrake) 0f else min(1f, assist + dt / ASSIST_RETURN)

        // Steering: the wheel winds on at a fixed rate, and full lock comes down as speed builds
        // to what the front tyres can use (see CarSpec.lockAt). Eased across a change of surface.
        val target = steerInput.coerceIn(-1f, 1f)
        val unwinding = abs(target) < abs(steer) || target * steer < 0f
        val pace = min(1f, abs(vF) / p.lockFadeSpeed)
        val windRate = p.steerRate + (p.steerRateFast - p.steerRate) * pace
        steer = approach(steer, target, (if (unwinding) p.steerReturnRate else windRate) * dt)
        if (lockPeak.isNaN()) {
            lockPeak = p.peakSlip(surface)
            lockGrip = surface.grip
        } else {
            lockPeak = approach(lockPeak, p.peakSlip(surface), LOCK_EASE * dt)
            lockGrip = approach(lockGrip, surface.grip, LOCK_EASE * 4f * dt)
        }
        lock = p.lockFor(vF, lockGrip, lockPeak)
        val body = if (v > 3f) atan2(vR, abs(vF)) else 0f
        // The wheels catch a slide on their own, except one the driver started with the handbrake.
        // Only so much, and less at a crawl, where a slide is usually a hairpin being turned on purpose.
        val catch = p.catchAssist * assist * min(1f, v / CATCH_FULL_SPEED)
        steerAngle = (steer * lock + body.coerceIn(-CATCH_MAX_SLIDE, CATCH_MAX_SLIDE) * catch)
            .coerceIn(-p.lockSlow, p.lockSlow)

        // Load on each axle: static split, shifted by acceleration.
        val shift = p.mass * forwardAccel * p.cgHeight / p.wheelbase
        val weight = p.mass * G
        frontLoad = (weight * p.rearAxle / p.wheelbase - shift).coerceIn(weight * 0.08f, weight * 0.92f)
        rearLoad = weight - frontLoad
        // Leaning on the outside tyres costs a little total grip.
        val lean = min(1f, abs(lateralAccel) * p.cgHeight / (G * p.trackWidth / 2f))
        val mu = surface.grip * load * (1f - 0.1f * lean * lean)
        val frontGrip = mu * frontLoad
        val rearGrip = mu * rearLoad

        // What the driver asks of the tyres along the car.
        val dir = if (vF >= 0f) 1f else -1f
        var driveForce = 0f
        var brakeForce = 0f
        if (brake > 0f && vF < 0.6f && throttle <= 0f) {
            // Stopped with the brake held: back up.
            if (vF > -p.reverseSpeed) driveForce = -p.maxDrive * 0.45f * brake
        } else {
            driveForce = throttle.coerceIn(0f, 1f) * min(p.maxDrive, p.power / max(abs(vF), 4f)) * power
            // Steering traction control: the more lock is on, the less the engine may push.
            driveForce *= 1f - p.turnDriveCut * steer * steer
            if (vF < -0.3f && throttle > 0f) driveForce = p.maxDrive * 0.6f
            brakeForce = brake.coerceIn(0f, 1f) * p.brakeG * weight
        }
        var frontLong = driveForce * (1f - p.driveRear) - dir * brakeForce * p.brakeFront
        var rearLong = driveForce * p.driveRear - dir * brakeForce * (1f - p.brakeFront)
        if (abs(vF) < 0.3f && brake > 0f && driveForce == 0f) { frontLong = 0f; rearLong = 0f }

        wheelspin = max(0f, max(abs(frontLong) / frontGrip, abs(rearLong) / rearGrip) - 1f).coerceAtMost(1f)
        // Traction control and brake proportioning: neither the engine nor the brakes may take
        // all of an axle's grip, so there is always some left to hold the line.
        // Going straight they may have nearly all of it; the harder the car is cornering, the less.
        val cornering = min(1f, abs(lateralAccel) / (mu * G))
        val room = sqrt(1f - cornering * cornering) * STRAIGHT_LIMIT
        // Brakes and steering share the front tyres: the more lock is wound on, the less of their
        // grip the brakes may take (as an ABS would), so the car still turns while braking.
        val frontCap = if (brakeForce > 0f) min(max(p.frontLimit, room), 1f - BRAKE_STEER_SHARE * steer * steer)
            else max(p.frontLimit, room)
        // The rear brakes are proportioned for a corner whatever the car is doing: locking them is the handbrake's job.
        val rearCap = if (brakeForce > 0f) p.rearLimit else max(p.rearLimit, room)
        frontLong = frontLong.coerceIn(-frontGrip * frontCap, frontGrip * frontCap)
        rearLong = rearLong.coerceIn(-rearGrip * rearCap, rearGrip * rearCap)

        // Sideways: each axle pushes back against its slip angle, with whatever grip is left over.
        val stiff = if (surface.grip > 0.9f) p.tyreStiffTarmac else p.tyreStiffLoose
        val ref = max(abs(vF), LOW_SPEED)
        val frontSide = vR - yawRate * p.frontAxle
        val rearSide = vR + yawRate * p.rearAxle
        val frontSlip = atan2(frontSide, ref) - steerAngle * dir
        val rearSlip = atan2(rearSide, ref)
        var frontLat = -tyre(frontSlip, stiff) * left(frontGrip, frontLong)
        var rearLat: Float
        if (handbrake) {
            // Locked wheels just drag against the way they are sliding.
            val slide = hypot(vF, rearSide)
            if (slide > 0.3f) {
                rearLong = -rearGrip * 0.9f * vF / slide
                rearLat = -rearGrip * HANDBRAKE_SIDE * rearSide / slide
            } else {
                rearLong = (-vF * p.mass / dt * 0.5f).coerceIn(-rearGrip, rearGrip)
                rearLat = 0f
            }
        } else {
            rearLat = -tyre(rearSlip, stiff * p.rearStiff) * left(rearGrip, rearLong) * p.rearGrip
        }
        // At a crawl the slip angles are noise; fade the side forces into plain damping.
        if (v < LOW_SPEED) {
            val f = v / LOW_SPEED
            frontLat = frontLat * f - frontSide * p.mass * 2f * (1f - f)
            rearLat = rearLat * f - rearSide * p.mass * 2f * (1f - f)
        }

        val cs = cos(steerAngle)
        val sn = sin(steerAngle)
        var forceF = frontLong * cs - frontLat * sn + rearLong
        val forceR = frontLong * sn + frontLat * cs + rearLat
        var torque = -(frontLong * sn + frontLat * cs) * p.frontAxle + rearLat * p.rearAxle
        torque += stabilityTorque(dt, v, vF, vR, mu, handbrake)

        // Everything that only ever slows the car.
        val resist = p.aeroDrag * vF * abs(vF) + (surface.drag + extraDrag) * p.mass * vF +
            (if (abs(vF) > 0.2f) dir * (ROLLING + (if (throttle <= 0f) ENGINE_BRAKE else 0f)) * p.mass else 0f)
        forceF -= resist
        forceF -= weight * grade

        var aF = forceF / p.mass
        val aR = forceR / p.mass
        // Held on the brakes at rest: do not creep.
        val held = (brake > 0f && driveForce == 0f) || handbrake
        if (held && abs(vF) < 0.3f && abs(weight * grade) < (frontGrip + rearGrip)) {
            aF = -vF / dt
        } else if (abs(vF) < 0.2f && driveForce == 0f && abs(grade) < 0.01f) {
            aF = -vF / dt
        }

        forwardAccel += (aF - forwardAccel) * min(1f, dt * 12f)
        lateralAccel += (aR - lateralAccel) * min(1f, dt * 12f)

        vx += (aF * fx + aR * fy) * dt
        vy += (aF * fy - aR * fx) * dt
        yawRate += torque / p.yawInertia * dt
        if (v < LOW_SPEED) yawRate *= 1f - min(1f, dt * 6f * (1f - v / LOW_SPEED))
        x += vx * dt
        y += vy * dt
        heading += yawRate * dt

        val rearSlide = if (handbrake && v > 2f) 1f else ((abs(rearSlip) - SLIP_ONSET) / SLIP_RANGE).coerceIn(0f, 1f)
        val frontSlide = ((abs(frontSlip) - SLIP_ONSET) / SLIP_RANGE).coerceIn(0f, 1f)
        slip = if (v < 2f) wheelspin else max(max(rearSlide, frontSlide * 0.7f), wheelspin)

        suspension(dt, surface, v)
        gearbox(abs(vF))
    }

    /**
     * Yaw damping that grows with speed, and an assist that pushes back once the body slides
     * further than the surface allows ([SLIDE_TARMAC] on tarmac, more on loose ground). Off while
     * the handbrake is held, and eased back in after it is let go, so a pull still swings the car.
     */
    private fun stabilityTorque(dt: Float, v: Float, vF: Float, vR: Float, mu: Float, handbrake: Boolean): Float {
        val p = spec
        if (p.stability <= 0f || v < ASSIST_FROM || vF <= 0f) return 0f
        val gain = p.stability * assist * min(1f, (v - ASSIST_FROM) / ASSIST_RAMP)
        if (gain <= 0f) return 0f
        val beta = atan2(vR, vF)
        val allowed = SLIDE_TARMAC + (1f - min(1f, mu)) * SLIDE_LOOSE
        // A positive slide (going right of where it points) grows when the car spins anticlockwise.
        val excess = abs(beta) - allowed
        var yawAccel = -yawRate * YAW_DAMP * min(1f, v / 30f)
        // Only ever lean against a spin that is making the slide worse, and never so hard that it
        // turns the car back: once the rotation stops the tyres straighten things out themselves.
        if (excess > 0f && yawRate * beta > 0f) {
            val push = yawRate * SPIN_DAMP * min(1f, excess / 0.1f) + sign(beta) * excess * SLIDE_PUSH
            yawAccel -= sign(yawRate) * min(abs(push), abs(yawRate) / dt * 0.5f)
        }
        return yawAccel * gain * p.yawInertia
    }

    /** Normalised tyre force for a slip angle: rises to 1, then eases back as the tyre lets go. */
    private fun tyre(slipAngle: Float, stiff: Float): Float = sin(spec.tyreShape * atan(stiff * slipAngle))

    /** Sideways grip left once [used] is spent on driving or braking; never quite nothing. */
    private fun left(grip: Float, used: Float): Float {
        val share = (used / grip).coerceIn(-1f, 1f)
        return grip * max(0.35f, sqrt(1f - share * share))
    }

    private fun suspension(dt: Float, surface: Surface, v: Float) {
        travelled += v * dt
        val rollTarget = -lateralAccel * ROLL_PER_ACCEL
        val pitchTarget = forwardAccel * PITCH_PER_ACCEL
        rollRate += ((rollTarget - roll) * SPRING - rollRate * DAMPER) * dt
        pitchRate += ((pitchTarget - pitch) * SPRING - pitchRate * DAMPER) * dt
        roll += rollRate * dt
        pitch += pitchRate * dt
        // The road shakes the body more the rougher and faster it gets.
        val bump = surface.rough * min(1f, v / 20f) * (sin(travelled * 1.7f) + sin(travelled * 4.3f + 1f)) * 0.018f
        heaveRate += ((bump - heave) * SPRING * 2f - heaveRate * DAMPER) * dt
        heave += heaveRate * dt
    }

    /** How far each wheel has moved up into its arch, in metres: front-left, front-right, rear-left, rear-right. */
    fun wheelTravel(out: FloatArray) {
        val r = roll * spec.trackWidth / 2f
        val f = pitch * spec.frontAxle
        val b = pitch * spec.rearAxle
        out[0] = -heave - r - f
        out[1] = -heave + r - f
        out[2] = -heave - r + b
        out[3] = -heave + r + b
    }

    private fun gearbox(v: Float) {
        var g = 0
        while (g < GEAR_TOPS.size - 1 && v > GEAR_TOPS[g] * (if (g + 1 < gear) 0.9f else 1f)) g++
        gear = g + 1
        val low = if (g == 0) 0f else GEAR_TOPS[g - 1] * 0.72f
        rpm = (((v - low) / (GEAR_TOPS[g] - low)) * 0.85f + 0.15f + wheelspin * 0.25f).coerceIn(0.12f, 1f)
    }

    private fun approach(from: Float, to: Float, maxDelta: Float): Float =
        if (abs(to - from) <= maxDelta) to else from + sign(to - from) * maxDelta

    companion object {
        const val G = 9.81f
        private const val LOW_SPEED = 2.5f
        private const val ROLLING = 0.16f
        private const val ENGINE_BRAKE = 0.75f
        /** A locked rear axle's sideways hold against its sliding grip: low, so a pull swings the tail. */
        private const val HANDBRAKE_SIDE = 0.4f
        private const val STRAIGHT_LIMIT = 0.97f
        /** Share of the front tyres' grip kept back from the brakes at full lock. */
        private const val BRAKE_STEER_SHARE = 0.6f
        private const val CATCH_FULL_SPEED = 16f
        /** How fast full lock follows a change of surface (radians of peak slip a second). */
        private const val LOCK_EASE = 0.5f
        private const val CATCH_MAX_SLIDE = 0.5f
        private const val ASSIST_FROM = 5f
        private const val ASSIST_RAMP = 7f
        private const val ASSIST_RETURN = 1.2f
        private const val SLIDE_TARMAC = 0.12f
        private const val SLIDE_LOOSE = 0.3f
        private const val SLIDE_PUSH = 10f
        private const val SPIN_DAMP = 5f
        private const val YAW_DAMP = 0.08f
        private const val SLIP_ONSET = 0.13f
        private const val SLIP_RANGE = 0.3f
        private const val ROLL_PER_ACCEL = 0.0065f
        private const val PITCH_PER_ACCEL = 0.0045f
        private const val SPRING = 90f
        private const val DAMPER = 11f
        val GEAR_TOPS = floatArrayOf(10f, 18f, 27f, 37f, 60f)
    }
}
