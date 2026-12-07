package com.pacenote.online

import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RemoteRun
import com.pacenote.core.game.StageRun
import com.pacenote.core.session.Session
import com.pacenote.online.RoomLink.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Two whole game sessions talking through an MQTT broker, each ticked like a 60 Hz game loop. */
class SessionOverMqttTest {
    private lateinit var server: TestBroker
    private lateinit var hostLink: MqttLink
    private lateinit var clientLink: MqttLink
    private lateinit var host: Session
    private lateinit var client: Session
    private val gas = DriverInput(throttle = true)
    private val idle = DriverInput()
    private var last = 0L

    @After
    fun tearDown() {
        if (::hostLink.isInitialized) hostLink.close()
        if (::clientLink.isInitialized) clientLink.close()
        if (::server.isInitialized) server.stop()
    }

    private fun frame() {
        Thread.sleep(8)
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else (now - last) / 1e9f
        last = now
        host.update(dt, gas)
        client.update(dt, idle)
    }

    private fun play(what: String, timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition()) {
            if (System.nanoTime() > deadline) {
                throw AssertionError(
                    "timed out waiting for: $what (links ${hostLink.status}/${clientLink.status}, " +
                        "lost ${host.lost}/${client.lost}, screens ${host.screen}/${client.screen})",
                )
            }
            frame()
        }
    }

    private fun playFor(ms: Long) {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) frame()
    }

    @Test
    fun `lobby, ready, start, a followed run, and both kinds of drop`() {
        server = TestBroker.start()
        val options = MqttOptions(brokers = listOf(server.url), heartbeatMs = 500, backoffMs = listOf(100, 300))
        hostLink = MqttLink.create("Ann", options)
        // Sessions exist before the room does: their first hello is dropped and must be repeated.
        host = Session.host(hostLink, "Ann") { 4242L }
        await("room code") { hostLink.code != null }
        clientLink = MqttLink.join(hostLink.code!!, "Bob", options)
        client = Session.client(clientLink, "Bob")

        // Lobby.
        play("both sides to say hello") { host.peerConnected && client.peerConnected && host.peerPresent && client.peerPresent }
        assertEquals("Bob", host.peerName)
        assertEquals("Ann", client.peerName)
        host.selectStage(1)
        play("the client to see the stage") { client.stageIndex == 1 }
        assertFalse(host.canStart)
        client.setReady(true)
        play("the host to see ready") { host.canStart }

        // Start: the host drives, the client follows.
        host.start()
        play("the client to enter the game") { client.screen == Session.Screen.GAME }
        val authority = host.run as StageRun
        val remote = client.run as RemoteRun
        play("the run to get moving", 10_000) { authority.phase == Phase.RUNNING && authority.elapsed > 1f }
        play("the client to follow") { remote.phase == Phase.RUNNING && remote.elapsed > 0.8f && remote.speed > 1f }
        assertFollows(authority, remote)

        // The client's connection dies mid-run.
        clientLink.dropForTest()
        play("the host to notice and pause") { !host.peerPresent && authority.paused }
        play("the client to come back") { host.peerPresent && client.peerPresent && hostLink.status == Status.LIVE }
        assertTrue("the run waits for the driver to carry on", authority.paused)
        assertSame(remote, client.run)
        host.setPaused(false)
        val mark = authority.elapsed
        play("play to resume") { authority.elapsed > mark + 1f && remote.elapsed > mark + 0.8f && !remote.paused }
        assertFollows(authority, remote)

        // The host's connection dies mid-run.
        hostLink.dropForTest()
        play("the host to pause itself") { !host.peerPresent && authority.paused }
        play("the client to notice") { !client.peerPresent || hostLink.status == Status.LIVE }
        play("the host to come back") {
            host.peerPresent && client.peerPresent && hostLink.status == Status.LIVE && clientLink.status == Status.LIVE
        }
        assertSame(remote, client.run)
        host.setPaused(false)
        val mark2 = authority.elapsed
        play("play to resume again") { authority.elapsed > mark2 + 1f && remote.elapsed > mark2 + 0.8f }
        assertFollows(authority, remote)

        // The client can still ask for things: back to the lobby.
        client.backToLobby()
        play("both back in the lobby") { host.screen == Session.Screen.LOBBY && client.screen == Session.Screen.LOBBY }
        assertNull(host.lost)
        assertNull(client.lost)

        // The host leaves politely.
        host.close()
        play("the client to learn the host left") { client.lost != null }
        assertEquals(Session.Lost.PEER_LEFT, client.lost)
    }

    private fun assertSame(a: Any?, b: Any?) = org.junit.Assert.assertSame(a, b)

    /** The follower is a little behind the authority, but on the same piece of road. */
    private fun assertFollows(authority: StageRun, remote: RemoteRun) {
        playFor(300)
        val gap = abs(authority.carS - remote.carS)
        assertTrue("follower is ${gap} m from the car at ${authority.speed} m/s", gap < 5f + authority.speed * 0.6f)
        assertTrue(abs(authority.elapsed - remote.elapsed) < 0.6f)
    }
}
