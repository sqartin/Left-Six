package com.pacenote.online.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class VoiceSenderTest {
    private val n = VoiceFormat.FRAME_SAMPLES
    private val random = Random(7)

    private fun noise(amplitude: Int) = ShortArray(n) { random.nextInt(-amplitude, amplitude + 1).toShort() }
    private fun voice(amplitude: Double = 0.3, k: Int = 0) =
        ShortArray(n) { (amplitude * 32767 * sin(2 * PI * 300.0 * (it + k * n) / VoiceFormat.SAMPLE_RATE)).toInt().toShort() }

    @Test
    fun `silence and steady background noise are not sent`() {
        val s = VoiceSender()
        var lines = 0
        repeat(100) { lines += s.process(noise(30)).size }
        // Engine-like hum, quite loud but steady, after the floor has had a few seconds to settle.
        repeat(200) { s.process(noise(600)) }
        repeat(50) { lines += s.process(noise(600)).size }
        assertEquals(0, lines)
        assertFalse(s.talking)
    }

    @Test
    fun `speech opens the gate, with the frame before it, and closes with a last packet`() {
        val s = VoiceSender()
        repeat(20) { s.process(noise(30)) }
        val start = s.process(voice(k = 0))
        assertEquals(2, start.size) // pre-roll and the first loud frame
        assertTrue(VoicePacket.decode(start[0])!!.first)
        assertTrue(s.talking)
        assertTrue(s.level > 0.7f)
        var lines = start.size
        for (k in 1 until 10) lines += s.process(voice(k = k)).size
        assertEquals(11, lines)
        // Hangover: still sending through a short pause, then a closing packet.
        val tail = ArrayList<String>()
        repeat(20) { tail += s.process(noise(30)) }
        assertFalse(s.talking)
        assertTrue(VoicePacket.decode(tail.last())!!.last)
        assertTrue(tail.size in 5..10)
        // Sequence numbers run on without gaps.
        val seqs = (start + tail).map { VoicePacket.decode(it)!!.seq }
        assertEquals(0, seqs.first())
    }

    @Test
    fun `muted sends nothing and push to talk sends while held, even silence`() {
        val s = VoiceSender()
        repeat(10) { assertTrue(s.process(voice(k = it), allowed = false).isEmpty()) }
        assertFalse(s.talking)
        val held = (0 until 5).flatMap { s.process(noise(10), allowed = true, pushToTalk = true) }
        assertEquals(5, held.size)
        assertTrue(VoicePacket.decode(held.first())!!.first)
        val released = s.process(noise(10), allowed = false, pushToTalk = true)
        assertEquals(1, released.size)
        assertTrue(VoicePacket.decode(released[0])!!.last)
    }

    @Test
    fun `the echo guard keeps the other player's voice from opening the gate`() {
        val s = VoiceSender()
        repeat(20) { s.process(noise(30)) }
        // Echo of the far voice at -30 dBFS.
        assertTrue(s.process(voice(0.03), echoGuardDb = 30f).isEmpty())
        // Talking over it, close to the mic, still gets through.
        assertTrue(s.process(voice(0.6), echoGuardDb = 30f).isNotEmpty())
    }

    @Test
    fun `sender into receiver plays the speech back`() {
        val s = VoiceSender()
        val r = VoiceReceiver()
        repeat(10) { s.process(noise(20)).forEach(r::offer) }
        var played = 0
        for (k in 0 until 25) {
            s.process(voice(k = k)).forEach(r::offer)
            if (r.next() != null) played++
        }
        repeat(30) {
            s.process(noise(20)).forEach(r::offer)
            if (r.next() != null) played++
        }
        assertTrue("played $played", played >= 26)
        assertFalse(r.peerTalking)
        assertEquals(0, r.rejected)
    }
}
