package com.pacenote.core.session

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RemoteRun
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunView
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.AiNavigator
import com.pacenote.core.nav.Personality
import com.pacenote.core.net.Codec
import com.pacenote.core.net.Link
import com.pacenote.core.net.Message
import com.pacenote.core.net.Message.Ask
import com.pacenote.core.net.Setup
import com.pacenote.core.sim.GameEvent
import kotlin.math.min

/**
 * One sitting of the game on one device: the lobby, the run in progress, and the conversation
 * with the other device if there is one. The UI calls [update] once a frame and draws [run].
 *
 * Who is in charge of what, over a link:
 *  - the HOST (who made the room) owns stage flow: stage, conditions, car, who drives, start,
 *    retry, back to lobby;
 *  - the DRIVING device owns the run itself: the one simulation, the clock, pause.
 * The other device asks ([Message.Request]) and is told. There is only ever one simulated car.
 *
 * If the other device drops off the network the run pauses and waits; when it comes back the
 * host tells it where things stand and play carries on.
 */
class Session private constructor(
    val mode: Mode,
    private val link: Link?,
    val myName: String,
    private val newSeed: () -> Long,
    personality: Personality?,
) {
    /** SOLO: one driver with an AI navigator. BOTH: both roles on one screen, for development. */
    enum class Mode { SOLO, BOTH, HOST, CLIENT }
    enum class Screen { LOBBY, GAME }
    enum class Lost { LINK_DROPPED, NO_ANSWER, WRONG_VERSION, PEER_LEFT }

    var screen = Screen.LOBBY
        private set

    var setup = defaults(0, Role.DRIVER, 0)
        private set

    val stageIndex: Int get() = setup.stage

    /** The role the host has chosen for itself; the client gets the other one. */
    val hostRole: Role get() = setup.hostRole

    /** False until the other device has said hello. Always true on a single device. */
    var peerConnected = link == null
        private set

    /** False while the other device has dropped off and may come back. */
    var peerPresent = true
        private set
    var peerName = ""
        private set
    var myReady = false
        private set
    var peerReady = false
        private set

    /** Set once, when the link is gone for good; the UI should leave for the menu. */
    var lost: Lost? = null
        private set

    var run: RunView? = null
        private set

    /** What happened during the latest [update]: for sound, shake, haptics and the AI's voice. */
    val events = ArrayList<GameEvent>()

    private var aiNow: AiNavigator? = null
    val personality: Personality? get() = aiPersonality
    private val aiPersonality = personality

    private var authority: StageRun? = null
    private var remote: RemoteRun? = null
    private var seed = 0L
    private var accumulator = 0f
    private var sinceSnapshot = 0f
    private var sinceSent = 0f
    private var sinceHeard = 0f
    private var resultSent = false
    private var pausedForPeer = false
    /** What this device's navigator has a hand on, so it can be said again after a reconnection. */
    private val held = BooleanArray(Hold.entries.size)
    /** True while this device is waiting for the driving device to confirm a new run. */
    private var awaitingReady = false
    /** Driving device: the run (by seed) whose world the other phone last said was on screen. */
    private var peerWorldSeed: Long? = null
    /** Driving device: seconds spent ready and waiting for the other phone's world this run. */
    private var peerWorldWait = 0f
    /** Navigating device: the run (by seed) this device has already said its world is up for. */
    private var worldSentFor: Long? = null

    /**
     * True while the driving device's own world is up but the countdown is held for the other
     * phone, which is still building the stage. Never true on a single device.
     */
    var waitingForPeerWorld = false
        private set

    /**
     * Set when the driving device stopped waiting for the other phone's world ([PEER_WORLD_LIMIT])
     * and started the countdown without it. Cleared by the next run.
     */
    var peerWorldLate = false
        private set

    val stage: Stage get() = Stages.all[stageIndex]
    val conditions: Conditions get() = Conditions(setup.time, setup.weather)

    /** This device's role over a link; null in BOTH mode, which has both. */
    val role: Role?
        get() = when (mode) {
            Mode.SOLO -> Role.DRIVER
            Mode.BOTH -> null
            Mode.HOST -> hostRole
            Mode.CLIENT -> hostRole.other()
        }

    val drives: Boolean get() = role != Role.NAVIGATOR
    val navigates: Boolean get() = role != Role.DRIVER
    val online: Boolean get() = link != null
    val inCharge: Boolean get() = mode != Mode.CLIENT

    /** Whether Start would do anything right now. */
    val canStart: Boolean get() = inCharge && (link == null || (peerConnected && peerPresent && peerReady))

    init {
        send(Message.Hello(Codec.PROTOCOL_VERSION, myName))
    }

    // --- every frame ------------------------------------------------------------------------

    /**
     * One frame. [hold] says this device's 3D world of the current run is not on screen yet.
     * On the driving device the run then does not move (its clock and countdown wait) while
     * everything else, the link included, carries on; the other phone sees the countdown wait
     * with it. Online, the driving device also holds the countdown until the navigating phone
     * says its own world is up, which that phone does on its first frame without [hold], or
     * until [PEER_WORLD_LIMIT] seconds have passed.
     */
    fun update(dt: Float, input: DriverInput, hold: Boolean = false) {
        events.clear()
        val step = min(dt, MAX_FRAME)

        remote?.advance(step)
        if (link != null && lost == null) {
            watchPeer(link)
            // Before anything new arrives: [hold] was worked out for the run on screen now.
            if (!hold) announceWorld()
            pump()
            keepAlive(step)
        }

        val auth = authority ?: return
        val stall = hold || holdForPeerWorld(auth, hold, step)
        if (stall) accumulator = 0f else accumulator += step
        while (accumulator >= StageRun.TICK) {
            accumulator -= StageRun.TICK
            auth.step(input)
            if (!auth.paused) aiNow?.update(auth, StageRun.TICK)
            for (i in auth.events.indices) {
                val e = auth.events[i]
                events += e
                send(Message.Event(e))
            }
            auth.events.clear()
        }
        if (link != null) {
            sinceSnapshot += step
            if (sinceSnapshot >= SNAPSHOT_INTERVAL) {
                sinceSnapshot = 0f
                send(Message.Snap(auth.snapshot()))
            }
            val result = auth.result
            if (result != null && !resultSent) {
                resultSent = true
                send(Message.Snap(auth.snapshot()))
                send(Message.Result(result))
            }
        }
    }

    /** Navigating device: tells the driving device, once per run, that this phone's world is up. */
    private fun announceWorld() {
        if (drives || screen != Screen.GAME || run == null || worldSentFor == seed) return
        if (!peerConnected || !peerPresent) return
        worldSentFor = seed
        send(Message.WorldReady(seed))
    }

    /** Driving device, online: whether the countdown waits for the other phone's world this frame. */
    private fun holdForPeerWorld(auth: StageRun, hold: Boolean, step: Float): Boolean {
        waitingForPeerWorld = false
        if (link == null || auth.phase != Phase.COUNTDOWN || peerWorldSeed == seed || peerWorldLate) return false
        // Counted from when this phone is ready: a slow phone of our own is not the other's fault.
        if (!hold) peerWorldWait += step
        if (peerWorldWait >= PEER_WORLD_LIMIT) {
            peerWorldLate = true
            return false
        }
        waitingForPeerWorld = !hold
        return true
    }

    // --- lobby ------------------------------------------------------------------------------

    fun selectStage(index: Int) {
        if (!inCharge || screen != Screen.LOBBY) return
        setup = defaults(index.coerceIn(0, Stages.all.lastIndex), setup.hostRole, setup.car)
        announceLobby()
    }

    fun selectTime(time: TimeOfDay) = change { it.copy(time = time) }
    fun selectWeather(weather: Weather) = change { it.copy(weather = weather) }
    fun selectCar(index: Int) = change { it.copy(car = index.coerceIn(0, Garage.cars.lastIndex)) }

    fun swapRoles() {
        if (mode != Mode.HOST) return
        change { it.copy(hostRole = it.hostRole.other()) }
    }

    private fun change(edit: (Setup) -> Setup) {
        if (!inCharge || screen != Screen.LOBBY) return
        setup = edit(setup)
        announceLobby()
    }

    /** The joining player says they are ready (or not). The host is ready when they press Start. */
    fun setReady(ready: Boolean) {
        if (screen != Screen.LOBBY) return
        myReady = ready
        if (mode == Mode.CLIENT) send(Message.ReadyState(ready)) else announceLobby()
    }

    fun start() {
        if (!canStart) return
        seed = newSeed()
        send(Message.Start(setup, seed))
        beginRun()
    }

    // --- during and after a run -------------------------------------------------------------

    fun retry() {
        if (screen != Screen.GAME) return
        if (mode == Mode.CLIENT) send(Message.Request(Ask.RETRY)) else restart()
    }

    fun nextStage() {
        if (screen != Screen.GAME) return
        if (mode == Mode.CLIENT) {
            send(Message.Request(Ask.NEXT))
        } else {
            // Checked before the stage is changed, or the lobby choice would move on without the run.
            if (link != null && !(peerConnected && peerPresent)) return
            setup = defaults((stageIndex + 1) % Stages.all.size, setup.hostRole, setup.car)
            restart()
        }
    }

    private fun restart() {
        if (link != null && !(peerConnected && peerPresent)) return
        seed = newSeed()
        send(Message.Start(setup, seed))
        beginRun()
    }

    fun backToLobby() {
        if (mode == Mode.CLIENT) {
            send(Message.Request(Ask.LOBBY))
        } else {
            enterLobby()
            announceLobby()
        }
    }

    fun setPaused(paused: Boolean) {
        val auth = authority
        if (auth != null) {
            // While the other player is away the run stays stopped.
            if (!paused && link != null && !peerPresent) return
            auth.paused = paused
            if (!paused) pausedForPeer = false
        } else send(Message.Request(if (paused) Ask.PAUSE else Ask.RESUME))
    }

    fun callout(what: Callout) {
        if (!navigates) return
        val auth = authority
        if (auth != null) auth.callout(what) else send(Message.Call(what))
    }

    fun flare() {
        if (!navigates) return
        val auth = authority
        if (auth != null) auth.flare() else send(Message.Flare)
    }

    fun cabin(action: CabinAction) {
        if (!navigates) return
        val auth = authority
        if (auth != null) auth.cabin(action) else send(Message.CabinDo(action))
    }

    /**
     * The navigator puts a hand on [what] or takes it off: the tablet, the wiper switch, the door
     * handle. Held until said otherwise; every hold is let go when a new run starts.
     */
    fun hold(what: Hold, on: Boolean) {
        if (!navigates || screen != Screen.GAME) return
        held[what.ordinal] = on
        val auth = authority
        if (auth != null) auth.hold(what, on) else send(Message.HoldDo(what, on))
    }

    /** Whether this device's navigator is holding [what], as last asked through [hold]. */
    fun isHeld(what: Hold): Boolean = held[what.ordinal]

    /** Leaves politely. The session is finished after this. */
    fun close() {
        if (link != null && link.isOpen) {
            link.send(Message.Bye)
            link.close()
        }
    }

    // --- the other device -------------------------------------------------------------------

    /** Notices the other device dropping off or coming back, and brings it up to date. */
    private fun watchPeer(link: Link) {
        val present = link.peerPresent
        if (present == peerPresent) return
        peerPresent = present
        if (!present) {
            peerReady = false
            // Nobody is in the other seat to hold anything.
            authority?.releaseHolds()
            val auth = authority
            if (auth != null && !auth.paused && auth.result == null) {
                auth.paused = true
                pausedForPeer = true
            }
        } else {
            sinceHeard = 0f
            send(Message.Hello(Codec.PROTOCOL_VERSION, myName))
            // Anything said while it was away was lost, the world being ready included.
            worldSentFor = null
            resync()
        }
    }

    /** Says again everything the other device may have missed while it was away. */
    private fun resync() {
        if (mode == Mode.HOST) {
            if (screen == Screen.LOBBY) announceLobby() else send(Message.Start(setup, seed))
        } else if (mode == Mode.CLIENT && screen == Screen.LOBBY) {
            send(Message.ReadyState(myReady))
        }
        val auth = authority
        if (auth == null) {
            // The driving device let go of everything while this one was away; say what is still held.
            if (screen == Screen.GAME && navigates) for (what in Hold.entries) if (held[what.ordinal]) send(Message.HoldDo(what, true))
            return
        }
        send(Message.Snap(auth.snapshot()))
        auth.result?.let { send(Message.Result(it)) }
    }

    private fun pump() {
        val link = link ?: return
        while (lost == null) {
            val message = link.poll() ?: break
            sinceHeard = 0f
            handle(message)
        }
        if (lost == null && !link.isOpen) lose(Lost.LINK_DROPPED)
    }

    private fun handle(message: Message) {
        when (message) {
            is Message.Hello -> {
                if (message.version != Codec.PROTOCOL_VERSION) {
                    lose(Lost.WRONG_VERSION)
                } else {
                    val first = !peerConnected
                    peerConnected = true
                    peerName = message.name
                    if (first) resync()
                }
            }
            is Message.Lobby -> if (mode == Mode.CLIENT) {
                setup = sane(message.setup)
                peerReady = message.hostReady
                if (screen != Screen.LOBBY) {
                    myReady = false
                    enterLobby()
                }
            }
            is Message.ReadyState -> if (mode == Mode.HOST) peerReady = message.ready
            is Message.Start -> if (mode == Mode.CLIENT) {
                // The host repeats this after a reconnection; the run already under way stands.
                if (screen != Screen.GAME || message.seed != seed) {
                    setup = sane(message.setup)
                    seed = message.seed
                    beginRun()
                } else if (drives) {
                    // The host is asking again, so it may never have heard the first answer.
                    send(Message.Ready)
                }
            }
            is Message.Request -> when (message.what) {
                Ask.RETRY -> if (mode == Mode.HOST) retry()
                Ask.NEXT -> if (mode == Mode.HOST) nextStage()
                Ask.LOBBY -> if (mode == Mode.HOST) backToLobby()
                Ask.PAUSE -> setPausedByPeer(true)
                Ask.RESUME -> setPausedByPeer(false)
            }
            is Message.Ready -> awaitingReady = false
            is Message.WorldReady -> if (drives) peerWorldSeed = message.seed
            is Message.Snap -> if (!awaitingReady) remote?.apply(message.snapshot)
            is Message.Event -> if (!awaitingReady) remote?.let {
                it.onEvent(message.event)
                events += message.event
            }
            is Message.Result -> if (!awaitingReady) remote?.onResult(message.result)
            // Only the navigator's seat may send these, and none of them is a driving input.
            is Message.Call -> if (role == Role.DRIVER) authority?.callout(message.callout)
            is Message.Flare -> if (role == Role.DRIVER) authority?.flare()
            is Message.CabinDo -> if (role == Role.DRIVER) authority?.cabin(message.action)
            is Message.HoldDo -> if (role == Role.DRIVER) authority?.hold(message.what, message.on)
            is Message.Ping -> Unit
            is Message.Bye -> lose(Lost.PEER_LEFT)
        }
    }

    private fun setPausedByPeer(paused: Boolean) {
        val auth = authority ?: return
        auth.paused = paused
        if (!paused) pausedForPeer = false
    }

    private fun keepAlive(dt: Float) {
        sinceSent += dt
        if (sinceSent >= PING_INTERVAL) send(Message.Ping)
        if (!peerConnected || !peerPresent) return
        sinceHeard += dt
        if (sinceHeard >= SILENCE_LIMIT) lose(Lost.NO_ANSWER)
    }

    private fun beginRun() {
        screen = Screen.GAME
        accumulator = 0f
        sinceSnapshot = 0f
        resultSent = false
        pausedForPeer = false
        myReady = false
        peerReady = false
        held.fill(false)
        peerWorldWait = 0f
        peerWorldLate = false
        waitingForPeerWorld = false
        val car = Garage.car(setup.car)
        if (drives) {
            remote = null
            authority = StageRun(stage, seed, conditions, car)
            aiNow = aiPersonality?.takeIf { mode == Mode.SOLO }?.let { AiNavigator(it) }
            run = authority
            // Tells a navigating host that everything after this belongs to the new run.
            if (mode == Mode.CLIENT) send(Message.Ready)
        } else {
            authority = null
            remote = RemoteRun(stage, seed, conditions, car)
            run = remote
            awaitingReady = mode == Mode.HOST
        }
    }

    private fun enterLobby() {
        screen = Screen.LOBBY
        held.fill(false)
        authority = null
        remote = null
        aiNow = null
        run = null
    }

    private fun announceLobby() {
        if (mode == Mode.HOST && peerConnected) send(Message.Lobby(setup, myReady))
    }

    private fun lose(why: Lost) {
        lost = why
        authority?.releaseHolds()
        peerConnected = false
        link?.close()
    }

    private fun send(message: Message) {
        val link = link ?: return
        link.send(message)
        sinceSent = 0f
    }

    companion object {
        /** Seconds without a word from the other device before it is treated as gone. */
        const val SILENCE_LIMIT = 8f

        /**
         * How long the driving phone, its own world up, holds the countdown for the other phone
         * to finish building the stage before starting without it.
         */
        const val PEER_WORLD_LIMIT = 60f

        private const val PING_INTERVAL = 1f
        /** Twenty a second: enough for a smooth map, about 2.5 kB/s on the wire. */
        const val SNAPSHOT_INTERVAL = 1f / 20f
        /** A frame longer than this (app paused, debugger) is treated as this long. */
        private const val MAX_FRAME = 0.1f

        private fun clockSeed(): Long = System.nanoTime()

        private fun defaults(stage: Int, hostRole: Role, car: Int): Setup {
            val c = Stages.all[stage].conditions
            return Setup(stage, hostRole, c.time, c.weather, car)
        }

        /** A setup from the wire, with anything out of range pulled back in. */
        private fun sane(s: Setup) = s.copy(
            stage = s.stage.coerceIn(0, Stages.all.lastIndex),
            car = s.car.coerceIn(0, Garage.cars.lastIndex),
        )

        fun solo(personality: Personality, newSeed: () -> Long = ::clockSeed) =
            Session(Mode.SOLO, null, "", newSeed, personality)
        fun both(newSeed: () -> Long = ::clockSeed) = Session(Mode.BOTH, null, "", newSeed, null)
        fun host(link: Link, name: String = "Host", newSeed: () -> Long = ::clockSeed) =
            Session(Mode.HOST, link, name, newSeed, null)
        fun client(link: Link, name: String = "Guest") = Session(Mode.CLIENT, link, name, ::clockSeed, null)
    }
}
