package com.pacenote.core.session

import com.pacenote.core.game.Callout
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.RemoteRun
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunView
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.net.Codec
import com.pacenote.core.net.Link
import com.pacenote.core.net.Message
import com.pacenote.core.net.Message.Ask
import com.pacenote.core.sim.GameEvent
import kotlin.math.min

/**
 * One sitting of the game on one device: the lobby, the run in progress, and the conversation
 * with the other device if there is one. The UI calls [update] once a frame and draws [run].
 *
 * Who is in charge of what, over a link:
 *  - the HOST owns stage flow: which stage, who drives, start, retry, back to lobby;
 *  - the DRIVING device owns the run itself: the simulation, the clock, pause.
 * The other device asks ([Message.Request]) and is told.
 */
class Session private constructor(
    val mode: Mode,
    private val link: Link?,
    private val newSeed: () -> Long,
) {
    enum class Mode { SPLIT, HOST, CLIENT }
    enum class Screen { LOBBY, GAME }
    enum class Lost { LINK_DROPPED, NO_ANSWER, WRONG_VERSION, PEER_LEFT }

    var screen = Screen.LOBBY
        private set
    var stageIndex = 0
        private set

    /** The role the host has chosen for itself; the client gets the other one. */
    var hostRole = Role.DRIVER
        private set

    /** Null until the other device has said hello. Always true on a single device. */
    var peerConnected = mode == Mode.SPLIT
        private set

    /** Set once, when the link is gone for good; the UI should leave for the menu. */
    var lost: Lost? = null
        private set

    var run: RunView? = null
        private set

    /** What happened during the latest [update]: for sound, shake and haptics. */
    val events = ArrayList<GameEvent>()

    private var authority: StageRun? = null
    private var remote: RemoteRun? = null
    private var accumulator = 0f
    private var sinceSnapshot = 0f
    private var sinceSent = 0f
    private var sinceHeard = 0f
    private var resultSent = false
    /** True while this device is waiting for the driving device to confirm a new run. */
    private var awaitingReady = false

    val stage: Stage get() = Stages.all[stageIndex]

    /** This device's role over a link; null on a single device, which has both. */
    val role: Role?
        get() = when (mode) {
            Mode.SPLIT -> null
            Mode.HOST -> hostRole
            Mode.CLIENT -> hostRole.other()
        }

    val drives: Boolean get() = role != Role.NAVIGATOR
    val navigates: Boolean get() = role != Role.DRIVER

    init {
        send(Message.Hello(Codec.PROTOCOL_VERSION))
    }

    // --- every frame ------------------------------------------------------------------------

    fun update(dt: Float, input: DriverInput) {
        events.clear()
        val step = min(dt, MAX_FRAME)

        // Coast the copy forward first, so a snapshot arriving this frame has the last word.
        remote?.advance(step)
        if (link != null && lost == null) {
            pump()
            keepAlive(step)
        }

        val auth = authority ?: return
        accumulator += step
        while (accumulator >= StageRun.TICK) {
            accumulator -= StageRun.TICK
            auth.step(input)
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

    // --- lobby, host or single device only --------------------------------------------------

    fun selectStage(index: Int) {
        if (mode == Mode.CLIENT || screen != Screen.LOBBY) return
        stageIndex = index.coerceIn(0, Stages.all.lastIndex)
        announceLobby()
    }

    fun swapRoles() {
        if (mode != Mode.HOST || screen != Screen.LOBBY) return
        hostRole = hostRole.other()
        announceLobby()
    }

    fun start() {
        if (mode == Mode.CLIENT || !peerConnected) return
        val seed = newSeed()
        send(Message.Start(stageIndex, seed, hostRole))
        beginRun(seed)
    }

    // --- during and after a run -------------------------------------------------------------

    fun retry() {
        if (screen != Screen.GAME) return
        if (mode == Mode.CLIENT) send(Message.Request(Ask.RETRY)) else start()
    }

    fun nextStage() {
        if (screen != Screen.GAME) return
        if (mode == Mode.CLIENT) {
            send(Message.Request(Ask.NEXT))
        } else {
            stageIndex = (stageIndex + 1) % Stages.all.size
            start()
        }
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
        if (auth != null) auth.paused = paused else send(Message.Request(if (paused) Ask.PAUSE else Ask.RESUME))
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

    /** Leaves politely. The session is finished after this. */
    fun close() {
        if (link != null && link.isOpen) {
            link.send(Message.Bye)
            link.close()
        }
    }

    // --- the other device -------------------------------------------------------------------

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
                    peerConnected = true
                    announceLobby()
                }
            }
            is Message.Lobby -> if (mode == Mode.CLIENT) {
                stageIndex = message.stage.coerceIn(0, Stages.all.lastIndex)
                hostRole = message.hostRole
                enterLobby()
            }
            is Message.Start -> if (mode == Mode.CLIENT) {
                stageIndex = message.stage.coerceIn(0, Stages.all.lastIndex)
                hostRole = message.hostRole
                beginRun(message.seed)
            }
            is Message.Request -> when (message.what) {
                Ask.RETRY -> if (mode == Mode.HOST) retry()
                Ask.NEXT -> if (mode == Mode.HOST) nextStage()
                Ask.LOBBY -> if (mode == Mode.HOST) backToLobby()
                Ask.PAUSE -> authority?.paused = true
                Ask.RESUME -> authority?.paused = false
            }
            is Message.Ready -> awaitingReady = false
            is Message.Snap -> if (!awaitingReady) remote?.apply(message.snapshot)
            is Message.Event -> if (!awaitingReady) remote?.let {
                it.onEvent(message.event)
                events += message.event
            }
            is Message.Result -> if (!awaitingReady) remote?.onResult(message.result)
            is Message.Call -> authority?.callout(message.callout)
            is Message.Flare -> authority?.flare()
            is Message.Ping -> Unit
            is Message.Bye -> lose(Lost.PEER_LEFT)
        }
    }

    private fun keepAlive(dt: Float) {
        sinceSent += dt
        if (sinceSent >= PING_INTERVAL) send(Message.Ping)
        if (!peerConnected) return
        sinceHeard += dt
        if (sinceHeard >= SILENCE_LIMIT) lose(Lost.NO_ANSWER)
    }

    private fun beginRun(seed: Long) {
        screen = Screen.GAME
        accumulator = 0f
        sinceSnapshot = 0f
        resultSent = false
        if (drives) {
            remote = null
            authority = StageRun(stage, seed)
            run = authority
            // Tells a navigating host that everything after this belongs to the new run.
            if (mode == Mode.CLIENT) send(Message.Ready)
        } else {
            authority = null
            remote = RemoteRun(stage, seed)
            run = remote
            awaitingReady = mode == Mode.HOST
        }
    }

    private fun enterLobby() {
        screen = Screen.LOBBY
        authority = null
        remote = null
        run = null
    }

    private fun announceLobby() {
        if (mode == Mode.HOST && peerConnected) send(Message.Lobby(stageIndex, hostRole))
    }

    private fun lose(why: Lost) {
        lost = why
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
        const val SILENCE_LIMIT = 6f

        private const val PING_INTERVAL = 1f
        private const val SNAPSHOT_INTERVAL = 1f / 30f
        /** A frame longer than this (app paused, debugger) is treated as this long. */
        private const val MAX_FRAME = 0.1f

        private fun clockSeed(): Long = System.nanoTime()

        fun split(newSeed: () -> Long = ::clockSeed) = Session(Mode.SPLIT, null, newSeed)
        fun host(link: Link, newSeed: () -> Long = ::clockSeed) = Session(Mode.HOST, link, newSeed)
        fun client(link: Link) = Session(Mode.CLIENT, link, ::clockSeed)
    }
}
