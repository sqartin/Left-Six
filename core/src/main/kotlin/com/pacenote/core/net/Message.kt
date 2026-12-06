package com.pacenote.core.net

import com.pacenote.core.game.Callout
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.Snapshot
import com.pacenote.core.sim.GameEvent

/** Everything two devices say to each other. One message is one line of text on the wire. */
sealed class Message {
    /** First thing each side sends. */
    data class Hello(val version: Int) : Message()

    /** Host to client: what is selected in the lobby. Also sends a client back to the lobby. */
    data class Lobby(val stage: Int, val hostRole: Role) : Message()

    /** Host to client: build this stage from this seed and go. */
    data class Start(val stage: Int, val seed: Long, val hostRole: Role) : Message()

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

    data object Ping : Message()
    data object Bye : Message()

    enum class Ask {
        /** To the host, who owns stage flow. */
        RETRY, NEXT, LOBBY,
        /** To the driving device, which owns the clock. */
        PAUSE, RESUME,
    }
}
