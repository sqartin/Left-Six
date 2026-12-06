package com.pacenote.core.net

import java.util.concurrent.ConcurrentLinkedQueue

/** A two-way message pipe to the other device. Safe to use from the game loop: nothing blocks. */
interface Link : AutoCloseable {
    val isOpen: Boolean
    fun send(message: Message)

    /** The next message that has arrived, or null. */
    fun poll(): Message?
    override fun close()
}

/** Two ends joined in memory, for tests and for running both halves in one process. */
class LocalLink private constructor() : Link {
    private val inbox = ConcurrentLinkedQueue<Message>()
    private lateinit var peer: LocalLink

    @Volatile
    override var isOpen = true
        private set

    override fun send(message: Message) {
        // Through the codec, so tests exercise exactly what the socket would carry.
        if (isOpen && peer.isOpen) Codec.decode(Codec.encode(message))?.let { peer.inbox.add(it) }
    }

    override fun poll(): Message? = inbox.poll()

    override fun close() {
        isOpen = false
        peer.isOpen = false
    }

    companion object {
        fun pair(): Pair<LocalLink, LocalLink> {
            val a = LocalLink()
            val b = LocalLink()
            a.peer = b
            b.peer = a
            return a to b
        }
    }
}
