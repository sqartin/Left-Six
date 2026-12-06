package com.pacenote.rally.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.pacenote.core.net.Address

/**
 * Lets a joining phone find a hosting one on the same Wi-Fi without anyone typing an address,
 * using Android's built-in service discovery. If the network blocks it, the address typed by
 * hand still works.
 */
class Discovery(context: Context) {
    data class Found(val name: String, val address: Address)

    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private var registration: NsdManager.RegistrationListener? = null
    private var search: NsdManager.DiscoveryListener? = null
    private var onChange: ((List<Found>) -> Unit)? = null
    private val found = LinkedHashMap<String, Found>()
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun advertise(port: Int) {
        stopAdvertising()
        val manager = nsd ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Pacenote on ${Build.MODEL}"
            serviceType = SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            registration = listener
        } catch (_: RuntimeException) {
            // Discovery is a convenience; hosting still works by address.
        }
    }

    fun stopAdvertising() {
        val listener = registration ?: return
        registration = null
        try {
            nsd?.unregisterService(listener)
        } catch (_: RuntimeException) {
        }
    }

    /** Starts looking for hosts; [onChange] gets the current list, on the main thread, as it changes. */
    fun search(onChange: (List<Found>) -> Unit) {
        stopSearch()
        val manager = nsd ?: return
        this.onChange = onChange
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                main.post { if (search === this) enqueue(info) }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                main.post {
                    if (search === this && found.remove(info.serviceName) != null) publish()
                }
            }
        }
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            search = listener
        } catch (_: RuntimeException) {
        }
    }

    fun stopSearch() {
        val listener = search ?: return
        search = null
        onChange = null
        found.clear()
        toResolve.clear()
        try {
            nsd?.stopServiceDiscovery(listener)
        } catch (_: RuntimeException) {
        }
    }

    // Older Android versions refuse to resolve two services at once, so they queue up.
    private fun enqueue(info: NsdServiceInfo) {
        toResolve += info
        resolveNext()
    }

    private fun resolveNext() {
        if (resolving) return
        val manager = nsd ?: return
        val info = toResolve.removeFirstOrNull() ?: return
        val owner = search
        resolving = true
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                main.post {
                    resolving = false
                    resolveNext()
                }
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                val host = resolved.host?.hostAddress
                main.post {
                    resolving = false
                    if (host != null && search === owner && owner != null) {
                        found[resolved.serviceName] = Found(resolved.serviceName, Address(host, resolved.port))
                        publish()
                    }
                    resolveNext()
                }
            }
        }
        try {
            @Suppress("DEPRECATION")
            manager.resolveService(info, listener)
        } catch (_: RuntimeException) {
            resolving = false
        }
    }

    private fun publish() {
        onChange?.invoke(found.values.toList())
    }

    private companion object {
        const val SERVICE_TYPE = "_pacenote._tcp."
    }
}
