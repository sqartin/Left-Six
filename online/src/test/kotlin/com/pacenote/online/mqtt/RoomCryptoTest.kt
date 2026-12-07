package com.pacenote.online.mqtt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomCryptoTest {
    private val room = RoomCrypto("k7qpz")
    private val topic = "pnrally/v1/${room.roomId}/h"
    private val plain = "G12345678{\"t\":\"snap\"}".toByteArray()

    @Test
    fun `sealed payloads open again with the same code and topic`() {
        val sealed = room.seal(plain, topic)
        assertEquals(1 + 12 + plain.size + 16, sealed.size)
        assertArrayEquals(plain, room.open(sealed, topic))
        assertArrayEquals(plain, RoomCrypto(" K7QPZ ").open(sealed, topic))
        assertArrayEquals(ByteArray(0), room.open(room.seal(ByteArray(0), topic), topic))
    }

    @Test
    fun `every message has its own nonce`() {
        val a = room.seal(plain, topic)
        val b = room.seal(plain, topic)
        assertFalse(a.copyOfRange(1, 13).contentEquals(b.copyOfRange(1, 13)))
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun `any change, another room, or another topic is rejected`() {
        val sealed = room.seal(plain, topic)
        for (i in sealed.indices) {
            val bent = sealed.copyOf()
            bent[i] = (bent[i].toInt() xor 0x01).toByte()
            assertNull("byte $i flipped", room.open(bent, topic))
        }
        assertNull(room.open(sealed.copyOf(sealed.size - 1), topic))
        assertNull(room.open(ByteArray(5), topic))
        assertNull(room.open(ByteArray(0), topic))
        assertNull(RoomCrypto("K7QPY").open(sealed, topic))
        assertNull(room.open(sealed, "pnrally/v1/${room.roomId}/p"))
    }

    @Test
    fun `the room id hides the code and is the same on both phones`() {
        assertEquals(24, room.roomId.length)
        assertTrue(room.roomId.all { it in "0123456789abcdef" })
        assertEquals(room.roomId, RoomCrypto("K7QPZ").roomId)
        assertNotEquals(room.roomId, RoomCrypto("K7QPY").roomId)
        assertFalse(room.roomId.contains("k7qpz", ignoreCase = true))
        assertFalse(String(room.seal(plain, topic), Charsets.ISO_8859_1).contains("snap"))
    }
}
