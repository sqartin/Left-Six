package com.pacenote.core.track

/**
 * SplitMix64. java.util.Random gives the same first boolean for every small seed, which would
 * block the same fork branch on every run; this mixes the seed properly and behaves identically
 * on every device, which the two phones rely on to build the same stage.
 */
internal class SplitMix(seed: Long) {
    private var state = seed

    fun nextLong(): Long {
        state += 0x9E3779B97F4A7C15uL.toLong()
        var z = state
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
        return z xor (z ushr 31)
    }

    fun nextBoolean(): Boolean = nextLong() < 0

    fun nextInt(bound: Int): Int = ((nextLong() ushr 33) % bound).toInt()
}
