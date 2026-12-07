package com.pacenote.online.mqtt

import java.io.ByteArrayOutputStream

/**
 * The few MQTT 3.1.1 packets a room needs, to bytes and back. QoS 0 only on the way out; a QoS 1
 * publish coming in is read (and acknowledged by [MqttClient]) all the same.
 */
sealed class MqttPacket {
    data class Connect(
        val clientId: String,
        val keepAliveSeconds: Int,
        val cleanSession: Boolean = true,
        val will: Will? = null,
    ) : MqttPacket()

    /** The Last Will: published by the broker if this client vanishes without a DISCONNECT. */
    class Will(val topic: String, val payload: ByteArray, val retain: Boolean)

    /** [returnCode] 0 is accepted; 1 to 5 are the refusals of the spec. */
    data class ConnAck(val sessionPresent: Boolean, val returnCode: Int) : MqttPacket()

    class Publish(
        val topic: String,
        val payload: ByteArray,
        val retain: Boolean = false,
        val qos: Int = 0,
        val packetId: Int = 0,
        val dup: Boolean = false,
    ) : MqttPacket()

    data class PubAck(val packetId: Int) : MqttPacket()
    data class Subscribe(val packetId: Int, val topics: List<String>) : MqttPacket()

    /** One return code per topic: 0..2 the granted QoS, 0x80 refused. */
    data class SubAck(val packetId: Int, val returnCodes: List<Int>) : MqttPacket()
    data class Unsubscribe(val packetId: Int, val topics: List<String>) : MqttPacket()
    data class UnsubAck(val packetId: Int) : MqttPacket()
    data object PingReq : MqttPacket()
    data object PingResp : MqttPacket()
    data object Disconnect : MqttPacket()

    companion object {
        const val CONNECT = 1
        const val CONNACK = 2
        const val PUBLISH = 3
        const val PUBACK = 4
        const val SUBSCRIBE = 8
        const val SUBACK = 9
        const val UNSUBSCRIBE = 10
        const val UNSUBACK = 11
        const val PINGREQ = 12
        const val PINGRESP = 13
        const val DISCONNECT = 14

        /** The largest remaining length MQTT can express: four bytes of seven bits. */
        const val MAX_REMAINING = 268_435_455
    }
}

class MqttProtocolException(message: String) : Exception(message)

object MqttCodec {

    // --- remaining length -----------------------------------------------------------------------

    /** The "remaining length" varint: seven bits a byte, low first, top bit set on all but the last. */
    fun encodeLength(length: Int): ByteArray {
        require(length in 0..MqttPacket.MAX_REMAINING) { "remaining length $length out of range" }
        val out = ByteArrayOutputStream(4)
        var x = length
        do {
            var byte = x % 128
            x /= 128
            if (x > 0) byte = byte or 0x80
            out.write(byte)
        } while (x > 0)
        return out.toByteArray()
    }

    /**
     * Reads a remaining length from [bytes] at [offset]: the value and how many bytes it took, or
     * null if [bytes] ends before it does. Throws on a fifth length byte.
     */
    fun decodeLength(bytes: ByteArray, offset: Int, end: Int = bytes.size): Pair<Int, Int>? {
        var value = 0
        var multiplier = 1
        var i = offset
        while (true) {
            if (i >= end) return null
            val byte = bytes[i].toInt() and 0xFF
            value += (byte and 0x7F) * multiplier
            i++
            if (byte and 0x80 == 0) return value to (i - offset)
            if (i - offset >= 4) throw MqttProtocolException("remaining length longer than four bytes")
            multiplier *= 128
        }
    }

    // --- encoding -------------------------------------------------------------------------------

    fun encode(packet: MqttPacket): ByteArray = when (packet) {
        is MqttPacket.Connect -> {
            val body = Body()
            body.string("MQTT")
            body.byte(4) // protocol level 3.1.1
            var flags = 0
            if (packet.cleanSession) flags = flags or 0x02
            packet.will?.let {
                flags = flags or 0x04 // will flag, QoS 0
                if (it.retain) flags = flags or 0x20
            }
            body.byte(flags)
            body.short(packet.keepAliveSeconds)
            body.string(packet.clientId)
            packet.will?.let {
                body.string(it.topic)
                body.binary(it.payload)
            }
            frame(MqttPacket.CONNECT shl 4, body)
        }
        is MqttPacket.ConnAck -> frame(MqttPacket.CONNACK shl 4, Body().apply { byte(if (packet.sessionPresent) 1 else 0); byte(packet.returnCode) })
        is MqttPacket.Publish -> {
            require(packet.qos in 0..1) { "QoS ${packet.qos} not supported" }
            var header = MqttPacket.PUBLISH shl 4
            if (packet.dup) header = header or 0x08
            header = header or (packet.qos shl 1)
            if (packet.retain) header = header or 0x01
            val body = Body()
            body.string(packet.topic)
            if (packet.qos > 0) body.short(packet.packetId)
            body.raw(packet.payload)
            frame(header, body)
        }
        is MqttPacket.PubAck -> frame(MqttPacket.PUBACK shl 4, Body().apply { short(packet.packetId) })
        is MqttPacket.Subscribe -> {
            val body = Body()
            body.short(packet.packetId)
            for (topic in packet.topics) {
                body.string(topic)
                body.byte(0) // requested QoS 0
            }
            frame((MqttPacket.SUBSCRIBE shl 4) or 0x02, body)
        }
        is MqttPacket.SubAck -> frame(MqttPacket.SUBACK shl 4, Body().apply { short(packet.packetId); packet.returnCodes.forEach { byte(it) } })
        is MqttPacket.Unsubscribe -> {
            val body = Body()
            body.short(packet.packetId)
            for (topic in packet.topics) body.string(topic)
            frame((MqttPacket.UNSUBSCRIBE shl 4) or 0x02, body)
        }
        is MqttPacket.UnsubAck -> frame(MqttPacket.UNSUBACK shl 4, Body().apply { short(packet.packetId) })
        MqttPacket.PingReq -> byteArrayOf((MqttPacket.PINGREQ shl 4).toByte(), 0)
        MqttPacket.PingResp -> byteArrayOf((MqttPacket.PINGRESP shl 4).toByte(), 0)
        MqttPacket.Disconnect -> byteArrayOf((MqttPacket.DISCONNECT shl 4).toByte(), 0)
    }

    private fun frame(header: Int, body: Body): ByteArray {
        val content = body.bytes()
        val length = encodeLength(content.size)
        val out = ByteArray(1 + length.size + content.size)
        out[0] = header.toByte()
        length.copyInto(out, 1)
        content.copyInto(out, 1 + length.size)
        return out
    }

    private class Body {
        private val out = ByteArrayOutputStream()
        fun byte(b: Int) = out.write(b and 0xFF)
        fun short(v: Int) {
            require(v in 0..0xFFFF)
            out.write(v ushr 8)
            out.write(v and 0xFF)
        }
        fun string(s: String) = binary(s.toByteArray(Charsets.UTF_8))
        fun binary(b: ByteArray) {
            short(b.size)
            out.write(b)
        }
        fun raw(b: ByteArray) = out.write(b)
        fun bytes(): ByteArray = out.toByteArray()
    }

    // --- decoding -------------------------------------------------------------------------------

    /** Reads one whole packet: [type] and [flags] from the fixed header, [body] after the length. */
    fun decode(type: Int, flags: Int, body: ByteArray): MqttPacket {
        val r = Reader(body)
        val packet = when (type) {
            MqttPacket.CONNACK -> MqttPacket.ConnAck(r.byte() and 0x01 != 0, r.byte())
            MqttPacket.PUBLISH -> {
                val qos = (flags shr 1) and 0x03
                if (qos == 3) throw MqttProtocolException("publish with QoS 3")
                val topic = r.string()
                val id = if (qos > 0) r.short() else 0
                MqttPacket.Publish(topic, r.rest(), retain = flags and 0x01 != 0, qos = qos, packetId = id, dup = flags and 0x08 != 0)
            }
            MqttPacket.PUBACK -> MqttPacket.PubAck(r.short())
            MqttPacket.SUBACK -> {
                val id = r.short()
                MqttPacket.SubAck(id, r.rest().map { it.toInt() and 0xFF })
            }
            MqttPacket.UNSUBACK -> MqttPacket.UnsubAck(r.short())
            MqttPacket.PINGREQ -> MqttPacket.PingReq
            MqttPacket.PINGRESP -> MqttPacket.PingResp
            MqttPacket.DISCONNECT -> MqttPacket.Disconnect
            MqttPacket.CONNECT -> {
                if (r.string() != "MQTT" || r.byte() != 4) throw MqttProtocolException("not MQTT 3.1.1")
                val f = r.byte()
                val keepAlive = r.short()
                val id = r.string()
                val will = if (f and 0x04 != 0) MqttPacket.Will(r.string(), r.binary(), f and 0x20 != 0) else null
                MqttPacket.Connect(id, keepAlive, f and 0x02 != 0, will)
            }
            MqttPacket.SUBSCRIBE -> {
                val id = r.short()
                val topics = ArrayList<String>()
                while (r.remaining > 0) {
                    topics += r.string()
                    r.byte()
                }
                MqttPacket.Subscribe(id, topics)
            }
            MqttPacket.UNSUBSCRIBE -> {
                val id = r.short()
                val topics = ArrayList<String>()
                while (r.remaining > 0) topics += r.string()
                MqttPacket.Unsubscribe(id, topics)
            }
            else -> throw MqttProtocolException("packet type $type")
        }
        return packet
    }

    private class Reader(private val b: ByteArray) {
        private var i = 0
        val remaining get() = b.size - i
        fun byte(): Int {
            if (i >= b.size) throw MqttProtocolException("packet ends early")
            return b[i++].toInt() and 0xFF
        }
        fun short(): Int = (byte() shl 8) or byte()
        fun binary(): ByteArray {
            val n = short()
            if (n > remaining) throw MqttProtocolException("string runs past the packet")
            return b.copyOfRange(i, i + n).also { i += n }
        }
        fun string(): String = String(binary(), Charsets.UTF_8)
        fun rest(): ByteArray = b.copyOfRange(i, b.size).also { i = b.size }
    }
}

/**
 * Cuts a byte stream into packets. WebSocket messages need not line up with packets: one message
 * may carry several, or part of one.
 */
class MqttReader(private val maxPacket: Int = 1 shl 20) {
    private var buf = ByteArray(1024)
    private var len = 0

    /** Takes in [bytes] and returns every packet now complete. Throws on a malformed stream. */
    fun feed(bytes: ByteArray): List<MqttPacket> {
        if (len + bytes.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + bytes.size))
        bytes.copyInto(buf, len)
        len += bytes.size
        val out = ArrayList<MqttPacket>(1)
        var pos = 0
        while (len - pos >= 2) {
            val header = buf[pos].toInt() and 0xFF
            val (remaining, lengthBytes) = MqttCodec.decodeLength(buf, pos + 1, len) ?: break
            if (remaining > maxPacket) throw MqttProtocolException("packet of $remaining bytes")
            val start = pos + 1 + lengthBytes
            if (len - start < remaining) break
            out += MqttCodec.decode(header ushr 4, header and 0x0F, buf.copyOfRange(start, start + remaining))
            pos = start + remaining
        }
        if (pos > 0) {
            buf.copyInto(buf, 0, pos, len)
            len -= pos
        }
        return out
    }
}
