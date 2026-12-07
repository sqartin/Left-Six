package com.pacenote.online

import com.pacenote.core.game.Callout
import com.pacenote.core.net.Message
import com.pacenote.online.RoomLink.Failure
import com.pacenote.online.RoomLink.Status
import com.pacenote.online.mqtt.MqttClient
import com.pacenote.online.mqtt.MqttPacket
import com.pacenote.online.mqtt.RoomCrypto
import com.pacenote.online.voice.ImaAdpcm
import com.pacenote.online.voice.VoiceFormat
import com.pacenote.online.voice.VoicePacket
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.Executors

/** [MqttLink] against a real MQTT broker (aedes) on this machine. */
class MqttLinkTest {
    private val links = ArrayList<MqttLink>()

    companion object {
        private lateinit var broker: TestBroker

        @BeforeClass
        @JvmStatic
        fun startBroker() {
            broker = TestBroker.start()
        }

        @AfterClass
        @JvmStatic
        fun stopBroker() {
            if (::broker.isInitialized) broker.stop()
        }

        /** A port with nothing listening: connections to it are refused at once. */
        fun deadUrl(): String {
            val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            return "ws://127.0.0.1:$port/mqtt"
        }
    }

    /** Short timings, every broker slot pointing at the local broker unless told otherwise. */
    private fun options(
        brokers: List<String> = listOf(broker.url, broker.url, broker.url),
        graceMs: Long = 120_000,
        peerSilentMs: Long = 6_000,
        resumeWindowMs: Long = 20_000,
        connectWindowMs: Long = 6_000,
    ) = MqttOptions(
        brokers = brokers,
        connectWindowMs = connectWindowMs,
        connectTimeoutMs = 2_000,
        joinTimeoutMs = 1_500,
        joinRetryMs = 300,
        collisionWaitMs = 200,
        resumeWindowMs = resumeWindowMs,
        keepAliveSeconds = 5,
        heartbeatMs = 300,
        peerSilentMs = peerSilentMs,
        graceMs = graceMs,
        backoffMs = listOf(100, 200, 400),
        resyncBlipMs = 250,
    )

    private fun MqttLink.tracked() = also { links += it }

    @After
    fun tearDown() {
        links.forEach { it.close() }
    }

    private fun RoomLink.awaitStatus(status: Status, timeoutMs: Long = 6_000) =
        await("status $status", timeoutMs, { "(was ${this.status}, failure ${this.failure})" }) { this.status == status }

    private fun RoomLink.take(timeoutMs: Long = 3_000): Message {
        var m: Message? = null
        await("a message", timeoutMs) { m = poll(); m != null }
        return m!!
    }

    private fun create(o: MqttOptions = options()): MqttLink {
        val a = MqttLink.create("Ann", o).tracked()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        return a
    }

    private fun pair(o: MqttOptions = options()): Pair<MqttLink, MqttLink> {
        val a = create(o)
        val b = MqttLink.join(a.code!!, "Bob", o).tracked()
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        return a to b
    }

    // --- getting a room ---------------------------------------------------------------------

    @Test
    fun `make a room needs nothing but a name, and gives a code`() {
        val a = MqttLink.create("Ann", options()).tracked()
        assertTrue(a.isOpen)
        assertFalse(a.peerPresent)
        assertEquals(Status.CONNECTING, a.status)
        assertNull(a.code)
        a.awaitStatus(Status.WAITING_FOR_PEER)
        assertTrue(RoomCode.isValid(a.code!!))
        assertEquals(0, RoomCode.slot(a.code!!))
        assertEquals(broker.url, a.brokerUrl)
        assertEquals(0, a.seat)
        assertNull(a.peerName)
        assertFalse(a.peerPresent)
    }

    @Test
    fun `join with the code in any case makes both live and tells the names`() {
        val a = create()
        val b = MqttLink.join(" ${a.code!!.lowercase()} ", "Bob", options()).tracked()
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        assertEquals("Bob", a.peerName)
        assertEquals("Ann", b.peerName)
        assertEquals(1, b.seat)
        assertEquals(a.code, b.code)
        assertTrue(a.peerPresent && b.peerPresent)
    }

    @Test
    fun `a code nobody made is no such room, after a short wait`() {
        val started = System.nanoTime()
        val b = MqttLink.join("K7QPZ", "Bob", options()).tracked()
        b.awaitStatus(Status.CLOSED, 5_000)
        assertEquals(Failure.NO_ROOM, b.failure)
        assertTrue("took ${(System.nanoTime() - started) / 1e6} ms", System.nanoTime() - started > 1_000_000_000L)
    }

    @Test
    fun `a code that cannot be one is no such room at once`() {
        for (bad in listOf("HELLO", "K7QP", "", "K7QPZZ")) {
            val b = MqttLink.join(bad, "Bob", options()).tracked()
            assertEquals(bad, Status.CLOSED, b.status)
            assertEquals(bad, Failure.NO_ROOM, b.failure)
        }
        // Slot 3 has no broker in a list of three.
        val b = MqttLink.join("9ABCD", "Bob", options()).tracked()
        assertEquals(Failure.NO_ROOM, b.failure)
    }

    @Test
    fun `a second joiner is told the room is full, and the first stays`() {
        val (a, b) = pair()
        val c = MqttLink.join(a.code!!, "Cid", options()).tracked()
        c.awaitStatus(Status.CLOSED)
        assertEquals(Failure.ROOM_FULL, c.failure)
        assertEquals(Status.LIVE, a.status)
        assertEquals(Status.LIVE, b.status)
        assertEquals("Bob", a.peerName)
    }

    @Test
    fun `the first broker refusing, the room is made on the second, and the code sends the joiner there`() {
        val o = options(brokers = listOf(deadUrl(), broker.url, deadUrl()))
        val a = create(o)
        assertEquals(1, RoomCode.slot(a.code!!))
        assertEquals(broker.url, a.brokerUrl)
        val b = MqttLink.join(a.code!!, "Bob", o).tracked()
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        assertEquals(broker.url, b.brokerUrl)
    }

    @Test
    fun `no broker answering is unreachable when the window closes`() {
        val o = options(brokers = listOf(deadUrl(), deadUrl(), deadUrl()), connectWindowMs = 1_500)
        val a = MqttLink.create("Ann", o).tracked()
        a.awaitStatus(Status.CLOSED, 4_000)
        assertEquals(Failure.UNREACHABLE, a.failure)
        val b = MqttLink.join("ABCDE", "Bob", o).tracked()
        b.awaitStatus(Status.CLOSED, 4_000)
        assertEquals(Failure.UNREACHABLE, b.failure)
        assertEquals(Failure.UNREACHABLE, MqttLink.create("Ann", options(brokers = emptyList())).tracked().failure)
    }

    @Test
    fun `a new room never takes the code of a room that is there`() {
        // Someone's room "ACDEF" is on the broker; the first code this phone thinks of is the same.
        val taken = "ACDEF"
        val spy = spy("x/none") { _, _ -> }
        val presence = "pnrally/v1/${RoomCrypto(taken).roomId}/p"
        spy.publish(presence, RoomCrypto(taken).seal("Cother000{\"t\":\"here\"}".toByteArray(), presence), retain = true)
        Thread.sleep(200)
        val codes = ArrayDeque(listOf(taken, "BCDEF"))
        MqttLink.codeForTest = { codes.removeFirstOrNull() ?: RoomCode.random(it) }
        try {
            val a = create()
            assertEquals("BCDEF", a.code)
            val b = MqttLink.join("BCDEF", "Bob", options()).tracked()
            b.awaitStatus(Status.LIVE)
        } finally {
            MqttLink.codeForTest = null
            spy.publish(presence, ByteArray(0), retain = true)
            Thread.sleep(100)
            spy.disconnect()
        }
    }

    @Test
    fun `close while still connecting never opens a room`() {
        val a = MqttLink.create("Ann", options()).tracked()
        a.close()
        assertEquals(Status.CLOSED, a.status)
        assertNull(a.failure)
        Thread.sleep(500)
        assertEquals(Status.CLOSED, a.status)
        assertNull(a.code)
    }

    // --- messages -----------------------------------------------------------------------------

    @Test
    fun `game messages flow both ways, decoded and in order`() {
        val (a, b) = pair()
        for (i in 0 until 50) a.send(Message.Call(Callout.entries[i % Callout.entries.size]))
        for (i in 0 until 50) assertEquals(Message.Call(Callout.entries[i % Callout.entries.size]), b.take())
        b.send(Message.Flare)
        assertEquals(Message.Flare, a.take())
        b.send(Message.Request(Message.Ask.PAUSE))
        assertEquals(Message.Request(Message.Ask.PAUSE), a.take())
    }

    @Test
    fun `a 20 Hz stream for three seconds arrives whole, both ways at once`() {
        val (a, b) = pair()
        val pool = Executors.newFixedThreadPool(2)
        val gotA = Collections.synchronizedList(ArrayList<Message>())
        val gotB = Collections.synchronizedList(ArrayList<Message>())
        val n = 60
        pool.submit { repeat(n) { a.send(Message.Call(Callout.LEFT)); Thread.sleep(50) } }
        pool.submit { repeat(n) { b.send(Message.Call(Callout.RIGHT)); Thread.sleep(50) } }
        await("all frames", 8_000, { "${gotA.size}/${gotB.size}" }) {
            while (true) gotB += b.poll() ?: break
            while (true) gotA += a.poll() ?: break
            gotA.size >= n && gotB.size >= n
        }
        pool.shutdown()
        assertTrue(gotA.all { it == Message.Call(Callout.RIGHT) })
        assertTrue(gotB.all { it == Message.Call(Callout.LEFT) })
    }

    @Test
    fun `sending before the peer is there is dropped, but the first hello waits for it`() {
        val a = create()
        a.send(Message.Flare)
        a.send(Message.Hello(com.pacenote.core.net.Codec.PROTOCOL_VERSION, "Ann"))
        val b = MqttLink.join(a.code!!, "Bob", options()).tracked()
        b.awaitStatus(Status.LIVE)
        assertEquals(Message.Hello(com.pacenote.core.net.Codec.PROTOCOL_VERSION, "Ann"), b.take())
        Thread.sleep(200)
        assertNull(b.poll())
    }

    @Test
    fun `voice goes its own way, and is dropped first when the connection is backed up`() {
        val (a, b) = pair()
        val state = ImaAdpcm.State()
        val frame = ShortArray(VoiceFormat.FRAME_SAMPLES) { (it * 37 % 2000).toShort() }
        for (k in 0 until 20) {
            assertTrue("voice $k", a.sendVoice(VoicePacket.encode(k, k == 0, k == 19, frame, state)))
            a.send(Message.Ping)
            Thread.sleep(VoiceFormat.FRAME_MS.toLong())
        }
        val lines = ArrayList<String>()
        await("voice lines", 3_000) {
            while (true) lines += b.pollVoice() ?: break
            lines.size >= 20
        }
        assertTrue(lines.all { it.startsWith(VoicePacket.PREFIX) })
        assertEquals(0, VoicePacket.decode(lines[0])!!.seq)
        // The game queue saw only game messages.
        var pings = 0
        while (true) {
            val m = b.poll() ?: break
            assertEquals(Message.Ping, m)
            pings++
        }
        assertEquals(20, pings)
        assertFalse("not voice", a.sendVoice("hello"))
        // A burst far past the rate is cut, not queued.
        var sent = 0
        repeat(200) { if (a.sendVoice(VoicePacket.encode(100 + it, false, false, frame, state))) sent++ }
        assertTrue("sent $sent of a 200-line burst", sent < 20)
        assertTrue(a.voiceDropped.get() > 0)
    }

    @Test
    fun `latency to the other phone is measured`() {
        val (a, b) = pair()
        await("latency", 3_000) { a.latencyMs != null && b.latencyMs != null }
        assertTrue(a.latencyMs!! in 0..2_000)
    }

    @Test
    fun `payloads on the broker are sealed, an eavesdropper sees neither the code nor the game`() {
        val (a, b) = pair()
        val seen = Collections.synchronizedList(ArrayList<Pair<String, ByteArray>>())
        val spy = spy("pnrally/#") { topic, payload -> seen += topic to payload }
        try {
            Thread.sleep(300)
            repeat(5) { a.send(Message.Hello(com.pacenote.core.net.Codec.PROTOCOL_VERSION, "SecretName")) }
            await("frames seen", 3_000) { seen.size >= 5 }
            repeat(5) { b.take() }
        } finally {
            spy.disconnect()
        }
        val room = RoomCrypto(a.code!!)
        for ((topic, payload) in seen.toList()) {
            assertTrue(topic, topic.startsWith("pnrally/v1/${room.roomId}/"))
            assertFalse(topic.contains(a.code!!))
            val text = String(payload, Charsets.ISO_8859_1)
            assertFalse(text.contains("SecretName"))
            assertFalse(text.contains("Hello"))
            assertTrue("opens with the room key", payload.isEmpty() || room.open(payload, topic) != null)
        }
    }

    @Test
    fun `forged or garbled frames on the room's topics are ignored`() {
        val (a, b) = pair()
        val spy = spy("x/none") { _, _ -> }
        try {
            // Plain text, random bytes, and a frame sealed with another code, on the creator's inbox.
            val inbox = "pnrally/v1/${RoomCrypto(a.code!!).roomId}/h"
            spy.publish(inbox, "G12345678Hello".toByteArray())
            spy.publish(inbox, ByteArray(64) { it.toByte() })
            spy.publish(inbox, RoomCrypto("ZZZZZ").seal("Cxxxxxxxx{\"t\":\"leave\"}".toByteArray(), inbox))
            Thread.sleep(400)
        } finally {
            spy.disconnect()
        }
        assertNull(a.poll())
        assertEquals(Status.LIVE, a.status)
        b.send(Message.Flare)
        assertEquals(Message.Flare, a.take())
    }

    // --- leaving --------------------------------------------------------------------------------

    @Test
    fun `when the creator leaves the joiner is told the host left, and the room is gone`() {
        val (a, b) = pair()
        val code = a.code!!
        a.close()
        b.awaitStatus(Status.CLOSED)
        assertEquals(Failure.HOST_LEFT, b.failure)
        // Its presence was cleared: nobody can join it now.
        val c = MqttLink.join(code, "Cid", options()).tracked()
        c.awaitStatus(Status.CLOSED)
        assertEquals(Failure.NO_ROOM, c.failure)
        assertFalse(retainedPresence(code))
    }

    @Test
    fun `when the joiner leaves the creator waits again and someone else can join`() {
        val (a, b) = pair()
        b.close()
        a.awaitStatus(Status.WAITING_FOR_PEER)
        assertNull(a.peerName)
        val c = MqttLink.join(a.code!!, "Cid", options()).tracked()
        c.awaitStatus(Status.LIVE)
        a.awaitStatus(Status.LIVE)
        assertEquals("Cid", a.peerName)
    }

    @Test
    fun `close is idempotent and final`() {
        val (a, _) = pair()
        a.close()
        a.close()
        assertEquals(Status.CLOSED, a.status)
        assertNull(a.failure)
        assertFalse(a.isOpen)
        a.send(Message.Flare)
        assertFalse(a.sendVoice("V|x"))
    }

    // --- dropping and coming back ---------------------------------------------------------------

    @Test
    fun `an abrupt drop of the joiner shows it away, then it is back and messages flow`() {
        val (a, b) = pair()
        b.dropForTest()
        // Its Last Will tells the creator at once (well before the heartbeat would).
        a.awaitStatus(Status.PEER_AWAY, 3_000)
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
        b.send(Message.Ping)
        assertEquals(Message.Ping, a.take())
    }

    @Test
    fun `an abrupt drop of the creator is resumed too`() {
        val (a, b) = pair()
        a.dropForTest()
        a.awaitStatus(Status.RECONNECTING, 1_000)
        assertFalse(a.peerPresent)
        a.awaitStatus(Status.LIVE)
        b.awaitStatus(Status.LIVE)
        b.send(Message.Flare)
        assertEquals(Message.Flare, a.take())
        a.send(Message.Ping)
        assertEquals(Message.Ping, b.take())
        assertEquals("Bob", a.peerName)
    }

    @Test
    fun `the broker cutting everyone off is survived by both`() {
        val (a, b) = pair()
        assertTrue(broker.dropAll() >= 2)
        await("both back", 8_000, { "${a.status}/${b.status}" }) { a.status == Status.LIVE && b.status == Status.LIVE }
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
        b.send(Message.Ping)
        assertEquals(Message.Ping, a.take())
    }

    @Test
    fun `survives several drops in a row`() {
        val (a, b) = pair()
        repeat(3) {
            if (it % 2 == 0) b.dropForTest() else a.dropForTest()
            Thread.sleep(50)
            await("live again $it", 8_000, { "${a.status}/${b.status}" }) { a.status == Status.LIVE && b.status == Status.LIVE }
        }
        a.send(Message.Flare)
        assertEquals(Message.Flare, b.take())
    }

    @Test
    fun `a creator with nobody in the room resumes back to waiting`() {
        val a = create()
        a.dropForTest()
        a.awaitStatus(Status.RECONNECTING, 1_000)
        a.awaitStatus(Status.WAITING_FOR_PEER)
        val b = MqttLink.join(a.code!!, "Bob", options()).tracked()
        b.awaitStatus(Status.LIVE)
    }

    @Test
    fun `a silent reconnection makes the peer look away briefly so the session re-syncs`() {
        val (a, b) = pair()
        val seen = Collections.synchronizedList(ArrayList<Status>())
        val watcher = Thread {
            while (!Thread.currentThread().isInterrupted) {
                seen += a.status
                try {
                    Thread.sleep(5)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply { start() }
        b.resumeOverForTest()
        b.awaitStatus(Status.LIVE)
        Thread.sleep(600)
        watcher.interrupt()
        watcher.join()
        assertTrue("creator saw the joiner away: ${seen.distinct()}", Status.PEER_AWAY in seen)
        assertEquals(Status.LIVE, a.status)
    }

    @Test
    fun `a peer that goes quiet without a goodbye is shown away by the heartbeat`() {
        val (a, b) = pair(options(peerSilentMs = 1_000))
        // The joiner's link stops answering, its connection still open: only silence shows it.
        b.freezeForTest()
        a.awaitStatus(Status.PEER_AWAY, 3_000)
    }

    @Test
    fun `a joiner away past the grace frees the seat`() {
        val (a, b) = pair(options(graceMs = 1_500, peerSilentMs = 500))
        b.freezeForTest()
        a.awaitStatus(Status.PEER_AWAY, 3_000)
        a.awaitStatus(Status.WAITING_FOR_PEER, 4_000)
        assertNull(a.peerName)
        val c = MqttLink.join(a.code!!, "Cid", options()).tracked()
        c.awaitStatus(Status.LIVE)
    }

    @Test
    fun `a creator away past the grace, the joiner is told the host left`() {
        val (a, b) = pair(options(graceMs = 1_500, peerSilentMs = 500))
        a.freezeForTest()
        b.awaitStatus(Status.PEER_AWAY, 3_000)
        b.awaitStatus(Status.CLOSED, 4_000)
        assertEquals(Failure.HOST_LEFT, b.failure)
    }

    @Test
    fun `resuming gives up when the window runs out`() {
        val (a, _) = pair(options(resumeWindowMs = 1_000))
        a.breakBrokerForTest(deadUrl())
        a.dropForTest()
        a.awaitStatus(Status.CLOSED, 4_000)
        assertEquals(Failure.GAVE_UP, a.failure)
    }

    // --- helpers --------------------------------------------------------------------------------

    /** A plain MQTT client on the test broker, subscribed to [filter]. */
    private fun spy(filter: String, onMessage: (String, ByteArray) -> Unit): MqttClient {
        val connected = java.util.concurrent.CountDownLatch(1)
        val timers = Executors.newSingleThreadScheduledExecutor { r -> Thread(r).apply { isDaemon = true } }
        val client = MqttClient(
            broker.url, OkHttpClient(), MqttPacket.Connect("spy-${System.nanoTime() % 100000}", 10),
            object : MqttClient.Listener {
                override fun onConnected(client: MqttClient) {
                    client.subscribe(listOf(filter))
                }
                override fun onSubscribed(client: MqttClient, packetId: Int, returnCodes: List<Int>) = connected.countDown()
                override fun onMessage(client: MqttClient, topic: String, payload: ByteArray, retained: Boolean) = onMessage(topic, payload)
                override fun onClosed(client: MqttClient, connected: Boolean, why: String) = Unit
            },
            timers,
        )
        client.start()
        assertTrue("spy connected", connected.await(3, java.util.concurrent.TimeUnit.SECONDS))
        return client
    }

    private fun retainedPresence(code: String): Boolean {
        val got = java.util.concurrent.atomic.AtomicBoolean(false)
        val spy = spy("pnrally/v1/${RoomCrypto(code).roomId}/p") { _, payload -> if (payload.isNotEmpty()) got.set(true) }
        Thread.sleep(300)
        spy.disconnect()
        return got.get()
    }
}
