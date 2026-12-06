package com.pacenote.online

import com.pacenote.core.net.Codec
import com.pacenote.core.net.Link
import com.pacenote.core.net.Message
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Timings of a [RelayLink]. The defaults are for play; tests shorten them. */
data class RelayOptions(
    /** How long to keep trying to reach the relay the first time. A sleeping free host takes about a minute to wake. */
    val connectWindowMs: Long = 75_000,
    /** How long to keep trying to get a dropped seat back. Just inside the relay's two-minute grace. */
    val resumeWindowMs: Long = 110_000,
    /** How often latency is measured while connected. */
    val latencyIntervalMs: Long = 2_000,
    /** WebSocket ping interval; a connection that misses one is treated as dropped. */
    val socketPingIntervalMs: Long = 10_000,
    /** Waits before each new attempt after a failed one; the last value repeats. */
    val backoffMs: List<Long> = listOf(500, 1_000, 2_000, 3_000),
    /**
     * If the other player reconnects without the relay ever having reported them lost, they are
     * shown as away for this long, so the game loop sees them return and re-sends what they missed.
     */
    val resyncBlipMs: Long = 250,
)

/**
 * A [Link] to the other player through the internet room relay (`server/`): one side creates a
 * room and reads out its [code], the other joins with it. A dropped connection is resumed
 * automatically; meanwhile the link stays open with [peerPresent] false.
 *
 * Every member may be used from the game thread: nothing here blocks, and nothing calls back.
 */
class RelayLink private constructor(
    rawUrl: String,
    private val joinCode: String?,
    private val name: String,
    private val options: RelayOptions,
) : Link {

    enum class Status {
        /** Reaching the relay and getting a seat. */
        CONNECTING,
        /** In a room, alone. */
        WAITING_FOR_PEER,
        /** Both players connected: messages flow. */
        LIVE,
        /** The other player has dropped off and may come back. */
        PEER_AWAY,
        /** This device has dropped off and is getting its seat back. */
        RECONNECTING,
        CLOSED,
    }

    /** Why the link closed, when it was not [close]. */
    enum class Failure {
        /** The relay could not be reached at all. */
        UNREACHABLE,
        /** No room has that code. */
        NO_ROOM,
        ROOM_FULL,
        /** The relay speaks another protocol version: the app needs updating. */
        BAD_VERSION,
        /** The relay has no space for another room. */
        BUSY,
        /** The player who made the room left, or stayed away too long. */
        HOST_LEFT,
        /** Reserved: a joiner leaving does not close the link, the creator just waits again. */
        PEER_GONE,
        /** The room no longer exists: this device was away too long, or the room sat idle. */
        ROOM_EXPIRED,
        /** The connection dropped and could not be restored in time. */
        GAVE_UP,
    }

    @Volatile
    var status = Status.CONNECTING
        private set

    /** The room code, once the relay has given or confirmed it. */
    @Volatile
    var code: String? = null
        private set

    /** The other player's name; null while the room has no other player. */
    @Volatile
    var peerName: String? = null
        private set

    /** 0 for the room's creator, 1 for the joiner. */
    @Volatile
    var seat: Int? = null
        private set

    @Volatile
    var failure: Failure? = null
        private set

    /** Round trip to the relay, measured every couple of seconds; null while not connected. */
    @Volatile
    var latencyMs: Int? = null
        private set

    override val isOpen: Boolean get() = status != Status.CLOSED
    override val peerPresent: Boolean get() = status == Status.LIVE

    private val url: String? = RelayUrl.normalize(rawUrl)
    private val http: OkHttpClient by lazy {
        sharedHttp.newBuilder().pingInterval(options.socketPingIntervalMs, TimeUnit.MILLISECONDS).build()
    }

    private val inbox = ConcurrentLinkedQueue<Message>()
    private val inboxSize = AtomicInteger()

    /** The seated socket, for [send]; null whenever game frames have nowhere to go. */
    @Volatile
    private var liveSocket: WebSocket? = null

    /** Bumped whenever the current socket stops being the current one; stale callbacks compare and leave. */
    @Volatile
    private var generation = 0

    // Everything below is guarded by `lock`.
    private val lock = Any()
    private var socket: WebSocket? = null
    private var opened = false
    private var seated = false
    private var token: String? = null
    private var attempt = 0
    private var windowId = 0
    private var blipId = 0
    private var windowTimer: ScheduledFuture<*>? = null
    private var retryTimer: ScheduledFuture<*>? = null
    private var pingTimer: ScheduledFuture<*>? = null
    private var pingNumber = 0
    private var everLive = false
    private var firstHello: String? = null
    private var pingSentAt = 0L

    // --- Link -------------------------------------------------------------------------------

    /**
     * Sends when [Status.LIVE]; otherwise the message is dropped, and the session re-syncs later.
     * One exception: a [Message.Hello] sent before the link has ever been live is kept and goes
     * out the moment it is, because a session greets once when it is made and only repeats the
     * greeting if it has seen the peer away.
     */
    override fun send(message: Message) {
        if (status == Status.LIVE) {
            liveSocket?.send(Codec.encode(message))
            return
        }
        if (message !is Message.Hello) return
        synchronized(lock) {
            if (status == Status.LIVE) liveSocket?.send(Codec.encode(message))
            else if (!everLive) firstHello = Codec.encode(message)
        }
    }

    override fun poll(): Message? {
        val message = inbox.poll() ?: return null
        inboxSize.decrementAndGet()
        return message
    }

    /** Leaves the room for good. Messages that had already arrived can still be polled. */
    override fun close(): Unit = synchronized(lock) {
        if (status != Status.CLOSED) finish(null, leave = true)
    }

    // --- connecting -------------------------------------------------------------------------

    private fun start(): Unit = synchronized(lock) {
        if (url == null) {
            finish(Failure.UNREACHABLE)
        } else {
            startWindow(options.connectWindowMs)
            open()
        }
    }

    private fun open() {
        val gen = ++generation
        opened = false
        seated = false
        liveSocket = null
        socket = try {
            http.newWebSocket(Request.Builder().url(url!!).build(), Listener(gen))
        } catch (_: IllegalArgumentException) {
            finish(Failure.UNREACHABLE)
            null
        }
    }

    /** One deadline for the whole effort of getting (back) into the room, however the attempts go. */
    private fun startWindow(ms: Long) {
        val id = ++windowId
        windowTimer?.cancel(false)
        windowTimer = timers.schedule({
            synchronized(lock) {
                if (id == windowId && !seated && status != Status.CLOSED) {
                    finish(if (token == null) Failure.UNREACHABLE else Failure.GAVE_UP)
                }
            }
        }, ms, TimeUnit.MILLISECONDS)
    }

    private fun retryLater() {
        val delay = options.backoffMs.getOrElse(attempt) { options.backoffMs.lastOrNull() ?: 3_000 }
        attempt++
        val gen = generation
        retryTimer = timers.schedule({
            synchronized(lock) {
                if (gen == generation && status != Status.CLOSED) open()
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    /** The current socket is gone and nobody meant it to be. */
    private fun dropped(gen: Int): Unit = synchronized(lock) {
        if (gen != generation || status == Status.CLOSED) return
        generation++
        abandonSocket()
        if (token != null && status != Status.RECONNECTING) {
            status = Status.RECONNECTING
            attempt = 0
            startWindow(options.resumeWindowMs)
        }
        retryLater()
    }

    private fun abandonSocket() {
        socket = null
        liveSocket = null
        opened = false
        seated = false
        blipId++
        pingTimer?.cancel(false)
        pingTimer = null
        latencyMs = null
    }

    private fun finish(why: Failure?, leave: Boolean = false) {
        val old = socket
        val wasOpen = opened
        generation++
        windowId++
        abandonSocket()
        windowTimer?.cancel(false)
        retryTimer?.cancel(false)
        failure = why
        status = Status.CLOSED
        if (old == null) return
        if (wasOpen) {
            // Even with no seat yet: a "create" may be on its way, and this takes the room down again.
            if (leave) old.send(LEAVE)
            old.close(1000, null)
        } else {
            old.cancel()
        }
    }

    // --- the socket -------------------------------------------------------------------------

    private inner class Listener(private val gen: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response): Unit = synchronized(lock) {
            if (gen != generation) {
                webSocket.cancel()
                return
            }
            opened = true
            val hello = LinkedHashMap<String, Any?>()
            val resumeToken = token
            when {
                resumeToken != null -> {
                    hello["t"] = "resume"
                    hello["v"] = PROTOCOL_VERSION
                    hello["code"] = code
                    hello["token"] = resumeToken
                }
                joinCode != null -> {
                    hello["t"] = "join"
                    hello["v"] = PROTOCOL_VERSION
                    hello["code"] = joinCode
                    hello["name"] = name
                }
                else -> {
                    hello["t"] = "create"
                    hello["v"] = PROTOCOL_VERSION
                    hello["name"] = name
                }
            }
            webSocket.send("@" + Json.encode(hello))
            pingTimer = timers.scheduleWithFixedDelay({ ping(gen, webSocket) }, 0, options.latencyIntervalMs.coerceAtLeast(10), TimeUnit.MILLISECONDS)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.startsWith('@')) {
                synchronized(lock) {
                    if (gen == generation) Json.parse(text.substring(1))?.let { control(webSocket, it) }
                }
            } else if (gen == generation) {
                val message = try {
                    Codec.decode(text)
                } catch (_: RuntimeException) {
                    null
                } ?: return
                // Nobody polling (app in the background): keep the newest, the session re-syncs anyway.
                if (inboxSize.incrementAndGet() > MAX_INBOX && inbox.poll() != null) inboxSize.decrementAndGet()
                inbox.add(message)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            dropped(gen)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(gen)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(gen)
    }

    private fun ping(gen: Int, webSocket: WebSocket): Unit = synchronized(lock) {
        if (gen != generation) return
        pingNumber++
        pingSentAt = System.nanoTime()
        webSocket.send("@{\"t\":\"ping\",\"n\":$pingNumber}")
    }

    /** A control frame from the relay on the current socket. */
    private fun control(webSocket: WebSocket, msg: Map<String, Any?>) {
        when (msg["t"]) {
            "room" -> {
                val newToken = msg["token"] as? String ?: return
                val newCode = msg["code"] as? String ?: return
                token = newToken
                code = newCode
                seat = (msg["seat"] as? Double)?.toInt()
                seated = true
                attempt = 0
                windowId++
                windowTimer?.cancel(false)
                blipId++
                val peer = msg["peer"] as? Map<*, *>
                peerName = peer?.get("name") as? String
                liveSocket = webSocket
                when {
                    peer == null -> status = Status.WAITING_FOR_PEER
                    peer["online"] == true -> goLive()
                    else -> status = Status.PEER_AWAY
                }
            }
            "peer" -> if (seated) {
                val id = ++blipId
                when (msg["state"]) {
                    "joined", "back" -> {
                        (msg["name"] as? String)?.let { peerName = it }
                        if (status == Status.LIVE && options.resyncBlipMs > 0) {
                            // The peer swapped sockets without the relay noticing a gap, so some
                            // frames may have gone to the dead one. Show the gap; see RelayOptions.
                            status = Status.PEER_AWAY
                            timers.schedule({
                                synchronized(lock) {
                                    if (id == blipId && status == Status.PEER_AWAY) goLive()
                                }
                            }, options.resyncBlipMs, TimeUnit.MILLISECONDS)
                        } else {
                            goLive()
                        }
                    }
                    "lost" -> status = Status.PEER_AWAY
                    "gone" -> {
                        peerName = null
                        status = Status.WAITING_FOR_PEER
                    }
                }
            }
            "closed" -> finish(if (msg["reason"] == "idle") Failure.ROOM_EXPIRED else Failure.HOST_LEFT)
            "error" -> if (!seated) {
                val reason = msg["reason"]
                val why = if (token != null) {
                    when (reason) {
                        "no_room", "bad_token" -> Failure.ROOM_EXPIRED
                        "bad_version" -> Failure.BAD_VERSION
                        else -> null
                    }
                } else {
                    when (reason) {
                        "no_room" -> Failure.NO_ROOM
                        "room_full" -> Failure.ROOM_FULL
                        "bad_version" -> Failure.BAD_VERSION
                        "busy" -> Failure.BUSY
                        else -> null
                    }
                }
                // Anything else: the relay closes the socket next and the attempt is simply retried.
                if (why != null) finish(why)
            }
            "pong" -> if ((msg["n"] as? Double)?.toInt() == pingNumber) {
                latencyMs = ((System.nanoTime() - pingSentAt) / 1_000_000).toInt().coerceAtLeast(0)
            }
        }
    }

    private fun goLive() {
        status = Status.LIVE
        if (everLive) return
        everLive = true
        firstHello?.let { liveSocket?.send(it) }
        firstHello = null
    }

    // --- for tests --------------------------------------------------------------------------

    /** Cuts the connection the way a lost network does: no goodbye. */
    internal fun dropForTest(): Unit = synchronized(lock) { socket?.cancel() }

    /** Leaves the current socket open but forgotten and resumes on a new one, as after a silent network change. */
    internal fun resumeOverForTest(): Unit = synchronized(lock) {
        if (!seated) return
        generation++
        abandonSocket()
        status = Status.RECONNECTING
        attempt = 0
        startWindow(options.resumeWindowMs)
        open()
    }

    /** Sends a raw frame to the other seat. */
    internal fun sendRawForTest(text: String) {
        liveSocket?.send(text)
    }

    companion object {
        /** The relay's control protocol version (not the game's [Codec.PROTOCOL_VERSION]). */
        const val PROTOCOL_VERSION = 1
        private const val LEAVE = "@{\"t\":\"leave\"}"
        private const val MAX_INBOX = 4096

        private val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).build()
        }

        private val timers = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "relay-link-timers").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

        /** Makes a room on the relay at [url]. [code] appears once the relay has answered. */
        @JvmStatic
        @JvmOverloads
        fun create(url: String, name: String, options: RelayOptions = RelayOptions()): RelayLink =
            RelayLink(url, null, name, options).also { it.start() }

        /** Joins the room with [code] (any case) on the relay at [url]. */
        @JvmStatic
        @JvmOverloads
        fun join(url: String, code: String, name: String, options: RelayOptions = RelayOptions()): RelayLink =
            RelayLink(url, code.trim(), name, options).also { it.start() }
    }
}
