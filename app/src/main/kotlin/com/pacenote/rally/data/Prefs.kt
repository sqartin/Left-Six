package com.pacenote.rally.data

import android.content.Context
import com.pacenote.core.game.Garage
import com.pacenote.core.input.DriverPad
import com.pacenote.core.nav.Personality
import com.pacenote.core.net.Codec

/** What the player has chosen and typed, kept between launches. */
class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var name: String
        get() = store.getString("name", "") ?: ""
        set(value) = store.edit().putString("name", Codec.clean(value)).apply()

    /** Address of the room server, as typed. Empty until the player sets one. */
    var server: String
        get() = store.getString("server", "") ?: ""
        set(value) = store.edit().putString("server", value.trim()).apply()

    var car: Int
        get() = store.getInt("car", 0).coerceIn(0, Garage.cars.lastIndex)
        set(value) = store.edit().putInt("car", value).apply()

    var paint: Int
        get() = store.getInt("paint", 0).coerceIn(0, PAINTS.lastIndex)
        set(value) = store.edit().putInt("paint", value).apply()

    val paintColor: Int get() = PAINTS[paint]

    var personality: Personality
        get() = Personality.entries[store.getInt("navigator", 0).coerceIn(0, Personality.entries.lastIndex)]
        set(value) = store.edit().putInt("navigator", value.ordinal).apply()

    var stage: Int
        get() = store.getInt("stage", 0)
        set(value) = store.edit().putInt("stage", value).apply()

    /** 0 off, 1 quiet, 2 normal, 3 loud. */
    var engineLevel: Int
        get() = store.getInt("engine", 2)
        set(value) = store.edit().putInt("engine", value).apply()
    var effectsLevel: Int
        get() = store.getInt("effects", 2)
        set(value) = store.edit().putInt("effects", value).apply()
    var voice: Boolean
        get() = store.getBoolean("voice", true)
        set(value) = store.edit().putBoolean("voice", value).apply()
    var haptics: Boolean
        get() = store.getBoolean("haptics", true)
        set(value) = store.edit().putBoolean("haptics", value).apply()
    var reducedGraphics: Boolean
        get() = store.getBoolean("reduced", false)
        set(value) = store.edit().putBoolean("reduced", value).apply()
    /** The driver's HUD without speed, gear and progress: the driver's-seat camera has its own dials. */
    var minimalHud: Boolean
        get() = store.getBoolean("minimal_hud", true)
        set(value) = store.edit().putBoolean("minimal_hud", value).apply()

    /** Steering by the Left and Right buttons (the default), or by sliding a thumb. */
    var steering: DriverPad.Steering
        get() = if (store.getBoolean("steer_slide", false)) DriverPad.Steering.SLIDE else DriverPad.Steering.BUTTONS
        set(value) = store.edit().putBoolean("steer_slide", value == DriverPad.Steering.SLIDE).apply()

    /** How quick the steering is, Very gentle to Very quick; Normal by default. */
    var sensitivity: DriverPad.Sensitivity
        get() = DriverPad.Sensitivity.entries[
            store.getInt("steer_sensitivity", DriverPad.Sensitivity.NORMAL.ordinal).coerceIn(0, DriverPad.Sensitivity.entries.lastIndex)
        ]
        set(value) = store.edit().putInt("steer_sensitivity", value.ordinal).apply()

    /** The last room server that answered: kept to fill in the online screen next time. */
    var lastGoodServer: String
        get() = store.getString("server_good", "") ?: ""
        set(value) = store.edit().putString("server_good", value.trim()).apply()

    companion object {
        /** Body colours offered in the garage, 0xRRGGBB. */
        val PAINTS = intArrayOf(0xD9D4C7, 0xC8402E, 0x2F6FB0, 0xE0A21A, 0x3E7D52, 0x30343A)
        val LEVELS = floatArrayOf(0f, 0.35f, 0.7f, 1f)
    }
}
