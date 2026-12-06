package com.pacenote.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes listenable demos to `audio/build/demo/` whenever the tests run:
 * `drive.wav` (a scripted stage), `shots.wav` (every one-shot in enum order, 1.5 s apart),
 * `surfaces.wav` (a slide on each surface, 2.5 s each) and `engine.wav` (a rev sweep with gear
 * changes, engine only).
 */
class WavDump {

    private val dir = File("build/demo")

    @Test fun writeDemos() {
        dir.mkdirs()
        val files = listOf(
            write("drive.wav", drive()),
            write("shots.wav", shots()),
            write("surfaces.wav", surfaces()),
            write("engine.wav", engine()),
        )
        for (f in files) {
            println("wrote ${f.absolutePath} (${f.length() / 1024} KiB)")
            assertTrue(f.length() > 44)
        }
    }

    /** Runs a script: [frame] is called every 10 ms with the time in seconds. */
    private fun script(seconds: Double, mixer: Mixer = Mixer(), state: SoundState = SoundState(),
                       frame: (t: Double, dt: Double, m: Mixer, s: SoundState) -> Unit): ShortArray {
        val dt = Dsp.BLOCK / Dsp.SR.toDouble()
        return Dsp.render(mixer, state, seconds) { i -> frame(i * dt, dt, mixer, state) }
    }

    /** Fires [action] on the 10 ms frame that contains time [at]. */
    private inline fun at(t: Double, dt: Double, at: Double, action: () -> Unit) {
        if (t <= at && at < t + dt) action()
    }

    private fun drive(): ShortArray {
        var rpm = 0f
        var gear = 1
        return script(30.0) { t, dt, m, s ->
            // Start line: engine fires, countdown, GO.
            s.engineOn = t >= 0.5
            at(t, dt, 0.1) { m.play(Shot.DOOR_SHUT) }
            at(t, dt, 2.0) { m.play(Shot.COUNT_TICK) }
            at(t, dt, 3.0) { m.play(Shot.COUNT_TICK) }
            at(t, dt, 4.0) { m.play(Shot.COUNT_TICK) }
            at(t, dt, 5.0) { m.play(Shot.GO) }
            val racing = t >= 5.0 && t < 26.0
            val braking = (t in 11.0..12.2) || (t in 17.5..18.5) || t >= 26.0
            s.throttle = if (racing && !braking) 1f else if (t in 2.0..5.0) (0.3 + 0.3 * Math.sin(t * 9)).toFloat() else 0f
            // Revs climb in each gear, drop on the shift.
            if (racing && !braking) {
                rpm += (dt * 0.75 / gear).toFloat() + 0.004f
                if (rpm > 0.93f && gear < 5) { rpm = 0.52f; gear++ }
                rpm = rpm.coerceAtMost(0.97f)
                s.speed = (s.speed + dt.toFloat() * 9f / gear).coerceAtMost(42f)
            } else if (t >= 5.0) {
                rpm = (rpm - dt.toFloat() * 0.5f).coerceAtLeast(0.05f)
                s.speed = (s.speed - dt.toFloat() * 14f).coerceAtLeast(if (t > 26.0) 0f else 12f)
                if (rpm < 0.35f && gear > 2) { gear--; rpm = 0.7f }
            } else {
                rpm = if (t in 2.0..5.0) (0.25 + 0.2 * Math.sin(t * 9)).toFloat() else 0f
            }
            s.rpm = rpm
            s.wheelspin = if (t in 5.0..6.2) 0.9f else 0f
            // Stage: tarmac, a hairpin slide, gravel, a water splash, mud, a hit, rain.
            s.surface = when {
                t < 12.8 -> Ground.TARMAC
                t < 19.0 -> Ground.GRAVEL
                t < 19.8 -> Ground.WATER
                t < 22.5 -> Ground.MUD
                else -> Ground.WET
            }
            s.slip = when {
                t in 11.3..12.8 -> 0.9f
                t in 15.0..16.2 -> 0.7f
                t in 17.8..18.8 -> 0.8f
                t in 23.5..24.5 -> 0.6f
                else -> 0f
            }
            s.handbrake = t in 11.4..12.2
            at(t, dt, 9.0) { m.play(Shot.CALLOUT) }
            at(t, dt, 10.0) { m.play(Shot.CHECKPOINT) }
            at(t, dt, 14.0) { m.play(Shot.SCRAPE, 0.8f) }
            at(t, dt, 16.5) { m.play(Shot.ANIMAL) }
            at(t, dt, 16.9) { m.play(Shot.HORN) }
            at(t, dt, 19.0) { m.play(Shot.SPLASH) }
            at(t, dt, 21.0) { m.play(Shot.IMPACT, 1f) }
            at(t, dt, 21.4) { m.play(Shot.PENALTY) }
            s.rain = ((t - 20.0) / 3.0).coerceIn(0.0, 1.0).toFloat()
            s.wipers = t >= 21.5
            s.wind = 0.3f
            s.doorOpen = t in 24.5..25.5
            at(t, dt, 24.5) { m.play(Shot.DOOR_OPEN) }
            at(t, dt, 25.5) { m.play(Shot.DOOR_SHUT) }
            at(t, dt, 26.0) { m.play(Shot.FINISH) }
            s.paused = t in 28.0..28.5
        }
    }

    private fun shots(): ShortArray {
        val all = Shot.values()
        return script(all.size * 1.5 + 0.5, state = Dsp.quiet()) { t, dt, m, _ ->
            for (i in all.indices) at(t, dt, 0.25 + i * 1.5) { m.play(all[i]) }
        }
    }

    private fun surfaces(): ShortArray {
        val all = Ground.values()
        return script(all.size * 2.5, state = Dsp.quiet()) { t, _, _, s ->
            val i = (t / 2.5).toInt().coerceAtMost(all.size - 1)
            val local = t - i * 2.5
            s.surface = all[i]
            s.speed = if (local < 2.2) 25f else 0f
            s.slip = if (local in 0.8..1.8) 1f else 0f
        }
    }

    private fun engine(): ShortArray {
        var rpm = 0f
        var gear = 1
        return script(14.0, mixer = Mixer().apply { effectsVolume = 0f }) { t, dt, _, s ->
            if (t < 1.5) { s.throttle = 0f; rpm = 0f }
            else if (t < 11.0) {
                s.throttle = 1f
                rpm += (dt * 0.7 / gear).toFloat()
                if (rpm > 0.95f && gear < 4) { rpm = 0.5f; gear++ }
                rpm = rpm.coerceAtMost(1f)
            } else {
                s.throttle = 0f
                rpm = (rpm - dt.toFloat() * 0.45f).coerceAtLeast(0f)
            }
            s.rpm = rpm
            s.engineOn = t < 13.0
        }
    }

    private fun write(name: String, pcm: ShortArray, sampleRate: Int = Dsp.SR): File {
        val data = pcm.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (s in pcm) b.putShort(s)
        val f = File(dir, name)
        f.writeBytes(b.array())
        return f
    }
}
