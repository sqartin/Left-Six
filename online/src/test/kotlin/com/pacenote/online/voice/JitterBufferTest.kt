package com.pacenote.online.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JitterBufferTest {
    private val n = VoiceFormat.FRAME_SAMPLES

    /** A frame whose every sample is its marker, so the test can see which one played. */
    private fun frame(marker: Int) = ShortArray(n) { (marker * 100).toShort() }
    private fun ShortArray?.marker(): Int? = this?.let { it[0] / 100 }

    @Test
    fun `waits for the target, then plays in order`() {
        val jb = JitterBuffer(minFrames = 2)
        jb.push(0, frame(1))
        assertNull(jb.pull())
        jb.push(1, frame(2))
        assertEquals(1, jb.pull().marker())
        jb.push(2, frame(3))
        assertEquals(2, jb.pull().marker())
        assertEquals(3, jb.pull().marker())
        assertEquals(3, jb.played)
    }

    @Test
    fun `a single short packet plays after waiting the target`() {
        val jb = JitterBuffer(minFrames = 3)
        jb.push(0, frame(7), last = true)
        assertNull(jb.pull())
        assertNull(jb.pull())
        assertEquals(7, jb.pull().marker())
        assertFalse(jb.playing)
    }

    @Test
    fun `reordered packets come out in order`() {
        val jb = JitterBuffer(minFrames = 3)
        jb.push(2, frame(3))
        jb.push(0, frame(1))
        jb.push(1, frame(2))
        jb.push(4, frame(5))
        jb.push(3, frame(4))
        assertEquals(listOf(1, 2, 3, 4, 5), (0 until 5).map { jb.pull().marker() })
        assertEquals(0, jb.concealed)
        assertEquals(0, jb.late)
    }

    @Test
    fun `a lost packet is covered by the last one, faded`() {
        val jb = JitterBuffer(minFrames = 2)
        jb.push(0, frame(10))
        jb.push(1, frame(20))
        jb.push(3, frame(40))
        assertEquals(10, jb.pull().marker())
        assertEquals(20, jb.pull().marker())
        val cover = jb.pull()!!
        assertEquals((2000 * 0.7f).toInt(), cover[0].toInt())
        assertEquals(40, jb.pull().marker())
        assertEquals(1, jb.concealed)
    }

    @Test
    fun `a packet after its turn is dropped and the next spurt waits longer`() {
        val jb = JitterBuffer(minFrames = 2, maxFrames = 4)
        jb.push(0, frame(1))
        jb.push(1, frame(2))
        jb.push(3, frame(4), last = true)
        jb.pull()
        jb.pull()
        jb.pull() // seq 2 concealed
        jb.push(2, frame(3)) // too late
        assertEquals(1, jb.late)
        assertEquals(4, jb.pull().marker())
        assertFalse(jb.playing)
        assertEquals(3, jb.target)
        // A clean spurt brings it back down.
        for (s in 4..7) jb.push(s, frame(s), last = s == 7)
        repeat(4) { assertNotNull(jb.pull()) }
        assertEquals(2, jb.target)
    }

    @Test
    fun `the end of a spurt stops at once, and the stream gives up when packets stop`() {
        val jb = JitterBuffer(minFrames = 1, maxConceal = 2)
        jb.push(0, frame(1))
        assertEquals(1, jb.pull().marker())
        assertNotNull(jb.pull()) // concealed
        assertNotNull(jb.pull()) // concealed
        assertNull(jb.pull()) // given up
        assertFalse(jb.playing)
        jb.push(1, frame(2), last = true)
        assertEquals(2, jb.pull().marker())
        assertFalse(jb.playing)
        assertNull(jb.pull())
    }

    @Test
    fun `a backlog is trimmed to catch up`() {
        val jb = JitterBuffer(minFrames = 2, slackFrames = 2)
        for (s in 0 until 10) jb.push(s, frame(s))
        val first = jb.pull().marker()!!
        assertTrue("started at $first", first >= 5)
        assertTrue(jb.trimmed >= 5)
    }

    @Test
    fun `sequence numbers wrap around`() {
        val jb = JitterBuffer(minFrames = 2)
        jb.push(65535, frame(1))
        jb.push(0, frame(2))
        jb.push(1, frame(3))
        assertEquals(listOf(1, 2, 3), (0 until 3).map { jb.pull().marker() })
    }

    @Test
    fun `a sender that restarted its numbering is followed`() {
        val jb = JitterBuffer(minFrames = 1)
        jb.push(30000, frame(1))
        assertEquals(1, jb.pull().marker())
        jb.push(0, frame(2))
        assertEquals(2, jb.pull().marker())
    }

    @Test
    fun `duplicates are ignored`() {
        val jb = JitterBuffer(minFrames = 2)
        jb.push(0, frame(1))
        jb.push(0, frame(9))
        jb.push(1, frame(2))
        assertEquals(1, jb.pull().marker())
        assertEquals(2, jb.pull().marker())
    }
}
