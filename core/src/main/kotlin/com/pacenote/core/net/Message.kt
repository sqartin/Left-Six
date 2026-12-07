package com.pacenote.core.net

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.Snapshot
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.sim.GameEvent

/** What the host has picked in the lobby. Travels with [Message.Lobby] and [Message.Start]. */
data class Setup(
    val stage: Int = 0,
    val hostRole: Role = Role.DRIVER,
    val time: TimeOfDay = TimeOfDay.DAY,
    val weather: Weather = Weather.CLEAR,
    val car: Int = 0,
)

/** Everything two devices say to each other. One message is one line of text on the wire. */
sealed class Message {
    /** First thing each side sends, and again whenever the other comes back. */
    data class Hello(val version: Int, val name: String) : Message()

    /** Host to client: what is selected in the lobby. Also sends a client back to the lobby. */
    data class Lobby(val setup: Setup, val hostReady: Boolean) : Message()

    /** Client to host: whether it has pressed Ready. */
    data class ReadyState(val ready: Boolean) : Message()

    /** Host to client: build this stage from this seed and go. Repeating it changes nothing. */
    data class Start(val setup: Setup, val seed: Long) : Message()

    /** Asking the device in charge to do something; see [Ask]. */
    data class Request(val what: Ask) : Message()

    /** Driving client to navigating host: the new run starts here; discard anything earlier. */
    data object Ready : Message()

    /** Driving device to navigating device. */
    data class Snap(val snapshot: Snapshot) : Message()
    data class Event(val event: GameEvent) : Message()
    data class Result(val result: RunResult) : Message()

    /** Navigating device to driving device. */
    data class Call(val callout: Callout) : Message()
    data object Flare : Message()
    data class CabinDo(val action: CabinAction) : Message()
    /** A hand put on ([on]) or taken off something in the cabin. */
    data class HoldDo(val what: Hold, val on: Boolean) : Message()

    /**
     * Navigating device to driving device: the 3D world of the run started from [seed] is built
     * and on screen here, so the countdown may run as far as this phone is concerned.
     */
    data class WorldReady(val seed: Long) : Message()

    data object Ping : Message()
    data object Bye : Message()

    enum class Ask {
        /** To the host, who owns stage flow. */
        RETRY, NEXT, LOBBY,
        /** To the driving device, which owns the clock. */
        PAUSE, RESUME,
    }
}
