package com.pacenote.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechQueueTest {

    private fun SpeechQueue.say(text: String, at: Long, urgent: Boolean = false) = offer(text, 1f, 1f, urgent, at)

    @Test fun firstNoteIsSpokenImmediatelyWithoutFlushing() {
        val q = SpeechQueue()
        val item = q.say("left three", 0)!!
        assertEquals("left three", item.text)
        assertFalse(item.urgent)
        assertTrue(q.isCurrent(item.id))
    }

    @Test fun notesQueueInOrderBehindTheCurrentOne() {
        val q = SpeechQueue()
        val a = q.say("a", 0)!!
        assertNull(q.say("b", 100))
        assertNull(q.say("c", 200))
        assertEquals(2, q.pending)
        val b = q.finished(a.id, 900)!!
        assertEquals("b", b.text)
        assertEquals("c", q.finished(b.id, 1800)!!.text)
        assertEquals(0, q.pending)
    }

    @Test fun staleNotesAreDroppedRatherThanSpokenLate() {
        val q = SpeechQueue(maxAgeMs = 2500)
        val a = q.say("long sentence", 0)!!
        assertNull(q.say("stale", 100))
        assertNull(q.say("also stale", 400))
        assertNull(q.say("fresh", 2000))
        // The long sentence ends 3 s in: the two early notes are more than 2.5 s old.
        val next = q.finished(a.id, 3000)!!
        assertEquals("fresh", next.text)
        assertNull(q.finished(next.id, 3500))
    }

    @Test fun everythingStaleMeansSilence() {
        val q = SpeechQueue()
        val a = q.say("a", 0)!!
        assertNull(q.say("b", 10))
        assertNull(q.finished(a.id, 5000))
        // And the queue is idle again afterwards.
        assertNotNull(q.say("c", 5001))
    }

    @Test fun urgentFlushesTheQueueAndInterrupts() {
        val q = SpeechQueue()
        val a = q.say("a", 0)!!
        assertNull(q.say("b", 10))
        val u = q.say("CAUTION", 20, urgent = true)!!
        assertTrue(u.urgent)
        assertEquals(0, q.pending)
        assertTrue(q.isCurrent(u.id))
        // The interrupted utterance's late callback must not start anything.
        assertNull(q.finished(a.id, 30))
        assertTrue(q.isCurrent(u.id))
        assertNull(q.finished(u.id, 900))
    }

    @Test fun notesAfterAnUrgentOneWaitForIt() {
        val q = SpeechQueue()
        val u = q.say("CAUTION", 0, urgent = true)!!
        assertNull(q.say("then left", 100))
        val next = q.finished(u.id, 800)!!
        assertEquals("then left", next.text)
        assertFalse(next.urgent)
    }

    @Test fun capacityDropsTheOldestWaitingNote() {
        val q = SpeechQueue(capacity = 2)
        val a = q.say("a", 0)!!
        q.say("b", 1); q.say("c", 2); q.say("d", 3)
        assertEquals(2, q.pending)
        assertEquals("c", q.finished(a.id, 10)!!.text)
    }

    @Test fun aLostCallbackCannotJamTheVoice() {
        val q = SpeechQueue(stuckMs = 8000)
        q.say("never finishes", 0)!!
        assertNull(q.say("waits", 1000)) // will be stale by then
        // 9 s later the engine has clearly lost it: the new note goes out, flushing the engine.
        val item = q.say("after the jam", 9000)!!
        assertEquals("after the jam", item.text)
        assertTrue("must flush the engine", item.urgent)
        assertEquals(0, q.pending)
    }

    @Test fun clearForgetsTheCurrentUtterance() {
        val q = SpeechQueue()
        val a = q.say("a", 0)!!
        q.say("b", 1)
        q.clear()
        assertFalse(q.isCurrent(a.id))
        assertNull(q.finished(a.id, 5))
        assertEquals("c", q.say("c", 6)!!.text)
    }

    @Test fun idsAreUnique() {
        val q = SpeechQueue()
        val ids = HashSet<String>()
        var now = 0L
        repeat(200) {
            val item = q.say("n$it", now, urgent = true)!!
            assertTrue(ids.add(item.id))
            now += 10
        }
    }

    @Test fun concurrentOffersAndCallbacksKeepItConsistent() {
        val q = SpeechQueue()
        val threads = (0 until 4).map { t ->
            Thread {
                for (i in 0 until 20_000) {
                    val item = q.offer("x", 1f, 1f, i % 13 == 0, i.toLong())
                    if (item != null && i % 2 == 0) q.finished(item.id, i.toLong())
                    if (i % 501 == t) q.clear()
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(q.pending <= 8)
    }
}
