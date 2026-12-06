package com.pacenote.rally.net

import android.os.Handler
import android.os.Looper
import com.pacenote.core.net.Address
import com.pacenote.core.net.TcpLink
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException

/** The bits of local networking that need a thread or the device's interfaces. */
object Lan {
    private const val CONNECT_TIMEOUT_MS = 4000
    private val main = Handler(Looper.getMainLooper())

    /** This device's address on the local network, or null if it is not on one. */
    fun localAddress(): String? {
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: SocketException) {
            emptyList()
        }
        var fallback: String? = null
        for (network in interfaces) {
            val usable = try {
                network.isUp && !network.isLoopback
            } catch (_: SocketException) {
                false
            }
            if (!usable) continue
            for (address in network.inetAddresses) {
                if (address !is Inet4Address || !address.isSiteLocalAddress) continue
                // Prefer Wi-Fi over anything else that happens to be up, such as a VPN.
                if (network.name.startsWith("wlan")) return address.hostAddress
                if (fallback == null) fallback = address.hostAddress
            }
        }
        return fallback
    }

    /** Dials [address] off the main thread; [done] gets the link, or null, back on it. */
    fun connect(address: Address, done: (TcpLink?) -> Unit) {
        Thread({
            val link = try {
                TcpLink.connect(address.host, address.port, CONNECT_TIMEOUT_MS)
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            main.post { done(link) }
        }, "lan-connect").apply { isDaemon = true }.start()
    }
}
