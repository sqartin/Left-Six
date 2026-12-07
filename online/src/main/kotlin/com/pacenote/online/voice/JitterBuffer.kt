package com.pacenote.online.voice

import com.pacenote.online.voice.VoicePacket.Companion.seqDiff

/**
 * Evens out packets that arrive early, late, in bursts or out of order. [pull] is called once per
 * frame period by the playback clock and returns the frame to play, or null for silence.
 *
 * A talk spurt starts playing once [target] frames are queued (or the first one has waited that
 * long, for a word that short). Then frames play in sequence; a missing one is covered by the
 * last one again, quieter each time; one that arrives after its turn is dropped. A late packet
 * makes the next spurt wait one frame longer (up to [maxFrames]); a spurt without any wait one
 * less (down to [minFrames]). If the queue grows past [target] + [slackFrames] (the sender's
 * clock runs fast, or a burst after a stall) the oldest frames are dropped to catch up.
 *
 * Not thread safe: one thread pushes and pulls (the playback thread drains the link into it).
 */
class JitterBuffer(
    val minFrames: Int = 2,
    val maxFrames: Int = 5,
    private val slackFrames: Int = 3,
    /** Consecutive frames concealed before a spurt with no packets coming is given up. */
    private val maxConceal: Int = 3,
) {
    private class Entry(val pcm: ShortArray, val last: Boolean)

    private val queue = HashMap<Int, Entry>()

    /** Frames to have queued before a spurt starts playing. */
    var target = minFrames
        private set
    var playing = false
        private set

    private var nextSeq = 0
    /** The last sequence number played or skipped; null before anything has played. */
    private var lastSeq: Int? = null
    /** The last sequence number that really played (not covered). */
    private var lastRealSeq: Int? = null
    private var waited = 0
    private var missing = 0
    private var lastFrame: ShortArray? = null
    private var lateThisSpurt = false

    // Counters, for tests and diagnostics.
    var played = 0
        private set
    var concealed = 0
        private set
    var late = 0
        private set
    var trimmed = 0
        private set

    val queued: Int get() = queue.size

    fun push(packet: VoicePacket) = push(packet.seq, packet.pcm, packet.last)

    fun push(seq: Int, pcm: ShortArray, last: Boolean = false) {
        val ref = if (playing) nextSeq else lastSeq?.let { (it + 1) and 0xFFFF }
        if (ref != null) {
            val d = seqDiff(seq, ref)
            if (d < 0) {
                if (d > -JUMP) {
                    late++
                    if (playing) lateThisSpurt = true else target = (target + 1).coerceAtMost(maxFrames)
                    return
                }
                // Far behind: the sender restarted its numbering. Start afresh.
                reset()
            } else if (d > JUMP) {
                reset()
            }
        }
        if (queue.containsKey(seq)) return
        queue[seq] = Entry(pcm, last)
    }

    fun pull(): ShortArray? {
        if (!playing) {
            if (queue.isEmpty()) return null
            waited++
            if (queue.size < target && waited < target) return null
            playing = true
            nextSeq = oldest()
            missing = 0
            lateThisSpurt = false
        }
        while (queue.size > target + slackFrames) {
            queue.remove(oldest())
            trimmed++
            nextSeq = oldest()
        }
        val seq = nextSeq
        val entry = queue.remove(seq)
        lastSeq = seq
        nextSeq = (seq + 1) and 0xFFFF
        if (entry != null) {
            lastRealSeq = seq
            played++
            missing = 0
            lastFrame = entry.pcm
            if (entry.last && queue.isEmpty()) endSpurt()
            return entry.pcm
        }
        missing++
        if (queue.isEmpty() && missing > maxConceal) {
            // The covered numbers may be the start of the next spurt, not losses: take them then.
            lastSeq = lastRealSeq
            endSpurt()
            return null
        }
        concealed++
        val from = lastFrame ?: return ShortArray(VoiceFormat.FRAME_SAMPLES)
        val gain = CONCEAL_GAIN[(missing - 1).coerceAtMost(CONCEAL_GAIN.lastIndex)]
        return ShortArray(from.size) { (from[it] * gain).toInt().toShort() }
    }

    /** Forgets everything, as after the link changed. */
    fun reset() {
        queue.clear()
        playing = false
        lastSeq = null
        lastRealSeq = null
        waited = 0
        missing = 0
        lastFrame = null
        target = minFrames
    }

    private fun endSpurt() {
        playing = false
        waited = 0
        lastFrame = null
        target = if (lateThisSpurt) (target + 1).coerceAtMost(maxFrames) else (target - 1).coerceAtLeast(minFrames)
    }

    private fun oldest(): Int {
        val ref = queue.keys.first()
        return queue.keys.minBy { seqDiff(it, ref) }
    }

    private companion object {
        /** A jump in sequence numbers this big means a new stream, not loss. */
        const val JUMP = 1000
        val CONCEAL_GAIN = floatArrayOf(0.7f, 0.4f, 0.15f, 0f)
    }
}
