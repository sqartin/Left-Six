package com.pacenote.online

import com.pacenote.core.game.Callout
import com.pacenote.core.net.Message
import com.pacenote.online.RelayLink.Status
import com.pacenote.online.voice.ImaAdpcm
import com.pacenote.online.voice.VoiceFormat
import com.pacenote.online.voice.VoicePacket
import com.pacenote.online.voice.VoiceReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** Voice through the real relay, beside the game. */
class VoiceOverRelayTest {
    private val servers = ArrayList<RelayServer>()
    private val links = ArrayList<RelayLink>()

    @After
    fun tearDown() {
        links.forEach { it.close() }
        servers.forEach { it.stop() }
    }

    private fun pair(): Pair<RelayLink, RelayLink> {
        val s = RelayServer.start().also { servers += it }
        val a = RelayLink.create(s.url, "Ann").also { links += it }
        await("room code") { a.code != null }
        val b = RelayLink.join(s.url, a.code!!, "Bob").also { links += it }
        await("live") { a.status == Status.LIVE && b.status == Status.LIVE }
        return a to b
    }

    private fun frame(k: Int) = ShortArray(VoiceFormat.FRAME_SAMPLES) {
        (8000 * sin(2 * PI * 500.0 * (it + k * VoiceFormat.FRAME_SAMPLES) / VoiceFormat.SAMPLE_RATE)).toInt().toShort()
    }

    @Test
    fun `voice streams to the other phone while game messages keep flowing, apart`() {
        val (a, b) = pair()
        val state = ImaAdpcm.State()
        val calls = ArrayList<Message>()
        val voice = VoiceReceiver()
        val packets = 50 // two seconds
        var played = 0
        for (k in 0 until packets) {
            assertTrue("voice $k sent", a.sendVoice(VoicePacket.encode(k, k == 0, k == packets - 1, frame(k), state)))
            // The game's own traffic at its real rate alongside: a call or a ping a frame.
            a.send(if (k % 2 == 0) Message.Call(Callout.entries[k / 2 % Callout.entries.size]) else Message.Ping)
            Thread.sleep(VoiceFormat.FRAME_MS.toLong())
            while (true) calls += b.poll() ?: break
            voice.drain(b)
            // The playback clock: one frame out per frame period.
            if (voice.next() != null) played++
        }
        await("everything", 3_000) {
            while (true) calls += b.poll() ?: break
            voice.drain(b)
            if (voice.next() != null) played++
            Thread.sleep(VoiceFormat.FRAME_MS.toLong() - 5)
            calls.size == packets && b.voiceReceived.get() == packets
        }
        repeat(8) { if (voice.next() != null) played++ }
        // The game saw exactly its own messages, in order, and no voice.
        assertEquals(packets, calls.size)
        calls.forEachIndexed { k, m ->
            if (k % 2 == 0) assertEquals(Message.Call(Callout.entries[k / 2 % Callout.entries.size]), m) else assertEquals(Message.Ping, m)
        }
        assertEquals(0, voice.rejected)
        assertEquals(packets, a.voiceSent.get())
        assertEquals(0, a.voiceDropped.get())
        // And the voice played, near enough all of it, on a loaded test machine.
        assertTrue("played $played", played >= packets - 6)
        assertEquals(Status.LIVE, a.status)
    }

    @Test
    fun `voice goes both ways at once`() {
        val (a, b) = pair()
        val sa = ImaAdpcm.State()
        val sb = ImaAdpcm.State()
        repeat(20) { k ->
            a.sendVoice(VoicePacket.encode(k, false, false, frame(k), sa))
            b.sendVoice(VoicePacket.encode(k, false, false, frame(k), sb))
            Thread.sleep(40)
        }
        await("both") { a.voiceReceived.get() == 20 && b.voiceReceived.get() == 20 }
        assertTrue(a.poll() == null && b.poll() == null)
    }

    @Test
    fun `a burst of voice is held to the rate limit, so the relay never cuts the socket`() {
        val (a, b) = pair()
        val state = ImaAdpcm.State()
        var sent = 0
        repeat(300) { k -> if (a.sendVoice(VoicePacket.encode(k, false, false, frame(k), state))) sent++ }
        assertTrue("sent $sent", sent <= RelayLink.VOICE_BURST + 2)
        assertTrue(a.voiceDropped.get() >= 290)
        // Game messages still go, and the socket is still the same one.
        a.send(Message.Flare)
        var got: Message? = null
        await("flare") { got = b.poll(); got != null }
        assertEquals(Message.Flare, got)
        Thread.sleep(300)
        assertEquals(Status.LIVE, a.status)
        assertEquals(Status.LIVE, b.status)
    }

    @Test
    fun `voice is dropped, not queued, when the link is not live or the line is not voice`() {
        val s = RelayServer.start().also { servers += it }
        val a = RelayLink.create(s.url, "Ann").also { links += it }
        await("waiting") { a.status == Status.WAITING_FOR_PEER }
        assertFalse(a.sendVoice(VoicePacket.encode(0, true, false, frame(0), ImaAdpcm.State())))
        assertFalse(a.sendVoice("S|not voice"))
        assertFalse(a.sendVoice("V|" + "A".repeat(VoicePacket.MAX_LINE)))
    }

    @Test
    fun `stray voice-prefixed junk never reaches the game and does not break it`() {
        val (a, b) = pair()
        a.sendRawForTest("V|garbage")
        a.send(Message.Flare)
        var got: Message? = null
        await("flare") { got = b.poll(); got != null }
        assertEquals(Message.Flare, got)
        await("junk in the voice queue") { b.voiceReceived.get() == 1 }
        val r = VoiceReceiver()
        r.drain(b)
        assertEquals(1, r.rejected)
    }
}
