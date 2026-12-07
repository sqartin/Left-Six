package com.pacenote.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomCodeTest {
    @Test
    fun `codes are five unambiguous characters whose first names the service`() {
        for (slot in 0 until RoomCode.SLOTS) {
            repeat(200) {
                val code = RoomCode.random(slot)
                assertTrue(code, RoomCode.isValid(code))
                assertEquals(code, slot, RoomCode.slot(code))
                assertFalse(code.any { it in "IO01" })
            }
        }
        assertEquals(0, RoomCode.slot("ABCDE"))
        assertEquals(1, RoomCode.slot("K7QPZ"))
        assertEquals(2, RoomCode.slot("ZZZZZ"))
        assertEquals(3, RoomCode.slot("9ABCD"))
    }

    @Test
    fun `the shared message is plain and reads back`() {
        assertEquals("Pacenote Rally room code: K7QPZ", RoomCode.shareText("k7qpz"))
        assertEquals("K7QPZ", RoomCode.parse(RoomCode.shareText("K7QPZ")))
    }

    @Test
    fun `what people type or paste gives the code`() {
        assertEquals("K7QPZ", RoomCode.parse("k7qpz"))
        assertEquals("K7QPZ", RoomCode.parse("  K7 QPZ \n"))
        assertEquals("K7QPZ", RoomCode.parse("[12:01] Ada: Pacenote Rally room code: K7QPZ"))
        assertEquals("K7QPZ", RoomCode.parse("oda kodu: k7qpz gel!"))
        assertEquals("K7QPZ", RoomCode.parse("join me, K7QPZ"))
        assertNull(RoomCode.parse(""))
        assertNull(RoomCode.parse("Pacenote Rally"))
        assertNull(RoomCode.parse("K7QP"))
        assertFalse(RoomCode.isValid("HELLO"))
    }
}
