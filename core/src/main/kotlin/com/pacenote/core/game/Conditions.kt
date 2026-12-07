package com.pacenote.core.game

import com.pacenote.core.track.Surface

enum class TimeOfDay(val sight: Float) { DAY(240f), DUSK(150f), NIGHT(62f) }

enum class Weather(val sightScale: Float) { CLEAR(1f), RAIN(0.7f), FOG(0.28f), SNOW(0.55f) }

/**
 * Where a stage is: the renderer builds the land, the trees and the light from this. New places go
 * at the end.
 */
enum class Environment {
    COUNTRYSIDE, MOUNTAIN, FOREST,
    /** Open heather moor: rolling, bare, stone walls and tors. */
    MOOR,
    /** A red sandstone gorge: sheer walls, deep drops, scrub. */
    GORGE,
    /** Pine forest under snow. */
    SNOWFIELD,
    /** Clifftops over the sea, a harbour and a quarry. */
    COAST,
}

/** When and in what weather a stage is run. Picked in the lobby; the stage has a default. */
data class Conditions(val time: TimeOfDay, val weather: Weather) {
    companion object {
        /** How far the driver can see, in metres. The navigator's map is not affected. */
        fun sight(time: TimeOfDay, weather: Weather, stageScale: Float): Float =
            (time.sight * weather.sightScale * stageScale).coerceAtLeast(MIN_SIGHT)

        /** What a road surface turns into under this weather. */
        fun surface(road: Surface, weather: Weather): Surface = when {
            // Ice is ice: snow settles on it and rain freezes on it.
            road == Surface.ICE -> road
            else -> surfaceUnder(road, weather)
        }

        private fun surfaceUnder(road: Surface, weather: Weather): Surface = when (weather) {
            Weather.SNOW -> Surface.SNOW
            Weather.RAIN -> when (road) {
                Surface.ASPHALT -> Surface.WET
                Surface.GRAVEL -> Surface.MUD
                else -> road
            }
            else -> road
        }

        const val MIN_SIGHT = 40f
    }
}
