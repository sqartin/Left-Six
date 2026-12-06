package com.pacenote.core.net

/** Where a host can be reached, as typed by a player or shown on the host's screen. */
data class Address(val host: String, val port: Int) {

    override fun toString(): String = if (port == LinkHost.DEFAULT_PORT) host else "$host:$port"

    companion object {
        /** Reads "192.168.1.20" or "192.168.1.20:47800". Null if it is not an address. */
        fun parse(text: String): Address? {
            val parts = text.split(':')
            val host = parts[0].trim()
            if (host.isEmpty() || parts.size > 2) return null
            if (parts.size == 1) return Address(host, LinkHost.DEFAULT_PORT)
            val port = parts[1].trim().toIntOrNull() ?: return null
            return if (port in 1..65535) Address(host, port) else null
        }
    }
}
