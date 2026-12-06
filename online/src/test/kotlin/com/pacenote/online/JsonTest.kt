package com.pacenote.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JsonTest {
    @Test
    fun `encodes flat objects in insertion order`() {
        assertEquals(
            """{"t":"join","v":1,"code":"ABCDE","name":"Ann"}""",
            Json.encode(linkedMapOf("t" to "join", "v" to 1, "code" to "ABCDE", "name" to "Ann")),
        )
        assertEquals("""{"a":true,"b":false,"c":null,"d":2.5,"e":-7}""",
            Json.encode(linkedMapOf("a" to true, "b" to false, "c" to null, "d" to 2.5, "e" to -7L)))
        assertEquals("{}", Json.encode(emptyMap()))
    }

    @Test
    fun `escapes strings`() {
        assertEquals("""{"name":"a\"b\\c\nd\te\u0001é"}""", Json.encode(mapOf("name" to "a\"b\\c\nd\te\u0001é")))
    }

    @Test
    fun `encodes a nested object`() {
        assertEquals("""{"peer":{"name":"Bo","online":true}}""",
            Json.encode(mapOf("peer" to linkedMapOf("name" to "Bo", "online" to true))))
    }

    @Test
    fun `parses the room reply`() {
        val m = Json.parse(
            """{"t":"room","code":"K7QMX","token":"00ff","seat":1,"resumed":false,"peer":{"name":"Ann","online":true}}""",
        )!!
        assertEquals("room", m["t"])
        assertEquals("K7QMX", m["code"])
        assertEquals(1.0, m["seat"])
        assertEquals(false, m["resumed"])
        assertEquals(mapOf("name" to "Ann", "online" to true), m["peer"])
    }

    @Test
    fun `parses null, whitespace, numbers and escapes`() {
        val m = Json.parse(""" { "peer" : null , "n" : -12.5e1 , "s" : "x\"\\\/\n\u00e9\ud83d\ude00" , "z":0 } """)!!
        assertEquals(true, m.containsKey("peer"))
        assertNull(m["peer"])
        assertEquals(-125.0, m["n"])
        assertEquals("x\"\\/\né\uD83D\uDE00", m["s"])
        assertEquals(0.0, m["z"])
    }

    @Test
    fun `parses arrays inside objects`() {
        assertEquals(mapOf("a" to listOf(1.0, "x", null, emptyList<Any?>())), Json.parse("""{"a":[1,"x",null,[]]}"""))
    }

    @Test
    fun `round trips`() {
        val m = linkedMapOf<String, Any?>("t" to "x", "name" to "Zoë \"Q\" \\ \u0007", "peer" to mapOf("online" to false))
        assertEquals(m, Json.parse(Json.encode(m)))
    }

    @Test
    fun `rejects anything that is not one well-formed object`() {
        for (bad in listOf(
            "", "  ", "[]", "1", "\"x\"", "null", "{", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "{a:1}", "{\"a\":1} x",
            "{\"a\":tru}", "{\"a\":\"x}", "{\"a\":\"\\q\"}", "{\"a\":\"\\u12\"}", "{\"a\":01x}", "{\"a\":-}", "{\"a\":[1,}",
        )) {
            assertNull("should reject: $bad", Json.parse(bad))
        }
    }

    @Test
    fun `survives deep nesting without blowing the stack`() {
        assertNull(Json.parse("{\"a\":" + "[".repeat(100_000)))
    }
}
