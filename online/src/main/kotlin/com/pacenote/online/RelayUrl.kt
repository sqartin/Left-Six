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
        var rest = clean(input)
        if (rest.isEmpty() || rest.any { it < ' ' }) return null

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

    /**
     * What a phone's copy and paste or keyboard adds around an address, taken off: spaces
     * anywhere (some keyboards put one after every full stop), invisible characters, quotes or
     * angle brackets around it, and a full stop or comma after it.
     */
    private fun clean(input: String): String =
        input.filterNot { it.isWhitespace() || it in INVISIBLE }
            .trim('"', '\'', '<', '>', '(', ')', '`', '“', '”', '‘', '’')
            .trimEnd('.', ',', ';', '!')

    private const val INVISIBLE = "\u200B\u200C\u200D\u2060\uFEFF\u00AD"

    /**
     * The address as a person reads it and the way to give it to someone else: `name.onrender.com`
     * for the usual secure server, `192.168.1.20:8080` for a local one; anything unusual keeps its
     * scheme and path, so [normalize] turns it back into the same address. Null if not an address.
     */
    fun display(input: String): String? {
        val url = normalize(input) ?: return null
        val secure = url.startsWith("wss://")
        val rest = url.substringAfter("://")
        val authority = rest.substringBefore('/')
        val path = "/" + rest.substringAfter('/', "")
        val host = authority.substringBeforeLast(':').takeIf { authority.lastIndexOf(':') > authority.lastIndexOf(']') } ?: authority
        val plainByDefault = host == "localhost" || IPV4.matches(host) || IPV6.matches(host)
        return if (path == "/ws" && secure != plainByDefault) authority
        else (if (secure) "https://" else "http://") + authority + (if (path == "/ws") "" else path)
    }

    /**
     * Where the relay answers "ok" to a plain web request: `https://host/health` (or `http://`
     * for a plain server), beside its socket path. Null if not an address.
     */
    fun health(input: String): String? {
        val url = normalize(input) ?: return null
        val web = (if (url.startsWith("wss://")) "https://" else "http://") + url.substringAfter("://")
        // A normalised address always has a path, so there is a slash after the authority.
        val authority = web.substring(0, web.indexOf('/', web.indexOf("://") + 3))
        val path = web.substring(authority.length)
        return authority + (if (path.endsWith("/ws")) path.dropLast(3) else "") + "/health"
    }
}
