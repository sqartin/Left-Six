package com.pacenote.online

/** Turns whatever a person might type or paste as "the server" into the relay's socket address. */
object RelayUrl {
    private val HOST = Regex("[a-z0-9]([a-z0-9.-]*[a-z0-9])?")
    private val IPV4 = Regex("\\d{1,3}(\\.\\d{1,3}){3}")
    private val IPV6 = Regex("\\[[0-9a-f:.]+]")

    /**
     * `wss://host/ws` from any of: a full `ws://` or `wss://` address, an `http://` or `https://`
     * one (plain stays plain, secure stays secure), or a bare `host[:port]`. A bare name is taken
     * to be secure, except `localhost` and numeric addresses, which have no certificate. A missing
     * path becomes `/ws`. Null if the text cannot be an address.
     */
    fun normalize(input: String): String? {
        var rest = input.trim()
        if (rest.isEmpty() || rest.any { it.isWhitespace() || it < ' ' }) return null

        var scheme: String? = null
        val mark = rest.indexOf("://")
        if (mark >= 0) {
            scheme = when (rest.substring(0, mark).lowercase()) {
                "wss", "https" -> "wss"
                "ws", "http" -> "ws"
                else -> return null
            }
            rest = rest.substring(mark + 3)
        }
        rest = rest.substringBefore('#').substringBefore('?')

        val slash = rest.indexOf('/')
        val authority = (if (slash < 0) rest else rest.substring(0, slash)).lowercase()
        val path = (if (slash < 0) "" else rest.substring(slash)).trimEnd('/').ifEmpty { "/ws" }

        val portMark = authority.lastIndexOf(':').takeIf { it > authority.lastIndexOf(']') } ?: -1
        val host = if (portMark < 0) authority else authority.substring(0, portMark)
        if (portMark >= 0) {
            val port = authority.substring(portMark + 1)
            if (port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' } || port.toInt() !in 1..65535) return null
        }
        val numeric = IPV4.matches(host) || IPV6.matches(host)
        if (!numeric && !HOST.matches(host)) return null

        if (scheme == null) scheme = if (numeric || host == "localhost") "ws" else "wss"
        return "$scheme://$authority$path"
    }
}
