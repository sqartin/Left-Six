package com.pacenote.rally.data

import android.content.Context

/** The crew's best time on each stage, kept on the device. */
class BestTimes(context: Context) {
    private val prefs = context.getSharedPreferences("best_times", Context.MODE_PRIVATE)

    fun of(stage: Int): Float? = if (prefs.contains(key(stage))) prefs.getFloat(key(stage), 0f) else null

    /** Records [time] if it beats the stored one. Returns true when it is the new best. */
    fun submit(stage: Int, time: Float): Boolean {
        val best = of(stage)
        if (best != null && best <= time) return false
        prefs.edit().putFloat(key(stage), time).apply()
        return true
    }

    private fun key(stage: Int) = "stage_$stage"
}
