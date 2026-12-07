package com.pacenote.rally.game

import android.view.View
import com.pacenote.core.game.RunView
import com.pacenote.core.sim.GameEvent

/** The 3D view of the stage that sits under the driver's instruments. */
interface WorldLayer {
    val view: View
    /** Which camera: 0 behind the car, 1 on the bonnet, 2 in the driver's seat. */
    var camera: Int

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
