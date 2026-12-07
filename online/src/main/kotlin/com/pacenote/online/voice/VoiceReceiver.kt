package com.pacenote.online.voice

/** Where voice lines go out and come in; every [com.pacenote.online.RoomLink] is one. */
interface VoiceChannel {
    /** Sends one `V|` line, or drops it (returns false) when it cannot go out at once. */
    fun sendVoice(line: String): Boolean

    /** The next voice line that has arrived, or null. */
    fun pollVoice(): String?
}

/**
 * The receiving half of voice chat, without any Android: lines in, one frame of PCM out per
 * frame period. Call [next] from the playback clock.
 */
class VoiceReceiver(val buffer: JitterBuffer = JitterBuffer()) {
    /** Whether the other player's voice is playing (or about to). */
    @Volatile
    var peerTalking = false
        private set

    /** Loudness of the last frame played, 0 to 1. */
    @Volatile
    var level = 0f
        private set

    /** Lines that were not voice this format understands. */
    var rejected = 0
        private set

    fun offer(line: String) {
        val packet = VoicePacket.decode(line)
        if (packet == null) rejected++ else buffer.push(packet)
    }

    /** Takes everything [channel] has received. */
    fun drain(channel: VoiceChannel) {
        while (true) offer(channel.pollVoice() ?: return)
    }

    /** The frame to play now, or null for silence. */
    fun next(): ShortArray? {
        val frame = buffer.pull()
        peerTalking = buffer.playing || buffer.queued > 0
        level = if (frame == null) 0f else ((rmsDb(frame) + 60f) / 60f).coerceIn(0f, 1f)
        return frame
    }

    fun reset() {
        buffer.reset()
        peerTalking = false
        level = 0f
    }
}
