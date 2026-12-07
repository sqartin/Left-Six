package com.pacenote.core.game

import kotlin.math.roundToInt

/** How numbers are worded on every screen, so both devices read the same. */
object Readout {

    /** The live clock, to the tenth, always rounding down so it never shows time that is not there. */
    fun clock(seconds: Float): String {
        val tenths = (seconds.coerceAtLeast(0f) * 10f).toInt()
        val minutes = tenths / 600
        val secs = tenths / 10 % 60
        return "$minutes:${two(secs)}.${tenths % 10}"
    }

    /** An official stage time or split, to the hundredth. */
    fun stageTime(seconds: Float): String {
        val hundredths = (seconds.coerceAtLeast(0f) * 100f).roundToInt()
        val minutes = hundredths / 6000
        val secs = hundredths / 100 % 60
        return "$minutes:${two(secs)}.${two(hundredths % 100)}"
    }

    /** A gap to another time, signed, to the hundredth: "-1.50" ahead, "+0.07" behind. */
    fun gap(seconds: Float): String {
        val hundredths = (seconds * 100f).roundToInt()
        val sign = if (hundredths < 0) "-" else "+"
        val a = kotlin.math.abs(hundredths)
        return "$sign${a / 100}.${two(a % 100)}"
    }

    fun kmh(metresPerSecond: Float): Int = (metresPerSecond * 3.6f).roundToInt()

    /** Distance to the next note: "now", then to the nearest 5 m, 10 m, or tenth of a kilometre. */
    fun distance(metres: Float): String = when {
        metres < NOW_WITHIN -> "now"
        metres < 100f -> "${(metres / 5f).roundToInt() * 5} m"
        metres < 1000f -> "${(metres / 10f).roundToInt() * 10} m"
        else -> "${(metres / 100f).roundToInt() / 10f} km"
    }

    private fun two(value: Int): String = if (value < 10) "0$value" else value.toString()

    private const val NOW_WITHIN = 12f
}
