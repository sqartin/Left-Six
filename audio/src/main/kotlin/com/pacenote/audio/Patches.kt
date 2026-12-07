package com.pacenote.audio

import kotlin.math.exp
import kotlin.math.max

/**
 * The one-shot sounds, as data. Each [Shot] is a handful of layers (an oscillator or a filtered
 * noise burst with an envelope); the mixer's voices just play the table. Built once per mixer,
 * stored as flat arrays so the render path does no allocation or pointer chasing.
 */
internal class Patches(private val sampleRate: Int) {

    /** Layers of patch p are indices first[p] until first[p + 1]. */
    val first: IntArray
    /** Total length of each patch in samples. */
    val length: IntArray

    val wave: IntArray
    val start: IntArray
    val len: IntArray
    val f0: FloatArray
    val f1: FloatArray
    val amp: FloatArray
    val q: FloatArray
    val attack: IntArray
    val release: IntArray
    /** Per-sample envelope multiplier. */
    val decay: FloatArray
    val tremRate: FloatArray
    val tremDepth: FloatArray

    private val bWave = ArrayList<Int>()
    private val bStart = ArrayList<Int>()
    private val bLen = ArrayList<Int>()
    private val bF0 = ArrayList<Float>()
    private val bF1 = ArrayList<Float>()
    private val bAmp = ArrayList<Float>()
    private val bQ = ArrayList<Float>()
    private val bAttack = ArrayList<Int>()
    private val bRelease = ArrayList<Int>()
    private val bDecay = ArrayList<Float>()
    private val bTremRate = ArrayList<Float>()
    private val bTremDepth = ArrayList<Float>()

    /**
     * @param at start time (s); @param dur length (s); @param f0/f1 frequency sweep (Hz);
     * @param decay how many e-folds the envelope falls over [dur] (0 = sustained);
     * @param q resonance for noise layers; @param trem amplitude wobble rate (Hz) and depth.
     */
    private fun layer(
        wave: Int, at: Float, dur: Float, f0: Float, f1: Float = f0, amp: Float, decay: Float = 4f,
        attack: Float = 0.002f, release: Float = 0.006f, q: Float = 1f,
        tremRate: Float = 0f, tremDepth: Float = 0f,
    ) {
        val n = max(8, (dur * sampleRate).toInt())
        bWave += wave; bStart += (at * sampleRate).toInt(); bLen += n
        bF0 += f0; bF1 += f1; bAmp += amp; bQ += q
        bAttack += max(1, (attack * sampleRate).toInt()).coerceAtMost(n / 2)
        bRelease += max(1, (release * sampleRate).toInt()).coerceAtMost(n / 2)
        bDecay += exp(-decay / n.toDouble()).toFloat()
        bTremRate += tremRate; bTremDepth += tremDepth
    }

    init {
        val sine = Mixer.WAVE_SINE
        val square = Mixer.WAVE_SQUARE
        val tri = Mixer.WAVE_TRIANGLE
        val band = Mixer.WAVE_NOISE_BAND
        val low = Mixer.WAVE_NOISE_LOW
        val starts = ArrayList<Int>()

        for (shot in Shot.values()) {
            starts += bWave.size
            when (shot) {
                Shot.IMPACT -> {
                    layer(sine, 0f, 0.28f, 120f, 42f, amp = 1.0f, decay = 5f)
                    layer(low, 0f, 0.20f, 2200f, 500f, amp = 1.3f, decay = 6f)
                    layer(band, 0.01f, 0.30f, 3400f, 1800f, amp = 0.5f, decay = 7f, q = 1.2f)
                }
                Shot.SCRAPE -> {
                    layer(band, 0f, 0.55f, 2600f, 2100f, amp = 1.1f, decay = 1.6f, attack = 0.01f,
                        release = 0.08f, q = 3f, tremRate = 41f, tremDepth = 0.65f)
                    layer(band, 0f, 0.50f, 760f, 620f, amp = 0.7f, decay = 2f, attack = 0.01f,
                        release = 0.08f, q = 1.5f, tremRate = 27f, tremDepth = 0.5f)
                }
                Shot.CHECKPOINT -> {
                    layer(sine, 0f, 0.22f, 880f, amp = 0.40f, decay = 3f)
                    layer(sine, 0f, 0.18f, 1760f, amp = 0.10f, decay = 4f)
                    layer(sine, 0.11f, 0.45f, 1318.5f, amp = 0.40f, decay = 3.5f)
                    layer(sine, 0.11f, 0.35f, 2637f, amp = 0.09f, decay = 5f)
                }
                Shot.PENALTY -> {
                    layer(square, 0f, 0.42f, 104f, amp = 0.30f, decay = 0.6f, attack = 0.005f, release = 0.04f)
                    layer(square, 0f, 0.42f, 110.5f, amp = 0.26f, decay = 0.6f, attack = 0.005f, release = 0.04f)
                    layer(tri, 0f, 0.42f, 208f, amp = 0.20f, decay = 1f, release = 0.04f)
                }
                Shot.COUNT_TICK -> {
                    layer(sine, 0f, 0.11f, 880f, amp = 0.50f, decay = 3f)
                    layer(sine, 0f, 0.05f, 1760f, amp = 0.12f, decay = 4f)
                }
                Shot.GO -> {
                    layer(sine, 0f, 0.50f, 1760f, amp = 0.45f, decay = 2.2f, release = 0.05f)
                    layer(sine, 0f, 0.50f, 880f, amp = 0.22f, decay = 2.2f, release = 0.05f)
                    layer(sine, 0f, 0.30f, 3520f, amp = 0.07f, decay = 4f)
                }
                Shot.FINISH -> {
                    layer(tri, 0f, 0.20f, 523.25f, amp = 0.50f, decay = 2f, release = 0.02f)
                    layer(tri, 0.16f, 0.20f, 659.25f, amp = 0.50f, decay = 2f, release = 0.02f)
                    layer(tri, 0.32f, 0.75f, 783.99f, amp = 0.50f, decay = 2.5f, release = 0.1f)
                    layer(sine, 0.32f, 0.75f, 1567.98f, amp = 0.16f, decay = 3f, release = 0.1f)
                    layer(sine, 0.32f, 0.75f, 392f, amp = 0.20f, decay = 2.5f, release = 0.1f)
                }
                Shot.FAIL -> {
                    layer(tri, 0f, 0.24f, 311.1f, amp = 0.50f, decay = 1.5f, release = 0.02f)
                    layer(tri, 0.22f, 0.24f, 233.1f, amp = 0.50f, decay = 1.5f, release = 0.02f)
                    layer(tri, 0.44f, 0.60f, 155.6f, 146f, amp = 0.55f, decay = 2.5f, release = 0.1f)
                    layer(square, 0.44f, 0.60f, 77.8f, 73f, amp = 0.14f, decay = 2.5f, release = 0.1f)
                }
                Shot.HORN -> {
                    layer(square, 0f, 0.52f, 420f, amp = 0.27f, decay = 0.2f, attack = 0.012f, release = 0.04f)
                    layer(square, 0f, 0.52f, 426f, amp = 0.22f, decay = 0.2f, attack = 0.012f, release = 0.04f)
                    layer(square, 0f, 0.52f, 503f, amp = 0.22f, decay = 0.2f, attack = 0.012f, release = 0.04f)
                }
                Shot.SPLASH -> {
                    layer(band, 0f, 0.70f, 3200f, 900f, amp = 1.5f, decay = 4f, attack = 0.02f,
                        release = 0.1f, q = 0.7f)
                    layer(low, 0f, 0.30f, 600f, 250f, amp = 1.2f, decay = 5f, attack = 0.005f)
                }
                Shot.DOOR_OPEN -> {
                    layer(band, 0f, 0.035f, 2600f, amp = 1.2f, decay = 4f, q = 2f)
                    layer(sine, 0.005f, 0.09f, 190f, 120f, amp = 0.5f, decay = 4f)
                    layer(band, 0.03f, 0.28f, 1250f, 1000f, amp = 0.5f, decay = 3f, q = 3f,
                        tremRate = 31f, tremDepth = 0.9f)
                }
                Shot.DOOR_SHUT -> {
                    layer(sine, 0f, 0.18f, 98f, 52f, amp = 1.0f, decay = 5f)
                    layer(low, 0f, 0.08f, 1100f, 500f, amp = 1.2f, decay = 5f)
                    layer(band, 0.02f, 0.16f, 1500f, amp = 0.35f, decay = 4f, q = 4f,
                        tremRate = 44f, tremDepth = 0.9f)
                }
                Shot.TABLET_DROP -> {
                    layer(band, 0f, 0.045f, 1900f, amp = 1.3f, decay = 4f, q = 2.5f)
                    layer(sine, 0f, 0.08f, 330f, 250f, amp = 0.5f, decay = 4f)
                    layer(band, 0.13f, 0.04f, 2100f, amp = 0.8f, decay = 4f, q = 2.5f)
                    layer(sine, 0.13f, 0.06f, 350f, 280f, amp = 0.28f, decay = 4f)
                    layer(band, 0.21f, 0.035f, 2300f, amp = 0.45f, decay = 4f, q = 2.5f)
                }
                Shot.PICKUP -> {
                    layer(sine, 0f, 0.13f, 520f, 1040f, amp = 0.40f, decay = 1.5f)
                    layer(sine, 0.09f, 0.22f, 1568f, amp = 0.35f, decay = 4f)
                    layer(sine, 0.09f, 0.16f, 3136f, amp = 0.07f, decay = 5f)
                }
                Shot.CALLOUT -> {
                    layer(sine, 0f, 0.06f, 660f, amp = 0.30f, decay = 2.5f)
                    layer(sine, 0.055f, 0.09f, 990f, amp = 0.30f, decay = 3f)
                }
                Shot.FLARE -> {
                    layer(sine, 0f, 0.09f, 210f, 80f, amp = 0.6f, decay = 4f)
                    layer(band, 0f, 1.0f, 4300f, 2600f, amp = 1.0f, decay = 2.5f, attack = 0.04f,
                        release = 0.2f, q = 1.2f, tremRate = 53f, tremDepth = 0.35f)
                    layer(band, 0.02f, 0.9f, 1100f, 800f, amp = 0.4f, decay = 3f, attack = 0.05f,
                        release = 0.2f, q = 1f)
                }
                Shot.UI_TAP -> {
                    layer(sine, 0f, 0.045f, 1250f, amp = 0.42f, decay = 4f, attack = 0.001f)
                    layer(sine, 0f, 0.02f, 2500f, amp = 0.08f, decay = 4f, attack = 0.001f)
                }
                Shot.UI_BACK -> {
                    layer(sine, 0f, 0.08f, 760f, 480f, amp = 0.40f, decay = 3f, attack = 0.001f)
                }
                Shot.BACKFIRE -> {
                    // A dull crack: a thump in the pipe, a burst of low noise, a short rattle after it.
                    layer(sine, 0f, 0.10f, 95f, 45f, amp = 0.9f, decay = 5f, attack = 0.001f)
                    layer(low, 0f, 0.09f, 1500f, 380f, amp = 1.5f, decay = 5f, attack = 0.001f)
                    layer(band, 0.004f, 0.07f, 2600f, 1400f, amp = 0.45f, decay = 6f, q = 1.4f)
                    layer(low, 0.07f, 0.06f, 900f, 300f, amp = 0.7f, decay = 5f, attack = 0.001f)
                }
                Shot.SHIFT -> {
                    // Metal on metal under the floor: a knock and a short ring.
                    layer(sine, 0f, 0.06f, 150f, 90f, amp = 0.6f, decay = 4f, attack = 0.001f)
                    layer(band, 0f, 0.05f, 1900f, 1600f, amp = 1.0f, decay = 5f, q = 5f)
                    layer(low, 0f, 0.04f, 800f, 400f, amp = 0.8f, decay = 4f, attack = 0.001f)
                }
                Shot.ANIMAL -> {
                    // A startled sheep, more or less.
                    layer(square, 0f, 0.50f, 390f, 330f, amp = 0.18f, decay = 1f, attack = 0.03f,
                        release = 0.12f, tremRate = 23f, tremDepth = 0.7f)
                    layer(tri, 0f, 0.50f, 780f, 660f, amp = 0.22f, decay = 1.2f, attack = 0.03f,
                        release = 0.12f, tremRate = 23f, tremDepth = 0.7f)
                    layer(band, 0f, 0.45f, 1500f, 1200f, amp = 0.35f, decay = 1.5f, attack = 0.04f,
                        release = 0.12f, q = 2f, tremRate = 23f, tremDepth = 0.8f)
                }
            }
        }
        // Internal patch used by the mixer for the wiper thump.
        starts += bWave.size
        layer(sine, 0f, 0.09f, 92f, 58f, amp = 0.34f, decay = 4f, attack = 0.004f)
        layer(low, 0f, 0.05f, 700f, 400f, amp = 0.30f, decay = 5f, attack = 0.003f)
        layer(band, 0.02f, 0.30f, 1700f, 2300f, amp = 0.045f, decay = 1f, attack = 0.08f,
            release = 0.12f, q = 1f)
        starts += bWave.size

        first = starts.toIntArray()
        wave = bWave.toIntArray(); start = bStart.toIntArray(); len = bLen.toIntArray()
        f0 = bF0.toFloatArray(); f1 = bF1.toFloatArray(); amp = bAmp.toFloatArray()
        q = bQ.toFloatArray(); attack = bAttack.toIntArray(); release = bRelease.toIntArray()
        decay = bDecay.toFloatArray()
        tremRate = bTremRate.toFloatArray(); tremDepth = bTremDepth.toFloatArray()
        length = IntArray(first.size - 1) { p ->
            var m = 0
            for (l in first[p] until first[p + 1]) m = max(m, start[l] + len[l])
            check(first[p + 1] - first[p] <= MAX_LAYERS) { "patch $p has too many layers" }
            m
        }
    }

    companion object {
        const val MAX_LAYERS = 6
        /** Index of the internal wiper patch (one past the last [Shot]). */
        val WIPER: Int = Shot.values().size
    }
}
