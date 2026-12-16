package com.tyejaedon.coverscreenos.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Resolved local Wireless Debugging host/port pair. */
data class AdbEndpoint(
    val host: String,
    val port: Int,
    val serviceName: String
)

/**
 * Discovers Android 11+ Wireless Debugging services (`_adb-tls-pairing._tcp.` and
 * `_adb-tls-connect._tcp.`) via [NsdManager] (API 34+ `ServiceInfoCallback`), strictly filtering
 * resolved addresses to loopback or active local network interfaces so Cover-Screen-OS never
 * connects to another device on a shared LAN.
 */
class AdbNsdDiscoveryManager(
    context: Context
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? by lazy {
        runCatching { appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull()
    }
    private val connectivityManager: ConnectivityManager? by lazy {
        runCatching { appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }.getOrNull()
    }
    private val nsdExecutor by lazy { Executors.newSingleThreadExecutor() }

    private val _pairingEndpoint = MutableStateFlow<AdbEndpoint?>(null)
    val pairingEndpoint: StateFlow<AdbEndpoint?> = _pairingEndpoint.asStateFlow()

    private val _connectEndpoint = MutableStateFlow<AdbEndpoint?>(null)
    val connectEndpoint: StateFlow<AdbEndpoint?> = _connectEndpoint.asStateFlow()

    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private val activeServiceCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()

    /** Starts discovering `_adb-tls-pairing._tcp` endpoints on this device. */
    fun startPairingDiscovery() {
        val manager = nsdManager ?: return
        if (pairingDiscoveryListener != null) return
        val listener = createDiscoveryListener(
            serviceType = SERVICE_TYPE_PAIRING,
            onEndpointResolved = { endpoint -> _pairingEndpoint.value = endpoint },
            onEndpointLost = { name ->
                if (_pairingEndpoint.value?.serviceName == name) {
                    _pairingEndpoint.value = null
                }
            }
        )
        runCatching {
            manager.discoverServices(SERVICE_TYPE_PAIRING, NsdManager.PROTOCOL_DNS_SD, listener)
            pairingDiscoveryListener = listener
        }.onFailure { error ->
            Log.w(LOG_TAG, "Failed to start pairing NSD discovery: ${error.message}")
        }
    }

    fun stopPairingDiscovery() {
        val manager = nsdManager ?: return
        val listener = pairingDiscoveryListener ?: return
        pairingDiscoveryListener = null
        runCatching { manager.stopServiceDiscovery(listener) }
        unregisterCallbacksForType(manager, SERVICE_TYPE_PAIRING)
        _pairingEndpoint.value = null
    }

    /** Starts discovering `_adb-tls-connect._tcp` endpoints on this device. */
    fun startConnectDiscovery() {
        val manager = nsdManager ?: return
        if (connectDiscoveryListener != null) return
        val listener = createDiscoveryListener(
            serviceType = SERVICE_TYPE_CONNECT,
            onEndpointResolved = { endpoint -> _connectEndpoint.value = endpoint },
            onEndpointLost = { name ->
                if (_connectEndpoint.value?.serviceName == name) {
                    _connectEndpoint.value = null
                }
            }
        )
        runCatching {
            manager.discoverServices(SERVICE_TYPE_CONNECT, NsdManager.PROTOCOL_DNS_SD, listener)
            connectDiscoveryListener = listener
        }.onFailure { error ->
            Log.w(LOG_TAG, "Failed to start connect NSD discovery: ${error.message}")
        }
    }

    fun stopConnectDiscovery() {
        val manager = nsdManager ?: return
        val listener = connectDiscoveryListener ?: return
        connectDiscoveryListener = null
        runCatching { manager.stopServiceDiscovery(listener) }
        unregisterCallbacksForType(manager, SERVICE_TYPE_CONNECT)
    }

    /** Stops all active discovery listeners and service-info callbacks cleanly. */
    fun stopAll() {
        stopPairingDiscovery()
        stopConnectDiscovery()
        val manager = nsdManager
        if (manager != null) {
            activeServiceCallbacks.values.forEach { cb ->
                runCatching { manager.unregisterServiceInfoCallback(cb) }
            }
        }
        activeServiceCallbacks.clear()
    }

    /**
     * Resolves an active local `_adb-tls-connect._tcp` endpoint within [timeoutMs], restarting
     * discovery if needed (e.g., after Wireless Debugging port rotation).
     */
    suspend fun resolveConnectEndpoint(timeoutMs: Long = DEFAULT_RESOLVE_TIMEOUT_MS): AdbEndpoint? {
        _connectEndpoint.value?.let { return it }
        val deferred = CompletableDeferred<AdbEndpoint?>()
        val manager = nsdManager ?: return null
        val tempListener = createDiscoveryListener(
            serviceType = SERVICE_TYPE_CONNECT,
            onEndpointResolved = { endpoint ->
                _connectEndpoint.value = endpoint
                deferred.complete(endpoint)
            },
            onEndpointLost = {}
        )
        return withContext(Dispatchers.IO) {
            runCatching {
                manager.discoverServices(SERVICE_TYPE_CONNECT, NsdManager.PROTOCOL_DNS_SD, tempListener)
                withTimeoutOrNull(timeoutMs) { deferred.await() }
            }.getOrNull().also {
                runCatching { manager.stopServiceDiscovery(tempListener) }
            }
        }
    }

    private fun createDiscoveryListener(
        serviceType: String,
        onEndpointResolved: (AdbEndpoint) -> Unit,
        onEndpointLost: (String) -> Unit
    ): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val manager = nsdManager ?: return
                val key = "$serviceType|${serviceInfo.serviceName}"
                if (activeServiceCallbacks.containsKey(key)) return

                val callback = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                        activeServiceCallbacks.remove(key)
                    }

                    override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                        val endpoint = extractLocalEndpoint(updatedInfo)
                        if (endpoint != null) {
                            onEndpointResolved(endpoint)
                        }
                    }

                    override fun onServiceLost() {
                        onEndpointLost(serviceInfo.serviceName)
                    }

                    override fun onServiceInfoCallbackUnregistered() {
                        activeServiceCallbacks.remove(key)
                    }
                }
                activeServiceCallbacks[key] = callback
                runCatching {
                    manager.registerServiceInfoCallback(serviceInfo, nsdExecutor, callback)
                }.onFailure {
                    activeServiceCallbacks.remove(key)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val key = "$serviceType|${serviceInfo.serviceName}"
                activeServiceCallbacks.remove(key)?.let { cb ->
                    runCatching { nsdManager?.unregisterServiceInfoCallback(cb) }
                }
                onEndpointLost(serviceInfo.serviceName)
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
    }

    private fun unregisterCallbacksForType(manager: NsdManager, serviceType: String) {
        val prefix = "$serviceType|"
        val matching = activeServiceCallbacks.keys.filter { it.startsWith(prefix) }
        for (key in matching) {
            activeServiceCallbacks.remove(key)?.let { cb ->
                runCatching { manager.unregisterServiceInfoCallback(cb) }
            }
        }
    }

    private fun extractLocalEndpoint(info: NsdServiceInfo): AdbEndpoint? {
        val port = info.port
        if (port !in 1..65535) return null
        val localAddresses = collectLocalDeviceAddresses()
        val addresses = info.hostAddresses
        val matched = selectBestLocalAddress(addresses, localAddresses) ?: return null
        val host = matched.hostAddress ?: return null
        return AdbEndpoint(host = host, port = port, serviceName = info.serviceName)
    }

    private fun collectLocalDeviceAddresses(): Set<InetAddress> {
        val result = HashSet<InetAddress>()
        connectivityManager?.let { cm ->
            runCatching {
                val activeNet = cm.activeNetwork
                if (activeNet != null) {
                    cm.getLinkProperties(activeNet)?.linkAddresses?.forEach { linkAddr ->
                        result += linkAddr.address
                    }
                }
            }
        }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    result += addrs.nextElement()
                }
            }
        }
        return result
    }

    companion object {
        private const val LOG_TAG = "AdbNsdDiscovery"
        const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp"
        const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp"
        private const val DEFAULT_RESOLVE_TIMEOUT_MS = 1_500L

        internal fun selectBestLocalAddress(
            candidates: List<InetAddress>,
            localInterfaceAddresses: Set<InetAddress> = emptySet()
        ): InetAddress? {
            if (candidates.isEmpty()) return null
            val verified = candidates.filter { addr ->
                isSameDeviceAddress(addr, localInterfaceAddresses)
            }
            if (verified.isEmpty()) return null
            return verified.firstOrNull { it.isLoopbackAddress && it is Inet4Address }
                ?: verified.firstOrNull { it is Inet4Address }
                ?: verified.firstOrNull()
        }

        /** Pure-address helper testable without Android framework objects. */
        internal fun isSameDeviceAddress(
            candidate: InetAddress,
            localInterfaceAddresses: Set<InetAddress>
        ): Boolean {
            if (candidate.isLoopbackAddress) return true
            return localInterfaceAddresses.any { local ->
                local.address.contentEquals(candidate.address)
            }
        }
    }
}
