package com.pacenote.audio

import java.util.concurrent.atomic.AtomicLongArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Synthesises the whole game soundscape as mono 16-bit PCM: engine, tyres, ambience and one-shots.
 *
 * Threading: [render] must be called from one thread only (the audio thread). [play] and the three
 * volume properties may be used from any thread. [SoundState] fields are plain volatile words.
 *
 * The render path allocates nothing: all buffers, filters and voices are created in the
 * constructor, and triggers travel through a fixed lock-free slot array.
 */
class Mixer(val sampleRate: Int = 44100) {

    init {
        require(sampleRate in 8000..192000) { "unsupported sample rate $sampleRate" }
    }

    /** Overall output level, 0..1. Applied after the limiter, so it scales linearly. */
    var masterVolume: Float
        get() = masterVol
        set(v) { masterVol = clamp01(v) }

    /** Engine level, 0..1. */
    var engineVolume: Float
        get() = engineVol
        set(v) { engineVol = clamp01(v) }

    /** Level of everything that is not the engine (tyres, ambience, one-shots), 0..1. */
    var effectsVolume: Float
        get() = effectsVol
        set(v) { effectsVol = clamp01(v) }

    @Volatile private var masterVol = 1f
    @Volatile private var engineVol = 1f
    @Volatile private var effectsVol = 1f

    // ---------------------------------------------------------------- triggers (any thread)

    /** Each slot is 0 (empty) or (ordinal + 1) << 32 | intensity bits. */
    private val pending = AtomicLongArray(QUEUE_SLOTS)

    /**
     * Triggers a one-shot. Safe from any thread, never blocks, never allocates. If more than
     * [QUEUE_SLOTS] shots are waiting for the audio thread, the extra ones are dropped.
     */
    fun play(shot: Shot, intensity: Float = 1f) {
        val level = if (intensity.isNaN()) 1f else min(1f, max(0f, intensity))
        if (level <= 0f) return
        val packed = ((shot.ordinal + 1).toLong() shl 32) or (level.toRawBits().toLong() and 0xFFFFFFFFL)
        for (i in 0 until QUEUE_SLOTS) {
            if (pending.compareAndSet(i, 0L, packed)) return
        }
    }

    // ---------------------------------------------------------------- audio-thread state

    private val sr = sampleRate.toFloat()
    private val invSr = 1f / sr

    private val bufEngine = FloatArray(CHUNK)
    private val bufFx = FloatArray(CHUNK)

    private var seed = 0x2545F491.toInt()

    // Per-sample smoothing coefficients (one-pole), from time constants in seconds.
    private val aRpm = coef(0.045f)
    private val aThrottle = coef(0.030f)
    private val aEngineOn = coef(0.120f)
    private val aGain = coef(0.020f)
    private val aFreq = coef(0.040f)
    private val aVol = coef(0.010f)
    private val aJitter = coef(0.030f)
    private val aExhaust = min(1f, (2.0 * PI * 1100.0 / sampleRate).toFloat())
    private val aGrit = coef(0.004f)

    // Engine.
    private var rpmS = 0f
    private var thrS = 0f
    private var engS = 0f
    private var enginePhase = 0f
    private var jitter = 0f
    private var exhaust = 0f
    private var rpmT = 0f
    private var thrT = 0f
    private var engT = 0f

    // Tyres: one band-pass voice (screech / hiss / wash) and one low-pass voice (rumble).
    private val tyreBand = Svf()
    private val tyreLow = Svf()
    private var bandFreqS = 1800f
    private var bandQS = 4f
    private var bandGainS = 0f
    private var lowFreqS = 250f
    private var lowGainS = 0f
    private var gritS = 0f
    private var grain = 0f
    private var bandFreqT = 1800f
    private var bandQT = 4f
    private var bandGainT = 0f
    private var lowFreqT = 250f
    private var lowGainT = 0f
    private var gritT = 0f

    // Ambience.
    private val windBand = Svf()
    private val rainBand = Svf()
    private var windGainS = 0f
    private var windFreqS = 400f
    private var rainS = 0f
    private var gust = 0f
    private var prevWhite = 0f
    private var windGainT = 0f
    private var windFreqT = 400f
    private var rainT = 0f
    private var dropThreshold = 2f
    private var wiperCountdown = 0
    private val wiperPeriod = (WIPER_SECONDS * sampleRate).toInt()

    // Output stage.
    private var masterS = 0f
    private var engineVolS = 0f
    private var effectsVolS = 0f
    private var fadeIn = 0f
    private val fadeStep = 1f / (0.008f * sr)
    private var first = true

    private val patches = Patches(sampleRate)
    private val voices = Array(MAX_VOICES) { Voice() }

    // ---------------------------------------------------------------- render

    /**
     * Writes [frames] mono samples to `out[0 until frames]`.
     * While `state.paused` the output is exact silence, nothing advances and pending shots are
     * discarded (so they do not all fire on resume).
     */
    fun render(out: ShortArray, frames: Int, state: SoundState) {
        require(frames >= 0 && frames <= out.size) { "frames out of range" }
        if (state.paused) {
            java.util.Arrays.fill(out, 0, frames, 0.toShort())
            drainPending(false)
            fadeIn = 0f
            return
        }
        drainPending(true)
        var pos = 0
        while (pos < frames) {
            val n = min(CHUNK, frames - pos)
            updateTargets(state)
            renderBed(n, state.wipers)
            for (v in voices) if (v.patch >= 0) renderVoice(v, n)
            writeOut(out, pos, n)
            pos += n
        }
    }

    private fun drainPending(start: Boolean) {
        for (i in 0 until QUEUE_SLOTS) {
            if (pending.get(i) == 0L) continue
            val packed = pending.getAndSet(i, 0L)
            if (packed == 0L || !start) continue
            val patch = (packed ushr 32).toInt() - 1
            if (patch < 0 || patch >= Patches.WIPER) continue
            startVoice(patch, Float.fromBits(packed.toInt()))
        }
    }

    private fun startVoice(patch: Int, gain: Float) {
        var pick = voices[0]
        var best = -1f
        for (v in voices) {
            // Free voices win outright; otherwise steal whichever is closest to finishing.
            val score = if (v.patch < 0) 2f else v.pos.toFloat() / patches.length[v.patch]
            if (score > best) { best = score; pick = v }
        }
        pick.patch = patch
        pick.pos = 0
        pick.gain = gain
        // A stolen voice is cut dead; give the newcomer a clean slate.
        java.util.Arrays.fill(pick.phase, 0f)
        java.util.Arrays.fill(pick.env, 0f)
        java.util.Arrays.fill(pick.ic1, 0f)
        java.util.Arrays.fill(pick.ic2, 0f)
    }

    /** Reads the game state once per chunk and turns it into smoothing targets. */
    private fun updateTargets(st: SoundState) {
        val on = st.engineOn
        rpmT = if (on) clamp01(st.rpm) else 0f
        thrT = if (on) clamp01(st.throttle) else 0f
        engT = if (on) 1f else 0f

        val speed = finite(abs(st.speed))
        val sp = min(1f, speed / 32f)
        val moving = min(1f, speed / 3f)
        val spin = clamp01(st.wheelspin)
        var slide = clamp01(st.slip) + 0.7f * spin
        if (st.handbrake) slide += 0.5f
        slide = min(1f, slide)
        // Sliding needs road speed; spinning wheels make noise even when the car is stationary.
        val act = slide * max(moving, spin)

        when (st.surface) {
            Ground.TARMAC -> {
                bandFreqT = 1650f + 550f * slide; bandQT = 9f
                bandGainT = 0.60f * act * sqrt(act)
                lowFreqT = 260f; lowGainT = 0.10f * sp + 0.10f * act; gritT = 0f
            }
            Ground.WET -> {
                bandFreqT = 2900f; bandQT = 0.8f
                bandGainT = 0.13f * sp + 0.18f * act
                lowFreqT = 900f; lowGainT = 0.06f * sp + 0.13f * act; gritT = 0.1f
            }
            Ground.GRAVEL -> {
                bandFreqT = 850f; bandQT = 1.1f
                bandGainT = 0.13f * sp + 0.24f * act
                lowFreqT = 300f; lowGainT = 0.27f * sp + 0.24f * act; gritT = 1f
            }
            Ground.GRASS -> {
                bandFreqT = 2400f; bandQT = 0.8f
                bandGainT = 0.06f * sp + 0.11f * act
                lowFreqT = 180f; lowGainT = 0.24f * sp + 0.15f * act; gritT = 0.35f
            }
            Ground.MUD -> {
                bandFreqT = 420f; bandQT = 1.6f
                bandGainT = 0.08f * sp + 0.24f * act
                lowFreqT = 140f; lowGainT = 0.27f * sp + 0.24f * act; gritT = 0.6f
            }
            Ground.WATER -> {
                bandFreqT = 950f; bandQT = 0.7f
                bandGainT = 0.12f * moving + 0.36f * sp + 0.15f * act
                lowFreqT = 550f; lowGainT = 0.24f * sp + 0.06f * act; gritT = 0.25f
            }
            Ground.SNOW -> {
                bandFreqT = 4200f; bandQT = 0.7f
                bandGainT = 0.06f * sp + 0.12f * act
                lowFreqT = 200f; lowGainT = 0.08f * sp + 0.06f * act; gritT = 0.2f
            }
        }

        val wind = clamp01(st.wind)
        val rush = sp * sqrt(sp)
        windGainT = 0.14f * wind + rush * (if (st.doorOpen) 0.50f else 0.14f)
        windFreqT = 320f + 260f * wind + 520f * sp + (if (st.doorOpen) 250f else 0f)

        rainT = clamp01(st.rain)
        // Drops per second -> per-sample probability -> threshold on a uniform [-1, 1) draw.
        val dropsPerSec = rainT * (120f + 260f * sp)
        dropThreshold = if (rainT <= 0f) 2f else 1f - 2f * dropsPerSec * invSr

        // Filter coefficients follow the smoothed frequencies once per chunk.
        tyreBand.set(bandFreqS, bandQS, sr)
        tyreLow.set(lowFreqS, 0.707f, sr)
        windBand.set(windFreqS * max(0.5f, 1f + 40f * gust), 0.9f, sr)
        if (first) {
            rainBand.set(3800f, 5f, sr)
            first = false
        }
    }

    /** Engine into [bufEngine]; tyres + ambience into [bufFx]. */
    private fun renderBed(n: Int, wipers: Boolean) {
        val bandNorm = min(MAX_NORM, sqrt(bandQS * sr / (10f * bandFreqS)))
        val lowNorm = min(MAX_NORM, sqrt(sr / (7.2f * lowFreqS)))
        val windNorm = min(MAX_NORM, sqrt(0.9f * sr / (10f * windFreqS)))
        val engineIdle = engT == 0f && engS == 0f

        for (i in 0 until n) {
            // ---- engine
            var e = 0f
            if (!engineIdle) {
                rpmS += (rpmT - rpmS) * aRpm
                thrS += (thrT - thrS) * aThrottle
                engS += (engT - engS) * aEngineOn
                if (engT == 0f && engS < 1e-4f) engS = 0f
                jitter += (rnd() - jitter) * aJitter
                // Firing frequency: idle .. redline, a little lumpier at low revs. When switched
                // off the revs sag below idle as the level dies away.
                val f = (IDLE_HZ * (0.45f + 0.55f * engS) + (REDLINE_HZ - IDLE_HZ) * rpmS) *
                    (1f + jitter * (0.5f - 0.35f * rpmS))
                // The phase runs at half the firing frequency so the half-order "lump" stays
                // phase-locked; every partial is an integer multiple of it.
                enginePhase += f * 0.5f * invSr
                if (enginePhase >= 1f) enginePhase -= 1f
                val p = enginePhase
                val fund = sine(p * 2f)
                val bright = 0.50f + 0.50f * thrS + 0.20f * rpmS
                var raw = fund +
                    bright * (0.60f * sine(p * 4f + 0.11f) + 0.42f * sine(p * 6f + 0.37f) +
                        0.30f * sine(p * 8f + 0.53f) + 0.21f * sine(p * 10f + 0.71f) +
                        0.14f * sine(p * 12f + 0.29f) + 0.09f * sine(p * 16f + 0.83f)) +
                    0.22f * sine(p) + 0.15f * sine(p * 3f + 0.43f)
                // Exhaust roughness: low-passed noise gated by the firing pulse.
                exhaust += (rnd() - exhaust) * aExhaust
                val pulse = 0.5f + 0.5f * fund
                raw += exhaust * pulse * (0.9f + 2.2f * thrS)
                e = raw * 0.36f * (0.20f + 0.33f * thrS + 0.10f * rpmS) * engS
            }
            bufEngine[i] = e

            // ---- tyres
            bandGainS += (bandGainT - bandGainS) * aGain
            lowGainS += (lowGainT - lowGainS) * aGain
            bandFreqS += (bandFreqT - bandFreqS) * aFreq
            bandQS += (bandQT - bandQS) * aFreq
            lowFreqS += (lowFreqT - lowFreqS) * aFreq
            gritS += (gritT - gritS) * aGain
            grain += (rnd() - grain) * aGrit
            val am = max(0f, 1f + gritS * grain * GRIT_SCALE)
            var fx = (tyreBand.band(rnd()) * bandNorm * bandGainS +
                tyreLow.low(rnd()) * lowNorm * lowGainS) * am

            // ---- ambience
            windGainS += (windGainT - windGainS) * aGain
            windFreqS += (windFreqT - windFreqS) * aFreq
            rainS += (rainT - rainS) * aGain
            gust += (rnd() - gust) * GUST_COEF
            val white = rnd()
            fx += windBand.band(white) * windNorm * windGainS * max(0.25f, 1f + gust * 110f)
            // Rain: a soft high hiss plus individual drops pinging a resonator.
            val hiss = (white - prevWhite) * 0.5f
            prevWhite = white
            val u = rnd()
            val drop = if (u > dropThreshold) DROP_KICK * (0.35f + 0.65f * abs(rnd())) else 0f
            fx += hiss * 0.07f * rainS + rainBand.band(drop) * rainS.coerceAtLeast(0.25f)
            bufFx[i] = fx
        }

        // ---- wipers: a thump every WIPER_SECONDS, starting promptly when switched on.
        if (wipers) {
            wiperCountdown -= n
            if (wiperCountdown <= 0) {
                wiperCountdown += wiperPeriod
                if (wiperCountdown <= 0) wiperCountdown = wiperPeriod
                startVoice(Patches.WIPER, 1f)
            }
        } else {
            wiperCountdown = 0
        }
    }

    /** Adds the next [n] samples of a one-shot voice to [bufFx]. */
    private fun renderVoice(v: Voice, n: Int) {
        val p = patches
        val patch = v.patch
        val begin = v.pos
        val end = begin + n
        val buf = bufFx
        var l = p.first[patch]
        val lEnd = p.first[patch + 1]
        var slot = 0
        while (l < lEnd) {
            val s0 = p.start[l]
            val len = p.len[l]
            val from = max(begin, s0)
            val to = min(end, s0 + len)
            if (from < to) {
                val wave = p.wave[l]
                val amp = p.amp[l] * v.gain
                val f0 = p.f0[l]
                val df = (p.f1[l] - f0) / len
                val attack = p.attack[l]
                val release = p.release[l]
                val decay = p.decay[l]
                val tremStep = p.tremRate[l] * invSr
                val tremDepth = p.tremDepth[l]
                var env = if (from == s0) 1f else v.env[slot]
                var ph = v.phase[slot]
                var t = from - s0
                if (wave >= WAVE_NOISE_BAND) {
                    val fc = f0 + df * t
                    val q = p.q[l]
                    val svf = scratchSvf
                    svf.ic1 = v.ic1[slot]
                    svf.ic2 = v.ic2[slot]
                    svf.set(fc, q, sr)
                    val band = wave == WAVE_NOISE_BAND
                    val norm = if (band) min(MAX_NORM, sqrt(q * sr / (10f * fc)))
                    else min(MAX_NORM, sqrt(sr / (7.2f * fc)))
                    for (i in from - begin until to - begin) {
                        val x = rnd()
                        val y = (if (band) svf.band(x) else svf.low(x)) * norm
                        var g = env * amp
                        if (t < attack) g *= t.toFloat() / attack
                        val left = len - t
                        if (left < release) g *= left.toFloat() / release
                        if (tremDepth > 0f) {
                            g *= 1f - tremDepth * (0.5f + 0.5f * sine(ph))
                            ph += tremStep
                            if (ph >= 1f) ph -= 1f
                        }
                        buf[i] += y * g
                        env *= decay
                        t++
                    }
                    v.ic1[slot] = svf.ic1
                    v.ic2[slot] = svf.ic2
                } else {
                    var tremPh = v.ic1[slot]
                    for (i in from - begin until to - begin) {
                        val dt = (f0 + df * t) * invSr
                        val y = when (wave) {
                            WAVE_SINE -> sine(ph)
                            WAVE_SQUARE -> {
                                var s = if (ph < 0.5f) 1f else -1f
                                s += blep(ph, dt)
                                val h = if (ph < 0.5f) ph + 0.5f else ph - 0.5f
                                s - blep(h, dt)
                            }
                            else -> 1f - 4f * abs(ph - 0.5f) // triangle
                        }
                        var g = env * amp
                        if (t < attack) g *= t.toFloat() / attack
                        val left = len - t
                        if (left < release) g *= left.toFloat() / release
                        if (tremDepth > 0f) {
                            g *= 1f - tremDepth * (0.5f + 0.5f * sine(tremPh))
                            tremPh += tremStep
                            if (tremPh >= 1f) tremPh -= 1f
                        }
                        buf[i] += y * g
                        ph += dt
                        if (ph >= 1f) ph -= 1f
                        env *= decay
                        t++
                    }
                    v.ic1[slot] = tremPh
                }
                v.env[slot] = env
                v.phase[slot] = ph
            }
            l++
            slot++
        }
        v.pos = end
        if (end >= p.length[patch]) v.patch = -1
    }

    private val scratchSvf = Svf()

    /** Bus volumes, soft limiter, master volume, 16-bit conversion. */
    private fun writeOut(out: ShortArray, offset: Int, n: Int) {
        val mT = masterVol
        val eT = engineVol
        val fT = effectsVol
        for (i in 0 until n) {
            // Volumes glide to avoid zipper noise, but a volume of exactly 0 is honoured at once
            // so "muted" really means digital silence.
            masterS = if (mT == 0f) 0f else masterS + (mT - masterS) * aVol
            engineVolS = if (eT == 0f) 0f else engineVolS + (eT - engineVolS) * aVol
            effectsVolS = if (fT == 0f) 0f else effectsVolS + (fT - effectsVolS) * aVol
            if (fadeIn < 1f) fadeIn = min(1f, fadeIn + fadeStep)
            var x = bufEngine[i] * engineVolS + bufFx[i] * effectsVolS
            // Cubic soft clip: transparent when quiet, flat (slope 0) at +-1 from |x| >= 1.5.
            x = if (x > 1.5f) 1f else if (x < -1.5f) -1f else x - x * x * x * (4f / 27f)
            if (x != x) x = 0f // NaN guard: never let a bad input poison the stream
            val y = x * masterS * fadeIn * 32767f
            out[offset + i] = (if (y >= 0f) y + 0.5f else y - 0.5f).toInt().toShort()
        }
    }

    // ---------------------------------------------------------------- small helpers

    /** Uniform white noise in [-1, 1), xorshift32. */
    private fun rnd(): Float {
        var x = seed
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        seed = x
        return x * (1f / 2147483648f)
    }

    private fun coef(seconds: Float): Float = (1.0 - exp(-1.0 / (seconds * sampleRate))).toFloat()

    private class Voice {
        var patch = -1
        var pos = 0
        var gain = 1f
        val phase = FloatArray(Patches.MAX_LAYERS)
        val env = FloatArray(Patches.MAX_LAYERS)
        val ic1 = FloatArray(Patches.MAX_LAYERS)
        val ic2 = FloatArray(Patches.MAX_LAYERS)
    }

    companion object {
        /** Simultaneous one-shot voices; the one nearest its end is stolen when all are busy. */
        const val MAX_VOICES = 8
        /** Triggers that can wait for the audio thread at once. */
        const val QUEUE_SLOTS = 16
        /** Firing frequency at rpm 0 and rpm 1. */
        const val IDLE_HZ = 55f
        const val REDLINE_HZ = 260f
        const val WIPER_SECONDS = 0.9f

        private const val CHUNK = 32
        private const val MAX_NORM = 9f
        private const val GRIT_SCALE = 16f
        private const val GUST_COEF = 0.00004f
        private const val DROP_KICK = 9f

        internal const val WAVE_SINE = 0
        internal const val WAVE_SQUARE = 1
        internal const val WAVE_TRIANGLE = 2
        internal const val WAVE_NOISE_BAND = 3
        internal const val WAVE_NOISE_LOW = 4

        private const val TABLE_BITS = 11
        private const val TABLE_SIZE = 1 shl TABLE_BITS
        private val SINE = FloatArray(TABLE_SIZE + 1) { sin(2.0 * PI * it / TABLE_SIZE).toFloat() }

        /** sin(2*pi*phase) for any phase >= 0, linearly interpolated. */
        private fun sine(phase: Float): Float {
            val x = phase * TABLE_SIZE
            val i = x.toInt()
            val frac = x - i
            val k = i and (TABLE_SIZE - 1)
            val a = SINE[k]
            return a + (SINE[k + 1] - a) * frac
        }

        /** PolyBLEP correction for a rising step at phase 0 (takes the edge off square aliasing). */
        private fun blep(ph: Float, dt: Float): Float {
            if (ph < dt) {
                val t = ph / dt
                return t + t - t * t - 1f
            }
            if (ph > 1f - dt) {
                val t = (ph - 1f) / dt
                return t * t + t + t + 1f
            }
            return 0f
        }

        private fun clamp01(v: Float): Float = if (v > 0f) (if (v < 1f) v else 1f) else 0f // NaN -> 0

        private fun finite(v: Float): Float = if (v >= 0f && v < 1e6f) v else 0f
    }
}

/** Zero-delay-feedback state-variable filter (stable at any cutoff below Nyquist). */
internal class Svf {
    @JvmField var ic1 = 0f
    @JvmField var ic2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var a3 = 0f
    private var k = 1f

    fun set(freq: Float, q: Float, sampleRate: Float) {
        val f = min(max(freq, 20f), sampleRate * 0.45f)
        val g = tan(PI * f / sampleRate).toFloat()
        k = 1f / max(q, 0.3f)
        a1 = 1f / (1f + g * (g + k))
        a2 = g * a1
        a3 = g * a2
    }

    /** Band-pass with unity gain at the centre frequency. */
    fun band(x: Float): Float {
        val v3 = x - ic2
        val v1 = a1 * ic1 + a2 * v3
        val v2 = ic2 + a2 * ic1 + a3 * v3
        ic1 = 2f * v1 - ic1
        ic2 = 2f * v2 - ic2
        return v1 * k
    }

    fun low(x: Float): Float {
        val v3 = x - ic2
        val v1 = a1 * ic1 + a2 * v3
        val v2 = ic2 + a2 * ic1 + a3 * v3
        ic1 = 2f * v1 - ic1
        ic2 = 2f * v2 - ic2
        return v2
    }
}
