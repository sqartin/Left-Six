package com.pacenote.audio

import com.pacenote.audio.Dsp.SR
import com.pacenote.audio.Dsp.render
import com.pacenote.audio.Dsp.rms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

class MixerTest {

    private fun driving() = SoundState().apply { rpm = 0.5f; throttle = 1f; speed = 20f }

    private fun assertAllZero(x: ShortArray, what: String) {
        for (i in x.indices) if (x[i].toInt() != 0) fail("$what: sample $i is ${x[i]}")
    }

    // ------------------------------------------------------------------ basics

    @Test fun engineOnIsNotSilent() {
        val out = render(Mixer(), SoundState(), 1.0)
        assertTrue("idle rms ${rms(out)}", rms(out, SR / 2) > 300.0)
    }

    @Test fun engineOffAndNothingHappeningIsSilent() {
        val out = render(Mixer(), Dsp.quiet(), 0.5)
        assertAllZero(out, "idle scene")
    }

    @Test fun pausedIsExactSilenceAndResumes() {
        val m = Mixer()
        val s = driving().apply { slip = 1f; rain = 1f; wipers = true; wind = 1f }
        assertTrue(rms(render(m, s, 0.5)) > 500.0)
        s.paused = true
        m.play(Shot.HORN)
        assertAllZero(render(m, s, 0.5), "paused")
        s.paused = false
        val after = render(m, s, 0.5)
        assertTrue("resumed", rms(after) > 500.0)
        // Resume fades in rather than jumping straight to full level.
        assertTrue("fade-in start ${after[0]}", abs(after[0].toInt()) < 2000)
    }

    @Test fun shotsTriggeredWhilePausedDoNotFireOnResume() {
        val m = Mixer()
        val s = Dsp.quiet().apply { paused = true }
        m.play(Shot.HORN)
        render(m, s, 0.1)
        s.paused = false
        assertAllZero(render(m, s, 0.5), "after resume")
    }

    @Test fun zeroVolumesAreExactSilence() {
        val s = driving().apply { slip = 1f; rain = 1f }
        val master = Mixer().apply { masterVolume = 0f }
        master.play(Shot.IMPACT)
        assertAllZero(render(master, s, 0.5), "master 0")

        val buses = Mixer().apply { engineVolume = 0f; effectsVolume = 0f }
        buses.play(Shot.IMPACT)
        assertAllZero(render(buses, s, 0.5), "buses 0")

        // Muting mid-stream is honoured from the very next block.
        val live = Mixer()
        assertTrue(rms(render(live, s, 0.3)) > 500.0)
        live.masterVolume = 0f
        assertAllZero(render(live, s, 0.3), "muted live")
    }

    @Test fun busVolumesAreIndependent() {
        val s = driving().apply { surface = Ground.GRAVEL; slip = 0.8f }
        val both = rms(render(Mixer(), s, 1.0), SR / 2)
        val engineOnly = rms(render(Mixer().apply { effectsVolume = 0f }, s, 1.0), SR / 2)
        val fxOnly = rms(render(Mixer().apply { engineVolume = 0f }, s, 1.0), SR / 2)
        assertTrue(engineOnly > 300.0 && fxOnly > 300.0)
        assertTrue("$both vs $engineOnly / $fxOnly", both > engineOnly * 1.05 && both > fxOnly * 1.05)
        val halfFx = rms(render(Mixer().apply { engineVolume = 0f; effectsVolume = 0.5f }, s, 1.0), SR / 2)
        assertTrue("half fx $halfFx of $fxOnly", halfFx < fxOnly * 0.75 && halfFx > fxOnly * 0.3)
    }

    @Test fun volumesAreClamped() {
        val m = Mixer()
        m.masterVolume = 5f; m.engineVolume = -1f; m.effectsVolume = Float.NaN
        assertEquals(1f, m.masterVolume, 0f)
        assertEquals(0f, m.engineVolume, 0f)
        assertEquals(0f, m.effectsVolume, 0f)
    }

    @Test fun sameInputsGiveSameOutput() {
        val a = Mixer(); val b = Mixer()
        val s = driving().apply { slip = 0.5f; rain = 0.6f; wipers = true }
        val oa = render(a, s, 1.0) { if (it == 20) a.play(Shot.SPLASH) }
        val ob = render(b, s, 1.0) { if (it == 20) b.play(Shot.SPLASH) }
        assertTrue(oa.contentEquals(ob))
    }

    @Test fun frameCountSmallerThanBufferLeavesTheRestAlone() {
        val out = ShortArray(100) { 1234 }
        Mixer().render(out, 40, driving())
        for (i in 40 until 100) assertEquals(1234, out[i].toInt())
        Mixer().render(out, 0, driving())
    }

    @Test fun otherSampleRatesWork() {
        for (rate in intArrayOf(22050, 48000)) {
            val m = Mixer(rate)
            val out = render(m, SoundState().apply { rpm = 1f; throttle = 1f }, 1.5)
            val spec = Dsp.averageSpectrum(out, 8192, rate / 2)
            val hz = Dsp.peakHz(spec, 30.0, 1000.0, rate)
            assertEquals("redline at $rate Hz", Mixer.REDLINE_HZ.toDouble(), hz, 16.0)
        }
    }

    // ------------------------------------------------------------------ limiter

    private fun maxedOut() = SoundState().apply {
        rpm = 1f; throttle = 1f; speed = 80f; slip = 1f; wheelspin = 1f; handbrake = true
        doorOpen = true; rain = 1f; wind = 1f; wipers = true
    }

    private fun renderMaxed(m: Mixer, s: SoundState): ShortArray {
        val shots = Shot.values()
        return render(m, s, 4.0) { block ->
            // Keep all eight voices busy with the loudest material.
            if (block % 3 == 0) m.play(shots[(block / 3) % shots.size], 1f)
            if (block % 5 == 0) m.play(Shot.IMPACT, 1f)
            if (block % 7 == 0) m.play(Shot.HORN, 1f)
            s.surface = Ground.values()[(block / 50) % Ground.values().size]
        }
    }

    @Test fun maximumEverythingNeverWraps() {
        // Master volume is applied after the limiter, so a quarter-volume render must be the
        // full-volume render scaled by 0.25, sample for sample. Integer wrap-around anywhere
        // would break that proportionality (and would show up as huge sample-to-sample jumps).
        val loud = Mixer()
        val soft = Mixer().apply { masterVolume = 0.25f }
        val a = renderMaxed(loud, maxedOut())
        val b = renderMaxed(soft, maxedOut())
        val skip = SR / 10 // let the volume smoothing settle
        var worst = 0.0
        for (i in skip until a.size) worst = maxOf(worst, abs(a[i] * 0.25 - b[i]))
        assertTrue("limiter proportionality off by $worst", worst <= 2.0)
        val peak = Dsp.peak(a)
        println("max-everything peak $peak rms ${rms(a).toInt()}")
        assertTrue("limiter should be working hard here, peak $peak", peak > 30000)
        assertTrue(peak <= 32767)
        assertTrue("quarter volume peak ${Dsp.peak(b)}", Dsp.peak(b, skip) <= 8193)
    }

    @Test fun absurdInputsAreClampedNotPropagated() {
        val s = SoundState().apply {
            rpm = Float.NaN; throttle = Float.POSITIVE_INFINITY; speed = Float.NaN
            slip = -5f; wheelspin = 99f; rain = Float.NaN; wind = Float.NEGATIVE_INFINITY
        }
        val m = Mixer()
        m.play(Shot.IMPACT, Float.NaN); m.play(Shot.HORN, -3f); m.play(Shot.GO, 1e9f)
        render(m, s, 0.5)
        s.speed = Float.POSITIVE_INFINITY; s.rpm = 1e9f
        render(m, s, 0.5)
        // After nonsense, sane inputs still produce a sane engine.
        val sane = SoundState().apply { rpm = 1f; throttle = 1f }
        render(m, sane, 0.5)
        val out = render(m, sane, 1.0)
        val hz = Dsp.peakHz(Dsp.averageSpectrum(out), 30.0, 1000.0)
        assertEquals(Mixer.REDLINE_HZ.toDouble(), hz, 12.0)
    }

    // ------------------------------------------------------------------ engine

    private fun engineHz(rpm: Float, throttle: Float): Double {
        val m = Mixer()
        val s = SoundState().apply { this.rpm = rpm; this.throttle = throttle }
        val out = render(m, s, 2.0)
        return Dsp.peakHz(Dsp.averageSpectrum(out, 16384, SR / 2), 30.0, 2000.0)
    }

    @Test fun enginePitchRisesWithRpm() {
        for (throttle in floatArrayOf(0f, 1f)) {
            var last = 0.0
            for (step in 0..8) {
                val rpm = step / 8f
                val hz = engineHz(rpm, throttle)
                val expected = Mixer.IDLE_HZ + (Mixer.REDLINE_HZ - Mixer.IDLE_HZ) * rpm
                assertTrue("rpm $rpm throttle $throttle: $hz Hz after $last Hz", hz > last + 10.0)
                assertEquals("rpm $rpm throttle $throttle", expected.toDouble(), hz, expected * 0.06 + 3.0)
                last = hz
            }
        }
    }

    @Test fun throttleIsLouderAndBrighter() {
        val off = render(Mixer(), SoundState().apply { rpm = 0.5f; throttle = 0f }, 1.5)
        val on = render(Mixer(), SoundState().apply { rpm = 0.5f; throttle = 1f }, 1.5)
        val rOff = rms(off, SR / 2); val rOn = rms(on, SR / 2)
        assertTrue("rms $rOff -> $rOn", rOn > rOff * 1.5)
        val cOff = Dsp.centroidHz(Dsp.averageSpectrum(off, 8192, SR / 2))
        val cOn = Dsp.centroidHz(Dsp.averageSpectrum(on, 8192, SR / 2))
        assertTrue("centroid $cOff -> $cOn", cOn > cOff * 1.1)
    }

    @Test fun engineHasHarmonicsAPhoneSpeakerCanReproduce() {
        // Idle fundamental (55 Hz) is below what a phone speaker emits; the pitch must be carried
        // by harmonics above ~200 Hz as well.
        val out = render(Mixer(), SoundState().apply { rpm = 0.1f; throttle = 0.5f }, 1.5)
        val spec = Dsp.averageSpectrum(out, 8192, SR / 2)
        val total = Dsp.band(spec, 20.0, 20000.0)
        val upper = Dsp.band(spec, 200.0, 2000.0)
        assertTrue("upper share ${upper / total}", upper / total > 0.08)
    }

    @Test fun engineOffFadesToSilence() {
        val m = Mixer()
        val s = SoundState().apply { rpm = 0.5f; throttle = 1f }
        render(m, s, 0.5)
        s.engineOn = false
        val out = render(m, s, 3.0)
        assertTrue("no click on switch-off", Dsp.maxStep(out, 1, SR / 10) < 4000)
        assertAllZero(out.copyOfRange(2 * SR, 3 * SR), "engine off tail")
    }

    @Test fun parameterStepsDoNotClick() {
        // Steady-state reference: the largest sample-to-sample step the destination sound has.
        val steady = render(Mixer(), SoundState().apply { rpm = 0.9f; throttle = 1f }, 2.0)
        val steadyStep = Dsp.maxStep(steady, SR)

        val m = Mixer()
        val s = SoundState().apply { rpm = 0.2f; throttle = 1f }
        render(m, s, 1.0)
        s.rpm = 0.9f
        val up = render(m, s, 0.5)
        s.rpm = 0.2f // a gear change: revs drop
        val down = render(m, s, 0.5)
        s.throttle = 0f
        val lift = render(m, s, 0.5)
        val worst = maxOf(Dsp.maxStep(up), Dsp.maxStep(down), Dsp.maxStep(lift))
        println("rpm step: worst sample step $worst, steady-state at rpm 0.9 is $steadyStep")
        assertTrue("step $worst vs steady $steadyStep", worst <= steadyStep * 1.25 + 50)
        assertTrue("absolute bound, got $worst", worst < 5000)
        // And the pitch glides rather than jumps: 5 ms after the step it is still near the old one.
        val early = Dsp.maxStep(up, 1, SR / 200)
        assertTrue(early <= steadyStep)
    }

    @Test fun gearChangeSoundsLikeARevDropNotAJump() {
        val m = Mixer()
        val s = SoundState().apply { rpm = 0.9f; throttle = 1f }
        render(m, s, 1.0)
        s.rpm = 0.4f
        val out = render(m, s, 1.0)
        val settled = Dsp.peakHz(Dsp.spectrum(out, SR / 2, 16384), 30.0, 1000.0)
        assertEquals(Mixer.IDLE_HZ + 205.0 * 0.4, settled, 8.0)
        // Zero-crossing rate in the first 10 ms is still close to the old pitch's.
        val first = Dsp.peakHz(Dsp.spectrum(steadyAndThen(out), 0, 2048), 150.0, 400.0)
        assertTrue("first 46 ms peak $first", first > 150.0)
    }

    private fun steadyAndThen(x: ShortArray) = x.copyOfRange(0, 2048)

    @Test fun everyDiscreteStateChangeIsClickFree() {
        // Engine off so the bed is just the thing being switched. Bound: no jump bigger than
        // a quarter of full scale between neighbouring samples, at the moment of the switch.
        val m = Mixer()
        val s = Dsp.quiet().apply { speed = 30f; slip = 1f; wind = 1f }
        render(m, s, 0.5)
        val reference = Dsp.maxStep(render(m, s, 1.0))
        for (g in Ground.values()) {
            s.surface = g
            val out = render(m, s, 0.3)
            val step = Dsp.maxStep(out, 1, 512)
            assertTrue("$g switch: step $step, reference $reference", step < maxOf(reference * 2, 8000))
        }
        s.doorOpen = true
        val door = Dsp.maxStep(render(m, s, 0.3), 1, 512)
        assertTrue("door step $door", door < 12000)
        s.slip = 0f; s.speed = 0f; s.wind = 0f; s.doorOpen = false
        val stop = render(m, s, 0.3)
        assertTrue("abrupt stop ${Dsp.maxStep(stop, 1, 512)}", Dsp.maxStep(stop, 1, 512) < 12000)
    }

    // ------------------------------------------------------------------ tyres

    private fun tyres(ground: Ground, speed: Float, slip: Float, spin: Float = 0f): ShortArray {
        val s = Dsp.quiet().apply { surface = ground; this.speed = speed; this.slip = slip; wheelspin = spin }
        return render(Mixer(), s, 2.0).copyOfRange(SR / 2, 2 * SR)
    }

    @Test fun tarmacSlipScreeches() {
        val grip = Dsp.averageSpectrum(tyres(Ground.TARMAC, 25f, 0f))
        val slide = Dsp.averageSpectrum(tyres(Ground.TARMAC, 25f, 1f))
        val half = Dsp.averageSpectrum(tyres(Ground.TARMAC, 25f, 0.5f))
        val hiGrip = Dsp.band(grip, 1200.0, 4000.0)
        val hiHalf = Dsp.band(half, 1200.0, 4000.0)
        val hiSlide = Dsp.band(slide, 1200.0, 4000.0)
        assertTrue("hf energy $hiGrip -> $hiHalf -> $hiSlide", hiHalf > hiGrip * 5 && hiSlide > hiHalf * 2)
        // It is a screech: most of the sliding energy sits in the 1.2-4 kHz band.
        assertTrue("share ${hiSlide / Dsp.band(slide, 20.0, 20000.0)}", hiSlide > 0.7 * Dsp.band(slide, 20.0, 20000.0))
        val peak = Dsp.peakHz(slide, 200.0, 10000.0)
        assertTrue("screech peak $peak", peak in 1500.0..2600.0)
    }

    @Test fun gravelHasADifferentSpectrumFromTarmac() {
        val tarmac = Dsp.averageSpectrum(tyres(Ground.TARMAC, 25f, 1f))
        val gravel = Dsp.averageSpectrum(tyres(Ground.GRAVEL, 25f, 1f))
        val cT = Dsp.centroidHz(tarmac); val cG = Dsp.centroidHz(gravel)
        println("slip centroid: tarmac ${cT.toInt()} Hz, gravel ${cG.toInt()} Hz")
        assertTrue("centroids $cT vs $cG", cG < cT * 0.6)
        fun lowShare(s: DoubleArray) = Dsp.band(s, 20.0, 600.0) / Dsp.band(s, 20.0, 20000.0)
        assertTrue("low share ${lowShare(gravel)} vs ${lowShare(tarmac)}", lowShare(gravel) > 0.4 && lowShare(tarmac) < 0.15)
    }

    @Test fun looseSurfacesRumbleWithSpeedAlone() {
        val tarmacRoll = rms(tyres(Ground.TARMAC, 25f, 0f))
        for (g in arrayOf(Ground.GRAVEL, Ground.MUD, Ground.GRASS)) {
            val slow = rms(tyres(g, 5f, 0f)); val fast = rms(tyres(g, 30f, 0f)); val sliding = rms(tyres(g, 30f, 1f))
            assertTrue("$g slow $slow fast $fast", fast > slow * 2 && fast > 500.0)
            assertTrue("$g sliding $sliding vs $fast", sliding > fast * 1.2)
            assertTrue("$g louder than rolling tarmac", fast > tarmacRoll * 2)
        }
        assertEquals("standing still on gravel", 0.0, rms(tyres(Ground.GRAVEL, 0f, 0f)), 0.0)
    }

    @Test fun eachSurfaceHasItsOwnVoice() {
        val centroid = Ground.values().associateWith { Dsp.centroidHz(Dsp.averageSpectrum(tyres(it, 25f, 0.6f))) }
        println("tyre centroids: " + centroid.map { "${it.key}=${it.value.toInt()}" })
        // Snow is a soft high hiss, mud a low squelch; water is a broad wash in between.
        assertTrue("snow", centroid.getValue(Ground.SNOW) > 2000.0)
        assertTrue("mud", centroid.getValue(Ground.MUD) < 600.0)
        assertTrue("water", centroid.getValue(Ground.WATER) in 600.0..2500.0)
        val snow = rms(tyres(Ground.SNOW, 25f, 0.6f)); val gravel = rms(tyres(Ground.GRAVEL, 25f, 0.6f))
        val water = rms(tyres(Ground.WATER, 15f, 0f))
        println("tyre rms: snow ${snow.toInt()} gravel ${gravel.toInt()} water ${water.toInt()}")
        assertTrue("snow is soft", snow < gravel * 0.6)
        assertTrue("water wash", water > 800.0)
        val distinct = centroid.values.map { (it / 150).toInt() }.toSet()
        assertTrue("surfaces too alike: $centroid", distinct.size >= 6)
    }

    @Test fun wheelspinAddsNoiseEvenFromStandstill() {
        assertEquals(0.0, rms(tyres(Ground.TARMAC, 0f, 1f)), 0.0) // sliding needs speed
        assertTrue(rms(tyres(Ground.TARMAC, 0f, 0f, 1f)) > 500.0)
        assertTrue(rms(tyres(Ground.GRAVEL, 0f, 0f, 1f)) > 500.0)
        assertTrue(rms(tyres(Ground.GRAVEL, 20f, 0.3f, 1f)) > rms(tyres(Ground.GRAVEL, 20f, 0.3f, 0f)) * 1.1)
    }

    @Test fun handbrakeAtSpeedSlides() {
        val s = Dsp.quiet().apply { speed = 20f }
        val rolling = rms(render(Mixer(), s, 1.0), SR / 2)
        s.handbrake = true
        val braked = rms(render(Mixer(), s, 1.0), SR / 2)
        assertTrue("rolling $rolling handbrake $braked", braked > rolling * 2 + 100)
    }

    // ------------------------------------------------------------------ ambience

    @Test fun windGrowsWithSpeedAndRoarsWithTheDoorOpen() {
        fun wind(speed: Float, door: Boolean, ambient: Float = 0f): Double {
            val s = Dsp.quiet().apply { this.speed = speed; doorOpen = door; wind = ambient; surface = Ground.SNOW }
            val m = Mixer()
            return rms(render(m, s, 3.0), SR)
        }
        val still = wind(0f, false)
        val breeze = wind(0f, false, 1f)
        val slow = wind(10f, false); val fast = wind(30f, false)
        val doorFast = wind(30f, true)
        println("wind rms: still $still breeze ${breeze.toInt()} slow ${slow.toInt()} fast ${fast.toInt()} door ${doorFast.toInt()}")
        assertEquals(0.0, still, 0.0)
        assertTrue(breeze > 300.0)
        assertTrue(fast > slow * 1.8)
        assertTrue("door $doorFast vs $fast", doorFast > fast * 2.5)
    }

    @Test fun rainPatterScalesWithRain() {
        fun rain(amount: Float): ShortArray = render(Mixer(), Dsp.quiet().apply { rain = amount }, 3.0)
        val dry = rms(rain(0f)); val light = rms(rain(0.3f), SR); val heavy = rms(rain(1f), SR)
        println("rain rms: light ${light.toInt()} heavy ${heavy.toInt()}")
        assertEquals(0.0, dry, 0.0)
        assertTrue(light > 120.0)
        assertTrue(heavy > light * 1.6)
        // Patter, not a steady hiss: short windows vary a lot in level.
        val x = rain(0.4f)
        val win = SR / 100
        val levels = (100 until 300).map { rms(x, it * win, (it + 1) * win) }
        assertTrue("crest ${levels.max() / levels.average()}", levels.max() > levels.average() * 1.8)
        // And it lives in the highs.
        assertTrue(Dsp.centroidHz(Dsp.averageSpectrum(x, 8192, SR)) > 2500.0)
    }

    @Test fun wipersThumpEveryNineTenthsOfASecond() {
        val m = Mixer()
        val s = Dsp.quiet().apply { wipers = true }
        val out = render(m, s, 5.0)
        val win = SR / 100
        val onsets = ArrayList<Double>()
        var quietFor = 100
        for (w in 0 until out.size / win) {
            val level = rms(out, w * win, (w + 1) * win)
            if (level > 600.0) {
                if (quietFor >= 30) onsets += w * win / SR.toDouble()
                quietFor = 0
            } else quietFor++
        }
        println("wiper onsets $onsets")
        assertTrue("onsets $onsets", onsets.size in 5..6)
        assertTrue("first thump is prompt", onsets[0] < 0.05)
        for (i in 1 until onsets.size) assertEquals(0.9, onsets[i] - onsets[i - 1], 0.03)
        s.wipers = false
        assertAllZero(render(m, s, 1.5).copyOfRange(SR / 2, SR), "wipers off")
    }

    // ------------------------------------------------------------------ shots

    @Test fun everyShotIsHeardOverSilenceThenEnds() {
        for (shot in Shot.values()) {
            val m = Mixer()
            val s = Dsp.quiet()
            render(m, s, 0.1)
            m.play(shot)
            val out = render(m, s, 3.0)
            val loud = Dsp.peak(out, 0, SR / 2)
            val energy = rms(out, 0, SR / 4)
            assertTrue("$shot peak $loud rms $energy", loud > 2500 && energy > 250.0)
            assertTrue("$shot starts without a click", abs(out[0].toInt()) < 1500)
            assertAllZero(out.copyOfRange(SR * 3 / 2, out.size), "$shot tail")
        }
    }

    @Test fun everyShotAddsEnergyOverTheBedThenDecaysBackToIt() {
        val bedState = { SoundState().apply { rpm = 0.3f; throttle = 0.4f; speed = 15f; surface = Ground.GRAVEL } }
        val bed = render(Mixer(), bedState(), 4.0)
        val bedRms = rms(bed, SR, 4 * SR)
        val report = StringBuilder()
        for (shot in Shot.values()) {
            val m = Mixer()
            val s = bedState()
            render(m, s, 1.0)
            m.play(shot)
            val out = render(m, s, 3.0)
            // Loudest 20 ms window in the first 1.2 s versus the bed's own level.
            var best = 0.0
            val win = SR / 50
            for (w in 0 until 60) best = maxOf(best, rms(out, w * win, (w + 1) * win))
            val tail = rms(out, 2 * SR, 3 * SR)
            report.append("$shot +${"%.1f".format(20 * kotlin.math.log10(best / bedRms))}dB ")
            assertTrue("$shot peak window $best vs bed $bedRms", best > bedRms * 1.25)
            assertEquals("$shot tail back at bed level", bedRms, tail, bedRms * 0.08)
        }
        println("shots over driving bed (rms ${bedRms.toInt()}): $report")
    }

    @Test fun intensityScalesAShot() {
        fun level(intensity: Float): Double {
            val m = Mixer()
            m.play(Shot.IMPACT, intensity)
            return rms(render(m, Dsp.quiet(), 0.3))
        }
        val full = level(1f); val half = level(0.5f); val faint = level(0.1f)
        assertTrue("$faint < $half < $full", faint > 0.0 && faint < half * 0.4 && half < full * 0.7)
        assertEquals(0.0, level(0f), 0.0)
        assertEquals("intensity above 1 is clamped", full, level(7f), 0.0)
    }

    @Test fun shotsHaveTheShapesTheBriefAsksFor() {
        fun shot(shot: Shot, seconds: Double = 1.5): ShortArray {
            val m = Mixer(); m.play(shot)
            return render(m, Dsp.quiet(), seconds)
        }
        fun peakAt(x: ShortArray, fromSec: Double, lo: Double = 60.0, hi: Double = 6000.0) =
            Dsp.peakHz(Dsp.spectrum(x, (fromSec * SR).toInt(), 4096), lo, hi)

        // Checkpoint: two tones, the second higher.
        val cp = shot(Shot.CHECKPOINT)
        val cp1 = peakAt(cp, 0.0); val cp2 = peakAt(cp, 0.2)
        assertTrue("checkpoint $cp1 then $cp2", cp2 > cp1 * 1.3)

        // GO is higher than the countdown tick, and longer.
        val tick = shot(Shot.COUNT_TICK); val go = shot(Shot.GO)
        assertTrue(peakAt(go, 0.0) > peakAt(tick, 0.0) * 1.8)
        fun lengthOf(x: ShortArray) = x.indexOfLast { abs(it.toInt()) > 60 } / SR.toDouble()
        assertTrue(lengthOf(go) > lengthOf(tick) * 2.5)

        // Finish: three rising notes.
        val fin = shot(Shot.FINISH)
        val n1 = peakAt(fin, 0.02, 300.0, 1200.0); val n2 = peakAt(fin, 0.18, 300.0, 1200.0); val n3 = peakAt(fin, 0.40, 300.0, 1200.0)
        assertTrue("fanfare $n1 $n2 $n3", n2 > n1 * 1.15 && n3 > n2 * 1.1)

        // Fail goes down.
        val bad = shot(Shot.FAIL)
        assertTrue(peakAt(bad, 0.5, 100.0, 1000.0) < peakAt(bad, 0.02, 100.0, 1000.0) * 0.7)

        // Penalty is low.
        assertTrue(peakAt(shot(Shot.PENALTY), 0.05, 40.0, 6000.0) < 250.0)

        // Horn: ~0.5 s, sustained, two close (beating) partials around 420 Hz plus odd harmonics.
        val horn = shot(Shot.HORN)
        assertEquals(0.52, lengthOf(horn), 0.03)
        assertTrue(rms(horn, (0.40 * SR).toInt(), (0.45 * SR).toInt()) > rms(horn, (0.05 * SR).toInt(), (0.10 * SR).toInt()) * 0.5)
        val hs = Dsp.spectrum(horn, 1024, 16384)
        assertEquals(423.0, Dsp.peakHz(hs, 300.0, 460.0), 6.0)
        assertTrue("square harmonics", Dsp.band(hs, 1200.0, 1320.0) > Dsp.band(hs, 800.0, 900.0) * 3)

        // Impact: a low thump under a noise burst, over quickly.
        val hit = shot(Shot.IMPACT)
        val hitSpec = Dsp.spectrum(hit, 0, 8192)
        assertTrue(Dsp.band(hitSpec, 30.0, 200.0) > 0.0 && Dsp.band(hitSpec, 500.0, 8000.0) > Dsp.band(hitSpec, 30.0, 200.0) * 0.02)
        assertTrue(Dsp.peakHz(hitSpec, 20.0, 10000.0) < 200.0)
        assertTrue(lengthOf(hit) < 0.4)

        // Splash is broadband noise; UI sounds are tiny.
        assertTrue(Dsp.centroidHz(Dsp.spectrum(shot(Shot.SPLASH), 0, 16384)) > 700.0)
        assertTrue(lengthOf(shot(Shot.UI_TAP)) < 0.06 && lengthOf(shot(Shot.UI_BACK)) < 0.1)
        // Scrape is long and rough.
        assertTrue(lengthOf(shot(Shot.SCRAPE)) > 0.35)
    }

    @Test fun moreShotsThanVoicesStealsOldestAndCarriesOn() {
        val m = Mixer()
        val s = Dsp.quiet()
        // 3 blocks apart so the 16-slot queue never overflows; far more than 8 voices' worth.
        val out = render(m, s, 3.0) { if (it < 120 && it % 3 == 0) m.play(Shot.HORN) }
        assertTrue(rms(out, 0, SR) > 2000.0)
        // The newest shot always sounds: horn triggered last is still going after the rest stopped.
        assertTrue(rms(out, (1.25 * SR).toInt(), (1.6 * SR).toInt()) > 500.0)
        assertAllZero(out.copyOfRange(2 * SR, 3 * SR), "after the pile-up")
    }

    @Test fun queueOverflowDropsExtrasWithoutHarm() {
        val m = Mixer()
        repeat(500) { m.play(Shot.values()[it % Shot.values().size]) }
        val out = render(m, Dsp.quiet(), 3.0)
        assertTrue(rms(out, 0, SR / 2) > 1000.0)
        assertAllZero(out.copyOfRange(2 * SR, 3 * SR), "after overflow")
    }

    @Test fun playFromAnotherThreadWhileRendering() {
        val m = Mixer()
        val s = Dsp.quiet()
        val failure = AtomicReference<Throwable>()
        val triggered = 300
        val game = Thread {
            try {
                for (i in 0 until triggered) {
                    m.play(Shot.COUNT_TICK, 1f)
                    s.rpm = (i % 10) / 10f; s.speed = i.toFloat() % 40
                    Thread.sleep(2)
                }
            } catch (t: Throwable) { failure.set(t) }
        }
        val block = ShortArray(Dsp.BLOCK)
        val win = Dsp.BLOCK
        var heardBlocks = 0
        var blocks = 0
        game.start()
        while (game.isAlive) {
            m.render(block, win, s)
            if (Dsp.peak(block) > 2000) heardBlocks++
            blocks++
            Thread.sleep(1) // roughly the cadence of a real audio thread, well above the trigger rate
        }
        game.join()
        repeat(100) { m.render(block, win, s); if (Dsp.peak(block) > 2000) heardBlocks++; blocks++ }
        assertEquals(null, failure.get())
        println("threaded play: $heardBlocks of $blocks blocks carried a tick")
        // A tick lasts ~11 blocks; with 300 triggers spread over the run, most blocks carry one.
        assertTrue("only $heardBlocks blocks had a shot in them", heardBlocks > 20)
    }

    @Test fun hammeringPlayFromSeveralThreadsNeverBreaksTheRenderer() {
        val m = Mixer()
        val s = driving()
        val failure = AtomicReference<Throwable>()
        val threads = (0 until 4).map { id ->
            Thread {
                try {
                    val shots = Shot.values()
                    for (i in 0 until 200_000) {
                        m.play(shots[(i + id) % shots.size], (i % 7) / 6f)
                        if (i % 1000 == 0) { m.masterVolume = 0.5f + (i % 3) * 0.25f }
                    }
                } catch (t: Throwable) { failure.set(t) }
            }
        }
        threads.forEach { it.start() }
        val block = ShortArray(Dsp.BLOCK)
        var loud = 0.0
        while (threads.any { it.isAlive }) {
            m.render(block, block.size, s)
            loud = maxOf(loud, rms(block))
        }
        threads.forEach { it.join() }
        assertEquals(null, failure.get())
        assertTrue(loud > 1000.0)
        // Renderer is still healthy afterwards: everything dies away to the plain bed.
        m.masterVolume = 1f
        render(m, s, 2.0)
        val bed = rms(render(Mixer(), s, 3.0), 2 * SR)
        assertEquals(bed, rms(render(m, s, 1.0)), bed * 0.1)
    }

    @Test fun mixBalanceKeepsTheEngineOnTop() {
        fun level(f: SoundState.() -> Unit): Double = rms(render(Mixer(), Dsp.quiet().apply(f), 2.0), SR)
        val idle = level { engineOn = true }
        val cruise = level { engineOn = true; rpm = 0.5f; throttle = 0.5f }
        val flatOut = level { engineOn = true; rpm = 0.9f; throttle = 1f }
        val gravelRoll = level { surface = Ground.GRAVEL; speed = 25f }
        val gravelSlide = level { surface = Ground.GRAVEL; speed = 25f; slip = 1f }
        val screech = level { speed = 25f; slip = 1f }
        val wind = level { speed = 30f }
        val door = level { speed = 30f; doorOpen = true }
        val rain = level { rain = 1f }
        println("BALANCE rms: idle ${idle.toInt()} cruise ${cruise.toInt()} flat-out ${flatOut.toInt()} | " +
            "gravel roll ${gravelRoll.toInt()} slide ${gravelSlide.toInt()} tarmac screech ${screech.toInt()} | " +
            "wind ${wind.toInt()} door ${door.toInt()} rain ${rain.toInt()}")
        assertTrue(idle > 600.0 && idle < cruise && cruise < flatOut)
        assertTrue("engine flat out should sit above rolling noise", flatOut > gravelRoll * 1.5 && flatOut > wind * 2 && flatOut > rain * 1.5)
        assertTrue("a full slide is as prominent as the engine, not far beyond it", screech in flatOut * 0.5..flatOut * 1.5 && gravelSlide in flatOut * 0.4..flatOut * 1.5)
        assertTrue("door-open roar is loud but not deafening", door in flatOut * 0.4..flatOut * 1.3)
    }

    // ------------------------------------------------------------------ performance

    @Test fun rendersFarFasterThanRealTime() {
        val m = Mixer()
        val s = maxedOut()
        val block = ShortArray(Dsp.BLOCK)
        val blocksPerRun = 10 * SR / Dsp.BLOCK
        fun run(): Long {
            val t0 = System.nanoTime()
            for (b in 0 until blocksPerRun) {
                if (b % 4 == 0) m.play(Shot.values()[(b / 4) % Shot.values().size])
                m.render(block, block.size, s)
            }
            return System.nanoTime() - t0
        }
        run() // warm-up (JIT)
        val nanos = minOf(run(), run())
        val seconds = nanos / 1e9
        println("RENDER SPEED: 10 s of worst-case audio in ${"%.3f".format(seconds)} s = ${"%.0f".format(10 / seconds)}x real time")
        assertTrue("10 s took $seconds s", seconds < 1.0)
    }

    @Test fun renderAndPlayAllocateNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        if (bean == null || !bean.isThreadAllocatedMemorySupported) {
            println("allocation test skipped: no per-thread allocation counter on this JVM")
            return
        }
        val m = Mixer()
        val s = maxedOut()
        val block = ShortArray(Dsp.BLOCK)
        val shots = Shot.values()
        val grounds = Ground.values()
        fun run(blocks: Int) {
            for (b in 0 until blocks) {
                if (b % 2 == 0) m.play(shots[(b / 2) % shots.size], 0.9f)
                s.surface = grounds[(b / 10) % grounds.size]
                s.paused = b % 97 == 96
                m.masterVolume = 0.8f
                m.render(block, block.size, s)
            }
        }
        run(6000) // warm up: class loading, JIT
        val id = Thread.currentThread().id
        val before = bean.getThreadAllocatedBytes(id)
        run(6000) // a minute of audio
        val grown = bean.getThreadAllocatedBytes(id) - before
        println("allocation over 6000 render calls + 3000 play calls: $grown bytes")
        // Zero by construction; the allowance covers JIT/deopt bookkeeping charged to the thread.
        assertTrue("allocated $grown bytes", grown < 16_384)
    }
}
