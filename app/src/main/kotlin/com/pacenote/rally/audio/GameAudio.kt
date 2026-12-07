package com.pacenote.rally.audio

import android.content.Context
import com.pacenote.audio.EngineNote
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
    /** Free revs on the line, shift cuts, the limiter and exhaust pops, over the car's own revs. */
    private val note = EngineNote()
    private var noteFor: RunView? = null
    private var lastNanos = 0L

    init {
        engine.start()
        quiet()
    }

    private var engineLevel = 1f
    private var effectsLevel = 1f
    /** 0..1: how far the car's sound is ducked under the co-driver's voice. */
    private var duck = 0f

    override fun levels(engine: Float, effects: Float) {
        engineLevel = engine
        effectsLevel = effects
        applyLevels()
    }

    private fun applyLevels() {
        engine.engineVolume = engineLevel * (1f - ENGINE_DUCK * duck)
        engine.effectsVolume = effectsLevel * (1f - EFFECTS_DUCK * duck)
    }

    override fun frame(run: RunView?, driving: Boolean, throttle: Boolean) {
        val s = engine.state
        // Never the mixer's own pause: that would silence the buttons of the pause menu too.
        s.paused = false
        if (run == null || run.paused || run.result != null) {
            lastNanos = 0L
            quiet()
            return
        }
        s.engineOn = true
        if (noteFor !== run) {
            noteFor = run
            note.reset()
        }
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastNanos = now
        // Under a spoken note the engine and tyres step back, so the call is clear over them.
        val wantDuck = if (voice.speaking) 1f else 0f
        val was = duck
        duck += (wantDuck - duck) * (1f - kotlin.math.exp(-dt * if (wantDuck > duck) 14f else 4f))
        if (kotlin.math.abs(duck - was) > 0.002f) applyLevels()
        // The navigator's phone does not know the pedal; off the brake it is taken as on the gas.
        val gas = if (driving) throttle else !run.braking && run.speed > 1f
        val events = note.update(dt, run.rpm, gas, run.speed, run.gear)
        if (events and EngineNote.SHIFT != 0) engine.play(Shot.SHIFT, 0.55f)
        if (events and EngineNote.BACKFIRE != 0) engine.play(Shot.BACKFIRE, 0.5f + 0.4f * note.rpm)
        s.rpm = note.rpm
        s.throttle = if (driving) note.throttle else note.throttle * 0.7f
        s.speed = run.speed
        s.slip = run.slip
        s.wheelspin = if (throttle && run.speed < 6f) run.slip else 0f
        s.surface = when {
            run.inWater -> Ground.WATER
            // Ice is near silent under the tyres: closest to wet tarmac.
            run.surface == com.pacenote.core.track.Surface.ICE -> Ground.WET
            else -> Ground.entries[run.surface.ordinal.coerceAtMost(Ground.entries.lastIndex)]
        }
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

    private companion object {
        const val ENGINE_DUCK = 0.45f
        const val EFFECTS_DUCK = 0.3f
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
