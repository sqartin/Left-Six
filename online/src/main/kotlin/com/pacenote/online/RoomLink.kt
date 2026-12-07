package com.pacenote.online

import com.pacenote.core.net.Link
import com.pacenote.online.voice.VoiceChannel

/**
 * A [Link] to the other player through an online room: one side makes the room and reads out its
 * [code], the other joins with it. A dropped connection is resumed automatically; meanwhile the
 * link stays open with [peerPresent] false. Voice rides alongside as a [VoiceChannel].
 *
 * [MqttLink] (public MQTT brokers, nothing to set up) is what the app uses; [RelayLink] (our own
 * Node relay in `server/`) does the same through a server of one's own.
 *
 * Every member may be used from the game thread: nothing here blocks, and nothing calls back.
 */
interface RoomLink : Link, VoiceChannel {

    enum class Status {
        /** Reaching the room service and getting a seat. */
        CONNECTING,
        /** In a room, alone. */
        WAITING_FOR_PEER,
        /** Both players connected: messages flow. */
        LIVE,
        /** The other player has dropped off and may come back. */
        PEER_AWAY,
        /** This device has dropped off and is getting its seat back. */
        RECONNECTING,
        CLOSED,
    }

    /** Why the link closed, when it was not [close]. */
    enum class Failure {
        /** The room service could not be reached at all. */
        UNREACHABLE,
        /** No room has that code. */
        NO_ROOM,
        ROOM_FULL,
        /** The room service speaks another protocol version: the app needs updating. */
        BAD_VERSION,
        /** The room service has no space for another room. */
        BUSY,
        /** The player who made the room left, or stayed away too long. */
        HOST_LEFT,
        /** Reserved: a joiner leaving does not close the link, the creator just waits again. */
        PEER_GONE,
        /** The room no longer exists: this device was away too long, or the room sat idle. */
        ROOM_EXPIRED,
        /** The connection dropped and could not be restored in time. */
        GAVE_UP,
    }

    val status: Status

    /** The room code, once the room is there. */
    val code: String?

    /** The other player's name; null while the room has no other player. */
    val peerName: String?

    /** 0 for the room's creator, 1 for the joiner. */
    val seat: Int?

    val failure: Failure?

    /** Round trip in milliseconds, measured every couple of seconds; null while not known. */
    val latencyMs: Int?
}
