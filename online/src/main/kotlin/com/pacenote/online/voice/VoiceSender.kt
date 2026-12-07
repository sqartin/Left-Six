package com.pacenote.online.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Loudness of a frame in dB relative to full scale; -100 for digital silence. */
fun rmsDb(pcm: ShortArray, count: Int = pcm.size): Float {
    if (count == 0) return -100f
    var sum = 0.0
    for (i in 0 until count) {
        val s = pcm[i].toDouble()
        sum += s * s
    }
    val rms = sqrt(sum / count) / 32768.0
    return if (rms <= 1e-5) -100f else (20 * log10(rms)).toFloat()
}

/**
 * Decides, a frame at a time, whether someone is speaking: the frame has to stand [marginDb]
 * above the background noise (tracked as a slowly rising, quickly falling floor) and above
 * [minOpenDb] in absolute terms. It stays open for [hangoverFrames] after the last loud frame so
 * words are not clipped between syllables.
 */
class NoiseGate(
    private val minOpenDb: Float = -45f,
    private val marginDb: Float = 12f,
    private val hangoverFrames: Int = 8,
    /** How fast the floor climbs under steady noise (an engine), in dB per frame. */
    private val floorRiseDb: Float = 0.2f,
    /** The floor never rises above this, so a loud cabin cannot lock the gate shut for good. */
    private val maxFloorDb: Float = -25f,
) {
    var floorDb = -70f
        private set
    var open = false
        private set
    private var hold = 0

    /**
     * Feeds one frame's loudness; [extraDb] raises the bar for now (used while the other player's
     * voice is coming out of the speaker, so their echo does not open this gate).
     */
    fun process(db: Float, extraDb: Float = 0f): Boolean {
        floorDb = if (db < floorDb) db.coerceAtLeast(-90f) else (floorDb + floorRiseDb).coerceAtMost(max(-90f, minOf(db, maxFloorDb)))
        val bar = max(minOpenDb, floorDb + marginDb) + extraDb
        if (db >= bar) {
            open = true
            hold = hangoverFrames
        } else if (open && --hold <= 0) {
            open = false
        }
        return open
    }

    fun reset() {
        open = false
        hold = 0
    }
}

/**
 * The sending half of voice chat, without any Android: takes frames of microphone PCM and returns
 * the lines to put on the wire. A high-pass filter takes out rumble, the [gate] keeps silence off
 * the network (or push-to-talk decides), and the frame before a talk spurt is sent with it so the
 * first consonant is not cut.
 */
class VoiceSender(val gate: NoiseGate = NoiseGate()) {
    private val state = ImaAdpcm.State()
    private var seq = 0
    private var sending = false
    private var preRoll: ShortArray? = null

    // One-pole high pass at about 100 Hz.
    private var hpX = 0f
    private var hpY = 0f

    /** Loudness of the last frame, 0 (silent) to 1 (full scale), for a level meter. */
    @Volatile
    var level = 0f
        private set

    /** Whether the last frame went out. */
    @Volatile
    var talking = false
        private set

    /** Packets produced so far. */
    var packets = 0
        private set

    /**
     * One frame of [VoiceFormat.FRAME_SAMPLES] samples. [allowed] is false while muted, or while
     * push-to-talk is not held; [pushToTalk] bypasses the gate when held. [echoGuardDb] raises
     * the gate while the other player is audible. Returns the lines to send (0 to 2).
     */
    fun process(frame: ShortArray, allowed: Boolean = true, pushToTalk: Boolean = false, echoGuardDb: Float = 0f): List<String> {
        highPass(frame)
        val db = rmsDb(frame)
        level = ((db + 60f) / 60f).coerceIn(0f, 1f)
        val voiced = gate.process(db, echoGuardDb)
        val want = allowed && (pushToTalk || voiced)
        val out = ArrayList<String>(2)
        if (want) {
            if (!sending) {
                val pre = preRoll
                if (pre != null && !pushToTalk) {
                    out += packet(true, false, pre)
                    out += packet(false, false, frame)
                } else {
                    out += packet(true, false, frame)
                }
                sending = true
            } else {
                out += packet(false, false, frame)
            }
        } else if (sending) {
            // The closing frame carries the "last" flag so the far end stops without padding.
            out += packet(false, true, frame)
            sending = false
        }
        preRoll = if (want) null else frame.copyOf()
        talking = sending
        return out
    }

    /** Back to silence: the next frame that talks starts a new spurt. */
    fun reset() {
        sending = false
        talking = false
        preRoll = null
        gate.reset()
        level = 0f
    }

    private fun packet(first: Boolean, last: Boolean, pcm: ShortArray): String {
        packets++
        return VoicePacket.encode(seq, first, last, pcm, state).also { seq = (seq + 1) and 0xFFFF }
    }

    private fun highPass(frame: ShortArray) {
        for (i in frame.indices) {
            val x = frame[i].toFloat()
            val y = HP_A * (hpY + x - hpX)
            hpX = x
            hpY = y
            frame[i] = y.coerceIn(-32768f, 32767f).toInt().toShort()
        }
    }

    private companion object {
        /** exp(-2 pi 100 / 16000). */
        const val HP_A = 0.9615f
    }
}
