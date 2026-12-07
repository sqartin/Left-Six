package com.pacenote.online.mqtt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MqttCodecTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test
    fun `remaining length is seven bits a byte, low first`() {
        val cases = mapOf(
            0 to bytes(0x00),
            127 to bytes(0x7F),
            128 to bytes(0x80, 0x01),
            321 to bytes(0xC1, 0x02),
            16_383 to bytes(0xFF, 0x7F),
            16_384 to bytes(0x80, 0x80, 0x01),
            2_097_151 to bytes(0xFF, 0xFF, 0x7F),
            2_097_152 to bytes(0x80, 0x80, 0x80, 0x01),
            268_435_455 to bytes(0xFF, 0xFF, 0xFF, 0x7F),
        )
        for ((value, encoded) in cases) {
            assertArrayEquals("encode $value", encoded, MqttCodec.encodeLength(value))
            assertEquals("decode $value", value to encoded.size, MqttCodec.decodeLength(encoded, 0))
            // Read from the middle of a buffer too.
            val padded = bytes(0x30) + encoded + bytes(0x99)
            assertEquals(value to encoded.size, MqttCodec.decodeLength(padded, 1))
        }
    }

    @Test
    fun `remaining length out of range or cut short is refused`() {
        for (bad in listOf(-1, 268_435_456)) {
            try {
                MqttCodec.encodeLength(bad)
                fail("encoded $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
        assertNull(MqttCodec.decodeLength(bytes(0x80, 0x80), 0))
        assertNull(MqttCodec.decodeLength(bytes(), 0))
        try {
            MqttCodec.decodeLength(bytes(0xFF, 0xFF, 0xFF, 0xFF, 0x01), 0)
            fail("five length bytes")
        } catch (_: MqttProtocolException) {
        }
    }

    @Test
    fun `CONNECT carries clean session, keep-alive, client id and a retained will, byte for byte`() {
        val packet = MqttPacket.Connect("pnr-ab", 20, cleanSession = true, will = MqttPacket.Will("t/p", bytes(), retain = true))
        val expected = bytes(
            0x10, 25,
            0, 4, 'M'.code, 'Q'.code, 'T'.code, 'T'.code, 4,
            0x02 or 0x04 or 0x20, 0, 20,
            0, 6, 'p'.code, 'n'.code, 'r'.code, '-'.code, 'a'.code, 'b'.code,
            0, 3, 't'.code, '/'.code, 'p'.code,
            0, 0,
        )
        assertArrayEquals(expected, MqttCodec.encode(packet))
        val back = MqttReader().feed(expected).single() as MqttPacket.Connect
        assertEquals("pnr-ab", back.clientId)
        assertEquals(20, back.keepAliveSeconds)
        assertTrue(back.cleanSession)
        assertEquals("t/p", back.will!!.topic)
        assertTrue(back.will!!.retain)
        // No will: only the clean-session flag.
        assertEquals(0x02, MqttCodec.encode(MqttPacket.Connect("x", 5))[9].toInt())
    }

    @Test
    fun `SUBSCRIBE has the reserved flags and asks for QoS 0 on each topic`() {
        val encoded = MqttCodec.encode(MqttPacket.Subscribe(7, listOf("a/b", "c")))
        assertArrayEquals(bytes(0x82, 12, 0, 7, 0, 3, 'a'.code, '/'.code, 'b'.code, 0, 0, 1, 'c'.code, 0), encoded)
        assertEquals(MqttPacket.Subscribe(7, listOf("a/b", "c")), MqttReader().feed(encoded).single())
        assertEquals(0xA2, MqttCodec.encode(MqttPacket.Unsubscribe(1, listOf("a")))[0].toInt() and 0xFF)
    }

    @Test
    fun `PUBLISH round trip, retained or not, with a payload big enough for a two-byte length`() {
        for (retain in listOf(false, true)) {
            val payload = ByteArray(300) { (it * 7).toByte() }
            val encoded = MqttCodec.encode(MqttPacket.Publish("pnrally/v1/x/h", payload, retain))
            assertEquals(if (retain) 0x31 else 0x30, encoded[0].toInt() and 0xFF)
            val back = MqttReader().feed(encoded).single() as MqttPacket.Publish
            assertEquals("pnrally/v1/x/h", back.topic)
            assertArrayEquals(payload, back.payload)
            assertEquals(retain, back.retain)
            assertEquals(0, back.qos)
        }
        // An empty retained publish (how a retained message is cleared).
        val clear = MqttReader().feed(MqttCodec.encode(MqttPacket.Publish("t", ByteArray(0), retain = true))).single() as MqttPacket.Publish
        assertEquals(0, clear.payload.size)
        assertTrue(clear.retain)
    }

    @Test
    fun `a QoS 1 publish from the broker is read with its packet id`() {
        val encoded = MqttCodec.encode(MqttPacket.Publish("t", bytes(1, 2), qos = 1, packetId = 0x1234))
        assertArrayEquals(bytes(0x32, 7, 0, 1, 't'.code, 0x12, 0x34, 1, 2), encoded)
        val back = MqttReader().feed(encoded).single() as MqttPacket.Publish
        assertEquals(1, back.qos)
        assertEquals(0x1234, back.packetId)
        assertArrayEquals(bytes(1, 2), back.payload)
    }

    @Test
    fun `broker answers decode`() {
        val reader = MqttReader()
        assertEquals(MqttPacket.ConnAck(false, 0), reader.feed(bytes(0x20, 2, 0, 0)).single())
        assertEquals(MqttPacket.ConnAck(true, 5), reader.feed(bytes(0x20, 2, 1, 5)).single())
        assertEquals(MqttPacket.SubAck(9, listOf(0, 0x80)), reader.feed(bytes(0x90, 4, 0, 9, 0, 0x80)).single())
        assertEquals(MqttPacket.UnsubAck(3), reader.feed(bytes(0xB0, 2, 0, 3)).single())
        assertEquals(MqttPacket.PingResp, reader.feed(bytes(0xD0, 0)).single())
        assertArrayEquals(bytes(0xC0, 0), MqttCodec.encode(MqttPacket.PingReq))
        assertArrayEquals(bytes(0xE0, 0), MqttCodec.encode(MqttPacket.Disconnect))
        assertArrayEquals(bytes(0x40, 2, 0x12, 0x34), MqttCodec.encode(MqttPacket.PubAck(0x1234)))
    }

    @Test
    fun `packets split across frames, and several in one frame, all come out whole`() {
        val stream = MqttCodec.encode(MqttPacket.Publish("a", ByteArray(200) { it.toByte() })) +
            bytes(0xD0, 0) +
            MqttCodec.encode(MqttPacket.Publish("b", bytes(42), retain = true)) +
            bytes(0x90, 3, 0, 1, 0)
        // Every way of cutting it in two, and byte by byte.
        for (cut in 0..stream.size) {
            val reader = MqttReader()
            val out = reader.feed(stream.copyOfRange(0, cut)) + reader.feed(stream.copyOfRange(cut, stream.size))
            assertEquals("cut at $cut", 4, out.size)
        }
        val reader = MqttReader()
        val out = stream.flatMap { reader.feed(byteArrayOf(it)) }
        assertEquals(listOf("a", "PingResp", "b", "SubAck"), out.map { (it as? MqttPacket.Publish)?.topic ?: it.javaClass.simpleName })
        assertEquals(200, (out[0] as MqttPacket.Publish).payload.size)
    }

    @Test
    fun `malformed packets are refused, not misread`() {
        for (bad in listOf(
            bytes(0x36, 3, 0, 1, 't'.code), // QoS 3
            bytes(0x30, 2, 0, 9), // topic longer than the packet
            bytes(0x20, 1, 0), // CONNACK cut short
            bytes(0xF0, 0), // reserved type
        )) {
            try {
                MqttReader().feed(bad)
                fail("read ${bad.joinToString { "%02x".format(it) }}")
            } catch (_: MqttProtocolException) {
            }
        }
        try {
            MqttReader(maxPacket = 100).feed(bytes(0x30, 0xC8, 0x01))
            fail("oversize")
        } catch (_: MqttProtocolException) {
        }
    }
}
