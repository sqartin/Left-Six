package com.pacenote.rally.audio

import android.content.Context
import com.pacenote.audio.Ground
import com.pacenote.audio.Shot
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.RunView
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.sim.Hit
import com.pacenote.rally.game.GameSound

/** The game's sound on a real device: the synthesised car and effects, and the spoken notes. */
class GameAudio(context: Context) : GameSound {
    private val engine = AudioEngine()
    private val voice = NavigatorVoice(context)

    init {
        engine.start()
        quiet()
    }

    override fun levels(engine: Float, effects: Float) {
        this.engine.engineVolume = engine
        this.engine.effectsVolume = effects
    }

    override fun frame(run: RunView?, driving: Boolean, throttle: Boolean) {
        val s = engine.state
        // Never the mixer's own pause: that would silence the buttons of the pause menu too.
        s.paused = false
        if (run == null || run.paused || run.result != null) {
            quiet()
            return
        }
        s.engineOn = true
        s.rpm = run.rpm
        s.throttle = if (driving) (if (throttle) 1f else 0f) else if (run.braking) 0f else 0.7f
        s.speed = run.speed
        s.slip = run.slip
        s.wheelspin = if (throttle && run.speed < 6f) run.slip else 0f
        s.surface = if (run.inWater) Ground.WATER else Ground.entries[run.surface.ordinal.coerceAtMost(Ground.entries.lastIndex)]
        s.handbrake = run.handbrake
        s.doorOpen = run.doorOpen
        s.rain = run.rain
        s.wind = (run.speed / 45f).coerceIn(0f, 1f)
        s.wipers = run.wipers
    }

    private fun quiet() {
        val s = engine.state
        s.engineOn = false
        s.speed = 0f
        s.slip = 0f
        s.wheelspin = 0f
        s.rain = 0f
        s.wind = 0f
        s.wipers = false
        s.doorOpen = false
        s.handbrake = false
    }

    override fun onEvent(event: GameEvent, run: RunView) {
        when (event.type) {
            EventType.IMPACT -> {
                engine.play(Shot.IMPACT, 0.4f + 0.6f * event.value.coerceIn(0f, 1f))
                if (event.arg == Hit.ANIMAL) engine.play(Shot.ANIMAL)
            }
            EventType.SCRAPE -> engine.play(Shot.SCRAPE, 0.6f)
            EventType.CHECKPOINT -> engine.play(Shot.CHECKPOINT)
            EventType.PENALTY, EventType.RESET -> engine.play(Shot.PENALTY)
            EventType.CALLOUT -> engine.play(Shot.CALLOUT)
            EventType.FLARE -> engine.play(Shot.FLARE)
            EventType.COUNT_TICK -> engine.play(Shot.COUNT_TICK)
            EventType.GO -> engine.play(Shot.GO)
            EventType.STAGE_END -> engine.play(if (event.arg == Outcome.FINISHED.ordinal) Shot.FINISH else Shot.FAIL)
            EventType.CABIN -> when (event.arg) {
                Cabin.DOOR_OPEN -> engine.play(Shot.DOOR_OPEN)
                Cabin.DOOR_SHUT -> engine.play(Shot.DOOR_SHUT)
                Cabin.TABLET_DROP, Cabin.CLUTTER -> engine.play(Shot.TABLET_DROP)
                Cabin.TABLET_UP, Cabin.CLUTTER_CLEARED -> engine.play(Shot.PICKUP)
                Cabin.SPLASH -> engine.play(Shot.SPLASH)
                Cabin.HORN -> engine.play(Shot.HORN)
                else -> Unit
            }
            EventType.PACE -> Unit
        }
    }

    override fun say(text: String, pitch: Float, rate: Float, urgent: Boolean) = voice.speak(text, pitch, rate, urgent)

    override fun tap() = engine.play(Shot.UI_TAP)

    override fun pause() {
        voice.silence()
        engine.stop()
    }

    override fun resume() {
        if (!engine.isRunning) engine.start()
    }

    override fun release() {
        engine.stop()
        voice.shutdown()
    }
}
