package com.pacenote.render

import com.pacenote.core.sim.CarSpec

/**
 * How far the steering wheel in the cabin turns. This is the one place the cabin's wheel is
 * mapped from the car; if the core grows its own road-wheel or rim angle, rewire [rimAngle]
 * here and nothing else changes.
 *
 * A rally car's rack is quick but the rim still turns far more than the road wheels: here the
 * car's full low-speed lock ([CarSpec.lockSlow]) is [FULL_LOCK_RIM] of rim, about 400 degrees,
 * a steering ratio near 11:1 for the default car (0.62 rad of lock). At speed the game gives less lock
 * ([CarSpec.lockAt]), so the
 * rim turns less too, as a driver's hands would. Road-wheel angle itself comes from
 * [CarSpec.roadWheelAngle] (see [FrameState.steerAngle]).
 */
object SteeringWheel {
    /** Rim angle at full lock, radians (one side). */
    const val FULL_LOCK_RIM = 7.0f
    /** The hands keep their grip this far round, then the rim turns on under them (hand over hand). */
    const val HAND_LIMIT = 1.1f

    /** Rim angle in radians, right positive, for a front-wheel angle in radians (right positive). */
    fun rimAngle(roadWheelAngle: Float, spec: CarSpec): Float {
        val lock = if (spec.lockSlow > 0.05f) spec.lockSlow else 0.56f
        return (roadWheelAngle * (FULL_LOCK_RIM / lock)).coerceIn(-FULL_LOCK_RIM * 1.1f, FULL_LOCK_RIM * 1.1f)
    }

    /** Where the gloves sit for a rim angle: with it up to [HAND_LIMIT], then they stay. */
    fun handAngle(rim: Float): Float = rim.coerceIn(-HAND_LIMIT, HAND_LIMIT)
}
