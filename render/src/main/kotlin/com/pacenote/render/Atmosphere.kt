package com.pacenote.render

import com.pacenote.core.game.Environment
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The look of the sky and the light for a time of day and weather: sky gradient, sun, ambient
 * light, the hazy backdrop on the horizon, and how wet or snowed-over the ground is. Values
 * ease towards their target, so weather that turns mid-stage fades in rather than snapping.
 */
internal class Atmosphere {
    val zenith = FloatArray(3)
    val horizon = FloatArray(3)
    val glow = FloatArray(3)
    val sunDir = FloatArray(3)
    val sunColor = FloatArray(3)
    val ambSky = FloatArray(3)
    val ambGround = FloatArray(3)
    val backdrop = FloatArray(4)
    val ridge = FloatArray(4)
    /** x: where fog starts as a share of sight; y: stars; z: headlight strength; w: window glow. */
    val misc = FloatArray(4)
    /** x: wetness, y: snow cover, z: sun disc strength. */
    val ground = FloatArray(3)
    /** Lit cloud colour rgb, and how much of the sky it covers. */
    val cloud = FloatArray(4)
    /** Colour grade: exposure, saturation, contrast (0..1 of an S-curve), haze warmth. */
    val tone = FloatArray(4)
    /** Grade: what the shadows are lifted towards, and what the highlights are multiplied by. */
    val lift = FloatArray(3)
    val gain = FloatArray(3)
    /** x: density of the low haze in the hollows, y: 1 / its thickness in metres, z: overcast deck amount, w: sun power. */
    val air = FloatArray(4)

    // Linear-light versions of the display-authored colours, scaled to their intensity: what the shaders are given.
    val sunL = FloatArray(3)
    val ambSkyL = FloatArray(3)
    val ambGroundL = FloatArray(3)
    val zenithL = FloatArray(3)
    val horizonL = FloatArray(3)
    val glowL = FloatArray(3)
    val backdropL = FloatArray(3)
    val cloudL = FloatArray(3)

    private val all = arrayOf(zenith, horizon, glow, sunDir, sunColor, ambSky, ambGround, backdrop, ridge, misc, ground, cloud, tone, lift, gain, air)
    private val target = Array(all.size) { FloatArray(all[it].size) }
    private var primed = false

    fun reset() {
        primed = false
    }

    fun update(time: TimeOfDay, weather: Weather, env: Environment, dt: Float) {
        computeTarget(time, weather, env)
        val k = if (primed) 1f - exp(-dt * 0.9f) else 1f
        primed = true
        for (i in all.indices) {
            val a = all[i]; val t = target[i]
            for (j in a.indices) a[j] += (t[j] - a[j]) * k
        }
        val sp = air[3]
        lin(sunColor, sunL, sp)
        lin(ambSky, ambSkyL, 1f)
        lin(ambGround, ambGroundL, 1f)
        lin(zenith, zenithL, 1f)
        lin(horizon, horizonL, 1f)
        lin(glow, glowL, 2.5f)
        lin(backdrop, backdropL, 1f)
        lin(cloud, cloudL, 1.15f)
    }

    private fun lin(src: FloatArray, out: FloatArray, k: Float) {
        for (j in 0 until 3) out[j] = Math.pow(src[j].coerceAtLeast(0f).toDouble(), 2.2).toFloat() * k
    }

    private fun set(i: Int, r: Float, g: Float, b: Float) {
        val t = target[i]; t[0] = r; t[1] = g; t[2] = b
    }

    /** Compass direction (unit x, y) the sun's light travels along the ground, and its elevation, for a time of day. */
    fun sunFor(time: TimeOfDay, out: FloatArray) {
        computeTarget(time, Weather.CLEAR, Environment.COUNTRYSIDE)
        val x = target[3][0]; val y = target[3][1]
        val l = kotlin.math.sqrt(x * x + y * y)
        out[0] = -x / l; out[1] = -y / l; out[2] = kotlin.math.asin(target[3][2].coerceIn(-1f, 1f))
    }

    private fun computeTarget(time: TimeOfDay, weather: Weather, env: Environment) {
        val elevation: Float
        val azimuth = 3.75f
        when (time) {
            TimeOfDay.DAY -> {
                set(0, 0.24f, 0.46f, 0.84f); set(1, 0.72f, 0.83f, 0.93f); set(2, 0.16f, 0.14f, 0.08f)
                set(4, 0.92f, 0.88f, 0.78f); set(5, 0.50f, 0.56f, 0.66f); set(6, 0.30f, 0.30f, 0.25f)
                elevation = 0.86f
            }
            TimeOfDay.DUSK -> {
                set(0, 0.19f, 0.26f, 0.46f); set(1, 0.95f, 0.66f, 0.42f); set(2, 0.75f, 0.34f, 0.08f)
                set(4, 0.74f, 0.47f, 0.30f); set(5, 0.38f, 0.39f, 0.52f); set(6, 0.25f, 0.22f, 0.23f)
                elevation = 0.14f
            }
            TimeOfDay.NIGHT -> {
                set(0, 0.008f, 0.012f, 0.035f); set(1, 0.035f, 0.05f, 0.09f); set(2, 0.02f, 0.03f, 0.05f)
                set(4, 0.16f, 0.19f, 0.29f); set(5, 0.135f, 0.16f, 0.235f); set(6, 0.065f, 0.075f, 0.105f)
                elevation = 0.6f
            }
        }
        target[3][0] = cos(azimuth) * cos(elevation); target[3][1] = sin(azimuth) * cos(elevation); target[3][2] = sin(elevation)

        // Time-of-day brightness and tint for overcast skies.
        val tb = when (time) { TimeOfDay.DAY -> 1f; TimeOfDay.DUSK -> 0.5f; TimeOfDay.NIGHT -> 0.06f }
        val tr = when (time) { TimeOfDay.DAY -> 1f; TimeOfDay.DUSK -> 1.05f; TimeOfDay.NIGHT -> 0.7f }
        val tbl = when (time) { TimeOfDay.DAY -> 1f; TimeOfDay.DUSK -> 0.92f; TimeOfDay.NIGHT -> 1.25f }
        var haze = when (time) { TimeOfDay.DAY -> 0.5f; TimeOfDay.DUSK -> 0.3f; TimeOfDay.NIGHT -> 0.35f }
        var backdropStrength = 1f
        var sunDisc = when (time) { TimeOfDay.DAY -> 1.0f; TimeOfDay.DUSK -> 1.2f; TimeOfDay.NIGHT -> 0.55f }
        if (weather != Weather.CLEAR) {
            val gr: Float; val gg: Float; val gb: Float
            when (weather) {
                Weather.FOG -> { gr = 0.77f; gg = 0.79f; gb = 0.80f; backdropStrength = 0f }
                Weather.RAIN -> { gr = 0.50f; gg = 0.54f; gb = 0.59f; backdropStrength = 0.55f; haze = 0.75f }
                else -> { gr = 0.80f; gg = 0.82f; gb = 0.86f; backdropStrength = 0.25f; haze = 0.8f }
            }
            val r = gr * tb * tr; val g = gg * tb; val b = gb * tb * tbl
            set(0, r * 0.9f, g * 0.9f, b * 0.92f); set(1, r, g, b); set(2, 0f, 0f, 0f)
            // Flat light: little from the sun, more from the whole sky.
            for (j in 0 until 3) {
                target[4][j] *= 0.22f
                target[5][j] = target[5][j] * 0.55f + target[1][j] * 0.42f
                target[6][j] = target[6][j] * 0.7f + target[1][j] * 0.18f
            }
            sunDisc = 0f
        }

        // Red dust hangs in the gorge: the haze takes the colour of the rock.
        if (env == Environment.GORGE && weather == Weather.CLEAR && time == TimeOfDay.DAY) {
            set(1, 0.86f, 0.70f, 0.58f)
        }

        // Far land: the environment's colour, lit for the hour, hazed towards the horizon colour.
        val lr: Float; val lg: Float; val lb: Float
        when (env) {
            Environment.COUNTRYSIDE -> { lr = 0.30f; lg = 0.43f; lb = 0.29f; target[8][0] = 0.03f; target[8][1] = 0.045f; target[8][2] = 0.1f; target[8][3] = 0f }
            Environment.MOUNTAIN -> { lr = 0.37f; lg = 0.38f; lb = 0.44f; target[8][0] = 0.06f; target[8][1] = 0.2f; target[8][2] = 0.92f; target[8][3] = 1f }
            Environment.FOREST -> { lr = 0.15f; lg = 0.25f; lb = 0.17f; target[8][0] = 0.045f; target[8][1] = 0.04f; target[8][2] = 0.55f; target[8][3] = 0f }
            // Low brown fells all round.
            Environment.MOOR -> { lr = 0.36f; lg = 0.34f; lb = 0.27f; target[8][0] = 0.035f; target[8][1] = 0.06f; target[8][2] = 0.15f; target[8][3] = 0f }
            // Jagged red mesas.
            Environment.GORGE -> { lr = 0.56f; lg = 0.33f; lb = 0.24f; target[8][0] = 0.05f; target[8][1] = 0.17f; target[8][2] = 0.95f; target[8][3] = 0f }
            // White peaks behind the trees.
            Environment.SNOWFIELD -> { lr = 0.62f; lg = 0.68f; lb = 0.76f; target[8][0] = 0.05f; target[8][1] = 0.16f; target[8][2] = 0.75f; target[8][3] = 1f }
            // The sea: a flat horizon, a headland or two.
            Environment.COAST -> { lr = 0.22f; lg = 0.36f; lb = 0.46f; target[8][0] = 0.0f; target[8][1] = 0.025f; target[8][2] = 0.1f; target[8][3] = 0f }
        }
        val lit = when (time) { TimeOfDay.DAY -> 1f; TimeOfDay.DUSK -> 0.42f; TimeOfDay.NIGHT -> 0.05f }
        target[7][0] = lr * lit * (1f - haze) + target[1][0] * haze
        target[7][1] = lg * lit * (1f - haze) + target[1][1] * haze
        target[7][2] = lb * lit * (1f - haze) + target[1][2] * haze
        target[7][3] = backdropStrength

        target[9][0] = when (weather) { Weather.CLEAR -> 0.38f; Weather.RAIN -> 0.2f; Weather.SNOW -> 0.15f; Weather.FOG -> 0.04f }
        target[9][1] = if (time == TimeOfDay.NIGHT && weather == Weather.CLEAR) 1f else 0f
        target[9][2] = when (time) { TimeOfDay.NIGHT -> 1.9f; TimeOfDay.DUSK -> 0.75f; TimeOfDay.DAY -> if (weather == Weather.CLEAR) 0f else 0.22f }
        target[9][3] = when (time) { TimeOfDay.NIGHT -> 1f; TimeOfDay.DUSK -> 0.85f; TimeOfDay.DAY -> if (weather == Weather.CLEAR) 0f else 0.3f }
        target[10][0] = if (weather == Weather.RAIN) 1f else 0f
        target[10][1] = if (weather == Weather.SNOW) 1f else 0f
        target[10][2] = sunDisc
        when (time) {
            TimeOfDay.DAY -> { set(11, 1.0f, 1.0f, 1.0f); target[11][3] = 0.46f }
            TimeOfDay.DUSK -> { set(11, 1.0f, 0.7f, 0.46f); target[11][3] = 0.5f }
            TimeOfDay.NIGHT -> { set(11, 0.07f, 0.085f, 0.13f); target[11][3] = 0.4f }
        }
        if (weather != Weather.CLEAR) target[11][3] = 0f

        // The grade of the hour: a clean, slightly warm day; golden hour warm in the light and
        // violet in the shade; night blue and dim, with the headlights the warmest thing in it.
        val tn = target[12]; val gn = target[14]; val ai = target[15]
        when (time) {
            TimeOfDay.DAY -> { tn[0] = 0.95f; tn[1] = 1.0f; tn[2] = 0.2f; tn[3] = 0.6f; set(13, 0.012f, 0.014f, 0.024f); set(14, 1.02f, 1.0f, 0.96f); ai[3] = 2.1f }
            TimeOfDay.DUSK -> { tn[0] = 1.2f; tn[1] = 1.14f; tn[2] = 0.24f; tn[3] = 1f; set(13, 0.035f, 0.02f, 0.035f); set(14, 1.08f, 0.98f, 0.84f); ai[3] = 3.0f }
            TimeOfDay.NIGHT -> { tn[0] = 1.5f; tn[1] = 0.85f; tn[2] = 0.12f; tn[3] = 0.3f; set(13, 0.006f, 0.012f, 0.03f); set(14, 0.92f, 0.98f, 1.1f); ai[3] = 1.4f }
        }
        ai[0] = when (time) { TimeOfDay.DAY -> 0.0015f; TimeOfDay.DUSK -> 0.004f; TimeOfDay.NIGHT -> 0.002f }
        ai[1] = 0.12f
        ai[2] = 0f
        when (weather) {
            Weather.FOG -> { tn[1] *= 0.8f; tn[2] *= 0.3f; set(13, 0.03f, 0.032f, 0.036f); ai[0] = 0.02f; ai[1] = 0.08f }
            Weather.RAIN -> { tn[1] *= 0.78f; tn[2] *= 0.8f; set(14, gn[0] * 0.95f, gn[1] * 0.99f, gn[2] * 1.06f); ai[0] = 0.006f; ai[2] = 1f }
            Weather.SNOW -> { tn[1] *= 0.85f; set(14, gn[0] * 0.97f, gn[1], gn[2] * 1.04f); ai[0] = 0.005f; ai[2] = 0.7f }
            Weather.CLEAR -> {}
        }
    }
}
