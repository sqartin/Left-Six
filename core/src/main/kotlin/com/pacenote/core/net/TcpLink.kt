package com.pacenote.core.net

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * A [Link] over a TCP socket: one newline-terminated line per message. Reading and writing each
 * get a daemon thread, so [send] and [poll] return immediately and are safe on the UI thread.
 */
class TcpLink(private val socket: Socket) : Link {
    private val inbox = ConcurrentLinkedQueue<Message>()
    private val outbox = LinkedBlockingQueue<String>()

    @Volatile
    override var isOpen = true
        private set

    init {
        socket.tcpNoDelay = true
        thread(name = "link-read", isDaemon = true) { readLoop() }
        thread(name = "link-write", isDaemon = true) { writeLoop() }
    }

    override fun send(message: Message) {
        if (isOpen) outbox.offer(Codec.encode(message))
    }

    override fun poll(): Message? = inbox.poll()

    /** Stops accepting messages; anything already queued is still sent before the socket shuts. */
    override fun close() {
        isOpen = false
        outbox.offer(STOP)
    }

    private fun readLoop() {
        try {
            val input = socket.getInputStream()
            val buffer = ByteArray(2048)
            val line = StringBuilder()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                for (i in 0 until n) {
                    val c = buffer[i].toInt().toChar()
                    if (c == '\n') {
                        Codec.decode(line.toString())?.let { inbox.add(it) }
                        line.setLength(0)
                    } else if (c != '\r') {
                        line.append(c)
                        // No real message is anywhere near this long; a peer sending one is not ours.
                        if (line.length > MAX_LINE) throw IOException("line too long")
                    }
                }
            }
        } catch (_: IOException) {
        } finally {
            close()
        }
    }

    private fun writeLoop() {
        try {
            val output = socket.getOutputStream()
            while (true) {
                val line = outbox.take()
                if (line === STOP) break
                output.write(line.toByteArray(Charsets.US_ASCII))
                output.write('\n'.code)
                if (outbox.isEmpty()) output.flush()
            }
            output.flush()
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        } finally {
            isOpen = false
            runCatching { socket.close() }
        }
    }

    companion object {
        private const val MAX_LINE = 1024
        private val STOP = String(charArrayOf('\u0000'))

        /** Blocks until connected or [timeoutMs] passes, so call it off the UI thread. */
        @Throws(IOException::class)
        fun connect(host: String, port: Int, timeoutMs: Int): TcpLink {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            } catch (e: IOException) {
                runCatching { socket.close() }
                throw e
            }
            return TcpLink(socket)
        }
    }
}

/**
 * The hosting side: listens for the other device. Holds at most one peer waiting to be picked up
 * with [takeLink] and turns any others away, since a crew is two.
 */
class LinkHost(port: Int = DEFAULT_PORT) : AutoCloseable {
    private val server: ServerSocket = open(port)
    private val waiting = AtomicReference<TcpLink?>()

    @Volatile
    private var closed = false

    /** The port actually bound, which differs from the one asked for if that was taken. */
    val port: Int get() = server.localPort

    val hasWaitingPeer: Boolean get() = waiting.get() != null

    init {
        thread(name = "link-accept", isDaemon = true) {
            while (!closed) {
                try {
                    val link = TcpLink(server.accept())
                    if (!waiting.compareAndSet(null, link)) link.close()
                } catch (_: IOException) {
                    if (closed) break
                }
            }
        }
    }

    fun takeLink(): TcpLink? = waiting.getAndSet(null)

    override fun close() {
        closed = true
        runCatching { server.close() }
        waiting.getAndSet(null)?.close()
    }

    private fun open(port: Int): ServerSocket = try {
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
    } catch (_: IOException) {
        ServerSocket(0)
    }

    companion object {
        const val DEFAULT_PORT = 47800
    }
}
