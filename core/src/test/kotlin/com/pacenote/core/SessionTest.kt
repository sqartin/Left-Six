package com.pacenote.core

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RemoteRun
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.Personality
import com.pacenote.core.net.Codec
import com.pacenote.core.net.Link
import com.pacenote.core.net.LocalLink
import com.pacenote.core.net.Message
import com.pacenote.core.net.Setup
import com.pacenote.core.session.Session
import com.pacenote.core.session.Session.Screen
import com.pacenote.core.sim.Cabin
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
import kotlin.math.max

class SessionTest {

    private val frame = 1f / 60f
    private val idle = DriverInput()
    private val flatOut = DriverInput(throttle = true)
    private var nextSeed = 100L
    private val seeds = { nextSeed++ }

    /**
     * One end of a link that can lose the other. [away] is the network noticing: the peer shows
     * as absent and nothing gets through either way. [lossy] is the moment before it notices:
     * the peer still shows as present but what is sent is already going nowhere.
     */
    private class TestLink(private val inner: LocalLink) : Link {
        var away = false
        var lossy = false
        val sent = ArrayList<Message>()

        override val isOpen get() = inner.isOpen
        override val peerPresent get() = inner.isOpen && !away

        override fun send(message: Message) {
            if (away || lossy || !inner.isOpen) return
            sent += message
            inner.send(message)
        }

        override fun poll(): Message? {
            if (!away) return inner.poll()
            // Whatever was in flight when the peer went away is lost.
            while (inner.poll() != null) Unit
            return null
        }

        override fun close() = inner.close()

        /** Puts a message on the wire as if this end's session had sent it. */
        fun inject(message: Message) = inner.send(message)
    }

    /** A host and a client joined in memory, already past the handshake. */
    private inner class Crew(hostRole: Role = Role.DRIVER, ready: Boolean = true) {
        private val ends = LocalLink.pair()
        val hostLink = TestLink(ends.first)
        val clientLink = TestLink(ends.second)
        val host = Session.host(hostLink, "Hattie", seeds)
        val client = Session.client(clientLink, "Clive")
        val hostEvents = ArrayList<GameEvent>()
        val clientEvents = ArrayList<GameEvent>()

        init {
            pump(0.1f)
            if (hostRole != Role.DRIVER) host.swapRoles()
            if (ready) client.setReady(true)
            pump(0.1f)
        }

        val driver get() = if (host.drives) host else client
        val navigator get() = if (host.drives) client else host
        val real get() = driver.run as StageRun
        val shown get() = navigator.run as RemoteRun

        fun pump(seconds: Float, input: DriverInput = idle) {
            repeat(Math.round(seconds / frame).coerceAtLeast(1)) { frameOnce(input) }
        }

        fun frameOnce(input: DriverInput) {
            host.update(frame, if (host.drives) input else idle)
            hostEvents += host.events
            client.update(frame, if (client.drives) input else idle)
            clientEvents += client.events
        }

        fun pumpUntil(limit: Float = 60f, input: DriverInput = idle, done: () -> Boolean) = pumpUntilWith({ input }, limit, done)

        fun pumpUntilWith(input: () -> DriverInput, limit: Float = 400f, done: () -> Boolean) {
            var frames = (limit / frame).toInt()
            while (!done() && frames-- > 0) frameOnce(input())
            assertTrue("condition never became true", done())
        }

        /** Starts the stage and waits out the countdown. */
        fun go(stage: Int = 0) {
            if (stage != host.stageIndex) {
                host.selectStage(stage)
                pump(0.1f)
            }
            host.start()
            pumpUntil { driver.run?.phase == Phase.RUNNING }
        }

        /** Drives with the test bot until [done]. */
        fun driveUntil(limit: Float = 400f, done: () -> Boolean) {
            val bot = CrewBot(real)
            pumpUntilWith({ bot.drive() }, limit, done)
        }

        /** The two devices lose sight of each other. */
        fun cut() {
            hostLink.away = true
            clientLink.away = true
        }

        fun restore() {
            hostLink.away = false
            hostLink.lossy = false
            clientLink.away = false
            clientLink.lossy = false
        }
    }

    // --- one device, both seats ---------------------------------------------------------------

    @Test
    fun `on one device the same session drives and navigates`() {
        val session = Session.both(seeds)

        assertEquals(Session.Mode.BOTH, session.mode)
        assertTrue(session.drives)
        assertTrue(session.navigates)
        assertNull(session.role)
        assertFalse(session.online)
        assertTrue(session.peerConnected)
        assertTrue(session.canStart)
        assertEquals(Screen.LOBBY, session.screen)
        assertNull(session.run)
        assertNull(session.personality)
    }

    @Test
    fun `starting a stage on one device puts a live run on screen`() {
        val session = Session.both(seeds)
        session.selectStage(1)

        session.start()

        assertEquals(Screen.GAME, session.screen)
        assertSame(Stages.all[1], session.run!!.stage)
        assertEquals(Phase.COUNTDOWN, session.run!!.phase)
        assertTrue(session.run is StageRun)
        assertEquals(100L, (session.run as StageRun).seed)
    }

    @Test
    fun `a held session keeps its run still until the hold lifts`() {
        val session = Session.both(seeds)
        session.start()
        val run = session.run!!
        val countdown = run.countdown

        repeat(300) { session.update(1f / 60f, DriverInput(throttle = true), hold = true) }

        assertEquals(Phase.COUNTDOWN, run.phase)
        assertEquals(countdown, run.countdown, 0f)
        assertEquals(0f, run.elapsed, 0f)

        repeat(300) { session.update(1f / 60f, DriverInput(throttle = true)) }
        assertEquals(Phase.RUNNING, run.phase)
        assertTrue(run.elapsed > 0f)
    }

    @Test
    fun `the lobby's choices shape the run`() {
        val session = Session.both(seeds)
        session.selectStage(2)
        session.selectTime(TimeOfDay.NIGHT)
        session.selectWeather(Weather.SNOW)
        session.selectCar(1)

        session.start()

        val run = session.run as StageRun
        assertEquals(Conditions(TimeOfDay.NIGHT, Weather.SNOW), run.conditions)
        assertEquals(Conditions(TimeOfDay.NIGHT, Weather.SNOW), session.conditions)
        assertEquals("Stoat", run.car.name)
        assertSame(Stages.all[2], session.stage)
    }

    @Test
    fun `picking a stage resets the conditions to the ones it is usually run in`() {
        val session = Session.both(seeds)
        session.selectWeather(Weather.SNOW)
        session.selectCar(2)

        session.selectStage(2)

        assertEquals(Stages.all[2].conditions, session.conditions)
        assertEquals("the car is kept", 2, session.setup.car)
    }

    @Test
    fun `choices outside the lists are pulled back in`() {
        val session = Session.both(seeds)

        session.selectStage(99)
        assertEquals(Stages.all.lastIndex, session.stageIndex)
        session.selectStage(-4)
        assertEquals(0, session.stageIndex)
        session.selectCar(99)
        assertEquals(Garage.cars.lastIndex, session.setup.car)
    }

    @Test
    fun `the lobby cannot be changed once the stage is under way`() {
        val session = Session.both(seeds).apply { start() }

        session.selectStage(2)
        session.selectWeather(Weather.SNOW)
        session.selectCar(2)

        assertEquals(0, session.stageIndex)
        assertEquals(Weather.CLEAR, session.conditions.weather)
        assertEquals(0, session.setup.car)
    }

    @Test
    fun `the simulation advances in fixed ticks however long a frame takes`() {
        val smooth = Session.both { 5L }.apply { start() }
        val choppy = Session.both { 5L }.apply { start() }

        repeat(600) { smooth.update(1f / 120f, flatOut) }
        repeat(100) { choppy.update(1f / 20f, flatOut) }

        assertEquals(smooth.run!!.carS, choppy.run!!.carS, 0.5f)
        assertTrue(smooth.run!!.carS > 20f)
        assertEquals(600, (smooth.run as StageRun).tick)
    }

    @Test
    fun `a long stall does not fast-forward the stage`() {
        val session = Session.both(seeds).apply { start() }

        session.update(30f, flatOut)

        assertEquals(Phase.COUNTDOWN, session.run!!.phase)
        assertTrue((session.run as StageRun).tick <= 12)
    }

    @Test
    fun `navigator aids act on the run directly on one device`() {
        val session = Session.both(seeds).apply { start() }
        repeat(200) { session.update(frame, flatOut) }

        session.callout(Callout.CAUTION)
        session.flare()
        session.cabin(CabinAction.WIPERS)
        session.cabin(CabinAction.HORN)
        session.update(frame, flatOut)

        assertEquals(Callout.CAUTION, session.run!!.callout)
        assertTrue(session.run!!.flareLeft > 0f)
        assertTrue(session.run!!.wipers)
        assertTrue(session.run!!.hornLeft > 0f)
        assertEquals(
            listOf(EventType.CALLOUT, EventType.FLARE, EventType.CABIN, EventType.CABIN),
            session.events.map { it.type },
        )
    }

    @Test
    fun `each frame exposes only the events that happened in it`() {
        val session = Session.both(seeds).apply { start() }

        session.update(frame, idle)
        assertEquals(listOf(EventType.COUNT_TICK), session.events.map { it.type })

        session.update(frame, idle)
        assertTrue(session.events.isEmpty())
    }

    @Test
    fun `nobody reads the notes aloud when a person has the navigator's seat`() {
        val session = Session.both(seeds).apply { start() }
        val heard = ArrayList<GameEvent>()
        val bot = CrewBot(session.run as StageRun)

        repeat(60 * 30) {
            session.update(frame, bot.drive())
            heard += session.events
        }

        assertTrue(session.run!!.carS > 300f)
        assertTrue(heard.none { it.type == EventType.PACE || it.type == EventType.CALLOUT })
    }

    @Test
    fun `retry runs the same stage again with a fresh seed`() {
        val session = Session.both(seeds).apply { selectStage(2); start() }
        val first = session.run as StageRun
        repeat(300) { session.update(frame, flatOut) }

        session.retry()

        val second = session.run as StageRun
        assertSame(first.stage, second.stage)
        assertNotEquals(first.seed, second.seed)
        assertEquals(Phase.COUNTDOWN, second.phase)
        assertEquals(0, second.tick)
    }

    @Test
    fun `next stage moves on and wraps after the last`() {
        // In the order the stage cards show them: the Wild Card last, then round to the first.
        val session = Session.both(seeds).apply { selectStage(Stages.shown[Stages.shown.size - 2].index); start() }

        session.nextStage()
        assertEquals(3, session.run!!.stage.index)

        session.nextStage()
        assertEquals(0, session.run!!.stage.index)
        assertEquals(Stages.all[0].conditions, (session.run as StageRun).conditions)
    }

    @Test
    fun `retry and next mean nothing in the lobby`() {
        val session = Session.both(seeds)

        session.retry()
        session.nextStage()

        assertEquals(Screen.LOBBY, session.screen)
        assertEquals(0, session.stageIndex)
        assertNull(session.run)
    }

    @Test
    fun `back to lobby drops the run`() {
        val session = Session.both(seeds).apply { start() }

        session.backToLobby()

        assertEquals(Screen.LOBBY, session.screen)
        assertNull(session.run)
        session.update(frame, flatOut)
        assertTrue(session.events.isEmpty())
    }

    @Test
    fun `pausing on one device freezes the run`() {
        val session = Session.both(seeds).apply { start() }
        repeat(240) { session.update(frame, flatOut) }
        val s = session.run!!.carS

        session.setPaused(true)
        repeat(60) { session.update(frame, flatOut) }

        assertTrue(session.run!!.paused)
        assertEquals(s, session.run!!.carS, 0f)

        session.setPaused(false)
        repeat(60) { session.update(frame, flatOut) }
        assertTrue(session.run!!.carS > s)
    }

    // --- one device, AI in the other seat -----------------------------------------------------

    /** Drives a solo session with the bot and returns everything that was heard on the way. */
    private fun soloRun(personality: Personality, stage: Int, seconds: Float, seed: Long = 3): Pair<Session, List<Pair<GameEvent, Float>>> {
        val session = Session.solo(personality) { seed }
        session.selectStage(stage)
        session.start()
        val run = session.run as StageRun
        val bot = CrewBot(run)
        val heard = ArrayList<Pair<GameEvent, Float>>()
        var frames = (seconds / frame).toInt()
        while (frames-- > 0 && run.phase != Phase.ENDED) {
            session.update(frame, bot.drive())
            for (e in session.events) heard += e to run.speed
        }
        return session to heard
    }

    @Test
    fun `alone, the session drives and the chosen navigator sits alongside`() {
        val session = Session.solo(Personality.DEDE, seeds)

        assertEquals(Session.Mode.SOLO, session.mode)
        assertEquals(Role.DRIVER, session.role)
        assertTrue(session.drives)
        assertFalse(session.navigates)
        assertFalse(session.online)
        assertTrue(session.canStart)
        assertEquals(Personality.DEDE, session.personality)
    }

    @Test
    fun `the AI navigator reads every note before the car reaches it`() {
        val (session, heard) = soloRun(Personality.MARTA, stage = 0, seconds = 200f)
        val run = session.run as StageRun
        val paces = heard.filter { it.first.type == EventType.PACE }.map { it.first }

        assertEquals(Outcome.FINISHED, run.result?.outcome)
        val read = paces.map { it.arg }
        assertEquals("in order, each once", read.sorted().distinct(), read)
        assertTrue("every read is ahead of the car", paces.all { it.value > 0f })
        val kinds = read.map { run.track.notes[it].kind }.toSet()
        assertTrue("read $kinds", kinds.containsAll(run.track.notes.map { it.kind }.toSet()))
        assertTrue("${read.size} of ${run.track.notes.size} notes read", read.size >= run.track.notes.size - 4)
    }

    @Test
    fun `each AI navigator reads at the distance their character gives`() {
        val average = HashMap<Personality, Double>()
        for (p in Personality.entries) {
            val (session, heard) = soloRun(p, stage = 1, seconds = 200f)
            val run = session.run as StageRun
            assertEquals(Outcome.FINISHED, run.result?.outcome)
            val paces = heard.filter { it.first.type == EventType.PACE }
            assertTrue(paces.size > 15)
            for ((event, speed) in paces) {
                // Speed here is sampled once a frame, so allow a frame's change in it.
                val lead = max(p.minLead, speed * p.leadSeconds)
                assertTrue("${p.label} read from ${event.value} m with a lead of $lead m", event.value <= lead + 4f)
                if (run.impacts == 0) assertTrue("${p.label} read late: ${event.value} m with a lead of $lead m", event.value >= lead - 4f)
            }
            average[p] = paces.map { it.first.value.toDouble() }.average()
        }

        assertTrue("$average", average[Personality.DEDE]!! < average[Personality.MARTA]!! - 10)
        assertTrue("$average", average[Personality.MARTA]!! < average[Personality.UNIT7]!! - 10)
    }

    @Test
    fun `the AI navigator calls out corners and hazards`() {
        val (_, heard) = soloRun(Personality.UNIT7, stage = 2, seconds = 80f)
        val callouts = heard.filter { it.first.type == EventType.CALLOUT }.map { Callout.entries[it.first.arg] }.toSet()

        assertTrue("called $callouts", callouts.containsAll(listOf(Callout.LEFT, Callout.RIGHT, Callout.CAUTION)))
    }

    @Test
    fun `the AI navigator does the cabin chores`() {
        val (session, heard) = soloRun(Personality.UNIT7, stage = 2, seconds = 300f)
        val cabin = heard.filter { it.first.type == EventType.CABIN }.map { it.first.arg }
        val run = session.run as StageRun

        assertEquals(Outcome.FINISHED, run.result?.outcome)
        assertTrue("the fords splash the screen", Cabin.SPLASH in cabin)
        assertTrue("and the wipers deal with it", Cabin.WIPERS_ON in cabin)
        assertTrue("the deer gets the horn", Cabin.HORN in cabin)
        assertTrue("the screen ends up clear: ${run.blinded}", run.blinded < 0.35f)
        assertEquals(0, run.clutter)
        assertFalse(run.doorOpen || run.tabletDown)
    }

    @Test
    fun `a driver alone has no navigator's buttons`() {
        val session = Session.solo(Personality.MARTA, seeds).apply { start() }
        repeat(200) { session.update(frame, idle) }
        assertEquals(Phase.RUNNING, session.run!!.phase)

        session.flare()
        session.cabin(CabinAction.HORN)
        session.update(frame, idle)

        assertEquals(0f, session.run!!.flareLeft, 0f)
        assertEquals(0f, session.run!!.hornLeft, 0f)
    }

    @Test
    fun `a new run gets a navigator starting from the top of the notes`() {
        val session = Session.solo(Personality.UNIT7, seeds).apply { start() }
        val first = ArrayList<Int>()
        var bot = CrewBot(session.run as StageRun)
        repeat(60 * 25) { session.update(frame, bot.drive()); first += session.events.filter { it.type == EventType.PACE }.map { it.arg } }

        session.retry()
        bot = CrewBot(session.run as StageRun)
        val second = ArrayList<Int>()
        repeat(60 * 25) { session.update(frame, bot.drive()); second += session.events.filter { it.type == EventType.PACE }.map { it.arg } }

        assertTrue(first.size >= 3)
        assertEquals(first.take(3), second.take(3))
    }

    // --- two devices: meeting -----------------------------------------------------------------

    @Test
    fun `host and client find each other and learn each other's names`() {
        val crew = Crew(ready = false)

        assertTrue(crew.host.peerConnected)
        assertTrue(crew.client.peerConnected)
        assertTrue(crew.host.peerPresent && crew.client.peerPresent)
        assertEquals("Clive", crew.host.peerName)
        assertEquals("Hattie", crew.client.peerName)
        assertEquals("Hattie", crew.host.myName)
        assertTrue(crew.host.online && crew.client.online)
        assertNull(crew.host.lost)
        assertNull(crew.client.lost)
    }

    @Test
    fun `the first thing each side says is hello with its version`() {
        val (a, b) = LocalLink.pair()
        Session.host(a, "Hattie", seeds)
        Session.client(b, "Cl|ive\n")

        assertEquals(Message.Hello(Codec.PROTOCOL_VERSION, "Hattie"), b.poll())
        assertEquals(Message.Hello(Codec.PROTOCOL_VERSION, "Clive"), a.poll())
    }

    @Test
    fun `the host drives by default and the client navigates`() {
        val crew = Crew()

        assertEquals(Role.DRIVER, crew.host.role)
        assertEquals(Role.NAVIGATOR, crew.client.role)
        assertTrue(crew.host.drives && !crew.host.navigates)
        assertTrue(crew.client.navigates && !crew.client.drives)
        assertTrue(crew.host.inCharge)
        assertFalse(crew.client.inCharge)
    }

    @Test
    fun `a host waits for its peer before it can start`() {
        val (hostEnd, _) = LocalLink.pair()
        val host = Session.host(hostEnd, "Host", seeds)

        host.update(frame, idle)
        assertFalse(host.canStart)
        host.start()

        assertFalse(host.peerConnected)
        assertEquals(Screen.LOBBY, host.screen)
        assertNull(host.run)
    }

    @Test
    fun `nothing is given up on while waiting for someone to join`() {
        val (hostEnd, _) = LocalLink.pair()
        val host = Session.host(hostEnd, "Host", seeds)

        repeat((Session.SILENCE_LIMIT * 3 / frame).toInt()) { host.update(frame, idle) }

        assertNull(host.lost)
    }

    // --- two devices: the lobby ---------------------------------------------------------------

    @Test
    fun `the client's lobby follows every choice the host makes`() {
        val crew = Crew()

        crew.host.selectStage(2)
        crew.host.selectTime(TimeOfDay.NIGHT)
        crew.host.selectWeather(Weather.RAIN)
        crew.host.selectCar(2)
        crew.host.swapRoles()
        crew.pump(0.1f)

        assertEquals(2, crew.client.stageIndex)
        assertSame(Stages.all[2], crew.client.stage)
        assertEquals(Conditions(TimeOfDay.NIGHT, Weather.RAIN), crew.client.conditions)
        assertEquals(2, crew.client.setup.car)
        assertEquals(crew.host.setup, crew.client.setup)
        assertEquals(Role.NAVIGATOR, crew.host.role)
        assertEquals(Role.NAVIGATOR, crew.client.hostRole)
        assertEquals(Role.DRIVER, crew.client.role)
        assertTrue(crew.client.drives && !crew.client.navigates)
    }

    @Test
    fun `a client that joins late is told what has already been chosen`() {
        val (a, b) = LocalLink.pair()
        val host = Session.host(a, "Host", seeds)
        host.selectStage(1)
        host.selectCar(1)
        host.swapRoles()

        val client = Session.client(b, "Late")
        repeat(6) { host.update(frame, idle); client.update(frame, idle) }

        assertEquals(1, client.stageIndex)
        assertEquals(1, client.setup.car)
        assertEquals(Role.DRIVER, client.role)
    }

    @Test
    fun `only the host changes the lobby`() {
        val crew = Crew()

        crew.client.selectStage(2)
        crew.client.selectWeather(Weather.SNOW)
        crew.client.selectTime(TimeOfDay.NIGHT)
        crew.client.selectCar(2)
        crew.client.swapRoles()
        crew.client.start()
        crew.pump(0.1f)

        for (s in listOf(crew.host, crew.client)) {
            assertEquals(0, s.stageIndex)
            assertEquals(Stages.all[0].conditions, s.conditions)
            assertEquals(0, s.setup.car)
            assertEquals(Role.DRIVER, s.hostRole)
            assertEquals(Screen.LOBBY, s.screen)
        }
    }

    @Test
    fun `the host cannot start until the client says ready`() {
        val crew = Crew(ready = false)
        assertFalse(crew.host.canStart)
        assertFalse(crew.host.peerReady)

        crew.host.start()
        crew.pump(0.1f)
        assertEquals(Screen.LOBBY, crew.host.screen)
        assertEquals(Screen.LOBBY, crew.client.screen)

        crew.client.setReady(true)
        assertTrue(crew.client.myReady)
        crew.pump(0.1f)
        assertTrue(crew.host.peerReady)
        assertTrue(crew.host.canStart)

        crew.client.setReady(false)
        crew.pump(0.1f)
        assertFalse(crew.host.canStart)
    }

    @Test
    fun `the client never has a start button`() {
        val crew = Crew()
        crew.host.setReady(true)
        crew.pump(0.1f)

        assertTrue("it can see that the host is ready", crew.client.peerReady)
        assertFalse(crew.client.canStart)
    }

    @Test
    fun `a setup from the wire with choices out of range is pulled back in`() {
        val crew = Crew()

        crew.hostLink.inject(Message.Lobby(Setup(stage = 99, hostRole = Role.DRIVER, car = -3), hostReady = false))
        crew.pump(0.1f)
        assertEquals(Stages.all.lastIndex, crew.client.stageIndex)
        assertEquals(0, crew.client.setup.car)

        crew.hostLink.inject(Message.Start(Setup(stage = -5, car = 99), seed = 9L))
        crew.pump(0.1f)
        assertEquals(0, crew.client.run!!.stage.index)
        assertEquals(Garage.cars.last(), crew.client.run!!.car)
    }

    @Test
    fun `lobby and start messages from a client are not obeyed`() {
        val crew = Crew()

        crew.clientLink.inject(Message.Lobby(Setup(stage = 2), hostReady = true))
        crew.clientLink.inject(Message.Start(Setup(stage = 2), seed = 1L))
        crew.pump(0.1f)

        assertEquals(0, crew.host.stageIndex)
        assertEquals(Screen.LOBBY, crew.host.screen)
    }

    // --- two devices: the run -----------------------------------------------------------------

    @Test
    fun `starting puts both devices on the same road in the same conditions`() {
        val crew = Crew()
        crew.host.selectStage(3)
        crew.host.selectWeather(Weather.FOG)
        crew.host.selectCar(1)

        crew.host.start()
        crew.pump(0.1f)

        val a = crew.host.run!!
        val b = crew.client.run!!
        assertEquals(Screen.GAME, crew.host.screen)
        assertEquals(Screen.GAME, crew.client.screen)
        assertSame(a.stage, b.stage)
        assertEquals(a.track.hazards, b.track.hazards)
        assertEquals(a.track.forks, b.track.forks)
        assertEquals(a.track.notes, b.track.notes)
        assertEquals(a.track.animals, b.track.animals)
        assertEquals(a.track.centerX(a.track.finishS), b.track.centerX(b.track.finishS), 0f)
        assertEquals(Weather.FOG, b.weather)
        assertEquals(a.time, b.time)
        assertEquals(a.sight, b.sight, 0f)
        assertEquals("Stoat", b.car.name)
        assertEquals("ready is spent by the start", false, crew.host.peerReady || crew.client.myReady)
    }

    @Test
    fun `there is only ever one simulated car and it is on the driver's device`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.host.start()
            crew.pump(0.1f)

            assertTrue("$hostRole: driver simulates", crew.driver.run is StageRun)
            assertTrue("$hostRole: navigator watches", crew.navigator.run is RemoteRun)
            assertEquals(hostRole == Role.DRIVER, crew.host.run is StageRun)
        }
    }

    @Test
    fun `the navigator's screen follows the car whichever device is driving`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.host.start()

            crew.pump(9f, flatOut)

            val real = crew.driver.run!!
            val seen = crew.navigator.run!!
            assertEquals(Phase.RUNNING, seen.phase)
            assertTrue("$hostRole: real car at ${real.carS}", real.carS > 60f)
            val behind = real.carS - seen.carS
            assertTrue("$hostRole: navigator shows the car $behind m back at ${real.speed} m/s", behind > 0f && behind < real.speed * 0.3f)
            assertEquals(real.speed, seen.speed, 2.5f)
            assertEquals(real.timeLeft, seen.timeLeft, 0.1f)
            assertEquals(real.elapsed, seen.elapsed, 0.1f)
            assertEquals(0, crew.shown.rejected)
        }
    }

    @Test
    fun `the navigator's view moves steadily between snapshots`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(7f, flatOut)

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
    fun `online, the countdown also waits for the navigating phone to build its world`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.host.start()
            // The driving phone's world is up; the navigating phone is still building.
            repeat((4f / frame).toInt()) {
                crew.driver.update(frame, idle)
                crew.navigator.update(frame, idle, hold = true)
            }
            val run = crew.driver.run!!
            assertEquals("$hostRole", Phase.COUNTDOWN, run.phase)
            assertEquals("$hostRole", StageRun.COUNTDOWN_SECONDS, run.countdown, 0f)
            assertTrue("$hostRole", crew.driver.waitingForPeerWorld)
            assertFalse("$hostRole", crew.navigator.waitingForPeerWorld)

            // Its world comes up: it says so once, and the countdown runs.
            crew.pump(4f)
            assertEquals("$hostRole", Phase.RUNNING, run.phase)
            assertFalse("$hostRole", crew.driver.waitingForPeerWorld)
            assertFalse("$hostRole", crew.driver.peerWorldLate)
            val navigatorLink = if (crew.host.drives) crew.clientLink else crew.hostLink
            assertEquals("$hostRole", 1, navigatorLink.sent.count { it is Message.WorldReady })

            // A retry is a new road: the wait starts over.
            crew.host.retry()
            repeat((2f / frame).toInt()) {
                crew.driver.update(frame, idle)
                crew.navigator.update(frame, idle, hold = true)
            }
            assertEquals("$hostRole", Phase.COUNTDOWN, crew.driver.run!!.phase)
            assertTrue("$hostRole", crew.driver.waitingForPeerWorld)
        }
    }

    @Test
    fun `while the driving phone is still building, it is not the other phone being waited for`() {
        val crew = Crew()
        crew.host.start()
        repeat((Session.PEER_WORLD_LIMIT * 1.5f / frame).toInt()) {
            crew.driver.update(frame, idle, hold = true)
            crew.navigator.update(frame, idle, hold = true)
        }
        assertFalse(crew.driver.waitingForPeerWorld)
        assertFalse("the time spent on its own world was put down to the other phone", crew.driver.peerWorldLate)
        assertEquals(Phase.COUNTDOWN, crew.driver.run!!.phase)
    }

    @Test
    fun `a navigating phone that never gets its world up is waited for a minute, then the stage goes without it`() {
        val crew = Crew()
        crew.host.start()
        repeat(((Session.PEER_WORLD_LIMIT - 1f) / frame).toInt()) {
            crew.driver.update(frame, idle)
            crew.navigator.update(frame, idle, hold = true)
        }
        assertEquals(Phase.COUNTDOWN, crew.driver.run!!.phase)
        assertTrue(crew.driver.waitingForPeerWorld)
        assertFalse(crew.driver.peerWorldLate)
        assertNull("the wait must not cost the room", crew.driver.lost)

        repeat((5f / frame).toInt()) {
            crew.driver.update(frame, idle)
            crew.navigator.update(frame, idle, hold = true)
        }
        assertTrue(crew.driver.peerWorldLate)
        assertFalse(crew.driver.waitingForPeerWorld)
        assertEquals(Phase.RUNNING, crew.driver.run!!.phase)
        assertEquals(Phase.RUNNING, crew.navigator.run!!.phase)
    }

    @Test
    fun `alone or with both seats on one device nothing waits for another phone`() {
        for (session in listOf(Session.both(seeds), Session.solo(Personality.MARTA, seeds))) {
            session.start()
            repeat((4f / frame).toInt()) { session.update(frame, idle) }
            assertEquals(Phase.RUNNING, session.run!!.phase)
            assertFalse(session.waitingForPeerWorld)
        }
    }

    @Test
    fun `both devices hear the countdown and the start`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.host.start()

            crew.pumpUntil { crew.driver.run?.phase == Phase.RUNNING }
            crew.pump(0.2f)

            for (events in listOf(crew.hostEvents, crew.clientEvents)) {
                assertEquals("$hostRole", listOf(3, 2, 1), events.filter { it.type == EventType.COUNT_TICK }.map { it.arg })
                assertEquals(1, events.count { it.type == EventType.GO })
            }
        }
    }

    @Test
    fun `a callout from the navigator shows on both screens in either seating`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()

            crew.navigator.callout(Callout.BRAKE)
            crew.pump(0.2f)

            assertEquals("$hostRole", Callout.BRAKE, crew.driver.run!!.callout)
            assertEquals("$hostRole", Callout.BRAKE, crew.navigator.run!!.callout)
            for (events in listOf(crew.hostEvents, crew.clientEvents)) {
                assertEquals(listOf(Callout.BRAKE.ordinal), events.filter { it.type == EventType.CALLOUT }.map { it.arg })
            }
        }
    }

    @Test
    fun `a flare from the navigator lights the driver's view in either seating`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()

            crew.navigator.flare()
            crew.pump(0.2f)

            assertTrue("$hostRole", crew.driver.run!!.flareLeft > 3f)
            assertTrue("$hostRole", crew.navigator.run!!.flareLeft > 3f)
            assertTrue(crew.navigator.run!!.flareCooldown > 10f)
            assertEquals(1, crew.hostEvents.count { it.type == EventType.FLARE })
            assertEquals(1, crew.clientEvents.count { it.type == EventType.FLARE })
        }
    }

    @Test
    fun `the navigator works the cabin from their own device in either seating`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()

            crew.navigator.cabin(CabinAction.WIPERS)
            crew.navigator.cabin(CabinAction.HORN)
            crew.pump(0.2f)

            assertTrue("$hostRole", crew.driver.run!!.wipers)
            assertTrue("$hostRole", crew.navigator.run!!.wipers)
            assertTrue(crew.driver.run!!.hornLeft > 0f)
            val codes = crew.clientEvents.filter { it.type == EventType.CABIN }.map { it.arg }
            assertEquals(listOf(Cabin.WIPERS_ON, Cabin.HORN), codes)
            assertEquals(codes, crew.hostEvents.filter { it.type == EventType.CABIN }.map { it.arg })
        }
    }

    @Test
    fun `the driver cannot use the navigator's aids`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()

            crew.driver.callout(Callout.LEFT)
            crew.driver.flare()
            crew.driver.cabin(CabinAction.WIPERS)
            crew.pump(0.2f)

            assertNull(crew.driver.run!!.callout)
            assertEquals(0f, crew.driver.run!!.flareLeft, 0f)
            assertFalse(crew.driver.run!!.wipers)
        }
    }

    @Test
    fun `navigator messages arriving from the driver's seat are ignored`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            val driverLink = if (crew.host.drives) crew.hostLink else crew.clientLink

            // A modified app in the driver's seat tries to press the navigator's buttons.
            driverLink.inject(Message.Call(Callout.RIGHT))
            driverLink.inject(Message.Flare)
            driverLink.inject(Message.CabinDo(CabinAction.WIPERS))
            crew.pump(0.3f)

            assertNull("$hostRole", crew.driver.run!!.callout)
            assertNull("$hostRole", crew.navigator.run!!.callout)
            assertEquals(0f, crew.driver.run!!.flareLeft, 0f)
            assertFalse(crew.driver.run!!.wipers)
            assertTrue(crew.hostEvents.none { it.type == EventType.CALLOUT || it.type == EventType.FLARE || it.type == EventType.CABIN })
            assertNull(crew.host.lost)
            assertNull(crew.client.lost)
        }
    }

    @Test
    fun `the navigator's device cannot be fed a fake car by the navigator's own messages`() {
        val crew = Crew()
        crew.go()
        crew.pump(2f, flatOut)
        val real = crew.real
        val before = real.snapshot()

        // The navigating client sends the kind of thing only a driving device should.
        crew.clientLink.inject(Message.Snap(before.copy(tick = before.tick + 5000, damage = 99f)))
        crew.clientLink.inject(Message.Result(RunResult(Outcome.WRECKED, 1f, 0f, 9, 100f, Medal.NONE, emptyList(), 0.1f)))
        crew.clientLink.inject(Message.Event(GameEvent(EventType.STAGE_END, arg = Outcome.WRECKED.ordinal)))
        crew.pump(0.3f, flatOut)

        assertEquals(0f, real.damage, 0f)
        assertNull(real.result)
        assertEquals(Phase.RUNNING, real.phase)
        assertTrue(crew.hostEvents.none { it.type == EventType.STAGE_END })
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
        crew.pump(0.3f)
        assertEquals(crew.driver.run!!.damage, crew.navigator.run!!.damage, 0.01f)
        assertEquals(crew.driver.run!!.impacts, crew.navigator.run!!.impacts)
    }

    @Test
    fun `both devices end the stage with the same result in either seating`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.host.start()
            crew.pump(0.1f)

            crew.driveUntil { crew.host.run?.result != null && crew.client.run?.result != null }

            val result = crew.driver.run!!.result!!
            assertEquals("$hostRole", Outcome.FINISHED, result.outcome)
            assertEquals(result, crew.navigator.run!!.result)
            crew.pump(0.3f)
            assertEquals(Phase.ENDED, crew.navigator.run!!.phase)
            assertEquals(result.splits.size, crew.navigator.run!!.checkpointsPassed)
            for (events in listOf(crew.hostEvents, crew.clientEvents)) {
                assertEquals(1, events.count { it.type == EventType.STAGE_END })
                assertEquals(result.splits.size, events.count { it.type == EventType.CHECKPOINT })
            }
        }
    }

    @Test
    fun `nobody reads notes aloud in a two-player game`() {
        val crew = Crew()
        crew.go()

        crew.driveUntil(limit = 30f) { crew.real.carS > 400f }

        assertTrue(crew.hostEvents.none { it.type == EventType.PACE })
        assertNull(crew.host.personality)
    }

    // --- two devices: pause, retry, next, lobby -----------------------------------------------

    @Test
    fun `either device can pause and resume the stage`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            crew.pump(3f, flatOut)

            crew.navigator.setPaused(true)
            crew.pump(0.3f, flatOut)
            assertTrue("$hostRole: the driver's run stops", crew.driver.run!!.paused)
            val s = crew.driver.run!!.carS
            crew.pump(1f, flatOut)
            assertEquals(s, crew.driver.run!!.carS, 0f)

            crew.driver.setPaused(false)
            crew.pump(0.3f, flatOut)
            assertFalse(crew.driver.run!!.paused)
            assertFalse(crew.navigator.run!!.paused)
            assertTrue(crew.driver.run!!.carS > s)

            crew.driver.setPaused(true)
            crew.pump(0.3f, flatOut)
            crew.navigator.setPaused(false)
            crew.pump(0.3f, flatOut)
            assertFalse("$hostRole: the navigator can resume too", crew.driver.run!!.paused)
        }
    }

    @Test
    fun `a pause shows on the navigator's screen whichever frame it lands on`() {
        // Snapshots go out every third frame; the pause must be seen whether or not one has
        // just gone when it is pressed.
        for (hostRole in Role.entries) for (extra in 0..5) {
            val crew = Crew(hostRole)
            crew.go()
            repeat(120 + extra) { crew.frameOnce(flatOut) }

            crew.driver.setPaused(true)
            crew.pump(0.5f, flatOut)

            assertTrue("$hostRole, pressed on frame ${120 + extra}", crew.navigator.run!!.paused)
        }
    }

    @Test
    fun `while paused the navigator's clock and car stand still with the driver's`() {
        for (extra in 0..5) {
            val crew = Crew()
            crew.go()
            repeat(240 + extra) { crew.frameOnce(flatOut) }

            crew.navigator.setPaused(true)
            crew.pump(3f, flatOut)

            val real = crew.driver.run!!
            val seen = crew.navigator.run!!
            assertTrue("frame $extra", real.paused && seen.paused)
            assertEquals("frame $extra: clock", real.timeLeft, seen.timeLeft, 0.12f)
            assertEquals("frame $extra: stage time", real.elapsed, seen.elapsed, 0.12f)
            assertEquals("frame $extra: the shown car waits where the real one stopped", real.carS, seen.carS, 0.5f)
        }
    }

    @Test
    fun `the client asking for a retry restarts both devices`() {
        val crew = Crew()
        crew.go()
        crew.pump(3f, flatOut)
        val before = crew.host.run

        crew.client.retry()
        crew.pump(0.2f)

        assertTrue(crew.host.run !== before)
        assertEquals(Phase.COUNTDOWN, crew.host.run!!.phase)
        assertEquals(Phase.COUNTDOWN, crew.client.run!!.phase)
        assertEquals(crew.host.run!!.track.notes, crew.client.run!!.track.notes)
        assertEquals(0, crew.host.run!!.stage.index)
        assertEquals(crew.client.run!!.track.startS, crew.client.run!!.carS, 0.01f)
    }

    @Test
    fun `the host's own retry restarts both devices on a new seed`() {
        val crew = Crew()
        crew.go()
        val first = crew.real.seed

        crew.host.retry()
        crew.pump(0.2f)

        assertNotEquals(first, crew.real.seed)
        assertTrue(crew.client.run is RemoteRun)
        assertEquals(crew.host.run!!.track.hazards, crew.client.run!!.track.hazards)
        assertEquals(Phase.COUNTDOWN, crew.client.run!!.phase)
    }

    @Test
    fun `the client asking for the next stage moves both on`() {
        val crew = Crew()
        crew.go()

        crew.client.nextStage()
        crew.pump(0.2f)

        val next = Stages.after(0).index
        assertEquals(next, crew.host.run!!.stage.index)
        assertEquals(next, crew.client.run!!.stage.index)
        assertEquals(next, crew.client.stageIndex)
        assertEquals(Stages.all[next].conditions, crew.client.conditions)
        assertEquals(crew.host.run!!.track.notes, crew.client.run!!.track.notes)
    }

    @Test
    fun `going back to the lobby takes both devices there from either side`() {
        for (asker in listOf("host", "client")) {
            val crew = Crew()
            crew.go()

            (if (asker == "host") crew.host else crew.client).backToLobby()
            crew.pump(0.2f)

            assertEquals(asker, Screen.LOBBY, crew.host.screen)
            assertEquals(asker, Screen.LOBBY, crew.client.screen)
            assertNull(crew.client.run)
            assertNull(crew.host.run)
            assertFalse("the client has to say ready again", crew.host.canStart)

            crew.client.setReady(true)
            crew.pump(0.1f)
            crew.host.start()
            crew.pump(0.1f)
            assertEquals(Screen.GAME, crew.client.screen)
        }
    }

    @Test
    fun `stage-flow requests from the host's side of the wire are not obeyed by the client`() {
        val crew = Crew()
        crew.go()
        val run = crew.client.run

        crew.hostLink.inject(Message.Request(Message.Ask.RETRY))
        crew.hostLink.inject(Message.Request(Message.Ask.NEXT))
        crew.hostLink.inject(Message.Request(Message.Ask.LOBBY))
        crew.pump(0.2f)

        assertSame(run, crew.client.run)
        assertEquals(Screen.GAME, crew.client.screen)
    }

    @Test
    fun `the roles can be swapped between stages`() {
        val crew = Crew()
        crew.go()
        crew.host.backToLobby()
        crew.pump(0.1f)

        crew.host.swapRoles()
        crew.client.setReady(true)
        crew.pump(0.1f)
        crew.host.start()
        crew.pump(6f, flatOut)

        assertTrue(crew.client.run is StageRun)
        assertTrue(crew.host.run is RemoteRun)
        assertTrue(crew.host.run!!.carS > 30f)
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
        crew.clientLink.inject(Message.Snap(stale))
        crew.clientLink.inject(Message.Event(GameEvent(EventType.IMPACT, 1f, arg = 0)))
        crew.clientLink.inject(
            Message.Result(RunResult(Outcome.WRECKED, 1f, 0f, 9, 100f, Medal.NONE, emptyList(), 0.5f)),
        )
        crew.pump(0.3f, flatOut)

        val seen = crew.host.run!!
        assertEquals(Phase.COUNTDOWN, seen.phase)
        assertEquals(seen.track.startS, seen.carS, 0.01f)
        assertNull(seen.result)
        assertFalse(seen.isHazardHit(0))
        assertEquals(crew.host.stage.startTime, seen.timeLeft, 0f)

        crew.pump(8f, flatOut)
        assertTrue(abs(crew.client.run!!.carS - crew.host.run!!.carS) < crew.client.run!!.speed * 0.3f)
        assertTrue(crew.host.run!!.carS > 30f)
    }

    // --- things going wrong for good ----------------------------------------------------------

    @Test
    fun `a dropped link is reported on both devices`() {
        val crew = Crew()

        crew.hostLink.close()
        crew.pump(0.1f)

        assertEquals(Session.Lost.LINK_DROPPED, crew.host.lost)
        assertEquals(Session.Lost.LINK_DROPPED, crew.client.lost)
        assertFalse(crew.host.peerConnected)
        assertFalse(crew.host.canStart)
    }

    @Test
    fun `a peer that goes silent is treated as gone`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd, "Host", seeds)
        clientEnd.send(Message.Hello(Codec.PROTOCOL_VERSION, "Quiet"))
        host.update(frame, idle)
        assertTrue(host.peerConnected)

        repeat(((Session.SILENCE_LIMIT - 0.5f) / frame).toInt()) { host.update(frame, idle) }
        assertNull("not before the limit", host.lost)
        repeat((1f / frame).toInt()) { host.update(frame, idle) }

        assertEquals(Session.Lost.NO_ANSWER, host.lost)
        assertFalse(hostEnd.isOpen)
    }

    @Test
    fun `any word from the peer counts as a sign of life`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd, "Host", seeds)
        clientEnd.send(Message.Hello(Codec.PROTOCOL_VERSION, "Slow"))

        repeat(4) {
            repeat(((Session.SILENCE_LIMIT - 1f) / frame).toInt()) { host.update(frame, idle) }
            clientEnd.send(Message.Ping)
        }
        host.update(frame, idle)

        assertNull(host.lost)
    }

    @Test
    fun `a healthy link stays up through a long lobby wait and a long pause`() {
        val crew = Crew()
        crew.pump(Session.SILENCE_LIMIT * 3)
        assertNull(crew.host.lost)
        assertNull(crew.client.lost)

        crew.go()
        crew.driver.setPaused(true)
        crew.pump(Session.SILENCE_LIMIT * 3)

        assertNull(crew.host.lost)
        assertNull(crew.client.lost)
    }

    @Test
    fun `each side keeps saying something so the other knows it is there`() {
        val crew = Crew()
        crew.hostLink.sent.clear()
        crew.clientLink.sent.clear()

        crew.pump(5f)

        assertTrue("host pings: ${crew.hostLink.sent.size}", crew.hostLink.sent.count { it is Message.Ping } in 3..6)
        assertTrue("client pings: ${crew.clientLink.sent.size}", crew.clientLink.sent.count { it is Message.Ping } in 3..6)
    }

    @Test
    fun `a peer on another version is refused`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd, "Host", seeds)

        clientEnd.send(Message.Hello(Codec.PROTOCOL_VERSION + 1, "Newer"))
        host.update(frame, idle)

        assertEquals(Session.Lost.WRONG_VERSION, host.lost)
        assertFalse(host.peerConnected)
        assertFalse(host.canStart)
        assertFalse(hostEnd.isOpen)
    }

    @Test
    fun `a client refuses a host on another version too`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val client = Session.client(clientEnd, "Guest")

        hostEnd.send(Message.Hello(Codec.PROTOCOL_VERSION - 1, "Older"))
        client.update(frame, idle)

        assertEquals(Session.Lost.WRONG_VERSION, client.lost)
    }

    @Test
    fun `leaving says goodbye so the other side knows at once`() {
        for (leaver in listOf("host", "client")) {
            val crew = Crew()
            val (goes, stays) = if (leaver == "host") crew.host to crew.client else crew.client to crew.host

            goes.close()
            stays.update(frame, idle)

            assertEquals(leaver, Session.Lost.PEER_LEFT, stays.lost)
        }
    }

    @Test
    fun `once the link is lost nothing more is sent or heard`() {
        val crew = Crew()
        crew.go()
        crew.client.close()
        crew.pump(0.1f)
        assertEquals(Session.Lost.PEER_LEFT, crew.host.lost)
        crew.hostLink.sent.clear()

        crew.pump(3f, flatOut)
        crew.clientLink.inject(Message.Request(Message.Ask.LOBBY))
        crew.host.update(frame, idle)

        assertTrue(crew.hostLink.sent.isEmpty())
        assertEquals(Session.Lost.PEER_LEFT, crew.host.lost)
        assertEquals("the run is left for the UI to close", Screen.GAME, crew.host.screen)
    }

    // --- the other device dropping off and coming back ------------------------------------------

    @Test
    fun `when the navigator drops off mid-stage the run pauses and waits`() {
        val crew = Crew()
        crew.go()
        crew.pump(3f, flatOut)

        crew.cut()
        crew.pump(0.1f, flatOut)

        assertFalse(crew.host.peerPresent)
        assertTrue(crew.host.peerConnected)
        assertTrue(crew.real.paused)
        val s = crew.real.carS
        val clock = crew.real.timeLeft
        crew.pump(Session.SILENCE_LIMIT * 2, flatOut)
        assertEquals(s, crew.real.carS, 0f)
        assertEquals(clock, crew.real.timeLeft, 0f)
        assertNull("an absent peer is waited for, not given up on", crew.host.lost)
        assertNull(crew.client.lost)
    }

    @Test
    fun `when the driver drops off the driver's own device pauses too`() {
        val crew = Crew(hostRole = Role.NAVIGATOR)
        crew.go()
        crew.pump(3f, flatOut)

        crew.cut()
        crew.pump(0.5f, flatOut)

        assertTrue(crew.client.drives)
        assertTrue(crew.real.paused)
        assertFalse(crew.client.peerPresent)
    }

    @Test
    fun `the run cannot be resumed until the other player is back`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            crew.pump(3f, flatOut)
            crew.cut()
            crew.pump(0.5f, flatOut)
            val s = crew.real.carS

            crew.driver.setPaused(false)
            crew.navigator.setPaused(false)
            crew.pump(1f, flatOut)

            assertTrue("$hostRole", crew.real.paused)
            assertEquals(s, crew.real.carS, 0f)

            crew.restore()
            crew.pump(0.5f, flatOut)
            assertTrue(crew.host.peerPresent && crew.client.peerPresent)
            crew.driver.setPaused(false)
            crew.pump(1f, flatOut)

            assertFalse("$hostRole: resumed once they are back", crew.real.paused)
            assertTrue(crew.real.carS > s)
            assertFalse(crew.navigator.run!!.paused)
        }
    }

    @Test
    fun `the navigator can be the one to resume after coming back`() {
        val crew = Crew()
        crew.go()
        crew.pump(3f, flatOut)
        crew.cut()
        crew.pump(2f, flatOut)
        crew.restore()
        crew.pump(0.5f, flatOut)
        val s = crew.real.carS

        crew.navigator.setPaused(false)
        crew.pump(1f, flatOut)

        assertFalse(crew.real.paused)
        assertTrue(crew.real.carS > s)
    }

    @Test
    fun `the navigator who comes back sees the run waiting, where it really is`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            crew.pump(4f, flatOut)
            crew.cut()
            crew.pump(3f, flatOut)

            crew.restore()
            crew.pump(1f, flatOut)

            val real = crew.real
            val seen = crew.navigator.run!!
            assertTrue(real.paused)
            assertTrue("$hostRole: the navigator is shown the pause", seen.paused)
            assertSame("the same run stands", crew.navigator.run, seen)
            assertEquals("$hostRole", real.carS, seen.carS, 0.5f)
            assertEquals(real.timeLeft, seen.timeLeft, 0.12f)
            assertEquals(real.elapsed, seen.elapsed, 0.12f)
        }
    }

    @Test
    fun `a run paused by hand stays paused through a dropout`() {
        val crew = Crew()
        crew.go()
        crew.pump(2f, flatOut)
        crew.driver.setPaused(true)
        crew.pump(0.2f)

        crew.cut()
        crew.pump(1f)
        crew.restore()
        crew.pump(1f, flatOut)

        assertTrue(crew.real.paused)
    }

    @Test
    fun `a stage that is already over is not paused by a dropout`() {
        val crew = Crew()
        crew.host.start()
        crew.pump(0.1f)
        crew.driveUntil { crew.real.result != null }

        crew.cut()
        crew.pump(0.5f)

        assertFalse(crew.real.paused)
    }

    @Test
    fun `no new stage can be started while the other player is away`() {
        val crew = Crew()
        crew.go()
        val run = crew.host.run
        crew.cut()
        crew.pump(0.2f)

        crew.host.retry()
        crew.host.nextStage()
        assertSame(run, crew.host.run)
        assertEquals(0, crew.host.stageIndex)

        crew.host.backToLobby()
        assertFalse(crew.host.canStart)
        crew.host.start()
        assertEquals(Screen.LOBBY, crew.host.screen)
    }

    @Test
    fun `ready survives a dropout in the lobby`() {
        val crew = Crew()
        assertTrue(crew.host.canStart)

        crew.cut()
        crew.pump(0.5f)
        assertFalse(crew.host.canStart)
        assertFalse(crew.host.peerPresent)

        crew.restore()
        crew.pump(0.5f)
        assertTrue(crew.host.peerReady)
        assertTrue(crew.host.canStart)
        assertTrue(crew.client.myReady)
    }

    @Test
    fun `lobby changes made while the client was away reach it when it returns`() {
        val crew = Crew()
        crew.cut()
        crew.pump(0.2f)

        crew.host.selectStage(2)
        crew.host.selectCar(1)
        crew.host.swapRoles()
        crew.pump(1f)
        assertEquals(0, crew.client.stageIndex)

        crew.restore()
        crew.pump(0.5f)

        assertEquals(crew.host.setup, crew.client.setup)
        assertEquals(Role.DRIVER, crew.client.role)
    }

    @Test
    fun `a client that missed the start is brought into the run when it comes back`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            // The link is already failing as the host presses Start, but nobody knows yet.
            crew.hostLink.lossy = true
            crew.host.start()
            crew.pump(0.5f, flatOut)
            assertEquals(Screen.GAME, crew.host.screen)
            assertEquals("$hostRole: the client never heard", Screen.LOBBY, crew.client.screen)
            crew.cut()
            crew.pump(1f, flatOut)

            crew.restore()
            crew.pump(0.5f, flatOut)

            assertEquals("$hostRole", Screen.GAME, crew.client.screen)
            assertEquals(crew.host.run!!.track.notes, crew.client.run!!.track.notes)
            assertEquals(crew.host.run!!.track.hazards, crew.client.run!!.track.hazards)
            assertTrue(crew.driver.run is StageRun && crew.navigator.run is RemoteRun)

            if (crew.real.paused) crew.driver.setPaused(false)
            crew.pump(9f, flatOut)
            assertTrue("$hostRole: the car is under way at ${crew.real.carS}", crew.real.carS > 30f)
            val behind = crew.real.carS - crew.navigator.run!!.carS
            assertTrue("$hostRole: navigator shows it $behind m back", behind > 0f && behind < crew.real.speed * 0.3f)
        }
    }

    @Test
    fun `a client that missed a restart joins the new run when it comes back`() {
        val crew = Crew()
        crew.go()
        crew.pump(3f, flatOut)
        val old = crew.client.run

        crew.hostLink.lossy = true
        crew.host.nextStage()
        crew.pump(0.2f)
        crew.cut()
        crew.pump(0.5f)
        crew.restore()
        crew.pump(0.5f)

        assertTrue(crew.client.run !== old)
        assertEquals(Stages.after(0).index, crew.client.run!!.stage.index)
        assertEquals(crew.host.run!!.track.notes, crew.client.run!!.track.notes)
    }

    @Test
    fun `a driving client that missed a restart starts the new run cleanly when it comes back`() {
        val crew = Crew(hostRole = Role.NAVIGATOR)
        crew.go()
        crew.pump(5f, flatOut)
        val old = crew.client.run

        crew.hostLink.lossy = true
        crew.host.retry()
        crew.pump(0.2f, flatOut)
        crew.cut()
        crew.pump(0.5f, flatOut)
        crew.restore()
        crew.pump(0.5f, flatOut)

        assertTrue(crew.client.run !== old)
        assertEquals("nothing of the old run shows on the host", Phase.COUNTDOWN, crew.host.run!!.phase)
        assertEquals(crew.host.run!!.track.startS, crew.host.run!!.carS, 0.01f)
        assertEquals(crew.host.run!!.track.hazards, crew.client.run!!.track.hazards)

        if (crew.real.paused) crew.client.setPaused(false)
        crew.pump(9f, flatOut)
        val behind = crew.real.carS - crew.host.run!!.carS
        assertTrue("car at ${crew.real.carS}", crew.real.carS > 30f)
        assertTrue("the host's map shows it $behind m back", behind > 0f && behind < crew.real.speed * 0.3f)
    }

    @Test
    fun `a client that missed the return to the lobby is taken there when it comes back`() {
        val crew = Crew()
        crew.go()
        crew.pump(2f, flatOut)

        crew.hostLink.lossy = true
        crew.host.backToLobby()
        crew.host.selectStage(1)
        crew.pump(0.2f)
        assertEquals(Screen.GAME, crew.client.screen)
        crew.cut()
        crew.pump(0.5f)
        crew.restore()
        crew.pump(0.5f)

        assertEquals(Screen.LOBBY, crew.client.screen)
        assertNull(crew.client.run)
        assertEquals(1, crew.client.stageIndex)
        assertFalse(crew.client.myReady)
        assertFalse(crew.host.canStart)
    }

    @Test
    fun `a navigator that missed the result is shown it when it comes back`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.host.start()
            crew.pump(0.1f)
            crew.driveUntil { crew.real.progress > 0.98f }
            // The link fails just before the line; the driver's device has not noticed yet.
            val driverLink = if (crew.host.drives) crew.hostLink else crew.clientLink
            driverLink.lossy = true
            crew.driveUntil { crew.real.result != null }
            crew.pump(0.3f)
            assertNull("$hostRole: the result did not get through", crew.navigator.run!!.result)

            crew.cut()
            crew.pump(1f)
            crew.restore()
            crew.pump(0.5f)

            assertEquals("$hostRole", crew.real.result, crew.navigator.run!!.result)
            assertEquals(Phase.ENDED, crew.navigator.run!!.phase)
            assertEquals(crew.real.carS, crew.navigator.run!!.carS, 30f)
        }
    }

    @Test
    fun `a host that missed the driving client's go-ahead still gets the run when the link returns`() {
        val crew = Crew(hostRole = Role.NAVIGATOR)
        // The client hears the start, but its answer is lost as the link fails.
        crew.clientLink.lossy = true
        crew.host.start()
        crew.pump(0.3f, flatOut)
        assertEquals(Screen.GAME, crew.client.screen)
        crew.cut()
        crew.pump(1f, flatOut)

        crew.restore()
        crew.pump(0.5f, flatOut)
        if (crew.real.paused) crew.client.setPaused(false)
        crew.pump(9f, flatOut)

        assertTrue("the car is under way at ${crew.real.carS}", crew.real.carS > 30f)
        assertEquals(Phase.RUNNING, crew.host.run!!.phase)
        val behind = crew.real.carS - crew.host.run!!.carS
        assertTrue("the host's map shows it $behind m back", behind > 0f && behind < crew.real.speed * 0.3f)
    }

    @Test
    fun `coming back says hello again and names are kept`() {
        val crew = Crew()
        crew.cut()
        crew.pump(0.5f)
        crew.hostLink.sent.clear()
        crew.clientLink.sent.clear()

        crew.restore()
        crew.pump(0.2f)

        assertEquals(Message.Hello(Codec.PROTOCOL_VERSION, "Hattie"), crew.hostLink.sent.first())
        assertEquals(Message.Hello(Codec.PROTOCOL_VERSION, "Clive"), crew.clientLink.sent.first())
        assertEquals("Clive", crew.host.peerName)
        assertTrue(crew.host.peerConnected && crew.client.peerConnected)
    }

    @Test
    fun `a peer who comes back but then says nothing is still given up on`() {
        val crew = Crew()
        crew.cut()
        crew.pump(1f)
        // Present again as far as the host's link can tell, but silent.
        crew.hostLink.away = false

        repeat(((Session.SILENCE_LIMIT + 1f) / frame).toInt()) { crew.host.update(frame, idle) }

        assertEquals(Session.Lost.NO_ANSWER, crew.host.lost)
    }

    // --- holding on -----------------------------------------------------------------------------

    @Test
    fun `the navigator's hands reach the driving device in either seating`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()

            crew.navigator.hold(Hold.TABLET, true)
            crew.navigator.hold(Hold.WIPERS, true)
            crew.pump(0.3f)

            assertTrue("$hostRole", crew.real.isHeld(Hold.TABLET))
            assertTrue("$hostRole", crew.real.isHeld(Hold.WIPERS))
            assertTrue(crew.real.wipers)
            assertFalse("both hands: the wiper hand is off the tablet", crew.real.tabletHeld)
            assertTrue(crew.navigator.isHeld(Hold.WIPERS))

            crew.navigator.hold(Hold.WIPERS, false)
            crew.pump(0.3f + com.pacenote.core.game.StageRun.WIPER_STROKE)
            assertFalse("$hostRole", crew.real.wipers)
            assertTrue(crew.real.tabletHeld)
            assertTrue("$hostRole: the navigator's screen knows it is held", crew.navigator.run!!.tabletHeld)
            val codes = crew.clientEvents.filter { it.type == EventType.CABIN }.map { it.arg }
            assertEquals(listOf(Cabin.WIPERS_ON, Cabin.WIPERS_OFF), codes)
        }
    }

    @Test
    fun `the door is pulled shut from the navigator's device and shows the pull on the way`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            crew.real.mess(door = true)

            crew.navigator.hold(Hold.DOOR, true)
            crew.pump(0.5f)
            assertTrue("$hostRole", crew.real.doorOpen)
            assertTrue("$hostRole: pull ${crew.navigator.run!!.doorPull}", crew.navigator.run!!.doorPull > 0.2f)
            crew.pump(0.6f)
            assertFalse("$hostRole", crew.real.doorOpen)
            crew.navigator.hold(Hold.DOOR, false)
        }
    }

    @Test
    fun `the driver has no hands to lend and their device ignores holds sent from its own seat`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            crew.driver.hold(Hold.WIPERS, true)
            val driverLink = if (crew.host.drives) crew.hostLink else crew.clientLink
            driverLink.inject(Message.HoldDo(Hold.TABLET, true))
            crew.pump(0.3f)

            assertFalse(crew.real.wipers)
            assertFalse(crew.driver.isHeld(Hold.WIPERS))
            assertFalse("$hostRole", crew.real.isHeld(Hold.TABLET))
        }
    }

    @Test
    fun `on one device the navigator's holds act on the run directly`() {
        val session = Session.both { 3L }
        session.start()
        session.hold(Hold.TABLET, true)
        assertTrue(session.run!!.tabletHeld)
        session.hold(Hold.TABLET, false)
        assertFalse(session.run!!.tabletHeld)
    }

    @Test
    fun `a new run starts with empty hands`() {
        val crew = Crew()
        crew.go()
        crew.navigator.hold(Hold.TABLET, true)
        crew.pump(0.2f)
        assertTrue(crew.real.isHeld(Hold.TABLET))

        crew.navigator.retry()
        crew.pump(0.3f)

        assertFalse(crew.navigator.isHeld(Hold.TABLET))
        assertFalse(crew.real.isHeld(Hold.TABLET))
    }

    @Test
    fun `when the navigator drops off their hands come off, and come back with them`() {
        for (hostRole in Role.entries) {
            val crew = Crew(hostRole)
            crew.go()
            crew.navigator.hold(Hold.TABLET, true)
            crew.navigator.hold(Hold.WIPERS, true)
            crew.pump(0.3f)

            crew.cut()
            crew.pump(0.3f)
            for (h in Hold.entries) assertFalse("$hostRole $h", crew.real.isHeld(h))

            crew.restore()
            crew.pump(0.5f)
            assertTrue("$hostRole", crew.real.isHeld(Hold.TABLET))
            assertTrue("$hostRole", crew.real.isHeld(Hold.WIPERS))
        }
    }
}
