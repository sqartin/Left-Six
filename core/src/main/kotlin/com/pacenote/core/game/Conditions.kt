package com.pacenote.core.game

import com.pacenote.core.track.Surface

enum class TimeOfDay(val sight: Float) { DAY(240f), DUSK(150f), NIGHT(62f) }

enum class Weather(val sightScale: Float) { CLEAR(1f), RAIN(0.7f), FOG(0.28f), SNOW(0.55f) }

enum class Environment { COUNTRYSIDE, MOUNTAIN, FOREST }

/** When and in what weather a stage is run. Picked in the lobby; the stage has a default. */
data class Conditions(val time: TimeOfDay, val weather: Weather) {
    companion object {
        /** How far the driver can see, in metres. The navigator's map is not affected. */
        fun sight(time: TimeOfDay, weather: Weather, stageScale: Float): Float =
            (time.sight * weather.sightScale * stageScale).coerceAtLeast(MIN_SIGHT)

        /** What a road surface turns into under this weather. */
        fun surface(road: Surface, weather: Weather): Surface = when (weather) {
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
