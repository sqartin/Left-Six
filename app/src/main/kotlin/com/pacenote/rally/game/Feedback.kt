package com.pacenote.rally.game

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent

/**
 * What the phone itself does when something happens: a buzz in the hand for an impact, a beep
 * for the countdown and for a callout landing. Missing hardware is simply skipped.
 */
class Feedback(context: Context) {
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }
    private var tones: ToneGenerator? = try {
        ToneGenerator(AudioManager.STREAM_MUSIC, 55)
    } catch (_: RuntimeException) {
        null
    }

    /** [driving] is whether this device has the wheel: only the driver feels the car. */
    fun onEvent(event: GameEvent, driving: Boolean) {
        when (event.type) {
            EventType.IMPACT -> if (driving) buzz(40L + (event.value.coerceIn(0f, 1f) * 110f).toLong(), 255)
            EventType.SCRAPE -> if (driving) buzz(18L, 90)
            EventType.PENALTY -> buzz(160L, 200)
            EventType.CHECKPOINT -> {
                buzz(28L, 140)
                beep(ToneGenerator.TONE_PROP_ACK, 120)
            }
            EventType.CALLOUT -> if (driving) {
                buzz(22L, 160)
                beep(ToneGenerator.TONE_PROP_BEEP, 60)
            }
            EventType.COUNT_TICK -> beep(ToneGenerator.TONE_PROP_BEEP, 90)
            EventType.GO -> beep(ToneGenerator.TONE_PROP_BEEP2, 220)
            else -> Unit
        }
    }

    fun release() {
        tones?.release()
        tones = null
    }

    private fun buzz(millis: Long, strength: Int) {
        val v = vibrator ?: return
        try {
            v.vibrate(VibrationEffect.createOneShot(millis, strength))
        } catch (_: RuntimeException) {
            // Some devices refuse amplitude control; the game goes on without the buzz.
        }
    }

    private fun beep(tone: Int, millis: Int) {
        try {
            tones?.startTone(tone, millis)
        } catch (_: RuntimeException) {
            tones = null
        }
    }
}
