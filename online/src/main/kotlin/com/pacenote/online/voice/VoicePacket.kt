package com.pacenote.online.voice

import java.util.Base64

/** The voice format both phones use. Fixed, so playback never has to resample. */
object VoiceFormat {
    const val SAMPLE_RATE = 16_000
    const val FRAME_MS = 40
    /** Samples in one packet: 640, i.e. 40 ms at 16 kHz. */
    const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000
}

/**
 * One packet of voice: [FRAME_SAMPLES][VoiceFormat.FRAME_SAMPLES] samples of IMA ADPCM with a
 * sequence number. On the wire it is a text line, `V|` and the base64 of
 *
 * ```
 * byte 0     version (high 4 bits, = 1) | flags (bit 0: first of a talk spurt, bit 1: last)
 * byte 1..2  sequence number, 16 bits big endian, wrapping
 * byte 3     sample rate in kHz (16)
 * byte 4..   one ImaAdpcm block (3 bytes of state, then 2 samples a byte)
 * ```
 *
 * 327 bytes, 436 characters of base64, 438 with the prefix: 25 packets a second, about 88 kbit/s
 * while talking and nothing while not.
 */
class VoicePacket(val seq: Int, val first: Boolean, val last: Boolean, val pcm: ShortArray) {

    companion object {
        /** What starts every voice frame on the relay. Game lines never start with it. */
        const val PREFIX = "V|"
        const val VERSION = 1
        private const val HEADER = 4
        private const val FLAG_FIRST = 1
        private const val FLAG_LAST = 2

        /** Bytes before base64 of one packet of [VoiceFormat.FRAME_SAMPLES]. */
        val PACKET_BYTES = HEADER + ImaAdpcm.blockBytes(VoiceFormat.FRAME_SAMPLES)

        /** Longest line accepted; well inside the relay's 8192-byte frame limit. */
        const val MAX_LINE = 2048

        /** Encodes one frame of PCM, advancing the encoder [state]. */
        fun encode(seq: Int, first: Boolean, last: Boolean, pcm: ShortArray, state: ImaAdpcm.State): String {
            val bytes = ByteArray(HEADER + ImaAdpcm.blockBytes(pcm.size))
            bytes[0] = ((VERSION shl 4) or (if (first) FLAG_FIRST else 0) or (if (last) FLAG_LAST else 0)).toByte()
            bytes[1] = ((seq shr 8) and 0xFF).toByte()
            bytes[2] = (seq and 0xFF).toByte()
            bytes[3] = (VoiceFormat.SAMPLE_RATE / 1000).toByte()
            ImaAdpcm.encode(pcm, 0, pcm.size, state, bytes, HEADER)
            return PREFIX + Base64.getEncoder().encodeToString(bytes)
        }

        /** The packet in [line], or null for anything malformed, too long or of another format. */
        fun decode(line: String): VoicePacket? {
            if (!line.startsWith(PREFIX) || line.length > MAX_LINE) return null
            val bytes = try {
                Base64.getDecoder().decode(line.substring(PREFIX.length))
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (bytes.size < HEADER + ImaAdpcm.HEADER_BYTES + 1) return null
            val head = bytes[0].toInt() and 0xFF
            if (head shr 4 != VERSION) return null
            if (bytes[3].toInt() != VoiceFormat.SAMPLE_RATE / 1000) return null
            val seq = ((bytes[1].toInt() and 0xFF) shl 8) or (bytes[2].toInt() and 0xFF)
            val pcm = ShortArray((bytes.size - HEADER - ImaAdpcm.HEADER_BYTES) * 2)
            if (ImaAdpcm.decode(bytes, HEADER, bytes.size - HEADER, pcm) < 0) return null
            return VoicePacket(seq, head and FLAG_FIRST != 0, head and FLAG_LAST != 0, pcm)
        }

        /** Signed distance from [b] to [a] in 16-bit sequence space. */
        fun seqDiff(a: Int, b: Int): Int = ((a - b + 32768) and 0xFFFF) - 32768
    }
}
