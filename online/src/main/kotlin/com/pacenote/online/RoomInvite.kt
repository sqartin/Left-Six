package com.pacenote.online

/**
 * The message one phone sends the other to bring them into a room: the room code and the room
 * server in one line of text, so the second phone needs nothing typed. Reading one back is
 * forgiving, because it arrives through whatever chat app the players use: the whole message,
 * the code alone, the server alone, extra lines, other words around it.
 */
object RoomInvite {
    /** What was found in a pasted text: the room code (upper case) and the server (as [RelayUrl.display]). */
    data class Found(val code: String?, val server: String?)

    /** The first line names the room and its server; the second says what to do with it. */
    fun text(code: String, server: String): String {
        val where = RelayUrl.display(server) ?: server.trim()
        return "Pacenote Rally room ${code.uppercase()} on $where\n" +
            "In the app: Online co-op, paste this whole message into the room code box and tap Join."
    }

    private val ROOM = Regex("(?i)\\broom\\s*(?:code)?\\s*[:#]?\\s*([a-z0-9]{5})\\b")
    private val CODE_ONLY = Regex("[A-Za-z0-9]{5}")
    private val LINK_CODE = Regex("(?i)[?&#](?:room|code)=([a-z0-9]{5})\\b")
    private val IPV4 = Regex("\\d{1,3}(\\.\\d{1,3}){3}")
    private val NAME = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)*\\.[a-z]{2,}")

    fun parse(text: String): Found {
        val trimmed = text.trim()
        val code = ROOM.find(trimmed)?.groupValues?.get(1)
            ?: LINK_CODE.find(trimmed)?.groupValues?.get(1)
            ?: trimmed.filterNot { it.isWhitespace() }.takeIf { CODE_ONLY.matches(it) }
        return Found(code?.uppercase(), serverIn(trimmed))
    }

    /**
     * The room server named somewhere in [text], as [RelayUrl.display]; or, if no word in it looks
     * like an address, the whole text read as one word (it may have been typed with stray spaces).
     * A bare name without a dot (`myrelay`) is not taken from a pasted text; [RelayUrl] still takes
     * it typed into the server box.
     */
    fun serverIn(text: String): String? {
        for (word in text.split(Regex("\\s+"))) {
            val token = word.trim('"', '\'', '<', '>', '(', ')', '[', ']', '`', '“', '”', '‘', '’')
                .trimEnd('.', ',', ';', '!', '?', ':')
            if (looksLikeServer(token)) return RelayUrl.display(token)
        }
        // Typed with stray spaces ("name. onrender. com"): read as one, if it is then an address.
        val whole = text.filterNot { it.isWhitespace() }.trimEnd('.', ',', ';', '!', '?', ':')
        return if (looksLikeServer(whole)) RelayUrl.display(whole) else null
    }

    private fun looksLikeServer(token: String): Boolean {
        val url = RelayUrl.normalize(token) ?: return false
        if (token.contains("://")) return true
        val authority = url.substringAfter("://").substringBefore('/')
        val host = if (authority.lastIndexOf(':') > authority.lastIndexOf(']')) authority.substringBeforeLast(':') else authority
        return IPV4.matches(host) || NAME.matches(host) || (host == "localhost" && authority != host)
    }
}
