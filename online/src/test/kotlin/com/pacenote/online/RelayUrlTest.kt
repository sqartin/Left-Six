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
        for (bad in listOf("", "   ", "ftp://example.com", "wss://", "http:///ws", "wss://host:notaport/ws", "://x")) {
            assertNull("should refuse: '$bad'", n(bad))
        }
    }

    @Test
    fun `whatever is pasted from Render's dashboard works`() {
        val want = "wss://pacenote-relay-ab12.onrender.com/ws"
        for (pasted in listOf(
            "https://pacenote-relay-ab12.onrender.com",
            "https://pacenote-relay-ab12.onrender.com/",
            "pacenote-relay-ab12.onrender.com",
            "  pacenote-relay-ab12.onrender.com  ",
            "pacenote-relay-ab12. onrender. com",
            "pacenote-relay-ab12.onrender.com.",
            "\"https://pacenote-relay-ab12.onrender.com\"",
            "<https://pacenote-relay-ab12.onrender.com>",
            "\u200Bpacenote-relay-ab12.onrender.com\uFEFF",
            "Pacenote-Relay-AB12.onrender.com",
            "https://pacenote-relay-ab12.onrender.com\n",
            "\thttps:// pacenote-relay-ab12.onrender.com /",
        )) assertEquals("from '$pasted'", want, n(pasted))
    }

    @Test
    fun `the address reads back as a person would type it, and types back the same`() {
        val cases = mapOf(
            "https://pacenote-relay-ab12.onrender.com/" to "pacenote-relay-ab12.onrender.com",
            "wss://relay.example.com:8443/ws" to "relay.example.com:8443",
            "192.168.1.20:8080" to "192.168.1.20:8080",
            "localhost:8080" to "localhost:8080",
            "http://myhost.lan:8080" to "http://myhost.lan:8080",
            "https://10.0.0.5" to "https://10.0.0.5",
            "https://example.com/relay/ws" to "https://example.com/relay/ws",
        )
        for ((typed, shown) in cases) {
            assertEquals(shown, RelayUrl.display(typed))
            assertEquals("round trip of $typed", n(typed), n(shown))
        }
        assertNull(RelayUrl.display("ftp://x"))
        assertNull(RelayUrl.display(""))
    }

    @Test
    fun `the health page sits beside the socket`() {
        assertEquals("https://pacenote-relay-ab12.onrender.com/health", RelayUrl.health("pacenote-relay-ab12.onrender.com"))
        assertEquals("https://pacenote-relay-ab12.onrender.com/health", RelayUrl.health("https://pacenote-relay-ab12.onrender.com/"))
        assertEquals("http://127.0.0.1:8080/health", RelayUrl.health("127.0.0.1:8080"))
        assertEquals("https://example.com/relay/health", RelayUrl.health("https://example.com/relay/ws"))
        assertEquals("https://example.com/health", RelayUrl.health("wss://example.com/other"))
        assertNull(RelayUrl.health("not a :// thing"))
    }
}
