package com.pacenote.rally.game

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent

/** The buzz in the hand. Missing hardware is simply skipped. */
class Feedback(context: Context) {
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }

    var enabled = true

    /** [driving] is whether this device has the wheel: only the driver feels the car. */
    fun onEvent(event: GameEvent, driving: Boolean) {
        if (!enabled) return
        when (event.type) {
            EventType.IMPACT -> if (driving) buzz(40L + (event.value.coerceIn(0f, 1f) * 110f).toLong(), 255)
            EventType.SCRAPE -> if (driving) buzz(18L, 90)
            EventType.PENALTY, EventType.RESET -> buzz(160L, 200)
            EventType.CHECKPOINT -> buzz(28L, 140)
            EventType.CALLOUT -> if (driving) buzz(22L, 160)
            EventType.CABIN -> if (!driving) buzz(20L, 120)
            else -> Unit
        }
    }

    private fun buzz(millis: Long, strength: Int) {
        val v = vibrator ?: return
        try {
            v.vibrate(VibrationEffect.createOneShot(millis, strength))
        } catch (_: RuntimeException) {
            // Some devices refuse amplitude control; the game goes on without the buzz.
        }
    }
}
