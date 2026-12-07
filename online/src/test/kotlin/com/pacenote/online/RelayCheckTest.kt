package com.pacenote.online

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class RelayCheckTest {
    private val quick = CheckOptions(totalMs = 6_000, slowMs = 300, attemptMs = 3_000, retryMs = 100)
    private var relay: RelayServer? = null
    private var fake: HttpServer? = null

    @After
    fun stop() {
        relay?.stop()
        fake?.stop(0)
    }

    private fun finish(check: RelayCheck, seconds: Long = 10): RelayCheck {
        await("the check to finish", seconds * 1000, { "${check.state}" }) { check.finished }
        return check
    }

    /** A web server that answers [respond]'s (status, body, headers) to each request, numbered from 1. */
    private fun fake(respond: (Int) -> Triple<Int, String, Map<String, String>>): String {
        val n = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/") { ex ->
            val (code, body, headers) = respond(n.incrementAndGet())
            headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.start()
        fake = server
        return "127.0.0.1:${server.address.port}"
    }

    @Test
    fun `the real relay is up`() {
        val server = RelayServer.start().also { relay = it }
        val check = finish(RelayCheck.start("127.0.0.1:${server.port}", quick))
        assertEquals(RelayCheck.State.UP, check.state)
        assertEquals("http://127.0.0.1:${server.port}/health", check.url)
        assertNotNull(check.tookMs)
    }

    @Test
    fun `nothing typed and nonsense are told apart without asking anyone`() {
        assertEquals(RelayCheck.State.EMPTY, finish(RelayCheck.start("   ", quick)).state)
        assertEquals(RelayCheck.State.MALFORMED, finish(RelayCheck.start("ftp://what", quick)).state)
        assertEquals(RelayCheck.State.MALFORMED, finish(RelayCheck.start("relay:99999", quick)).state)
    }

    @Test
    fun `a port with nothing on it is refused`() {
        val port = RelayServer.freePort()
        assertEquals(RelayCheck.State.REFUSED, finish(RelayCheck.start("127.0.0.1:$port", quick)).state)
    }

    @Test
    fun `a name that does not exist is said to be one`() {
        // .invalid never resolves (RFC 6761).
        assertEquals(RelayCheck.State.NO_SUCH_HOST, finish(RelayCheck.start("http://pacenote-relay-nope.invalid", quick), 30).state)
    }

    @Test
    fun `a sleeping server is waking up until it answers`() {
        // Holds the first answer like a free host spinning the server up.
        val address = fake { Thread.sleep(1_200); Triple(200, "ok", emptyMap()) }
        val check = RelayCheck.start(address, quick)
        await("waking", 2_000, { "${check.state}" }) { check.state == RelayCheck.State.WAKING }
        finish(check)
        assertEquals(RelayCheck.State.UP, check.state)
        assertTrue(check.tookMs!! >= 1_000)
    }

    @Test
    fun `a host that is still starting the server is asked again`() {
        val address = fake { n -> if (n < 4) Triple(503, "Service waking up", emptyMap()) else Triple(200, "ok", emptyMap()) }
        val check = RelayCheck.start(address, quick)
        await("waking", 2_000, { "${check.state}" }) { check.state == RelayCheck.State.WAKING || check.finished }
        finish(check)
        assertEquals(RelayCheck.State.UP, check.state)
    }

    @Test
    fun `a server that never wakes runs out of time`() {
        val address = fake { Triple(502, "Bad gateway", emptyMap()) }
        val check = finish(RelayCheck.start(address, quick.copy(totalMs = 1_500)))
        assertEquals(RelayCheck.State.TIMED_OUT, check.state)
        assertTrue(check.elapsedMs in 1_400..4_000)
    }

    @Test
    fun `Render's no such service and some other web page are not the relay`() {
        val none = fake { Triple(404, "Not Found", mapOf("x-render-routing" to "no-server")) }
        assertEquals(RelayCheck.State.NOT_FOUND, finish(RelayCheck.start(none, quick)).state)
        fake?.stop(0)
        val other = fake { Triple(200, "<html>My blog</html>", emptyMap()) }
        assertEquals(RelayCheck.State.NOT_A_RELAY, finish(RelayCheck.start(other, quick)).state)
    }

    @Test
    fun `a check can be called off`() {
        val address = fake { Thread.sleep(3_000); Triple(200, "ok", emptyMap()) }
        val check = RelayCheck.start(address, quick)
        Thread.sleep(200)
        check.cancel()
        finish(check)
        assertEquals(RelayCheck.State.CANCELLED, check.state)
    }
}
