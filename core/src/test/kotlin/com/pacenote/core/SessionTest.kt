package com.pacenote.core

import com.pacenote.core.game.Callout
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.net.Codec
import com.pacenote.core.net.LocalLink
import com.pacenote.core.net.Message
import com.pacenote.core.session.Session
import com.pacenote.core.session.Session.Screen
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.support.CrewBot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SessionTest {

    private val frame = 1f / 60f
    private val idle = DriverInput()
    private val flatOut = DriverInput(throttle = true)
    private var nextSeed = 100L
    private val seeds = { nextSeed++ }

    /** A host and a client joined in memory, already past the handshake. */
    private inner class Crew(hostRole: Role = Role.DRIVER) {
        private val ends = LocalLink.pair()
        val host = Session.host(ends.first, seeds)
        val client = Session.client(ends.second)
        val hostEvents = ArrayList<GameEvent>()
        val clientEvents = ArrayList<GameEvent>()
        val hostLinkEnd get() = ends.first
        val clientLinkEnd get() = ends.second

        init {
            pump(0.1f)
            if (hostRole != Role.DRIVER) host.swapRoles()
            pump(0.1f)
        }

        val driver get() = if (host.drives) host else client
        val navigator get() = if (host.drives) client else host

        fun pump(seconds: Float, input: DriverInput = idle) {
            repeat((seconds / frame).toInt().coerceAtLeast(1)) { frameOnce(input) }
        }

        fun frameOnce(input: DriverInput) {
            host.update(frame, if (host.drives) input else idle)
            hostEvents += host.events
            client.update(frame, if (client.drives) input else idle)
            clientEvents += client.events
        }

        fun pumpUntil(limit: Float = 60f, input: DriverInput = idle, done: () -> Boolean) {
            var frames = (limit / frame).toInt()
            while (!done() && frames-- > 0) frameOnce(input)
            assertTrue("condition never became true", done())
        }

        /** Drives the stage to its end with the test bot at the wheel. */
        fun driveToEnd() {
            val run = driver.run as StageRun
            val bot = CrewBot(run)
            pumpUntilWith({ bot.drive() }) { host.run?.result != null && client.run?.result != null }
        }

        fun pumpUntilWith(input: () -> DriverInput, limit: Float = 400f, done: () -> Boolean) {
            var frames = (limit / frame).toInt()
            while (!done() && frames-- > 0) frameOnce(input())
            assertTrue("condition never became true", done())
        }
    }

    // --- one device -------------------------------------------------------------------------

    @Test
    fun `on one device the same session drives and navigates`() {
        val session = Session.split(seeds)

        assertTrue(session.drives)
        assertTrue(session.navigates)
        assertTrue(session.peerConnected)
        assertEquals(Screen.LOBBY, session.screen)
    }

    @Test
    fun `starting a stage on one device puts a live run on screen`() {
        val session = Session.split(seeds)
        session.selectStage(1)

        session.start()

        assertEquals(Screen.GAME, session.screen)
        assertSame(Stages.all[1], session.run!!.stage)
        assertEquals(Phase.COUNTDOWN, session.run!!.phase)
    }

    @Test
    fun `the simulation advances in fixed ticks however long a frame takes`() {
        val smooth = Session.split { 5L }.apply { start() }
        val choppy = Session.split { 5L }.apply { start() }

        repeat(600) { smooth.update(1f / 120f, flatOut) }
        repeat(100) { choppy.update(1f / 20f, flatOut) }

        assertEquals(smooth.run!!.carS, choppy.run!!.carS, 0.5f)
        assertTrue(smooth.run!!.carS > 20f)
    }

    @Test
    fun `a long stall does not fast-forward the stage`() {
        val session = Session.split(seeds).apply { start() }

        session.update(30f, flatOut)

        assertEquals(Phase.COUNTDOWN, session.run!!.phase)
    }

    @Test
    fun `navigator aids act on the run directly on one device`() {
        val session = Session.split(seeds).apply { start() }
        repeat(200) { session.update(frame, flatOut) }

        session.callout(Callout.CAUTION)
        session.flare()
        session.update(frame, flatOut)

        assertEquals(Callout.CAUTION, session.run!!.callout)
        assertTrue(session.run!!.flareLeft > 0f)
    }

    @Test
    fun `each frame exposes only the events that happened in it`() {
        val session = Session.split(seeds).apply { start() }

        session.update(frame, idle)
        assertEquals(listOf(EventType.COUNT_TICK), session.events.map { it.type })

        session.update(frame, idle)
        assertTrue(session.events.isEmpty())
    }

    @Test
    fun `retry runs the same stage again with a fresh seed`() {
        val session = Session.split(seeds).apply { selectStage(2); start() }
        val first = session.run as StageRun

        session.retry()

        val second = session.run as StageRun
        assertSame(first.stage, second.stage)
        assertNotEquals(first.seed, second.seed)
        assertEquals(Phase.COUNTDOWN, second.phase)
    }

    @Test
    fun `next stage moves on and wraps after the last`() {
        val session = Session.split(seeds).apply { selectStage(1); start() }

        session.nextStage()
        assertEquals(2, session.run!!.stage.index)

        session.nextStage()
        assertEquals(0, session.run!!.stage.index)
    }

    @Test
    fun `back to lobby drops the run`() {
        val session = Session.split(seeds).apply { start() }

        session.backToLobby()

        assertEquals(Screen.LOBBY, session.screen)
        assertNull(session.run)
    }

    @Test
    fun `pausing on one device freezes the run`() {
        val session = Session.split(seeds).apply { start() }
        repeat(240) { session.update(frame, flatOut) }
        val s = session.run!!.carS

        session.setPaused(true)
        repeat(60) { session.update(frame, flatOut) }

        assertTrue(session.run!!.paused)
        assertEquals(s, session.run!!.carS, 0f)
    }

    // --- two devices ------------------------------------------------------------------------

    @Test
    fun `host and client find each other and the host drives by default`() {
        val crew = Crew()

        assertTrue(crew.host.peerConnected)
        assertTrue(crew.client.peerConnected)
        assertTrue(crew.host.drives && !crew.host.navigates)
        assertTrue(crew.client.navigates && !crew.client.drives)
    }

    @Test
    fun `a host waits for its peer before it can start`() {
        val (hostEnd, _) = LocalLink.pair()
        val host = Session.host(hostEnd, seeds)

        host.update(frame, idle)
        host.start()

        assertFalse(host.peerConnected)
        assertEquals(Screen.LOBBY, host.screen)
    }

    @Test
    fun `the client's lobby follows the host's choices`() {
        val crew = Crew()

        crew.host.selectStage(2)
        crew.host.swapRoles()
        crew.pump(0.1f)

        assertEquals(2, crew.client.stageIndex)
        assertEquals(Role.NAVIGATOR, crew.host.role)
        assertEquals(Role.DRIVER, crew.client.role)
    }

    @Test
    fun `only the host changes the lobby`() {
        val crew = Crew()

        crew.client.selectStage(2)
        crew.client.swapRoles()
        crew.client.start()
        crew.pump(0.1f)

        assertEquals(0, crew.host.stageIndex)
        assertEquals(Role.DRIVER, crew.host.role)
        assertEquals(Screen.LOBBY, crew.host.screen)
    }

    @Test
    fun `starting puts both devices on the same road`() {
        val crew = Crew()
        crew.host.selectStage(2)

        crew.host.start()
        crew.pump(0.1f)

        val a = crew.host.run!!.track
        val b = crew.client.run!!.track
        assertEquals(Screen.GAME, crew.client.screen)
        assertEquals(a.hazards, b.hazards)
        assertEquals(a.forks, b.forks)
        assertEquals(a.notes, b.notes)
    }

    @Test
    fun `the navigator's screen follows the car`() {
        val crew = Crew()
        crew.host.start()

        crew.pump(8f, flatOut)

        val real = crew.driver.run!!
        val seen = crew.navigator.run!!
        assertEquals(Phase.RUNNING, seen.phase)
        assertTrue("navigator is ${abs(real.carS - seen.carS)} m out", abs(real.carS - seen.carS) < 2.5f)
        assertEquals(real.speed, seen.speed, 1.5f)
        assertEquals(real.timeLeft, seen.timeLeft, 0.1f)
    }

    @Test
    fun `the navigator's view moves smoothly between snapshots`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(6f, flatOut)

        var last = crew.navigator.run!!.carS
        var biggestStep = 0f
        var stalls = 0
        repeat(120) {
            crew.frameOnce(flatOut)
            val now = crew.navigator.run!!.carS
            biggestStep = maxOf(biggestStep, now - last)
            if (now <= last) stalls++
            last = now
        }

        val perFrame = crew.driver.run!!.speed * frame
        assertEquals(0, stalls)
        assertTrue("jumped $biggestStep m in a frame at $perFrame m per frame", biggestStep < perFrame * 2.5f)
    }

    @Test
    fun `a callout from the navigator shows on both screens`() {
        val crew = Crew()
        crew.host.start()
        crew.pumpUntil { crew.driver.run!!.phase == Phase.RUNNING }

        crew.navigator.callout(Callout.BRAKE)
        crew.pump(0.2f)

        assertEquals(Callout.BRAKE, crew.driver.run!!.callout)
        assertEquals(Callout.BRAKE, crew.navigator.run!!.callout)
        assertTrue(crew.hostEvents.any { it.type == EventType.CALLOUT })
    }

    @Test
    fun `a flare from the navigator lights the driver's view`() {
        val crew = Crew()
        crew.host.start()
        crew.pumpUntil { crew.driver.run!!.phase == Phase.RUNNING }

        crew.navigator.flare()
        crew.pump(0.2f)

        assertTrue(crew.driver.run!!.flareLeft > 0f)
        assertTrue(crew.navigator.run!!.flareCooldown > 0f)
    }

    @Test
    fun `the driver cannot use the navigator's aids`() {
        val crew = Crew()
        crew.host.start()
        crew.pumpUntil { crew.driver.run!!.phase == Phase.RUNNING }

        crew.driver.callout(Callout.LEFT)
        crew.driver.flare()
        crew.pump(0.2f)

        assertNull(crew.driver.run!!.callout)
        assertEquals(0f, crew.driver.run!!.flareLeft, 0f)
    }

    @Test
    fun `both devices hear the countdown and the start`() {
        val crew = Crew()
        crew.host.start()

        crew.pumpUntil { crew.driver.run!!.phase == Phase.RUNNING }
        crew.pump(0.2f)

        for (events in listOf(crew.hostEvents, crew.clientEvents)) {
            assertEquals(listOf(3, 2, 1), events.filter { it.type == EventType.COUNT_TICK }.map { it.arg })
            assertEquals(1, events.count { it.type == EventType.GO })
        }
    }

    @Test
    fun `both devices end the stage with the same result`() {
        val crew = Crew()
        crew.host.start()

        crew.driveToEnd()

        val result = crew.driver.run!!.result!!
        assertEquals(Outcome.FINISHED, result.outcome)
        assertEquals(result, crew.navigator.run!!.result)
        assertEquals(Phase.ENDED, crew.navigator.run!!.phase)
    }

    @Test
    fun `hazards the car hits are marked on the navigator's map`() {
        val crew = Crew()
        crew.host.selectStage(2)
        crew.host.start()

        // Flat out with no steering runs into something soon enough.
        crew.pumpUntil(input = flatOut) { crew.clientEvents.any { it.type == EventType.IMPACT && it.arg >= 0 } }

        val id = crew.clientEvents.first { it.type == EventType.IMPACT && it.arg >= 0 }.arg
        assertTrue(crew.driver.run!!.isHazardHit(id))
        assertTrue(crew.navigator.run!!.isHazardHit(id))
    }

    @Test
    fun `the client can drive while the host navigates`() {
        val crew = Crew(hostRole = Role.NAVIGATOR)
        crew.host.start()
        crew.pump(0.1f)

        assertTrue(crew.client.drives)
        assertTrue(crew.client.run is StageRun)
        crew.pump(6f, flatOut)

        assertTrue(crew.host.run!!.carS > 30f)
        crew.host.callout(Callout.RIGHT)
        crew.pump(0.2f)
        assertEquals(Callout.RIGHT, crew.client.run!!.callout)
    }

    @Test
    fun `restarting while the client drives leaves no trace of the old run`() {
        val crew = Crew(hostRole = Role.NAVIGATOR)
        crew.host.start()
        crew.pump(6f, flatOut)
        assertTrue(crew.host.run!!.carS > 30f)
        val stale = (crew.client.run as StageRun).snapshot()

        crew.host.retry()
        // Still in flight from the old run when the host restarted.
        crew.clientLinkEnd.send(Message.Snap(stale))
        crew.clientLinkEnd.send(Message.Event(GameEvent(EventType.IMPACT, 1f, arg = 0)))
        crew.clientLinkEnd.send(
            Message.Result(RunResult(Outcome.WRECKED, 1f, 0f, 9, 100f, Medal.NONE, emptyList(), 0.5f)),
        )
        crew.pump(0.3f, flatOut)

        val seen = crew.host.run!!
        assertEquals(Phase.COUNTDOWN, seen.phase)
        assertEquals(seen.track.startS, seen.carS, 0.01f)
        assertNull(seen.result)
        assertEquals(crew.host.stage.startTime, seen.timeLeft, 0f)

        crew.pump(8f, flatOut)
        assertTrue(abs(crew.client.run!!.carS - crew.host.run!!.carS) < 2.5f)
        assertTrue(crew.host.run!!.carS > 30f)
    }

    @Test
    fun `either device can pause and resume the stage`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(5f, flatOut)

        crew.navigator.setPaused(true)
        crew.pump(0.3f, flatOut)
        assertTrue(crew.driver.run!!.paused)
        assertTrue(crew.navigator.run!!.paused)
        val s = crew.driver.run!!.carS

        crew.pump(1f, flatOut)
        assertEquals(s, crew.driver.run!!.carS, 0f)

        crew.driver.setPaused(false)
        crew.pump(0.3f, flatOut)
        assertFalse(crew.navigator.run!!.paused)
        assertTrue(crew.driver.run!!.carS > s)
    }

    @Test
    fun `the client asking for a retry restarts both devices`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(5f, flatOut)
        val before = crew.host.run

        crew.client.retry()
        crew.pump(0.2f)

        assertTrue(crew.host.run !== before)
        assertEquals(Phase.COUNTDOWN, crew.host.run!!.phase)
        assertEquals(Phase.COUNTDOWN, crew.client.run!!.phase)
        assertEquals(crew.host.run!!.track.notes, crew.client.run!!.track.notes)
    }

    @Test
    fun `the client asking for the next stage moves both on`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(1f)

        crew.client.nextStage()
        crew.pump(0.2f)

        assertEquals(1, crew.host.run!!.stage.index)
        assertEquals(1, crew.client.run!!.stage.index)
    }

    @Test
    fun `going back to the lobby takes both devices there`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(1f)

        crew.client.backToLobby()
        crew.pump(0.2f)

        assertEquals(Screen.LOBBY, crew.host.screen)
        assertEquals(Screen.LOBBY, crew.client.screen)
        assertNull(crew.client.run)
    }

    // --- things going wrong -----------------------------------------------------------------

    @Test
    fun `a dropped link is reported on both devices`() {
        val crew = Crew()

        crew.hostLinkEnd.close()
        crew.pump(0.1f)

        assertNotNull(crew.host.lost)
        assertNotNull(crew.client.lost)
    }

    @Test
    fun `a peer that goes silent is treated as gone`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd, seeds)
        clientEnd.send(Message.Hello(Codec.PROTOCOL_VERSION))
        host.update(frame, idle)
        assertTrue(host.peerConnected)

        repeat((Session.SILENCE_LIMIT / frame).toInt() + 10) { host.update(frame, idle) }

        assertEquals(Session.Lost.NO_ANSWER, host.lost)
    }

    @Test
    fun `a healthy link stays up through a long lobby wait`() {
        val crew = Crew()

        crew.pump(Session.SILENCE_LIMIT * 3)

        assertNull(crew.host.lost)
        assertNull(crew.client.lost)
    }

    @Test
    fun `a peer on another version is refused`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd, seeds)

        clientEnd.send(Message.Hello(Codec.PROTOCOL_VERSION + 1))
        host.update(frame, idle)

        assertEquals(Session.Lost.WRONG_VERSION, host.lost)
        assertFalse(host.peerConnected)
    }

    @Test
    fun `leaving says goodbye so the other side knows at once`() {
        val crew = Crew()

        crew.client.close()
        crew.host.update(frame, idle)

        assertEquals(Session.Lost.PEER_LEFT, crew.host.lost)
    }
}
