package com.pacenote.online.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

class VoiceCodecTest {
    private val n = VoiceFormat.FRAME_SAMPLES

    private fun tone(hz: Double, amplitude: Double, samples: Int, phase0: Int = 0) =
        ShortArray(samples) { (amplitude * 32767 * sin(2 * PI * hz * (it + phase0) / VoiceFormat.SAMPLE_RATE)).toInt().toShort() }

    /** 200 Hz to 6 kHz over one second, the band speech lives in. */
    private fun chirp(samples: Int, amplitude: Double = 0.5): ShortArray {
        val f0 = 200.0
        val f1 = 6000.0
        val t1 = samples.toDouble() / VoiceFormat.SAMPLE_RATE
        return ShortArray(samples) {
            val t = it.toDouble() / VoiceFormat.SAMPLE_RATE
            (amplitude * 32767 * sin(2 * PI * (f0 * t + (f1 - f0) * t * t / (2 * t1)))).toInt().toShort()
        }
    }

    private fun snrDb(original: ShortArray, decoded: ShortArray): Double {
        var signal = 0.0
        var noise = 0.0
        for (i in original.indices) {
            signal += original[i].toDouble() * original[i]
            val e = original[i].toDouble() - decoded[i]
            noise += e * e
        }
        return 10 * log10(signal / noise.coerceAtLeast(1.0))
    }

    /** Through packets on the wire and back, frame by frame, as the real path does. */
    private fun roundTrip(pcm: ShortArray): ShortArray {
        val state = ImaAdpcm.State()
        val out = ShortArray(pcm.size)
        var seq = 0
        for (start in pcm.indices step n) {
            val line = VoicePacket.encode(seq, start == 0, false, pcm.copyOfRange(start, start + n), state)
            val packet = VoicePacket.decode(line)!!
            assertEquals(seq, packet.seq)
            packet.pcm.copyInto(out, start)
            seq++
        }
        return out
    }

    @Test
    fun `a 1 kHz tone survives with a good signal to noise ratio`() {
        val pcm = tone(1000.0, 0.5, n * 25)
        val snr = snrDb(pcm, roundTrip(pcm))
        assertTrue("SNR $snr dB", snr > 25.0)
    }

    @Test
    fun `a speech band chirp survives`() {
        val pcm = chirp(n * 25)
        val snr = snrDb(pcm, roundTrip(pcm))
        assertTrue("SNR $snr dB", snr > 15.0)
    }

    @Test
    fun `a quiet tone survives too`() {
        val pcm = tone(440.0, 0.02, n * 25)
        val snr = snrDb(pcm, roundTrip(pcm))
        assertTrue("SNR $snr dB", snr > 20.0)
    }

    @Test
    fun `full scale square wave does not overflow`() {
        val pcm = ShortArray(n * 5) { if ((it / 20) % 2 == 0) 32767 else -32768 }
        val out = roundTrip(pcm)
        assertTrue(snrDb(pcm, out) > 5.0)
    }

    @Test
    fun `each packet decodes on its own, so a lost one costs only itself`() {
        val pcm = tone(700.0, 0.4, n * 10)
        val state = ImaAdpcm.State()
        val lines = (0 until 10).map { VoicePacket.encode(it, false, false, pcm.copyOfRange(it * n, (it + 1) * n), state) }
        // Decode only the eighth packet, without any before it.
        val alone = VoicePacket.decode(lines[7])!!.pcm
        assertTrue(snrDb(pcm.copyOfRange(7 * n, 8 * n), alone) > 25.0)
    }

    @Test
    fun `packet size, flags and wire format`() {
        val line = VoicePacket.encode(65535, true, true, ShortArray(n), ImaAdpcm.State())
        assertTrue(line.startsWith("V|"))
        assertEquals(327, VoicePacket.PACKET_BYTES)
        assertEquals(2 + 436, line.length)
        val p = VoicePacket.decode(line)!!
        assertEquals(65535, p.seq)
        assertTrue(p.first)
        assertTrue(p.last)
        assertEquals(n, p.pcm.size)
        val plain = VoicePacket.decode(VoicePacket.encode(3, false, false, ShortArray(n), ImaAdpcm.State()))!!
        assertFalse(plain.first)
        assertFalse(plain.last)
        // 25 packets a second, in bits: about 88 kbit/s while talking.
        assertTrue(line.length * 25 * 8 in 80_000..96_000)
    }

    @Test
    fun `malformed voice lines are rejected without throwing`() {
        assertNull(VoicePacket.decode("V|"))
        assertNull(VoicePacket.decode("V|!!!notbase64"))
        assertNull(VoicePacket.decode("V|AAAA"))
        assertNull(VoicePacket.decode("S|1|2"))
        assertNull(VoicePacket.decode("V|" + "A".repeat(5000)))
        // Another version.
        val good = VoicePacket.encode(1, false, false, ShortArray(n), ImaAdpcm.State())
        val bytes = java.util.Base64.getDecoder().decode(good.substring(2))
        bytes[0] = 0x20
        assertNull(VoicePacket.decode("V|" + java.util.Base64.getEncoder().encodeToString(bytes)))
        // A bad step index.
        bytes[0] = 0x10
        bytes[6] = 99
        assertNull(VoicePacket.decode("V|" + java.util.Base64.getEncoder().encodeToString(bytes)))
    }

    @Test
    fun `sequence arithmetic wraps`() {
        assertEquals(1, VoicePacket.seqDiff(0, 65535))
        assertEquals(-1, VoicePacket.seqDiff(65535, 0))
        assertEquals(5, VoicePacket.seqDiff(10, 5))
    }

    @Test
    fun `game lines are never voice and voice is never a game message`() {
        assertNull(com.pacenote.core.net.Codec.decode(VoicePacket.encode(1, true, false, ShortArray(n), ImaAdpcm.State())))
        assertNull(VoicePacket.decode(com.pacenote.core.net.Codec.encode(com.pacenote.core.net.Message.Flare)))
    }
}
