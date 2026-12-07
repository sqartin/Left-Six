package com.pacenote.audio

import kotlin.math.exp
import kotlin.math.max

/**
 * What the engine sounds like it is doing, as opposed to what the simulation says it is doing.
 * The car's own revs follow road speed through the gearbox; on top of that this adds the things
 * a listener expects from a rally car and the simulation has no reason to model: revving on the
 * line with the gas held, a brief cut in the drive on each upshift, the limiter bouncing at the
 * top of a gear and a pop or two from the exhaust when the gas comes off from high revs.
 *
 * Purely cosmetic: it reads the run and feeds [SoundState], it never touches the simulation.
 * Called on the game thread once a frame. [update] returns a mask of [SHIFT] and [BACKFIRE] for
 * the one-shots to fire this frame.
 */
class EngineNote {
    /** Engine speed to play, 0..1. */
    var rpm = 0f; private set
    /** Throttle to play, 0..1. */
    var throttle = 0f; private set

    private var base = 0f
    private var free = 0f
    private var lastGear = 0
    private var cut = 0f
    private var limiter = 0f
    private var held = 0f
    private var wasGas = false
    private var popLeft = 0f
    private var primed = false

    fun reset() {
        primed = false
        free = 0f; cut = 0f; limiter = 0f; held = 0f; wasGas = false; popLeft = 0f
    }

    fun update(dt: Float, carRpm: Float, gas: Boolean, speed: Float, gear: Int): Int {
        var events = 0
        if (!primed) {
            primed = true
            base = carRpm; rpm = carRpm; lastGear = gear
            throttle = if (gas) 1f else 0f
            wasGas = gas
            return 0
        }
        if (gear > lastGear && gas) {
            events = events or SHIFT
            cut = CUT_SECONDS
        }
        lastGear = gear

        // Standing (on the line, or stuck) with the gas held: the revs rise as in neutral.
        val standing = speed < STANDING
        val freeTarget = if (gas && standing) FREE_REV else 0f
        free += (freeTarget - free) * (1f - exp(-dt * if (freeTarget > free) FREE_RISE else FREE_FALL))
        val target = max(carRpm, free).coerceIn(0f, 1f)
        base += (target - base) * (1f - exp(-dt * FOLLOW))

        // The limiter: a fast saw on the revs and the drive while pinned at the top.
        var dip = 0f
        if (gas && target >= LIMIT) {
            limiter += dt * LIMITER_HZ
            if (limiter >= 1f) limiter -= 1f
            dip = if (limiter < 0.5f) LIMIT_DIP else 0f
        } else {
            limiter = 0f
        }
        rpm = (base - dip).coerceIn(0f, 1f)

        if (gas) held += dt
        if (wasGas && !gas) {
            if (held > POP_HELD && base > POP_RPM) {
                events = events or BACKFIRE
                popLeft = SECOND_POP
            }
            held = 0f
        }
        if (gas) popLeft = 0f
        if (popLeft > 0f) {
            popLeft -= dt
            if (popLeft <= 0f) events = events or BACKFIRE
        }
        wasGas = gas

        throttle = when {
            cut > 0f -> CUT_THROTTLE
            !gas -> 0f
            dip > 0f -> CUT_THROTTLE
            else -> 1f
        }
        if (cut > 0f) cut -= dt
        return events
    }

    companion object {
        const val SHIFT = 1
        const val BACKFIRE = 2

        private const val CUT_SECONDS = 0.11f
        private const val CUT_THROTTLE = 0.15f
        private const val STANDING = 2f
        private const val FREE_REV = 0.82f
        private const val FREE_RISE = 4f
        private const val FREE_FALL = 3f
        private const val FOLLOW = 14f
        private const val LIMIT = 0.97f
        private const val LIMITER_HZ = 9f
        private const val LIMIT_DIP = 0.06f
        private const val POP_HELD = 0.3f
        private const val POP_RPM = 0.6f
        private const val SECOND_POP = 0.14f
    }
}
