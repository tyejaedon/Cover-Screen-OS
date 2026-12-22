package com.tyejaedon.coverscreenos.launch

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.tyejaedon.coverscreenos.adb.AdbEndpoint
import com.tyejaedon.coverscreenos.adb.AdbKeyVault
import com.tyejaedon.coverscreenos.adb.AdbNsdDiscoveryManager
import com.tyejaedon.coverscreenos.adb.AdbPersistentShellSession
import com.tyejaedon.coverscreenos.adb.AdbVaultSnapshot
import com.tyejaedon.coverscreenos.adb.pairing.AdbPairingClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tier 2 zero-external-app transport powered by Cover-Screen-OS's built-in Wireless ADB client
 * ([AdbKeyVault] + [AdbNsdDiscoveryManager] + [AdbPairingClient] + [AdbPersistentShellSession]).
 */
class AdbWirelessLaunchTransport(
    context: Context
) : CoverLaunchTransport, PrivilegedCoverCapabilities {

    override val tier: LaunchTransportTier = LaunchTransportTier.ADB_WIRELESS

    private val appContext = context.applicationContext
    val keyVault = AdbKeyVault(appContext)
    val nsdDiscovery = AdbNsdDiscoveryManager(appContext)
    private val pairingClient = AdbPairingClient(keyVault)
    private val shellSession = AdbPersistentShellSession(keyVault)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var idleCloseJob: Job? = null

    data class WirelessAdbState(
        val vaultSnapshot: AdbVaultSnapshot = AdbVaultSnapshot(),
        val isConnected: Boolean = false,
        val isConnecting: Boolean = false,
        val isPairingDiscoveryActive: Boolean = false,
        val pairingEndpoint: AdbEndpoint? = null,
        val connectEndpoint: AdbEndpoint? = null,
        val lastError: String? = null
    ) {
        val isPaired: Boolean get() = vaultSnapshot.isPaired
    }

    private val _state = MutableStateFlow(WirelessAdbState())
    val state: StateFlow<WirelessAdbState> = _state.asStateFlow()

    init {
        scope.launch {
            nsdDiscovery.pairingEndpoint.collect { endpoint ->
                _state.update { it.copy(pairingEndpoint = endpoint) }
            }
        }
        scope.launch {
            nsdDiscovery.connectEndpoint.collect { endpoint ->
                _state.update { it.copy(connectEndpoint = endpoint) }
            }
        }
        scope.launch {
            refreshVaultState()
        }
    }

    suspend fun refreshVaultState(): AdbVaultSnapshot {
        val snapshot = keyVault.readSnapshot()
        _state.update {
            it.copy(
                vaultSnapshot = snapshot,
                isConnected = shellSession.isConnected
            )
        }
        return snapshot
    }

    override fun isReady(context: Context): Boolean {
        return shellSession.isConnected || _state.value.isPaired
    }

    fun startPairingFlow() {
        nsdDiscovery.startPairingDiscovery()
        nsdDiscovery.startConnectDiscovery()
        _state.update { it.copy(isPairingDiscoveryActive = true, lastError = null) }
    }

    fun stopPairingFlow() {
        nsdDiscovery.stopPairingDiscovery()
        _state.update { it.copy(isPairingDiscoveryActive = false) }
    }

    suspend fun submitPairingCode(code: String): AdbPairingClient.PairingResult {
        val cleanCode = code.trim()
        val endpoint = nsdDiscovery.pairingEndpoint.value
            ?: withContext(Dispatchers.IO) {
                nsdDiscovery.startPairingDiscovery()
                repeat(12) {
                    nsdDiscovery.pairingEndpoint.value?.let { return@withContext it }
                    delay(200)
                }
                null
            }
            ?: return AdbPairingClient.PairingResult.Failed(
                "Wireless pairing service not found. Keep 'Pair device with pairing code' open."
            ).also { err ->
                _state.update { it.copy(lastError = err.reason) }
            }

        val result = pairingClient.pair(
            host = endpoint.host,
            port = endpoint.port,
            pairingPin = cleanCode
        )
        when (result) {
            is AdbPairingClient.PairingResult.Paired -> {
                stopPairingFlow()
                refreshVaultState()
                ensureConnected()
            }
            is AdbPairingClient.PairingResult.Failed -> {
                _state.update { it.copy(lastError = result.reason) }
            }
        }
        return result
    }

    suspend fun ensureConnected(): Boolean {
        if (shellSession.isConnected) {
            touchIdleTimer()
            return true
        }
        val snapshot = refreshVaultState()
        if (!snapshot.isPaired) return false

        _state.update { it.copy(isConnecting = true, lastError = null) }
        try {
            // Fast path: cached (host, port) from last successful session.
            val cachedHost = snapshot.lastHost
            val cachedPort = snapshot.lastConnectPort
            if (cachedHost != null && cachedPort != null) {
                if (shellSession.connect(cachedHost, cachedPort)) {
                    keyVault.updateLastEndpoint(cachedHost, cachedPort)
                    _state.update { it.copy(isConnected = true, isConnecting = false) }
                    touchIdleTimer()
                    return true
                }
            }

            // Recovery path: fresh NsdManager `_adb-tls-connect._tcp` resolution for rotated ports.
            val discovered = nsdDiscovery.resolveConnectEndpoint(timeoutMs = 1_500L, forceRefresh = true)
            if (discovered != null && shellSession.connect(discovered.host, discovered.port)) {
                keyVault.updateLastEndpoint(discovered.host, discovered.port)
                _state.update {
                    it.copy(
                        isConnected = true,
                        isConnecting = false,
                        connectEndpoint = discovered
                    )
                }
                touchIdleTimer()
                return true
            }

            _state.update {
                it.copy(
                    isConnected = false,
                    isConnecting = false,
                    lastError = "Wireless Debugging offline or disabled in Developer Options."
                )
            }
            return false
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isConnected = false,
                    isConnecting = false,
                    lastError = e.message ?: "Connection failed"
                )
            }
            return false
        }
    }

    fun preWarmIfPairedAsync() {
        scope.launch {
            val snapshot = refreshVaultState()
            if (snapshot.isPaired && !shellSession.isConnected) {
                nsdDiscovery.startConnectDiscovery()
                ensureConnected()
            }
        }
    }

    fun suspendForScreenOffOrUnfold() {
        idleCloseJob?.cancel()
        scope.launch {
            shellSession.closeGracefully()
            _state.update { it.copy(isConnected = false) }
        }
    }

    suspend fun resetPairingAndKeys() {
        idleCloseJob?.cancel()
        shellSession.closeGracefully()
        nsdDiscovery.stopAll()
        keyVault.rotateAndResetVault()
        _state.value = WirelessAdbState()
    }

    fun shutdown() {
        idleCloseJob?.cancel()
        nsdDiscovery.stopAll()
        scope.launch { shellSession.closeGracefully() }
    }

    override suspend fun launch(context: Context, request: CoverLaunchRequest): CoverLaunchOutcome {
        val snapshot = refreshVaultState()
        if (!snapshot.isPaired) {
            return CoverLaunchOutcome.TransportUnavailable(tier, "Wireless ADB not paired")
        }
        if (!ensureConnected()) {
            return CoverLaunchOutcome.TransportUnavailable(
                tier,
                _state.value.lastError ?: "Wireless Debugging unavailable"
            )
        }

        val component = request.componentName
            ?: runCatching { context.packageManager.getLaunchIntentForPackage(request.packageName)?.component }.getOrNull()
        val command = ShizukuLaunchTransport.buildStartActivityShellCommand(request, component)
        val result = executeCommand(command)
            ?: return CoverLaunchOutcome.TransportUnavailable(tier, "ADB shell stream interrupted")

        val (exitCode, output) = result
        return if (exitCode == 0 && !output.contains("Error:", ignoreCase = true)) {
            CoverLaunchOutcome.LaunchedOnCover(
                transport = tier,
                displayId = request.targetDisplayId,
                component = component,
                userId = request.userId
            )
        } else {
            Log.w(LOG_TAG, "ADB launch failed exit=$exitCode output=$output")
            CoverLaunchOutcome.BlockedByOemPolicy(
                reason = output.ifBlank { "cmd activity exited with code $exitCode" },
                attemptedTier = tier
            )
        }
    }

    override suspend fun executeCommand(command: String): Pair<Int, String>? {
        if (!ensureConnected()) return null
        val result = shellSession.executePipelined(
            command = command,
            reconnectOnFailure = {
                nsdDiscovery.resolveConnectEndpoint(timeoutMs = 1_500L, forceRefresh = true)?.also { endpoint ->
                    keyVault.updateLastEndpoint(endpoint.host, endpoint.port)
                }
            }
        )
        _state.update { it.copy(isConnected = shellSession.isConnected) }
        if (result != null) touchIdleTimer()
        return result
    }

    private fun touchIdleTimer() {
        idleCloseJob?.cancel()
        idleCloseJob = scope.launch {
            delay(IDLE_DISCONNECT_MS)
            shellSession.closeGracefully()
            _state.update { it.copy(isConnected = false) }
        }
    }

    companion object {
        private const val LOG_TAG = "AdbWirelessTransport"
        private const val IDLE_DISCONNECT_MS = 180_000L // 3 minutes idle timeout for battery savings.
    }
}
