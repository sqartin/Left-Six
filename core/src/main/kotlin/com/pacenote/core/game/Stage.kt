package com.pacenote.core.game

import com.pacenote.core.sim.VehicleTuning
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder

enum class Medal { NONE, BRONZE, SILVER, GOLD }

/** How hard a stage is, as the stage cards show it. */
enum class Difficulty(val label: String) { EASY("Easy"), MEDIUM("Medium"), HARD("Hard"), VERY_HARD("Very hard") }

/**
 * A stage: its road, where it is, the weather it usually runs in, and how much time the crew
 * gets. Everything that makes a stage easier or harder is in here or in [tuning].
 */
class Stage(
    val index: Int,
    val name: String,
    val summary: String,
    val environment: Environment,
    val conditions: Conditions,
    /** Seconds on the clock at the start; checkpoints add more. */
    val startTime: Float,
    val goldTime: Float,
    val silverTime: Float,
    val bronzeTime: Float,
    val difficulty: Difficulty = Difficulty.MEDIUM,
    /** Scales how far the driver sees here, for closed-in places. */
    val sightScale: Float = 1f,
    /** The weather turns to this once the car has covered [weatherTurnAt] of the stage. */
    val weatherTurn: Weather? = null,
    val weatherTurnAt: Float = 0.5f,
    /** Seconds lost for driving into the blocked branch of a fork. */
    val wrongWayPenalty: Float = 5f,
    val tuning: VehicleTuning = VehicleTuning(),
    /** False for a stage whose road is new every run: its splits mean nothing from one run to the next. */
    val sameRoadEveryRun: Boolean = true,
    private val layout: (seed: Long) -> TrackBuilder,
) {
    /** The same seed always builds the same road, on every device. */
    fun buildTrack(seed: Long): Track = layout(seed).build(seed)

    fun medalFor(totalTime: Float): Medal = when {
        totalTime <= goldTime -> Medal.GOLD
        totalTime <= silverTime -> Medal.SILVER
        totalTime <= bronzeTime -> Medal.BRONZE
        else -> Medal.NONE
    }
}
