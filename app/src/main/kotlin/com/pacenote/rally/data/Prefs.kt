package com.pacenote.rally.data

import android.content.Context
import com.pacenote.core.game.Garage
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
    /** 0 behind the car, 1 on the bonnet, 2 in the driver's seat. */
    var camera: Int
        get() = store.getInt("camera", CAMERA_COCKPIT).coerceIn(0, CAMERAS - 1)
        set(value) = store.edit().putInt("camera", value.coerceIn(0, CAMERAS - 1)).apply()

    companion object {
        /** Body colours offered in the garage, 0xRRGGBB. */
        val PAINTS = intArrayOf(0xD9D4C7, 0xC8402E, 0x2F6FB0, 0xE0A21A, 0x3E7D52, 0x30343A)
        val LEVELS = floatArrayOf(0f, 0.35f, 0.7f, 1f)
        const val CAMERAS = 3
        const val CAMERA_COCKPIT = 2
    }
}
