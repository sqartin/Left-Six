package com.pacenote.rally.game

import android.view.View
import com.pacenote.core.game.RunView
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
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

    /**
     * Done with for good (the stage screen is closing): lets go of the stage's GPU buffers and
     * the builder thread now, rather than leaving them to the GL context's end. The default pauses.
     */
    fun release() = pause()

    /**
     * The menu's showcase: the car [carIndex] of `Garage.cars`, painted [paint] (0xRRGGBB),
     * parked on stage [stageIndex] of `Stages.all` at [time] in [weather] (golden hour by
     * default), with a slow cinematic camera: it opens close on a headlamp, pulls back over a
     * few seconds and then circles the car. No HUD is drawn by the layer. The stage is built in
     * the background (the view shows a plain dark frame until then, typically a second or two
     * on a phone) and then animates on its own, redrawing continuously while the view is
     * attached and resumed. Calling it again with other arguments switches scene; [show] (a
     * stage starting) or [stopShowcase] ends it. With [intro] false (the phone is set to remove
     * animations) the opening move is skipped and the camera starts on the orbit. The default
     * does nothing.
     */
    fun showcase(
        stageIndex: Int, carIndex: Int, paint: Int, time: TimeOfDay = TimeOfDay.DUSK, weather: Weather = Weather.CLEAR, intro: Boolean = true,
    ) {}

    /** Ends the showcase and stops the continuous redraw. The default does nothing. */
    fun stopShowcase() {}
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
