package com.pacenote.core

import com.pacenote.core.game.Callout
import com.pacenote.core.net.Link
import com.pacenote.core.net.LinkHost
import com.pacenote.core.net.Message
import com.pacenote.core.net.TcpLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

class TcpLinkTest {

    private val closeables = ArrayList<AutoCloseable>()

    @After
    fun tearDown() = closeables.forEach { runCatching { it.close() } }

    private fun <T> waitFor(what: String, timeoutMs: Long = 3000, probe: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            probe()?.let { return it }
            Thread.sleep(5)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private fun connectedPair(): Pair<Link, Link> {
        val host = LinkHost(port = 0).also { closeables += it }
        val client = TcpLink.connect("127.0.0.1", host.port, timeoutMs = 2000).also { closeables += it }
        val server = waitFor("the host to accept") { host.takeLink() }.also { closeables += it }
        return server to client
    }

    @Test
    fun `messages cross in both directions in the order they were sent`() {
        val (server, client) = connectedPair()

        client.send(Message.Hello(1))
        client.send(Message.Call(Callout.LEFT))
        client.send(Message.Flare)
        server.send(Message.Ping)

        assertEquals(Message.Hello(1), waitFor("hello") { server.poll() })
        assertEquals(Message.Call(Callout.LEFT), waitFor("call") { server.poll() })
        assertEquals(Message.Flare, waitFor("flare") { server.poll() })
        assertEquals(Message.Ping, waitFor("ping") { client.poll() })
    }

    @Test
    fun `closing one end is noticed by the other`() {
        val (server, client) = connectedPair()
        assertTrue(server.isOpen)

        client.close()

        waitFor("the host to see the drop") { if (!server.isOpen) true else null }
        assertFalse(client.isOpen)
    }

    @Test
    fun `messages sent just before closing still arrive`() {
        val (server, client) = connectedPair()

        client.send(Message.Bye)
        client.close()

        assertEquals(Message.Bye, waitFor("bye") { server.poll() })
    }

    @Test
    fun `lines that are not messages are ignored without dropping the link`() {
        val host = LinkHost(port = 0).also { closeables += it }
        val raw = Socket("127.0.0.1", host.port).also { closeables += it }
        val server = waitFor("the host to accept") { host.takeLink() }.also { closeables += it }

        raw.getOutputStream().apply { write("garbage\nP\n".toByteArray()); flush() }

        assertEquals(Message.Ping, waitFor("ping") { server.poll() })
        assertTrue(server.isOpen)
    }

    @Test
    fun `a peer that floods one endless line is cut off`() {
        val host = LinkHost(port = 0).also { closeables += it }
        val raw = Socket("127.0.0.1", host.port).also { closeables += it }
        val server = waitFor("the host to accept") { host.takeLink() }.also { closeables += it }

        runCatching {
            val out = raw.getOutputStream()
            repeat(64) { out.write(ByteArray(1024) { 'x'.code.toByte() }) }
            out.flush()
        }

        waitFor("the flood to be cut off") { if (!server.isOpen) true else null }
        assertNull(server.poll())
    }

    @Test
    fun `a host only holds one waiting peer at a time`() {
        val host = LinkHost(port = 0).also { closeables += it }
        val first = TcpLink.connect("127.0.0.1", host.port, 2000).also { closeables += it }
        waitFor("first to be queued") { if (host.hasWaitingPeer) true else null }
        val second = TcpLink.connect("127.0.0.1", host.port, 2000).also { closeables += it }

        waitFor("the second peer to be turned away") { if (!second.isOpen) true else null }
        assertTrue(first.isOpen)
        assertNotNull(host.takeLink())
    }
}
