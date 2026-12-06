package com.pacenote.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Measurement helpers for the tests (not part of the shipped module). */
object Dsp {
    const val SR = 44100
    /** ~10 ms, the block size the Android glue uses. */
    const val BLOCK = 441

    /** Renders [seconds] of audio in [BLOCK]-sized calls; [each] runs before every block. */
    fun render(mixer: Mixer, state: SoundState, seconds: Double, each: (Int) -> Unit = {}): ShortArray {
        val total = (seconds * mixer.sampleRate).toInt()
        val out = ShortArray(total)
        val block = ShortArray(BLOCK)
        var pos = 0
        var index = 0
        while (pos < total) {
            val n = minOf(BLOCK, total - pos)
            each(index++)
            mixer.render(block, n, state)
            System.arraycopy(block, 0, out, pos, n)
            pos += n
        }
        return out
    }

    fun rms(x: ShortArray, from: Int = 0, to: Int = x.size): Double {
        var sum = 0.0
        for (i in from until to) sum += x[i].toDouble() * x[i]
        return sqrt(sum / (to - from).coerceAtLeast(1))
    }

    fun peak(x: ShortArray, from: Int = 0, to: Int = x.size): Int {
        var m = 0
        for (i in from until to) m = maxOf(m, kotlin.math.abs(x[i].toInt()))
        return m
    }

    fun maxStep(x: ShortArray, from: Int = 1, to: Int = x.size): Int {
        var m = 0
        for (i in maxOf(1, from) until to) m = maxOf(m, kotlin.math.abs(x[i] - x[i - 1]))
        return m
    }

    /** Power spectrum (bins 0..n/2) of a Hann-windowed slice; n must be a power of two. */
    fun spectrum(x: ShortArray, from: Int, n: Int): DoubleArray {
        val re = DoubleArray(n) { x[from + it] / 32768.0 * (0.5 - 0.5 * cos(2 * PI * it / n)) }
        val im = DoubleArray(n)
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            for (i in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val wr = cos(ang * k); val wi = sin(ang * k)
                    val a = i + k; val b = a + len / 2
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                }
            }
            len = len shl 1
        }
        return DoubleArray(n / 2 + 1) { re[it] * re[it] + im[it] * im[it] }
    }

    /** Averaged power spectrum over the whole signal (50% overlapping frames). */
    fun averageSpectrum(x: ShortArray, n: Int = 8192, from: Int = 0): DoubleArray {
        val acc = DoubleArray(n / 2 + 1)
        var pos = from
        var count = 0
        while (pos + n <= x.size) {
            val s = spectrum(x, pos, n)
            for (i in acc.indices) acc[i] += s[i]
            pos += n / 2
            count++
        }
        require(count > 0) { "signal too short" }
        for (i in acc.indices) acc[i] /= count
        return acc
    }

    fun binHz(n: Int, sampleRate: Int = SR): Double = sampleRate.toDouble() / n

    /** Energy between two frequencies of a spectrum with n/2+1 bins. */
    fun band(spec: DoubleArray, loHz: Double, hiHz: Double, sampleRate: Int = SR): Double {
        val hz = binHz((spec.size - 1) * 2, sampleRate)
        var sum = 0.0
        for (i in spec.indices) {
            val f = i * hz
            if (f >= loHz && f < hiHz) sum += spec[i]
        }
        return sum
    }

    /** Frequency of the strongest bin between two frequencies. */
    fun peakHz(spec: DoubleArray, loHz: Double, hiHz: Double, sampleRate: Int = SR): Double {
        val hz = binHz((spec.size - 1) * 2, sampleRate)
        var best = -1.0
        var at = 0
        for (i in spec.indices) {
            val f = i * hz
            if (f >= loHz && f < hiHz && spec[i] > best) { best = spec[i]; at = i }
        }
        return at * hz
    }

    fun centroidHz(spec: DoubleArray, sampleRate: Int = SR): Double {
        val hz = binHz((spec.size - 1) * 2, sampleRate)
        var num = 0.0
        var den = 0.0
        for (i in 1 until spec.size) { num += i * hz * spec[i]; den += spec[i] }
        return if (den == 0.0) 0.0 else num / den
    }

    fun quiet(): SoundState = SoundState().apply { engineOn = false }
}
