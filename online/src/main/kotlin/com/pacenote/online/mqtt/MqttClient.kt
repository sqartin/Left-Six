package com.pacenote.online.mqtt

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A minimal MQTT 3.1.1 client over a WebSocket (subprotocol `mqtt`, binary frames): connect with
 * a clean session and an optional Last Will, subscribe, publish at QoS 0, keep alive, disconnect.
 * One instance is one connection; after [Listener.onClosed] it is finished.
 *
 * Nothing blocks. Callbacks arrive on OkHttp's reader thread or on [timers].
 */
class MqttClient(
    private val url: String,
    private val http: OkHttpClient,
    private val connect: MqttPacket.Connect,
    private val listener: Listener,
    private val timers: ScheduledExecutorService,
    /** How long to wait for the broker's CONNACK, from the start. */
    private val connectTimeoutMs: Long = 10_000,
) {
    interface Listener {
        /** The broker accepted the connection. */
        fun onConnected(client: MqttClient)
        fun onMessage(client: MqttClient, topic: String, payload: ByteArray, retained: Boolean)
        fun onSubscribed(client: MqttClient, packetId: Int, returnCodes: List<Int>) = Unit

        /**
         * The connection is over, whoever ended it; called once. [connected] says whether the
         * broker had accepted it; [why] is a short reason for logs and tests.
         */
        fun onClosed(client: MqttClient, connected: Boolean, why: String)
    }

    private val closed = AtomicBoolean(false)
    private val nextId = AtomicInteger(0)

    @Volatile
    var connected = false
        private set

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var lastHeardNs = System.nanoTime()
    private var connectTimer: ScheduledFuture<*>? = null
    private var pingTimer: ScheduledFuture<*>? = null
    private val reader = MqttReader()

    fun start() {
        val request = try {
            Request.Builder().url(url).header("Sec-WebSocket-Protocol", "mqtt").build()
        } catch (e: IllegalArgumentException) {
            timers.execute { end("bad url: ${e.message}") }
            return
        }
        connectTimer = timers.schedule({ if (!connected) end("no CONNACK in $connectTimeoutMs ms") }, connectTimeoutMs, TimeUnit.MILLISECONDS)
        socket = http.newWebSocket(request, Socket())
        if (closed.get()) socket?.cancel()
    }

    /** Subscribes to [topics] at QoS 0; the answer comes to [Listener.onSubscribed] with the returned id. */
    fun subscribe(topics: List<String>): Int {
        val id = packetId()
        send(MqttPacket.Subscribe(id, topics))
        return id
    }

    fun unsubscribe(topics: List<String>) {
        send(MqttPacket.Unsubscribe(packetId(), topics))
    }

    /** Publishes at QoS 0. False if it could not even be queued (not connected, or closing). */
    fun publish(topic: String, payload: ByteArray, retain: Boolean = false): Boolean =
        connected && send(MqttPacket.Publish(topic, payload, retain))

    /** Bytes waiting to go out on the socket. */
    fun queueSize(): Long = socket?.queueSize() ?: 0L

    /** Says goodbye (so the Last Will is not published) after whatever is queued, and closes. */
    fun disconnect() {
        val ws = socket
        if (connected && ws != null) {
            ws.send(MqttCodec.encode(MqttPacket.Disconnect).toByteString())
            ws.close(1000, null)
        }
        end("disconnected", cancel = ws == null || !connected)
    }

    /** Drops the connection with no goodbye: the broker publishes the Last Will. */
    fun cancel() = end("cancelled")

    private fun packetId(): Int = nextId.updateAndGet { if (it >= 0xFFFF) 1 else it + 1 }

    private fun send(packet: MqttPacket): Boolean {
        val ws = socket ?: return false
        if (closed.get()) return false
        return ws.send(MqttCodec.encode(packet).toByteString())
    }

    private fun end(why: String, cancel: Boolean = true) {
        if (!closed.compareAndSet(false, true)) return
        val wasConnected = connected
        connected = false
        connectTimer?.cancel(false)
        pingTimer?.cancel(false)
        if (cancel) socket?.cancel()
        listener.onClosed(this, wasConnected, why)
    }

    private fun keepAlive() {
        if (closed.get()) return
        val silentMs = (System.nanoTime() - lastHeardNs) / 1_000_000
        if (silentMs > connect.keepAliveSeconds * 1500L) {
            end("broker silent for $silentMs ms")
            return
        }
        send(MqttPacket.PingReq)
    }

    private fun onPacket(packet: MqttPacket) {
        when (packet) {
            is MqttPacket.ConnAck -> if (!connected) {
                if (packet.returnCode != 0) {
                    end("connection refused, code ${packet.returnCode}")
                    return
                }
                connected = true
                connectTimer?.cancel(false)
                val periodMs = (connect.keepAliveSeconds * 1000L / 2).coerceAtLeast(500)
                pingTimer = timers.scheduleWithFixedDelay({ keepAlive() }, periodMs, periodMs, TimeUnit.MILLISECONDS)
                listener.onConnected(this)
            }
            is MqttPacket.Publish -> {
                if (packet.qos == 1) send(MqttPacket.PubAck(packet.packetId))
                listener.onMessage(this, packet.topic, packet.payload, packet.retain)
            }
            is MqttPacket.SubAck -> listener.onSubscribed(this, packet.packetId, packet.returnCodes)
            MqttPacket.Disconnect -> end("broker disconnected")
            else -> Unit
        }
    }

    private inner class Socket : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (closed.get()) {
                webSocket.cancel()
                return
            }
            webSocket.send(MqttCodec.encode(connect).toByteString())
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (closed.get()) return
            lastHeardNs = System.nanoTime()
            val packets = try {
                reader.feed(bytes.toByteArray())
            } catch (e: MqttProtocolException) {
                end("protocol error: ${e.message}")
                return
            }
            for (packet in packets) {
                if (closed.get()) return
                onPacket(packet)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            end("text frame from broker")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            end("socket closing ($code $reason)")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end("socket closed ($code)")

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            end("socket failed: ${t.javaClass.simpleName} ${t.message ?: ""}${response?.let { " (HTTP ${it.code})" } ?: ""}")
    }
}
