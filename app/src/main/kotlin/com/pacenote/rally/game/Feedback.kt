package com.pacenote.rally.game

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunView
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import kotlin.math.max
import kotlin.math.min

/**
 * The buzz in the hand. Missing hardware is simply skipped. Events ([onEvent]) give the knocks,
 * the start and the finish; [frame] gives what goes on all the time in the driver's hands: a tick
 * on each upshift and a rumble that grows with the roughness of the ground and with sliding.
 */
class Feedback(context: Context) {
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }

    var enabled = true

    private var watched: RunView? = null
    private var lastGear = 0
    private var rumbleIn = 0f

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
            EventType.COUNT_TICK -> buzz(14L, 90)
            EventType.GO -> buzz(70L, 230)
            EventType.STAGE_END -> if (event.arg == Outcome.FINISHED.ordinal) {
                pattern(longArrayOf(0, 40, 70, 40, 70, 120), intArrayOf(0, 200, 0, 200, 0, 255))
            } else {
                buzz(260L, 160)
            }
            else -> Unit
        }
    }

    /** Once a frame on the driving device, with the run on screen. */
    fun frame(run: RunView, dt: Float) {
        if (run !== watched) {
            watched = run
            lastGear = run.gear
            rumbleIn = 0f
        }
        if (!enabled || run.paused || run.phase != Phase.RUNNING) {
            lastGear = run.gear
            return
        }
        val gear = run.gear
        if (gear > lastGear) buzz(12L, 110)
        lastGear = gear

        // Rough ground and sliding: short pulses, closer together and harder the rougher it is.
        val rough = (if (run.offroad) max(run.surface.rough, 0.8f) else run.surface.rough) * min(1f, run.speed / 20f)
        val shake = max(rough, run.slip * 0.8f)
        if (run.speed < 4f || shake < RUMBLE_FROM) {
            rumbleIn = 0f
            return
        }
        rumbleIn -= dt
        if (rumbleIn <= 0f) {
            rumbleIn = RUMBLE_GAP_MAX - (RUMBLE_GAP_MAX - RUMBLE_GAP_MIN) * shake.coerceIn(0f, 1f)
            buzz(10L, (50f + 110f * shake.coerceIn(0f, 1f)).toInt())
        }
    }

    private fun buzz(millis: Long, strength: Int) {
        val v = vibrator ?: return
        try {
            v.vibrate(VibrationEffect.createOneShot(millis, strength.coerceIn(1, 255)))
        } catch (_: RuntimeException) {
            // Some devices refuse amplitude control; the game goes on without the buzz.
        }
    }

    private fun pattern(timings: LongArray, amplitudes: IntArray) {
        val v = vibrator ?: return
        try {
            v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        } catch (_: RuntimeException) {
            // As above.
        }
    }

    private companion object {
        /** Below this the ground is felt through the seat, not the phone. */
        const val RUMBLE_FROM = 0.5f
        const val RUMBLE_GAP_MIN = 0.09f
        const val RUMBLE_GAP_MAX = 0.24f
    }
}
