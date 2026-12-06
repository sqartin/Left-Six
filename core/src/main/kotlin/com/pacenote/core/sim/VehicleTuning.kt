package com.pacenote.core.sim

/**
 * What mistakes cost. How the car drives is in [CarSpec]; this is how much it hurts.
 * The car is wrecked at 100 damage.
 */
data class VehicleTuning(
    /** A hit at this speed (m/s) does the listed damage; slower hits do proportionally less. */
    val damageRefSpeed: Float = 30f,
    val rockDamage: Float = 22f,
    val logDamage: Float = 18f,
    val barrierDamage: Float = 15f,
    val roadblockDamage: Float = 28f,
    val medianDamage: Float = 14f,
    val bankDamage: Float = 9f,
    val animalDamage: Float = 7f,
    val cliffDamage: Float = 12f,

    /** Share of speed kept after each kind of hit. */
    val rockSpeedKept: Float = 0.3f,
    val logSpeedKept: Float = 0.4f,
    val barrierSpeedKept: Float = 0.45f,
    val roadblockSpeedKept: Float = 0.12f,
    val medianSpeedKept: Float = 0.4f,
    val animalSpeedKept: Float = 0.75f,

    /** Share of engine power lost at 100 damage. */
    val powerLostWhenWrecked: Float = 0.35f,
    /** Seconds added for being put back on the road after going over an edge. */
    val resetPenalty: Float = 4f,
)
