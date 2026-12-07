package com.pacenote.online.voice

/**
 * IMA ADPCM: 16-bit PCM to 4 bits a sample and back, a quarter of the size, in pure Kotlin.
 * Every block carries the coder state it starts from, so each one decodes on its own and a lost
 * packet costs only itself.
 */
object ImaAdpcm {
    /** Bytes of state in front of every block: predictor (int16, little endian) and step index. */
    const val HEADER_BYTES = 3

    private val STEPS = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )
    private val INDEX_SHIFT = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)

    /** The running coder state; an encoder keeps one across blocks. */
    class State(var predictor: Int = 0, var index: Int = 0)

    fun blockBytes(samples: Int) = HEADER_BYTES + (samples + 1) / 2

    /**
     * Encodes [count] samples of [pcm] from [offset] into [out] at [outOffset], starting from and
     * advancing [state]. Returns the bytes written, [blockBytes] of [count].
     */
    fun encode(pcm: ShortArray, offset: Int, count: Int, state: State, out: ByteArray, outOffset: Int): Int {
        var pred = state.predictor
        var index = state.index
        out[outOffset] = (pred and 0xFF).toByte()
        out[outOffset + 1] = ((pred shr 8) and 0xFF).toByte()
        out[outOffset + 2] = index.toByte()
        var o = outOffset + HEADER_BYTES
        for (i in 0 until count) {
            var diff = pcm[offset + i] - pred
            var nibble = 0
            if (diff < 0) {
                nibble = 8
                diff = -diff
            }
            var step = STEPS[index]
            var delta = step shr 3
            if (diff >= step) { nibble = nibble or 4; diff -= step; delta += step }
            step = step shr 1
            if (diff >= step) { nibble = nibble or 2; diff -= step; delta += step }
            step = step shr 1
            if (diff >= step) { nibble = nibble or 1; delta += step }
            pred = (if (nibble and 8 != 0) pred - delta else pred + delta).coerceIn(-32768, 32767)
            index = (index + INDEX_SHIFT[nibble]).coerceIn(0, 88)
            if (i and 1 == 0) {
                out[o] = nibble.toByte()
            } else {
                out[o] = (out[o].toInt() or (nibble shl 4)).toByte()
                o++
            }
        }
        state.predictor = pred
        state.index = index
        return blockBytes(count)
    }

    /**
     * Decodes the block of [length] bytes at [offset] into [out]; returns the samples written
     * (two per byte after the header), or -1 if the block is malformed.
     */
    fun decode(block: ByteArray, offset: Int, length: Int, out: ShortArray): Int {
        if (length < HEADER_BYTES) return -1
        var pred = ((block[offset].toInt() and 0xFF) or (block[offset + 1].toInt() shl 8)).toShort().toInt()
        var index = block[offset + 2].toInt()
        if (index !in 0..88) return -1
        val samples = (length - HEADER_BYTES) * 2
        if (samples > out.size) return -1
        for (i in 0 until samples) {
            val byte = block[offset + HEADER_BYTES + i / 2].toInt()
            val nibble = if (i and 1 == 0) byte and 0x0F else (byte shr 4) and 0x0F
            val step = STEPS[index]
            var delta = step shr 3
            if (nibble and 4 != 0) delta += step
            if (nibble and 2 != 0) delta += step shr 1
            if (nibble and 1 != 0) delta += step shr 2
            pred = (if (nibble and 8 != 0) pred - delta else pred + delta).coerceIn(-32768, 32767)
            index = (index + INDEX_SHIFT[nibble]).coerceIn(0, 88)
            out[i] = pred.toShort()
        }
        return samples
    }
}
