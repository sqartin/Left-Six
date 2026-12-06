package com.pacenote.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelayUrlTest {
    private fun n(s: String) = RelayUrl.normalize(s)

    @Test
    fun `a full relay url is kept`() {
        assertEquals("wss://relay.example.com/ws", n("wss://relay.example.com/ws"))
        assertEquals("ws://192.168.1.20:8080/ws", n("ws://192.168.1.20:8080/ws"))
    }

    @Test
    fun `a bare host becomes secure with the ws path`() {
        assertEquals("wss://pacenote-relay.onrender.com/ws", n("pacenote-relay.onrender.com"))
        assertEquals("wss://pacenote-relay.onrender.com/ws", n("  pacenote-relay.onrender.com/  "))
        assertEquals("wss://relay.example.com:8443/ws", n("relay.example.com:8443"))
        assertEquals("wss://relay.example.com/ws", n("relay.example.com/ws"))
    }

    @Test
    fun `web urls map to their socket schemes`() {
        assertEquals("wss://pacenote-relay.onrender.com/ws", n("https://pacenote-relay.onrender.com"))
        assertEquals("wss://pacenote-relay.onrender.com/ws", n("https://pacenote-relay.onrender.com/"))
        assertEquals("wss://pacenote-relay.onrender.com/ws", n("https://pacenote-relay.onrender.com/ws"))
        assertEquals("ws://localhost:8080/ws", n("http://localhost:8080"))
        assertEquals("ws://10.0.2.2:8080/ws", n("http://10.0.2.2:8080/"))
        assertEquals("ws://myhost/ws", n("ws://myhost"))
        assertEquals("wss://myhost/ws", n("wss://myhost"))
    }

    @Test
    fun `scheme and host are lower-cased`() {
        assertEquals("wss://relay.example.com/ws", n("HTTPS://Relay.Example.COM"))
        assertEquals("wss://relay.example.com/ws", n("WSS://RELAY.example.com/ws"))
    }

    @Test
    fun `a bare local address is plain`() {
        assertEquals("ws://localhost:8080/ws", n("localhost:8080"))
        assertEquals("ws://127.0.0.1:8080/ws", n("127.0.0.1:8080"))
        assertEquals("ws://192.168.0.7/ws", n("192.168.0.7"))
    }

    @Test
    fun `another path is respected and query and fragment are dropped`() {
        assertEquals("wss://example.com/relay/ws", n("https://example.com/relay/ws/"))
        assertEquals("wss://example.com/ws", n("https://example.com/?x=1#top"))
        assertEquals("wss://example.com/ws", n("example.com?x=1"))
    }

    @Test
    fun `nonsense is refused`() {
        for (bad in listOf("", "   ", "ftp://example.com", "wss://", "http:///ws", "has space.com", "wss://host:notaport/ws", "://x")) {
            assertNull("should refuse: '$bad'", n(bad))
        }
    }
}
