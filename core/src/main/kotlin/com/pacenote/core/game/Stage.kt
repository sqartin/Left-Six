package com.pacenote.core.game

import com.pacenote.core.sim.VehicleTuning
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder

/** How much the driver can see, which is the whole reason there is a navigator. */
enum class Light { DUSK, NIGHT, FOG }

enum class Medal { NONE, BRONZE, SILVER, GOLD }

/**
 * A stage: its road, how far the driver can see down it, and how much time the crew gets.
 * Everything that makes a stage easier or harder is in here or in [tuning].
 */
class Stage(
    val index: Int,
    val name: String,
    val summary: String,
    val light: Light,
    /** Metres of road the driver can see. The navigator sees all of it. */
    val visibility: Float,
    /** Seconds on the clock at the start; checkpoints add more. */
    val startTime: Float,
    val goldTime: Float,
    val silverTime: Float,
    val bronzeTime: Float,
    /** Seconds lost for driving into the blocked branch of a fork. */
    val wrongWayPenalty: Float = 5f,
    val tuning: VehicleTuning = VehicleTuning(),
    private val layout: () -> TrackBuilder,
) {
    /** The same seed always builds the same road, on every device. */
    fun buildTrack(seed: Long): Track = layout().build(seed)

    fun medalFor(totalTime: Float): Medal = when {
        totalTime <= goldTime -> Medal.GOLD
        totalTime <= silverTime -> Medal.SILVER
        totalTime <= bronzeTime -> Medal.BRONZE
        else -> Medal.NONE
    }
}
