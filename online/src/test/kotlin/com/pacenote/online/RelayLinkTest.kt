package com.pacenote.online

import com.pacenote.core.game.Callout
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.net.Codec
import com.pacenote.core.net.Message
import com.pacenote.core.net.Setup
import com.pacenote.online.RelayLink.Failure
import com.pacenote.online.RelayLink.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayLinkTest {
    private val servers = ArrayList<RelayServer>()
    private val links = ArrayList<RelayLink>()

    private fun server(options: String? = null, port: Int = RelayServer.freePort()) =
        RelayServer.start(port, options).also { servers += it }

    private fun RelayLink.tracked() = also { links += it }

    @After
    fun tearDown() {
        links.forEach { it.close() }
        servers.forEach { it.stop() }
    }

    private fun RelayLink.awaitStatus(status: Status, timeoutMs: Long = 5_000) =
        await("status $status", timeoutMs, { "(was ${this.status}, failure ${this.failure})" }) { this.status == status }

    private fun RelayLink.take(timeoutMs: Long = 3_000): Message {
        var m: Message? = null
        await("a message", timeoutMs) { m = poll(); m != null }
        return m!!
    }

    /** A creator and a joiner, both LIVE. */
    private fun pair(url: String, options: RelayOptions = RelayOptions()): Pair<RelayLink, RelayLink> {
        val a = RelayLink.create(url, "Ann", options).tracked()
        await("room code") { a.code != null }
        val b = RelayLink.join(url, a.code!!, "Bob", options).tracked()
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        return a to b
    }

    // --- getting a room ---------------------------------------------------------------------

    @Test
    fun `create yields a room code and waits for a peer`() {
        val s = server()
        val a = RelayLink.create(s.url, "Ann").tracked()
        assertTrue(a.isOpen)
        assertFalse(a.peerPresent)
        a.awaitStatus(Status.WAITING_FOR_PEER)
        assertTrue(Regex("[A-HJ-NP-Z2-9]{5}").matches(a.code!!))
        assertEquals(0, a.seat)
        assertNull(a.peerName)
        assertNull(a.failure)
        assertTrue(a.isOpen)
        assertFalse(a.peerPresent)
    }

    @Test
    fun `join with the code in any case makes both live and tells the names`() {
        val s = server()
        val a = RelayLink.create(s.url, "Ann").tracked()
        await("room code") { a.code != null }
        val b = RelayLink.join(s.url, " ${a.code!!.lowercase()} ", "Bob").tracked()
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        assertEquals("Bob", a.peerName)
        assertEquals("Ann", b.peerName)
        assertEquals(0, a.seat)
        assertEquals(1, b.seat)
        assertEquals(a.code, b.code)
        assertTrue(a.peerPresent && b.peerPresent && a.isOpen && b.isOpen)
        assertNull(a.failure)
        assertNull(b.failure)
    }

    @Test
    fun `the url is normalised`() {
        val s = server()
        val a = RelayLink.create("http://127.0.0.1:${s.port}", "Ann").tracked()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        val b = RelayLink.join("127.0.0.1:${s.port}", a.code!!, "Bob").tracked()
        b.awaitStatus(Status.LIVE)
    }

    @Test
    fun `a wrong code closes with NO_ROOM`() {
        val s = server()
        val b = RelayLink.join(s.url, "ZZZZZ", "Bob").tracked()
        b.awaitStatus(Status.CLOSED)
        assertEquals(Failure.NO_ROOM, b.failure)
        assertFalse(b.isOpen)
        assertFalse(b.peerPresent)
        assertNull(b.code)
    }

    @Test
    fun `a third joiner is told the room is full`() {
        val s = server()
        val (a, b) = pair(s.url)
        val c = RelayLink.join(s.url, a.code!!, "Cy").tracked()
        c.awaitStatus(Status.CLOSED)
        assertEquals(Failure.ROOM_FULL, c.failure)
        assertEquals(Status.LIVE, a.status)
        assertEquals(Status.LIVE, b.status)
    }

    @Test
    fun `a full relay answers BUSY`() {
        val s = server("""{"maxRooms":1}""")
        RelayLink.create(s.url, "Ann").tracked().awaitStatus(Status.WAITING_FOR_PEER)
        val other = RelayLink.create(s.url, "Cy").tracked()
        other.awaitStatus(Status.CLOSED)
        assertEquals(Failure.BUSY, other.failure)
    }

    @Test
    fun `an unreachable server gives up after the connect window`() {
        val started = System.nanoTime()
        val a = RelayLink.create("ws://127.0.0.1:${RelayServer.freePort()}/ws", "Ann", RelayOptions(connectWindowMs = 1_200)).tracked()
        assertEquals(Status.CONNECTING, a.status)
        Thread.sleep(700)
        assertEquals("still trying inside the window", Status.CONNECTING, a.status)
        a.awaitStatus(Status.CLOSED, 4_000)
        assertEquals(Failure.UNREACHABLE, a.failure)
        assertFalse(a.isOpen)
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 1_100)
    }

    @Test
    fun `an unusable url is unreachable at once`() {
        val a = RelayLink.create("ftp://nowhere", "Ann").tracked()
        a.awaitStatus(Status.CLOSED, 1_000)
        assertEquals(Failure.UNREACHABLE, a.failure)
    }

    @Test
    fun `keeps trying while a sleeping server wakes up`() {
        val port = RelayServer.freePort()
        val a = RelayLink.create("ws://127.0.0.1:$port/ws", "Ann", RelayOptions(connectWindowMs = 20_000)).tracked()
        Thread.sleep(1_200)
        assertEquals(Status.CONNECTING, a.status)
        server(port = port)
        a.awaitStatus(Status.WAITING_FOR_PEER, 8_000)
        assertNotNull(a.code)
    }

    // --- game traffic -----------------------------------------------------------------------

    @Test
    fun `game messages flow both ways, decoded and in order`() {
        val s = server()
        val (a, b) = pair(s.url)
        val fromA = listOf(
            Message.Hello(Codec.PROTOCOL_VERSION, "Ann"),
            Message.Lobby(Setup(stage = 1), true),
            Message.Start(Setup(stage = 1), 987654321012345L),
            Message.Ping,
        )
        val fromB = listOf(
            Message.Hello(Codec.PROTOCOL_VERSION, "Bob"),
            Message.ReadyState(true),
            Message.Call(Callout.entries[2]),
            Message.Flare,
            Message.Request(Message.Ask.RETRY),
        )
        fromA.forEach(a::send)
        fromB.forEach(b::send)
        assertEquals(fromA, List(fromA.size) { b.take() })
        assertEquals(fromB, List(fromB.size) { a.take() })
        Thread.sleep(100)
        assertNull(a.poll())
        assertNull(b.poll())
    }

    @Test
    fun `a 20 Hz snapshot stream arrives intact in both directions`() {
        val s = server()
        val (a, b) = pair(s.url)
        val runA = StageRun(Stages.all[0], 11L)
        val runB = StageRun(Stages.all[0], 22L)
        val input = com.pacenote.core.game.DriverInput(throttle = true)
        val sentA = ArrayList<Message>()
        val sentB = ArrayList<Message>()
        val gotA = ArrayList<Message>()
        val gotB = ArrayList<Message>()
        val frames = 60
        val start = System.nanoTime()
        for (i in 0 until frames) {
            repeat(6) { runA.step(input); runB.step(input) }
            Message.Snap(runA.snapshot()).let { a.send(it); sentA += Codec.decode(Codec.encode(it))!! }
            Message.Snap(runB.snapshot()).let { b.send(it); sentB += Codec.decode(Codec.encode(it))!! }
            if (i % 10 == 0) Message.Ping.let { a.send(it); sentA += it }
            // The game loop polls every frame while it sends.
            val next = start + (i + 1) * 50_000_000L
            while (System.nanoTime() < next) {
                a.poll()?.let(gotA::add)
                b.poll()?.let(gotB::add)
                Thread.sleep(2)
            }
        }
        await("all frames", 3_000, { "(a got ${gotA.size}/${sentB.size}, b got ${gotB.size}/${sentA.size})" }) {
            a.poll()?.let(gotA::add)
            b.poll()?.let(gotB::add)
            gotA.size >= sentB.size && gotB.size >= sentA.size
        }
        assertEquals(sentA, gotB)
        assertEquals(sentB, gotA)
        assertEquals(Status.LIVE, a.status)
        assertEquals(Status.LIVE, b.status)
    }

    @Test
    fun `sending before the peer is there is dropped silently`() {
        val s = server()
        val a = RelayLink.create(s.url, "Ann").tracked()
        a.send(Message.Ping) // still connecting
        a.awaitStatus(Status.WAITING_FOR_PEER)
        a.send(Message.Ping) // nobody there
        val b = RelayLink.join(s.url, a.code!!, "Bob").tracked()
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
        assertNull(b.poll())
    }

    @Test
    fun `the greeting sent before the room is live is delivered once it is`() {
        // A Session says hello the moment it is made, which may be before there is anyone to hear it,
        // and if the link is live by its first frame it never learns that it should say it again.
        val s = server()
        val a = RelayLink.create(s.url, "Ann").tracked()
        a.send(Message.Hello(Codec.PROTOCOL_VERSION, "Ann"))
        a.send(Message.Ping)
        a.awaitStatus(Status.WAITING_FOR_PEER)
        a.send(Message.Ping)
        val b = RelayLink.join(s.url, a.code!!, "Bob").tracked()
        b.send(Message.Hello(Codec.PROTOCOL_VERSION, "Bob"))
        assertEquals(Message.Hello(Codec.PROTOCOL_VERSION, "Bob"), a.take())
        assertEquals(Message.Hello(Codec.PROTOCOL_VERSION, "Ann"), b.take())
        // Only that first time: after a drop the session notices and greets again by itself.
        b.dropForTest()
        b.awaitStatus(Status.RECONNECTING, 1_000)
        b.send(Message.Hello(Codec.PROTOCOL_VERSION, "Bob"))
        a.awaitStatus(Status.PEER_AWAY)
        a.send(Message.Hello(Codec.PROTOCOL_VERSION, "Ann"))
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
        Thread.sleep(100)
        assertNull(a.poll())
        assertNull(b.poll())
    }

    @Test
    fun `frames that are not game messages are skipped`() {
        val s = server()
        val (a, b) = pair(s.url)
        a.sendRawForTest("garbage|that|means|nothing")
        a.sendRawForTest("")
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
        assertNull(b.poll())
    }

    @Test
    fun `latency is measured`() {
        val s = server()
        val a = RelayLink.create(s.url, "Ann", RelayOptions(latencyIntervalMs = 100)).tracked()
        assertNull(a.latencyMs)
        await("latency") { a.latencyMs != null }
        assertTrue("latency ${a.latencyMs}", a.latencyMs!! in 0..500)
        assertEquals(Status.WAITING_FOR_PEER, a.status)
    }

    // --- leaving ----------------------------------------------------------------------------

    @Test
    fun `when the creator closes the joiner is told the host left`() {
        val s = server()
        val (a, b) = pair(s.url)
        a.close()
        assertEquals(Status.CLOSED, a.status)
        assertNull(a.failure)
        assertFalse(a.isOpen)
        b.awaitStatus(Status.CLOSED)
        assertEquals(Failure.HOST_LEFT, b.failure)
        assertFalse(b.isOpen)
        assertFalse(b.peerPresent)
        Thread.sleep(800)
        assertEquals("no reconnection after the room closed", Status.CLOSED, b.status)
    }

    @Test
    fun `when the joiner closes the creator waits again and someone else can join`() {
        val s = server()
        val (a, b) = pair(s.url)
        b.close()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        assertNull(a.peerName)
        assertTrue(a.isOpen)
        assertFalse(a.peerPresent)
        val c = RelayLink.join(s.url, a.code!!, "Cy").tracked()
        a.awaitStatus(Status.LIVE)
        c.awaitStatus(Status.LIVE)
        assertEquals("Cy", a.peerName)
        c.send(Message.Flare)
        assertEquals(Message.Flare, a.take())
    }

    @Test
    fun `close is idempotent and final`() {
        val s = server()
        val a = RelayLink.create(s.url, "Ann").tracked()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        val code = a.code!!
        a.close()
        a.close()
        a.send(Message.Ping)
        assertEquals(Status.CLOSED, a.status)
        assertNull(a.failure)
        // The room is gone on the server, and the link does not come back.
        val b = RelayLink.join(s.url, code, "Bob").tracked()
        b.awaitStatus(Status.CLOSED)
        assertEquals(Failure.NO_ROOM, b.failure)
        assertEquals(Status.CLOSED, a.status)
    }

    @Test
    fun `close while still connecting never opens a room`() {
        val a = RelayLink.create("ws://127.0.0.1:${RelayServer.freePort()}/ws", "Ann").tracked()
        a.close()
        Thread.sleep(700)
        assertEquals(Status.CLOSED, a.status)
        assertNull(a.failure)
    }

    // --- dropping and coming back -----------------------------------------------------------

    @Test
    fun `an abrupt drop of the joiner is resumed and messages flow again`() {
        val s = server()
        val (a, b) = pair(s.url)
        b.dropForTest()
        b.awaitStatus(Status.RECONNECTING, 1_000)
        assertTrue(b.isOpen)
        assertFalse(b.peerPresent)
        a.awaitStatus(Status.PEER_AWAY)
        assertTrue(a.isOpen)
        assertFalse(a.peerPresent)
        assertEquals("Bob", a.peerName)
        a.send(Message.Ping) // lost: nobody there
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        assertEquals(1, b.seat)
        assertEquals("Ann", b.peerName)
        a.send(Message.Flare)
        b.send(Message.ReadyState(true))
        assertEquals(Message.Flare, b.take())
        assertEquals(Message.ReadyState(true), a.take())
    }

    @Test
    fun `an abrupt drop of the creator is resumed too`() {
        val s = server()
        val (a, b) = pair(s.url)
        val code = a.code
        a.dropForTest()
        a.awaitStatus(Status.RECONNECTING, 1_000)
        b.awaitStatus(Status.PEER_AWAY)
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        assertEquals(code, a.code)
        assertEquals(0, a.seat)
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
    }

    @Test
    fun `survives several drops in a row`() {
        val s = server()
        val (a, b) = pair(s.url)
        repeat(3) { round ->
            (if (round % 2 == 0) a else b).dropForTest()
            await("somebody notices") { a.status != Status.LIVE || b.status != Status.LIVE }
            await("both live again") { a.status == Status.LIVE && b.status == Status.LIVE }
            a.send(Message.Start(Setup(), round.toLong()))
            assertEquals(Message.Start(Setup(), round.toLong()), b.take())
        }
    }

    @Test
    fun `a creator with nobody in the room resumes back to waiting`() {
        val s = server()
        val a = RelayLink.create(s.url, "Ann").tracked()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        a.dropForTest()
        a.awaitStatus(Status.RECONNECTING, 1_000)
        a.awaitStatus(Status.WAITING_FOR_PEER)
    }

    @Test
    fun `both drop - the first one back sees the peer away until the other returns`() {
        val s = server()
        val (a, b) = pair(s.url, RelayOptions(backoffMs = listOf(400)))
        val slow = RelayOptions(backoffMs = listOf(1_500))
        b.close()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        val c = RelayLink.join(s.url, a.code!!, "Cy", slow).tracked()
        c.awaitStatus(Status.LIVE)
        a.awaitStatus(Status.LIVE)
        c.dropForTest()
        a.dropForTest()
        a.awaitStatus(Status.PEER_AWAY, 2_000)
        assertEquals("Cy", a.peerName)
        a.awaitStatus(Status.LIVE)
        c.awaitStatus(Status.LIVE)
    }

    @Test
    fun `a silent reconnection makes the peer look away briefly so the session re-syncs`() {
        val s = server()
        val (a, b) = pair(s.url)
        // b's old socket is left half-open and a new one resumes: the relay never says "lost".
        b.resumeOverForTest()
        a.awaitStatus(Status.PEER_AWAY, 2_000)
        a.awaitStatus(Status.LIVE, 2_000)
        b.awaitStatus(Status.LIVE, 2_000)
        b.send(Message.Flare)
        assertEquals(Message.Flare, a.take())
        Thread.sleep(300)
        assertEquals("the replaced socket's close must not disturb the new one", Status.LIVE, b.status)
    }

    @Test
    fun `resuming gives up when the window runs out`() {
        val s = server()
        val (a, b) = pair(s.url, RelayOptions(resumeWindowMs = 1_500))
        s.stop()
        a.awaitStatus(Status.RECONNECTING, 2_000)
        b.awaitStatus(Status.RECONNECTING, 2_000)
        assertTrue(a.isOpen)
        a.awaitStatus(Status.CLOSED, 5_000)
        b.awaitStatus(Status.CLOSED, 5_000)
        assertEquals(Failure.GAVE_UP, a.failure)
        assertEquals(Failure.GAVE_UP, b.failure)
    }

    @Test
    fun `resuming into a relay that forgot the room is ROOM_EXPIRED`() {
        val s = server()
        val (a, b) = pair(s.url)
        s.stop()
        a.awaitStatus(Status.RECONNECTING, 2_000)
        server(port = s.port) // restarted: no rooms
        a.awaitStatus(Status.CLOSED, 8_000)
        b.awaitStatus(Status.CLOSED, 8_000)
        assertEquals(Failure.ROOM_EXPIRED, a.failure)
        assertEquals(Failure.ROOM_EXPIRED, b.failure)
    }

    @Test
    fun `a creator away past the relay's grace finds the room expired, and the joiner is told the host left`() {
        val s = server("""{"resumeGraceMs":250}""")
        val (a, b) = pair(s.url, RelayOptions(backoffMs = listOf(900)))
        a.dropForTest()
        b.awaitStatus(Status.PEER_AWAY)
        b.awaitStatus(Status.CLOSED)
        assertEquals(Failure.HOST_LEFT, b.failure)
        a.awaitStatus(Status.CLOSED)
        assertEquals(Failure.ROOM_EXPIRED, a.failure)
    }

    @Test
    fun `a joiner away past the relay's grace frees the seat for the creator`() {
        val s = server("""{"resumeGraceMs":250}""")
        val (a, b) = pair(s.url, RelayOptions(backoffMs = listOf(900)))
        b.dropForTest()
        a.awaitStatus(Status.PEER_AWAY)
        a.awaitStatus(Status.WAITING_FOR_PEER)
        assertNull(a.peerName)
        b.awaitStatus(Status.CLOSED)
        assertEquals(Failure.ROOM_EXPIRED, b.failure)
    }

    @Test
    fun `an idle room is closed as expired`() {
        val s = server("""{"idleRoomMs":300}""")
        val a = RelayLink.create(s.url, "Ann", RelayOptions(latencyIntervalMs = 60_000)).tracked()
        a.awaitStatus(Status.CLOSED)
        assertEquals(Failure.ROOM_EXPIRED, a.failure)
    }

    @Test
    fun `the relay's own ping timeout is survived`() {
        // The relay drops sockets that miss a protocol pong; OkHttp answers them, so nothing happens.
        val s = server("""{"pingIntervalMs":100}""")
        val (a, b) = pair(s.url)
        Thread.sleep(600)
        assertEquals(Status.LIVE, a.status)
        assertEquals(Status.LIVE, b.status)
    }
}
