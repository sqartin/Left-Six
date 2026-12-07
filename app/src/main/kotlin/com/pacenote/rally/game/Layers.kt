package com.pacenote.rally.game

import android.view.View
import com.pacenote.core.game.RunView
import com.pacenote.core.sim.GameEvent

/**
 * The 3D view of the stage, seen from inside the car: under the driver's instruments, or, on
 * the navigator's phone, under the tablet and the switches.
 */
interface WorldLayer {
    val view: View
    /** False (the default): from the driver's seat. True: from the navigator's, the right-hand one. */
    var passenger: Boolean

    /** Hands the renderer the car and the world as they are this frame. */
    fun show(run: RunView, dt: Float)

    /**
     * Whether the world of [run] is built and on screen. Building a stage takes a phone a
     * while; until this is true the stage waits (the clock does not run), and [show] starts it.
     */
    fun ready(run: RunView): Boolean = true
    fun onEvent(event: GameEvent)
    fun pause()
    fun resume()
}

/** Everything the game makes the speaker do. */
interface GameSound {
    /** Called once a frame with the run on screen, or null outside a stage. */
    fun frame(run: RunView?, driving: Boolean, throttle: Boolean)
    fun onEvent(event: GameEvent, run: RunView)

    /** Speaks a navigator's line. */
    fun say(text: String, pitch: Float, rate: Float, urgent: Boolean)
    fun tap()

    /** Engine and everything-else volume, 0 to 1. */
    fun levels(engine: Float, effects: Float)
    fun pause()
    fun resume()
    fun release()
}
