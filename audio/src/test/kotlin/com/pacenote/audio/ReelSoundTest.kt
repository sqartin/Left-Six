package com.pacenote.audio

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The car's sound for the store's promo reel (`store/reels/`). The render module's `ReelTest`
 * writes each clip's car frame by frame to `<clip>.csv` (revs, gear, pedals, speed, slide,
 * surface, events); this plays those frames through the game's own [EngineNote] and [Mixer],
 * the way the app's GameAudio does on a phone, and writes `<clip>.wav` next to the footage.
 *
 * Only runs when asked: `gradle :audio:test --tests '*ReelSoundTest*' -Preel=<dir>`.
 */
class ReelSoundTest {

    private val dir = System.getProperty("reel.dir")?.takeIf { it.isNotBlank() }

    @Test
    fun sounds() {
        assumeTrue("only with -Preel=<dir>", dir != null)
        val clips = File(dir!!, "clips")
        for (csv in clips.listFiles { f -> f.name.endsWith(".csv") }.orEmpty().sortedBy { it.name }) {
            val pcm = render(csv)
            val wav = File(clips, csv.name.removeSuffix(".csv") + ".wav")
            write(wav, pcm)
            println("REEL sound ${wav.name}: ${pcm.size / Dsp.SR.toFloat()} s, rms ${"%.0f".format(Dsp.rms(pcm))}")
            assertTrue(Dsp.rms(pcm) > 100)
        }
    }

    private class Row(val c: List<String>) {
        fun f(i: Int) = c[i].toFloat()
        val speed get() = f(4)
        val gear get() = c[6].toInt()
        val rpm get() = f(7)
        val gas get() = c[8] == "1"
        val handbrake get() = c[10] == "1"
        val slip get() = f(11)
        val surface get() = c[13]
        val water get() = c[14] == "1"
        val rain get() = f(15)
        val door get() = c[16] == "1"
        val phase get() = c[19]
        val events get() = c[20].split(' ').filter { it.isNotBlank() }
    }

    private fun render(csv: File): ShortArray {
        val rows = csv.readLines().drop(1).filter { it.isNotBlank() && !it.startsWith("#") }.map { Row(it.split(',')) }
        val mixer = Mixer(Dsp.SR)
        val state = SoundState()
        val note = EngineNote()
        val perFrame = Dsp.SR / FPS
        val out = ShortArray(rows.size * perFrame)
        val block = ShortArray(perFrame)
        val dt = 1f / FPS

        fun apply(r: Row, fire: Boolean) {
            val ended = r.phase == "ENDED"
            val gas = r.gas && !ended
            val events = note.update(dt, r.rpm, gas, r.speed, r.gear)
            if (fire) {
                if (events and EngineNote.SHIFT != 0) mixer.play(Shot.SHIFT, 0.55f)
                if (events and EngineNote.BACKFIRE != 0) mixer.play(Shot.BACKFIRE, 0.5f + 0.4f * note.rpm)
                for (e in r.events) {
                    val p = e.split(':')
                    val arg = p[1].toInt()
                    val value = p[2].toFloat()
                    when (p[0]) {
                        "IMPACT" -> mixer.play(Shot.IMPACT, 0.4f + 0.6f * value.coerceIn(0f, 1f))
                        "SCRAPE" -> mixer.play(Shot.SCRAPE, 0.6f)
                        "CHECKPOINT" -> mixer.play(Shot.CHECKPOINT)
                        "CALLOUT" -> mixer.play(Shot.CALLOUT)
                        "STAGE_END" -> mixer.play(if (arg == 0) Shot.FINISH else Shot.FAIL)
                        "CABIN" -> if (arg == 6) mixer.play(Shot.SPLASH)
                    }
                }
            }
            state.engineOn = true
            state.rpm = note.rpm
            state.throttle = note.throttle
            state.speed = r.speed
            state.slip = r.slip
            state.wheelspin = if (gas && r.speed < 6f) r.slip else 0f
            state.surface = when {
                r.water -> Ground.WATER
                r.surface == "ICE" -> Ground.WET
                r.surface == "FORD" -> Ground.WATER
                r.surface == "ASPHALT" -> Ground.TARMAC
                else -> Ground.valueOf(r.surface)
            }
            state.handbrake = r.handbrake
            state.doorOpen = r.door
            state.rain = r.rain
            state.wind = (r.speed / 45f).coerceIn(0f, 1f)
        }

        // A second on the first frame, thrown away, so the engine and the tyres are already up to speed.
        repeat(FPS) { apply(rows[0], fire = false); mixer.render(block, perFrame, state) }
        for ((i, r) in rows.withIndex()) {
            apply(r, fire = true)
            mixer.render(block, perFrame, state)
            System.arraycopy(block, 0, out, i * perFrame, perFrame)
        }
        return out
    }

    private fun write(file: File, pcm: ShortArray) {
        val data = pcm.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(Dsp.SR).putInt(Dsp.SR * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (s in pcm) b.putShort(s)
        file.writeBytes(b.array())
    }

    private companion object {
        const val FPS = 30
    }
}
