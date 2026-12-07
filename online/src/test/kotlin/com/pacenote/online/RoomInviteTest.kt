package com.pacenote.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomInviteTest {
    private val server = "https://pacenote-relay-ab12.onrender.com/"

    @Test
    fun `the invite names the room and the server in its first line`() {
        val text = RoomInvite.text("abcde", server)
        assertEquals("Pacenote Rally room ABCDE on pacenote-relay-ab12.onrender.com", text.lines().first())
        assertTrue(text.contains("Join"))
    }

    @Test
    fun `the whole invite gives back the code and the server`() {
        val found = RoomInvite.parse(RoomInvite.text("K7QPZ", server))
        assertEquals("K7QPZ", found.code)
        assertEquals("pacenote-relay-ab12.onrender.com", found.server)
        assertEquals(RelayUrl.normalize(server), RelayUrl.normalize(found.server!!))
    }

    @Test
    fun `a local server survives the trip`() {
        val found = RoomInvite.parse(RoomInvite.text("ABCDE", "192.168.1.20:8080"))
        assertEquals("ABCDE", found.code)
        assertEquals("192.168.1.20:8080", found.server)
        val plain = RoomInvite.parse(RoomInvite.text("ABCDE", "http://myhost.lan:8080"))
        assertEquals("ws://myhost.lan:8080/ws", RelayUrl.normalize(plain.server!!))
    }

    @Test
    fun `the code alone is a code, in any case and with stray spaces`() {
        assertEquals(RoomInvite.Found("ABCDE", null), RoomInvite.parse("ABCDE"))
        assertEquals(RoomInvite.Found("ABCDE", null), RoomInvite.parse("  abcde\n"))
        assertEquals(RoomInvite.Found("ABCDE", null), RoomInvite.parse("AB CDE"))
    }

    @Test
    fun `chat apps mangle the message and it still reads`() {
        val cases = listOf(
            "Pacenote Rally room XY7Q2 on pacenote-relay-ab12.onrender.com",
            "pacenote rally room xy7q2 on pacenote-relay-ab12.onrender.com.",
            "[12:01] Ada: Pacenote Rally room XY7Q2 on pacenote-relay-ab12.onrender.com\nIn the app: Online co-op, paste this whole message",
            "Room code: XY7Q2 — server https://pacenote-relay-ab12.onrender.com/ (gel!)",
            "server: \"pacenote-relay-ab12.onrender.com\", room XY7Q2",
            "https://pacenote-relay-ab12.onrender.com/?room=XY7Q2",
        )
        for (text in cases) {
            val found = RoomInvite.parse(text)
            assertEquals("code in: $text", "XY7Q2", found.code)
            assertEquals("server in: $text", "pacenote-relay-ab12.onrender.com", found.server)
        }
    }

    @Test
    fun `the words of the message are not taken for a code or a server`() {
        // RALLY is five letters of the code alphabet, but it is not after "room".
        assertNull(RoomInvite.parse("Pacenote Rally").code)
        assertNull(RoomInvite.parse("Pacenote Rally room").code)
        assertNull(RoomInvite.parse("join my room please").server)
        assertNull(RoomInvite.parse("In the app: Online co-op, paste this whole message").server)
        assertEquals(RoomInvite.Found(null, "pacenote-relay-ab12.onrender.com"), RoomInvite.parse("pacenote-relay-ab12.onrender.com"))
    }

    @Test
    fun `a server typed with spaces after the dots is still found`() {
        assertEquals("pacenote-relay-ab12.onrender.com", RoomInvite.serverIn("pacenote-relay-ab12. onrender. com"))
        assertNull(RoomInvite.serverIn("room ABCDE"))
        assertNull(RoomInvite.serverIn(""))
    }
}
