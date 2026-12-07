package com.pacenote.online

import com.pacenote.core.net.Codec
import com.pacenote.core.net.Message
import com.pacenote.online.RoomLink.Failure
import com.pacenote.online.RoomLink.Status
import com.pacenote.online.mqtt.MqttClient
import com.pacenote.online.mqtt.MqttPacket
import com.pacenote.online.mqtt.RoomCrypto
import com.pacenote.online.voice.VoicePacket
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Where and how an [MqttLink] meets the other phone. The defaults are for play; tests shorten them. */
data class MqttOptions(
    /** MQTT-over-WebSocket brokers, best first. A room is made on the first that answers. */
    val brokers: List<String> = MqttLink.BROKERS,
    /** How long to keep trying to reach a broker the first time, across all of them. */
    val connectWindowMs: Long = 25_000,
    /** How long one broker gets to accept a connection. */
    val connectTimeoutMs: Long = 8_000,
    /** How long a joining phone waits for the room's maker to answer before saying there is no such room. */
    val joinTimeoutMs: Long = 4_000,
    /** How often the join is repeated while waiting for that answer. */
    val joinRetryMs: Long = 800,
    /** How long a new room's code is watched for an older room with the same code. */
    val collisionWaitMs: Long = 600,
    /** How long to keep trying to get a dropped connection back. */
    val resumeWindowMs: Long = 110_000,
    /** MQTT keep-alive; the broker publishes the Last Will after one and a half of these of silence. */
    val keepAliveSeconds: Int = 20,
    /** How often the two phones check on each other (and measure the round trip). */
    val heartbeatMs: Long = 2_000,
    /** Nothing from the other phone for this long: it is shown as away. */
    val peerSilentMs: Long = 6_000,
    /** Away for this long: gone for good (the room's maker left; or the joiner's seat is freed). */
    val graceMs: Long = 120_000,
    /** Waits before each new attempt after a failed one; the last value repeats. */
    val backoffMs: List<Long> = listOf(500, 1_000, 2_000, 3_000),
    /** See [RelayOptions.resyncBlipMs]. */
    val resyncBlipMs: Long = 250,
)

/**
 * A [RoomLink] that needs no server of our own: both phones meet on a free public MQTT broker
 * (over secure WebSockets) and pass the game's frames through it.
 *
 * The room's maker takes the first broker of [MqttOptions.brokers] that accepts a connection; the
 * room code's first letter says which one it is ([RoomCode.slot]), so the joining phone goes
 * straight there. Topics are `pnrally/v1/<roomId>/…`, where the room id is a hash of the code
 * ([RoomCrypto.roomId]), and every payload is sealed with AES-GCM under a key made from the code:
 *
 * - `…/p` (retained): "the maker is here". A new room's code is checked against it first. The
 *   maker's Last Will clears it, and so does leaving; the joiner watches it to see the maker drop.
 * - `…/h`: the maker's inbox. Joins, the joiner's frames, and the joiner's Last Will ("lost").
 * - `…/g/<id>`: a joiner's inbox, one per joining phone, so a second joiner can be told the room is full.
 *
 * Inside the sealed payload: one byte of kind (`C` control JSON, `G` game frame, `V` voice line),
 * the sender's 8-character id, then the body. Both phones send a heartbeat every couple of
 * seconds; silence for [MqttOptions.peerSilentMs] shows the other as away, as does its Last Will,
 * and away for [MqttOptions.graceMs] is gone, as with the relay's two-minute grace.
 */
class MqttLink private constructor(
    private val joinCode: String?,
    private val name: String,
    private val options: MqttOptions,
) : RoomLink {

    @Volatile
    override var status = Status.CONNECTING
        private set

    @Volatile
    override var code: String? = null
        private set

    @Volatile
    override var peerName: String? = null
        private set

    @Volatile
    override var seat: Int? = null
        private set

    @Volatile
    override var failure: Failure? = null
        private set

    /** Round trip to the other phone through the broker; null while not known. */
    @Volatile
    override var latencyMs: Int? = null
        private set

    /** The broker this room is on, once known; for tests and diagnostics. */
    @Volatile
    var brokerUrl: String? = null
        private set

    override val isOpen: Boolean get() = status != Status.CLOSED
    override val peerPresent: Boolean get() = status == Status.LIVE

    private val isHost = joinCode == null
    private val myId = randomId()

    private val inbox = ConcurrentLinkedQueue<Message>()
    private val inboxSize = AtomicInteger()
    private val voiceInbox = ConcurrentLinkedQueue<String>()
    private val voiceInboxSize = AtomicInteger()
    private val voiceLock = Any()
    private var voiceTokens = RelayLink.VOICE_BURST.toDouble()
    private var voiceTokensAt = 0L

    val voiceSent = AtomicInteger()
    val voiceDropped = AtomicInteger()
    val voiceReceived = AtomicInteger()

    /** The connection game frames go out on, and where to; null whenever they have nowhere to go. */
    @Volatile
    private var liveClient: MqttClient? = null

    @Volatile
    private var liveTopic: String? = null

    @Volatile
    private var crypto: RoomCrypto? = null

    // Everything below is guarded by `lock`.
    private val lock = Any()
    private var client: MqttClient? = null
    @Volatile
    private var generation = 0
    private var ready = false
    private var subscribeId = -1
    private var seated = false
    private var brokerIndex = 0
    private var firstBroker = 0
    private var attempt = 0
    private var connections = 0
    private var collided = false
    private var collisions = 0
    private var welcomedHere = false
    private var peerId: String? = null
    private var peerConnection = 0
    private var lastHeardNs = 0L
    private var blipUntilNs = 0L
    private var blipId = 0
    private var everLive = false
    private var firstHello: String? = null
    private var pingNumber = 0
    private var pingSentAt = 0L
    private var windowId = 0
    private var windowTimer: ScheduledFuture<*>? = null
    private var retryTimer: ScheduledFuture<*>? = null
    private var joinTimer: ScheduledFuture<*>? = null
    private var joinDeadline: ScheduledFuture<*>? = null
    private var collisionTimer: ScheduledFuture<*>? = null
    private var heartbeat: ScheduledFuture<*>? = null

    // --- Link -------------------------------------------------------------------------------

    /** As [RelayLink.send]: only when [Status.LIVE], except a first Hello, which waits for it. */
    override fun send(message: Message) {
        if (status == Status.LIVE) {
            publishFrame('G', Codec.encode(message))
            return
        }
        if (message !is Message.Hello) return
        synchronized(lock) {
            if (status == Status.LIVE) publishFrame('G', Codec.encode(message))
            else if (!everLive) firstHello = Codec.encode(message)
        }
    }

    override fun poll(): Message? {
        val message = inbox.poll() ?: return null
        inboxSize.decrementAndGet()
        return message
    }

    /** As [RelayLink.sendVoice]: dropped, never queued, when the connection has a backlog. */
    override fun sendVoice(line: String): Boolean {
        if (!line.startsWith(VoicePacket.PREFIX) || line.length > VoicePacket.MAX_LINE) return false
        val c = liveClient
        if (status != Status.LIVE || c == null || c.queueSize() > RelayLink.VOICE_BACKLOG_BYTES || !takeVoiceToken()) {
            voiceDropped.incrementAndGet()
            return false
        }
        return if (publishFrame('V', line)) {
            voiceSent.incrementAndGet()
            true
        } else {
            voiceDropped.incrementAndGet()
            false
        }
    }

    override fun pollVoice(): String? {
        val line = voiceInbox.poll() ?: return null
        voiceInboxSize.decrementAndGet()
        return line
    }

    private fun takeVoiceToken(): Boolean = synchronized(voiceLock) {
        val now = System.nanoTime()
        if (voiceTokensAt != 0L) {
            voiceTokens = (voiceTokens + (now - voiceTokensAt) / 1e9 * RelayLink.VOICE_PER_SECOND).coerceAtMost(RelayLink.VOICE_BURST.toDouble())
        }
        voiceTokensAt = now
        if (voiceTokens < 1.0) return false
        voiceTokens -= 1.0
        true
    }

    /** Leaves the room for good. Messages that had already arrived can still be polled. */
    override fun close(): Unit = synchronized(lock) {
        if (status != Status.CLOSED) finish(null)
    }

    // --- topics and envelopes -----------------------------------------------------------------

    private fun base(c: RoomCrypto) = "$TOPIC_ROOT/${c.roomId}"
    private fun presenceTopic(c: RoomCrypto) = "${base(c)}/p"
    private fun hostInbox(c: RoomCrypto) = "${base(c)}/h"
    private fun guestInbox(c: RoomCrypto, id: String) = "${base(c)}/g/$id"
    private fun myInbox(c: RoomCrypto) = if (isHost) hostInbox(c) else guestInbox(c, myId)

    private fun envelope(kind: Char, body: String, topic: String, c: RoomCrypto): ByteArray {
        val text = body.toByteArray(Charsets.UTF_8)
        val plain = ByteArray(1 + ID_LENGTH + text.size)
        plain[0] = kind.code.toByte()
        for (i in 0 until ID_LENGTH) plain[1 + i] = myId[i].code.toByte()
        text.copyInto(plain, 1 + ID_LENGTH)
        return c.seal(plain, topic)
    }

    private fun publishFrame(kind: Char, body: String): Boolean {
        if (frozen) return false
        val c = liveClient ?: return false
        val topic = liveTopic ?: return false
        val k = crypto ?: return false
        return c.publish(topic, envelope(kind, body, topic, k))
    }

    private fun control(to: String, vararg fields: Pair<String, Any?>) {
        if (frozen) return
        val c = client ?: return
        val k = crypto ?: return
        if (!ready) return
        c.publish(to, envelope('C', Json.encode(linkedMapOf(*fields)), to, k))
    }

    private fun peerTopic(k: RoomCrypto): String? = if (isHost) peerId?.let { guestInbox(k, it) } else hostInbox(k)

    // --- connecting -------------------------------------------------------------------------

    private fun start(): Unit = synchronized(lock) {
        if (options.brokers.isEmpty()) {
            finish(Failure.UNREACHABLE)
            return
        }
        if (!isHost) {
            val wanted = joinCode!!.trim().uppercase()
            val slot = if (RoomCode.isValid(wanted)) RoomCode.slot(wanted) else -1
            if (slot !in options.brokers.indices) {
                finish(Failure.NO_ROOM)
                return
            }
            crypto = RoomCrypto(wanted)
            brokerIndex = slot
        }
        startWindow(options.connectWindowMs)
        open()
    }

    private fun open() {
        val gen = ++generation
        ready = false
        subscribeId = -1
        collided = false
        welcomedHere = false
        liveClient = null
        connections++
        if (isHost && !seated) {
            // A fresh code each time a room is looked for: the code names the broker.
            val fresh = codeForTest?.invoke(brokerIndex) ?: RoomCode.random(brokerIndex)
            crypto = RoomCrypto(fresh)
        }
        val k = crypto!!
        val will = if (isHost) {
            MqttPacket.Will(presenceTopic(k), ByteArray(0), retain = true)
        } else {
            val to = hostInbox(k)
            MqttPacket.Will(to, envelope('C', Json.encode(mapOf("t" to "lost")), to, k), retain = false)
        }
        val url = brokerOverride ?: options.brokers[brokerIndex]
        val connect = MqttPacket.Connect("pnr-$myId", options.keepAliveSeconds, cleanSession = true, will = will)
        val c = MqttClient(url, http, connect, Listener(gen), timers, options.connectTimeoutMs)
        client = c
        c.start()
    }

    private fun startWindow(ms: Long) {
        val id = ++windowId
        windowTimer?.cancel(false)
        windowTimer = timers.schedule({
            synchronized(lock) {
                if (id == windowId && status != Status.CLOSED && !(seated && ready)) {
                    finish(if (seated) Failure.GAVE_UP else Failure.UNREACHABLE)
                }
            }
        }, ms, TimeUnit.MILLISECONDS)
    }

    private fun retryLater() {
        val delay = options.backoffMs.getOrElse(attempt) { options.backoffMs.lastOrNull() ?: 3_000 }
        attempt++
        val gen = generation
        retryTimer?.cancel(false)
        retryTimer = timers.schedule({
            synchronized(lock) {
                if (gen == generation && status != Status.CLOSED) open()
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    /** The current connection is over and nobody here meant it to be. */
    private fun dropped(gen: Int) {
        if (gen != generation || status == Status.CLOSED) return
        generation++
        client = null
        ready = false
        liveClient = null
        latencyMs = null
        cancelJoin()
        collisionTimer?.cancel(false)
        if (seated) {
            if (status != Status.RECONNECTING) {
                status = Status.RECONNECTING
                attempt = 0
                startWindow(options.resumeWindowMs)
            }
            retryLater()
        } else if (isHost) {
            // Next broker; after a full round, wait a little before the next.
            brokerIndex = (brokerIndex + 1) % options.brokers.size
            if (brokerIndex == firstBroker) retryLater() else open()
        } else {
            retryLater()
        }
    }

    private fun finish(why: Failure?) {
        val c = client
        generation++
        windowId++
        for (t in listOf(windowTimer, retryTimer, collisionTimer, heartbeat)) t?.cancel(false)
        cancelJoin()
        blipId++
        failure = why
        status = Status.CLOSED
        latencyMs = null
        liveClient = null
        client = null
        val k = crypto
        if (c == null) return
        if (c.connected && ready && k != null) {
            // Leaving on purpose (or told the room is gone): say so, so nobody waits.
            if (isHost && seated) {
                peerId?.let { c.publish(guestInbox(k, it), envelope('C', Json.encode(mapOf("t" to "closed")), guestInbox(k, it), k)) }
                c.publish(presenceTopic(k), ByteArray(0), retain = true)
            } else if (!isHost && seated && why == null) {
                c.publish(hostInbox(k), envelope('C', Json.encode(mapOf("t" to "leave")), hostInbox(k), k))
            }
        }
        c.disconnect()
    }

    private fun cancelJoin() {
        joinTimer?.cancel(false)
        joinTimer = null
        joinDeadline?.cancel(false)
        joinDeadline = null
    }

    // --- the connection -----------------------------------------------------------------------

    private inner class Listener(private val gen: Int) : MqttClient.Listener {
        override fun onConnected(client: MqttClient): Unit = synchronized(lock) {
            if (gen != generation) return
            val k = crypto ?: return
            brokerUrl = options.brokers[brokerIndex]
            val topics = when {
                isHost && !seated -> listOf(hostInbox(k), presenceTopic(k))
                isHost -> listOf(hostInbox(k))
                else -> listOf(guestInbox(k, myId), presenceTopic(k))
            }
            subscribeId = client.subscribe(topics)
        }

        override fun onSubscribed(client: MqttClient, packetId: Int, returnCodes: List<Int>): Unit = synchronized(lock) {
            if (gen != generation || packetId != subscribeId) return
            if (returnCodes.any { it == 0x80 }) {
                // The broker will not have these topics: no use here.
                client.cancel()
                return
            }
            ready = true
            subscribed(client)
        }

        override fun onMessage(client: MqttClient, topic: String, payload: ByteArray, retained: Boolean) {
            if (frozen) return
            if (topic == liveInbox && payload.size > 1 + ID_LENGTH) {
                // Game and voice frames: the hot path, kept out of the lock where it can be.
                val k = crypto ?: return
                val plain = k.open(payload, topic) ?: return
                val kind = plain[0].toInt().toChar()
                val sender = String(plain, 1, ID_LENGTH, Charsets.ISO_8859_1)
                val body = String(plain, 1 + ID_LENGTH, plain.size - 1 - ID_LENGTH, Charsets.UTF_8)
                if (kind == 'G' || kind == 'V') {
                    if (gen != generation || sender != livePeer) return
                    noteHeard()
                    if (kind == 'G') takeFrame(body) else takeVoice(body)
                    return
                }
                synchronized(lock) { if (gen == generation) onControl(client, sender, body) }
                return
            }
            synchronized(lock) {
                if (gen != generation) return
                val k = crypto ?: return
                if (topic == presenceTopic(k)) onPresence(payload)
            }
        }

        override fun onClosed(client: MqttClient, connected: Boolean, why: String): Unit = synchronized(lock) {
            dropped(gen)
        }
    }

    /** This side's inbox and the other phone's id, readable without the lock. */
    @Volatile
    private var liveInbox: String? = null

    @Volatile
    private var livePeer: String? = null

    private fun subscribed(c: MqttClient) {
        val k = crypto!!
        liveInbox = myInbox(k)
        if (isHost && !seated) {
            // Watch the code for a moment: an older room with it would answer with its presence.
            val gen = generation
            collisionTimer = timers.schedule({
                synchronized(lock) {
                    if (gen != generation || status == Status.CLOSED) return@synchronized
                    if (collided) {
                        if (++collisions >= MAX_COLLISIONS) {
                            finish(Failure.BUSY)
                        } else {
                            generation++
                            client = null
                            c.disconnect()
                            open()
                        }
                    } else {
                        hostSeated(c)
                    }
                }
            }, options.collisionWaitMs, TimeUnit.MILLISECONDS)
        } else if (isHost) {
            // Back after a drop: here again, and tell the joiner.
            publishPresence(c, k)
            liveClient = c
            attempt = 0
            windowId++
            windowTimer?.cancel(false)
            val guest = peerId
            if (guest == null) {
                status = Status.WAITING_FOR_PEER
            } else {
                peerAway()
                liveTopic = guestInbox(k, guest)
                control(guestInbox(k, guest), "t" to "back", "name" to name, "c" to connections)
            }
        } else {
            sendJoin()
            val gen = generation
            joinTimer = timers.scheduleWithFixedDelay({
                synchronized(lock) { if (gen == generation && !welcomedHere) sendJoin() }
            }, options.joinRetryMs, options.joinRetryMs, TimeUnit.MILLISECONDS)
            joinDeadline = timers.schedule({
                synchronized(lock) {
                    if (gen != generation || welcomedHere || status == Status.CLOSED) return@synchronized
                    if (!seated) {
                        finish(Failure.NO_ROOM)
                    } else {
                        // Connected again, but the room's maker is not answering: it is away too.
                        windowId++
                        windowTimer?.cancel(false)
                        peerAway()
                    }
                }
            }, options.joinTimeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun publishPresence(c: MqttClient, k: RoomCrypto) {
        val topic = presenceTopic(k)
        c.publish(topic, envelope('C', Json.encode(mapOf("t" to "here", "name" to name)), topic, k), retain = true)
    }

    private fun hostSeated(c: MqttClient) {
        val k = crypto!!
        publishPresence(c, k)
        c.unsubscribe(listOf(presenceTopic(k)))
        seated = true
        seat = 0
        code = k.code
        liveClient = c
        attempt = 0
        windowId++
        windowTimer?.cancel(false)
        status = Status.WAITING_FOR_PEER
        startHeartbeat()
    }

    private fun sendJoin() {
        val k = crypto ?: return
        control(hostInbox(k), "t" to "join", "name" to name, "c" to connections)
    }

    private fun onPresence(payload: ByteArray) {
        if (isHost) {
            if (!seated && payload.isNotEmpty()) collided = true
            return
        }
        // The maker's Last Will (or its leaving) empties its presence.
        if (payload.isEmpty() && seated && status == Status.LIVE) {
            peerAway()
        }
    }

    private fun onControl(c: MqttClient, sender: String, body: String) {
        val msg = Json.parse(body) ?: return
        val k = crypto ?: return
        val t = msg["t"] as? String ?: return
        val conn = (msg["c"] as? Double)?.toInt() ?: 0
        if (isHost) {
            if (!seated) return
            val current = peerId
            when (t) {
                "join" -> if (current == null || current == sender) {
                    val newer = current == sender && conn > peerConnection
                    peerId = sender
                    livePeer = sender
                    peerConnection = maxOf(peerConnection, conn)
                    peerName = cleanName(msg["name"])
                    liveTopic = guestInbox(k, sender)
                    control(guestInbox(k, sender), "t" to "welcome", "name" to name, "c" to connections)
                    heard()
                    if (newer) blip() else if (current == null) goLive()
                } else {
                    control(guestInbox(k, sender), "t" to "full")
                }
                "leave" -> if (sender == current) dropGuest()
                "lost" -> if (sender == current && status == Status.LIVE) {
                    peerAway()
                }
                else -> if (sender == current) common(t, msg, k)
            }
        } else {
            when (t) {
                "welcome" -> {
                    if (peerId != null && sender != peerId) return
                    val wasSeated = seated
                    peerId = sender
                    livePeer = sender
                    peerName = cleanName(msg["name"])
                    val newer = conn > peerConnection
                    peerConnection = maxOf(peerConnection, conn)
                    if (!welcomedHere) {
                        welcomedHere = true
                        cancelJoin()
                        liveTopic = hostInbox(k)
                        liveClient = c
                    }
                    if (!wasSeated) {
                        seated = true
                        seat = 1
                        code = k.code
                        startHeartbeat()
                    }
                    attempt = 0
                    windowId++
                    windowTimer?.cancel(false)
                    heard()
                    if (wasSeated && newer) blip() else if (status == Status.CONNECTING || status == Status.RECONNECTING) goLive()
                }
                "full" -> if (!welcomedHere) finish(if (seated) Failure.ROOM_EXPIRED else Failure.ROOM_FULL)
                "closed" -> if (sender == peerId) finish(Failure.HOST_LEFT)
                "back" -> if (sender == peerId && welcomedHere) {
                    val newer = conn > peerConnection
                    peerConnection = maxOf(peerConnection, conn)
                    control(hostInbox(k), "t" to "here")
                    heard()
                    if (newer) blip()
                } else if (sender == peerId) {
                    // Both dropped: our join is already on its way again.
                    sendJoin()
                }
                else -> if (sender == peerId && welcomedHere) common(t, msg, k)
            }
        }
    }

    /** Heartbeats, either way. */
    private fun common(t: String, msg: Map<String, Any?>, k: RoomCrypto) {
        val n = (msg["n"] as? Double)?.toInt()
        when (t) {
            "ping" -> {
                heard()
                peerTopic(k)?.let { control(it, "t" to "pong", "n" to n) }
            }
            "pong" -> {
                heard()
                if (n == pingNumber && pingSentAt != 0L) {
                    latencyMs = ((System.nanoTime() - pingSentAt) / 1_000_000).toInt().coerceAtLeast(0)
                }
            }
            "here" -> heard()
        }
    }

    // --- the other phone ----------------------------------------------------------------------

    /** Something came from the other phone, off the lock (game and voice frames). */
    private fun noteHeard() {
        if (status == Status.LIVE) {
            lastHeardNs = System.nanoTime()
            return
        }
        synchronized(lock) { heard() }
    }

    private fun heard() {
        lastHeardNs = System.nanoTime()
        if (status != Status.PEER_AWAY || !canGoLive()) return
        if (System.nanoTime() >= blipUntilNs) goLive() else liveAtEndOfBlip()
    }

    private fun canGoLive() = ready && peerId != null && (isHost || welcomedHere)

    /**
     * The other phone is away. However briefly: it stays so for at least [MqttOptions.resyncBlipMs],
     * so that a game loop polling [peerPresent] sees it and re-sends what may have been lost.
     */
    private fun peerAway() {
        status = Status.PEER_AWAY
        latencyMs = null
        blipUntilNs = System.nanoTime() + options.resyncBlipMs * 1_000_000
        blipId++
    }

    private fun liveAtEndOfBlip() {
        val id = ++blipId
        val waitNs = (blipUntilNs - System.nanoTime()).coerceAtLeast(0)
        timers.schedule({
            synchronized(lock) {
                if (id == blipId && status == Status.PEER_AWAY && canGoLive()) goLive()
            }
        }, waitNs, TimeUnit.NANOSECONDS)
    }

    private fun goLive() {
        status = Status.LIVE
        if (everLive) return
        everLive = true
        firstHello?.let { publishFrame('G', it) }
        firstHello = null
    }

    /**
     * The other phone came back on a new connection without this one having noticed it go, so
     * frames may have been lost: show it away for a moment, so the session re-sends.
     */
    private fun blip() {
        peerAway()
        liveAtEndOfBlip()
    }

    private fun dropGuest() {
        peerId = null
        livePeer = null
        peerName = null
        liveTopic = null
        latencyMs = null
        peerConnection = 0
        if (status != Status.RECONNECTING) status = Status.WAITING_FOR_PEER
    }

    private fun startHeartbeat() {
        if (heartbeat != null) return
        lastHeardNs = System.nanoTime()
        heartbeat = timers.scheduleWithFixedDelay({ synchronized(lock) { beat() } }, options.heartbeatMs, options.heartbeatMs, TimeUnit.MILLISECONDS)
    }

    private fun beat() {
        if (status == Status.CLOSED || peerId == null || frozen) return
        val k = crypto ?: return
        val silentMs = (System.nanoTime() - lastHeardNs) / 1_000_000
        if (silentMs > options.graceMs) {
            if (isHost) dropGuest() else finish(Failure.HOST_LEFT)
            return
        }
        if (status == Status.LIVE && silentMs > options.peerSilentMs) {
            peerAway()
        }
        if (ready && (isHost || welcomedHere)) {
            pingNumber++
            pingSentAt = System.nanoTime()
            peerTopic(k)?.let { control(it, "t" to "ping", "n" to pingNumber) }
        }
    }

    private fun takeFrame(text: String) {
        val message = try {
            Codec.decode(text)
        } catch (_: RuntimeException) {
            null
        } ?: return
        if (inboxSize.incrementAndGet() > MAX_INBOX && inbox.poll() != null) inboxSize.decrementAndGet()
        inbox.add(message)
    }

    private fun takeVoice(line: String) {
        if (!line.startsWith(VoicePacket.PREFIX)) return
        voiceReceived.incrementAndGet()
        if (voiceInboxSize.incrementAndGet() > MAX_VOICE_INBOX && voiceInbox.poll() != null) voiceInboxSize.decrementAndGet()
        voiceInbox.add(line)
    }

    // --- for tests --------------------------------------------------------------------------

    @Volatile
    private var frozen = false

    @Volatile
    private var brokerOverride: String? = null

    /** Goes silent as a hung app would: the connection stays up, nothing is sent or read. */
    internal fun freezeForTest() {
        frozen = true
    }

    /** Every later connection goes to [url] instead of the room's broker. */
    internal fun breakBrokerForTest(url: String) {
        brokerOverride = url
    }

    /** Cuts the connection the way a lost network does: no goodbye, so the Last Will goes out. */
    internal fun dropForTest(): Unit = synchronized(lock) { client?.cancel() }

    /** Forgets the current connection without closing it and resumes on a new one, as after a silent network change. */
    internal fun resumeOverForTest(): Unit = synchronized(lock) {
        if (!seated) return
        generation++
        client = null
        ready = false
        liveClient = null
        cancelJoin()
        status = Status.RECONNECTING
        attempt = 0
        startWindow(options.resumeWindowMs)
        open()
    }

    /** Publishes [payload] as is on this room's [suffix] topic (`h`, `p`, `g/<id>`). */
    internal fun publishRawForTest(suffix: String, payload: ByteArray, retain: Boolean = false): Unit = synchronized(lock) {
        val k = crypto ?: return
        client?.publish("${base(k)}/$suffix", payload, retain)
    }

    /** A control message sealed as this phone's, to the other phone. */
    internal fun controlForTest(vararg fields: Pair<String, Any?>): Unit = synchronized(lock) {
        val k = crypto ?: return
        peerTopic(k)?.let { control(it, *fields) }
    }

    companion object {
        /**
         * Free public MQTT brokers, MQTT over secure WebSockets, in order of preference. The
         * room code's first letter points at one of these by position, so the order is part of
         * the protocol: add new ones at the end (at most [RoomCode.SLOTS]).
         */
        val BROKERS = listOf(
            "wss://broker.emqx.io:8084/mqtt",
            "wss://broker.hivemq.com:8884/mqtt",
            "wss://test.mosquitto.org:8081/mqtt",
        )

        const val TOPIC_ROOT = "pnrally/v1"

        /** Where new rooms' codes come from, in tests; null for [RoomCode.random]. */
        @Volatile
        internal var codeForTest: ((Int) -> String)? = null
        private const val ID_LENGTH = 8
        private const val MAX_INBOX = 4096
        private const val MAX_VOICE_INBOX = 32
        private const val MAX_COLLISIONS = 6
        private const val MAX_NAME = 16
        private val random = SecureRandom()

        private fun randomId(): String {
            val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
            return String(CharArray(ID_LENGTH) { alphabet[random.nextInt(alphabet.length)] })
        }

        private fun cleanName(raw: Any?): String {
            val s = (raw as? String)?.filterNot { it.isISOControl() }?.trim()?.take(MAX_NAME)?.trim()
            return if (s.isNullOrEmpty()) "Player" else s
        }

        private val http: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).build()
        }

        private val timers = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "mqtt-link-timers").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

        /** Makes a room on the first broker that answers. [code] appears once it is there. */
        @JvmStatic
        @JvmOverloads
        fun create(name: String, options: MqttOptions = MqttOptions()): MqttLink =
            MqttLink(null, name, options).also { it.start() }

        /** Joins the room with [code] (any case). */
        @JvmStatic
        @JvmOverloads
        fun join(code: String, name: String, options: MqttOptions = MqttOptions()): MqttLink =
            MqttLink(code, name, options).also { it.start() }
    }
}
