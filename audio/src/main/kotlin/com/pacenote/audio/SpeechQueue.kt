package com.pacenote.audio

/**
 * Decides which pace note is spoken when. Pure logic (no speech engine, no clock of its own) so it
 * can be tested on the JVM; the Android `NavigatorVoice` feeds a text-to-speech engine from it one
 * utterance at a time.
 *
 * Rules:
 *  - one utterance is "current" (handed to the engine) at a time;
 *  - an urgent call throws away everything waiting and becomes current immediately (the caller
 *    must interrupt the engine);
 *  - a normal call waits its turn, but is discarded if its turn comes more than [maxAgeMs] after
 *    it was made: a late pace note is worse than none;
 *  - if the engine never reports the current utterance finished, it is presumed lost after
 *    [stuckMs] so the voice cannot jam for good.
 *
 * All methods are thread-safe.
 */
class SpeechQueue(
    private val maxAgeMs: Long = 2500,
    private val capacity: Int = 8,
    private val stuckMs: Long = 8000,
) {
    class Item internal constructor(
        val id: String,
        val text: String,
        val pitch: Float,
        val rate: Float,
        /** True: the engine's own queue must be flushed when this is spoken. */
        val urgent: Boolean,
        internal val createdMs: Long,
    )

    private val waiting = ArrayDeque<Item>()
    private var current: Item? = null
    private var currentSinceMs = 0L
    private var counter = 0L

    /**
     * Registers a request made at [nowMs].
     * @return the item to hand to the engine right now, or null if it has to wait.
     */
    @Synchronized
    fun offer(text: String, pitch: Float, rate: Float, urgent: Boolean, nowMs: Long): Item? {
        val item = Item("note-${++counter}", text, pitch, rate, urgent, nowMs)
        val busy = current != null && nowMs - currentSinceMs < stuckMs
        if (urgent) {
            waiting.clear()
            return makeCurrent(item, nowMs)
        }
        if (!busy) {
            // Either idle, or the engine lost the previous utterance: interrupt whatever it has.
            val recovered = current != null
            val next = nextFresh(nowMs)
            if (next == null) {
                return makeCurrent(if (recovered) item.flushing() else item, nowMs)
            }
            enqueue(item)
            return makeCurrent(if (recovered) next.flushing() else next, nowMs)
        }
        enqueue(item)
        return null
    }

    /**
     * The engine finished, failed or was stopped on utterance [id] at [nowMs].
     * @return the next item to hand to the engine, or null if there is nothing (fresh) to say or
     * [id] is not the current utterance (a late callback for something already replaced).
     */
    @Synchronized
    fun finished(id: String, nowMs: Long): Item? {
        if (current?.id != id) return null
        current = null
        val next = nextFresh(nowMs) ?: return null
        return makeCurrent(next, nowMs)
    }

    /** True if [id] is still the utterance the engine is supposed to be speaking. */
    @Synchronized
    fun isCurrent(id: String): Boolean = current?.id == id

    /** Forgets everything, including the current utterance. */
    @Synchronized
    fun clear() {
        waiting.clear()
        current = null
    }

    /** Requests waiting behind the current utterance. */
    val pending: Int
        @Synchronized get() = waiting.size

    private fun enqueue(item: Item) {
        while (waiting.size >= capacity) waiting.removeFirst()
        waiting.addLast(item)
    }

    private fun nextFresh(nowMs: Long): Item? {
        while (true) {
            val item = waiting.removeFirstOrNull() ?: return null
            if (nowMs - item.createdMs <= maxAgeMs) return item
        }
    }

    private fun makeCurrent(item: Item, nowMs: Long): Item {
        current = item
        currentSinceMs = nowMs
        return item
    }

    private fun Item.flushing() = if (urgent) this else Item(id, text, pitch, rate, true, createdMs)
}
