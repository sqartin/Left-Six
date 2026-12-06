package com.pacenote.core.sim

/**
 * Every number that shapes how the car drives and how much mistakes cost.
 * Units are metres, seconds and metres per second unless noted.
 *
 * The cornering model is deliberately simple: steering moves the car sideways at up to
 * [steerLatSpeed], and a turn pushes it outwards at `curvature * speed^2 * centrifugal`. The
 * fastest a turn of radius R can be held is therefore `sqrt(steerLatSpeed * R / centrifugal)`:
 * about 51 km/h for a 13 m hairpin and 109 km/h for a 60 m sweeper with the defaults.
 */
data class VehicleTuning(
    // Straight-line performance.
    val maxSpeed: Float = 46f,
    /** Acceleration from rest; it tapers linearly to zero at [maxSpeed]. */
    val accel: Float = 10.5f,
    val brakeDecel: Float = 13f,
    val coastDecel: Float = 2.2f,

    // Steering.
    /** Sideways speed at full lock once the car is rolling at [steerRefSpeed] or faster. */
    val steerLatSpeed: Float = 9.5f,
    val steerRefSpeed: Float = 12f,
    /** How fast the wheel winds on and unwinds, in full locks per second. */
    val steerRate: Float = 7f,
    val steerReturnRate: Float = 11f,
    /** Outward drift per unit of lateral acceleration. Raise it to make every turn harder. */
    val centrifugal: Float = 0.62f,
    /** Share of speed scrubbed per second at full slide. */
    val slideScrub: Float = 0.35f,

    // Surfaces: grip scales steering, drag is speed lost per second per m/s.
    val offroadGrip: Float = 0.6f,
    val offroadDrag: Float = 0.9f,
    val waterGrip: Float = 0.45f,
    val waterDrag: Float = 0.55f,

    // Car footprint.
    val carHalfWidth: Float = 0.9f,
    val carHalfLength: Float = 2f,

    // What a hit costs at [damageRefSpeed]; slower hits cost proportionally less.
    // The car is wrecked at 100.
    val damageRefSpeed: Float = 30f,
    val rockDamage: Float = 22f,
    val logDamage: Float = 18f,
    val barrierDamage: Float = 15f,
    val roadblockDamage: Float = 28f,
    val medianDamage: Float = 14f,
    val bankDamage: Float = 9f,

    // Share of speed kept after each kind of hit.
    val rockSpeedKept: Float = 0.3f,
    val logSpeedKept: Float = 0.4f,
    val barrierSpeedKept: Float = 0.45f,
    val roadblockSpeedKept: Float = 0.12f,
    val medianSpeedKept: Float = 0.4f,
    val bankSpeedKept: Float = 0.55f,
)
