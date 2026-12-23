package com.tyejaedon.coverscreenos.launch

import android.content.Context
import com.tyejaedon.coverscreenos.adb.pairing.AdbPairingClient
import com.tyejaedon.coverscreenos.adb.pairing.AdbPairingNotificationHelper
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.datastore.PreferredLaunchTransport
import com.tyejaedon.coverscreenos.models.AppModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Central singleton coordinating Cover-Screen-OS's 3-tier launch transports:
 * 1. [ShizukuLaunchTransport] (Tier 1 Binder IPC)
 * 2. [AdbWirelessLaunchTransport] (Tier 2 Built-in Wireless ADB TLS 1.3 + SPAKE2+ + `shell,v2:`)
 * 3. [NativeDisplayLaunchTransport] (Tier 3 Hardened BAL-exempt AccessibilityService fallback)
 *
 * Also manages [CoverDisplayDpiController], widget silent-bind grants (`appwidget grantbind`),
 * and One UI 8 freeform diagnostics.
 */
class CoverLaunchTransportRouter private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settingsStore = LauncherSettingsStore(appContext)

    val shizukuTransport = ShizukuLaunchTransport()
    val adbTransport = AdbWirelessLaunchTransport(appContext)
    val nativeTransport = NativeDisplayLaunchTransport()
    val dpiController = CoverDisplayDpiController(appContext)

    private val _status = MutableStateFlow(LaunchTransportStatus())
    val status: StateFlow<LaunchTransportStatus> = _status.asStateFlow()

    private val _upgradeNeededEvents = MutableSharedFlow<CoverLaunchOutcome>(extraBufferCapacity = 4)
    val upgradeNeededEvents: SharedFlow<CoverLaunchOutcome> = _upgradeNeededEvents.asSharedFlow()

    init {
        shizukuTransport.registerLifecycleListeners(appContext)
        scope.launch {
            shizukuTransport.state.collect { shizuku ->
                updateCombinedStatus(shizuku = shizuku, adb = adbTransport.state.value)
            }
        }
        scope.launch {
            adbTransport.state.collect { adb ->
                updateCombinedStatus(shizuku = shizukuTransport.state.value, adb = adb)
            }
        }
    }

    fun refreshStatus() {
        val shizuku = shizukuTransport.refreshState(appContext)
        scope.launch {
            adbTransport.refreshVaultState()
            updateCombinedStatus(shizuku = shizuku, adb = adbTransport.state.value)
        }
    }

    fun startWirelessPairing(): Boolean {
        adbTransport.startPairingFlow()
        return AdbPairingNotificationHelper.showPairingPromptAndOpenDevOptions(appContext)
    }

    fun stopWirelessPairing() {
        adbTransport.stopPairingFlow()
    }

    suspend fun submitWirelessPairingCode(code: String): AdbPairingClient.PairingResult {
        return adbTransport.submitPairingCode(code)
    }

    fun requestShizukuPermission(): Boolean = shizukuTransport.requestPermission()

    /** Returns the highest active privileged capability provider (Tier 1 Shizuku or Tier 2 ADB). */
    fun activePrivilegedCapabilities(): PrivilegedCoverCapabilities? = when {
        shizukuTransport.isReady(appContext) -> shizukuTransport
        adbTransport.state.value.isPaired -> adbTransport
        else -> null
    }

    @Volatile
    private var activeRotationDisplayId: Int? = null

    fun onOverlayAttached() {
        shizukuTransport.registerLifecycleListeners(appContext)
        adbTransport.preWarmIfPairedAsync()
        dpiController.resetIfOverriddenAsync { activePrivilegedCapabilities() }
        com.tyejaedon.coverscreenos.overlay.AccessibilityStepAsideManager.restoreIfSuspended(appContext)
        resetRotationAsync()
    }

    fun onOverlayReclaimed() {
        dpiController.resetIfOverriddenAsync { activePrivilegedCapabilities() }
        com.tyejaedon.coverscreenos.overlay.AccessibilityStepAsideManager.restoreIfSuspended(appContext)
        resetRotationAsync()
    }

    fun onScreenTurnedOffOrUnfolded() {
        com.tyejaedon.coverscreenos.overlay.AccessibilityStepAsideManager.restoreIfSuspended(appContext)
        scope.launch {
            dpiController.resetIfOverridden { activePrivilegedCapabilities() }
            resetRotationIfOverridden()
            adbTransport.suspendForScreenOffOrUnfold()
        }
    }

    fun shutdown() {
        com.tyejaedon.coverscreenos.overlay.AccessibilityStepAsideManager.restoreIfSuspended(appContext)
        scope.launch {
            dpiController.resetIfOverridden { activePrivilegedCapabilities() }
            resetRotationIfOverridden()
            shizukuTransport.unregisterLifecycleListeners()
            adbTransport.shutdown()
        }
    }

    private fun resetRotationAsync() {
        if (activeRotationDisplayId != null) {
            scope.launch { resetRotationIfOverridden() }
        }
    }

    private suspend fun resetRotationIfOverridden() {
        val displayId = activeRotationDisplayId ?: return
        activeRotationDisplayId = null
        activePrivilegedCapabilities()?.resetCoverRotation(displayId)
    }

    /**
     * Grants `BIND_APPWIDGET` and enables Cover-Screen-OS's T9 IME via active Tier 1/2 shell.
     */
    suspend fun grantPrivilegedCoverExtras(): Boolean {
        val caps = activePrivilegedCapabilities() ?: return false
        val widgetGranted = caps.grantAppWidgetBind(appContext.packageName)
        caps.enableCoverIme("${appContext.packageName}/.ime.CoverT9InputMethodService")
        return widgetGranted
    }

    suspend fun grantWriteSecureSettings(): Boolean {
        return activePrivilegedCapabilities()?.grantWriteSecureSettings(appContext.packageName) == true
    }

    suspend fun isOneUiFreeformConflictDetected(): Boolean? {
        return activePrivilegedCapabilities()?.isFreeformSecondaryEnabled()
    }

    suspend fun isUsbDefaultConfigSafe(): Boolean? {
        return activePrivilegedCapabilities()?.isUsbDefaultConfigSafe()
    }

    suspend fun executePrivilegedShell(command: String): Boolean {
        return activePrivilegedCapabilities()?.executeShell(command) == true
    }

    suspend fun launchApp(
        context: Context,
        appModel: AppModel,
        targetDisplayId: Int,
        suppressOverlayViaService: Boolean = false
    ): CoverLaunchOutcome {
        val settings = runCatching { settingsStore.settings.first() }.getOrNull()
        val profile = settings?.perAppCoverProfiles?.get(appModel.packageName)
        val preferred = settings?.preferredLaunchTransport ?: PreferredLaunchTransport.AUTO

        val request = CoverLaunchRequest(
            packageName = appModel.packageName,
            componentName = appModel.componentName,
            userId = appModel.userId,
            targetDisplayId = targetDisplayId,
            useMultipleTask = profile?.useMultipleTask ?: false,
            suppressOverlayViaService = suppressOverlayViaService
        )

        val appliedDpi = profile?.customDpi?.let { dpi ->
            dpiController.applyOverride(targetDisplayId, dpi) { activePrivilegedCapabilities() }
        } ?: false

        val appliedRotation = profile?.rotationLock?.let { rot ->
            if (targetDisplayId > 0 && activePrivilegedCapabilities()?.applyCoverRotation(targetDisplayId, rot) == true) {
                activeRotationDisplayId = targetDisplayId
                true
            } else {
                false
            }
        } ?: false

        if (profile?.accessibilityStepAside == true) {
            com.tyejaedon.coverscreenos.overlay.AccessibilityStepAsideManager
                .suspendForPackage(context, appModel.packageName)
        }

        val orderedTransports = selectTransportOrder(preferred)
        var lastFailure: CoverLaunchOutcome? = null

        for (transport in orderedTransports) {
            if (!transport.isReady(context) && transport.tier != LaunchTransportTier.NATIVE_ACCESSIBILITY) {
                continue
            }
            val outcome = transport.launch(context, request)
            if (outcome is CoverLaunchOutcome.LaunchedOnCover) {
                return outcome
            }
            lastFailure = outcome
        }

        if (appliedDpi) {
            dpiController.resetIfOverridden { activePrivilegedCapabilities() }
        }
        if (appliedRotation) {
            resetRotationIfOverridden()
        }

        val finalOutcome = lastFailure ?: CoverLaunchOutcome.TargetUnavailable(
            packageName = appModel.packageName,
            reason = "No launch transport succeeded"
        )
        if (!_status.value.isPrivilegedReady) {
            _upgradeNeededEvents.tryEmit(finalOutcome)
        }
        return finalOutcome
    }

    private fun selectTransportOrder(preferred: PreferredLaunchTransport): List<CoverLaunchTransport> {
        return when (preferred) {
            PreferredLaunchTransport.AUTO -> listOf(shizukuTransport, adbTransport, nativeTransport)
            PreferredLaunchTransport.SHIZUKU_FIRST -> listOf(shizukuTransport, adbTransport, nativeTransport)
            PreferredLaunchTransport.ADB_FIRST -> listOf(adbTransport, shizukuTransport, nativeTransport)
            PreferredLaunchTransport.NATIVE_ONLY -> listOf(nativeTransport)
        }
    }

    private fun updateCombinedStatus(
        shizuku: ShizukuLaunchTransport.ShizukuState,
        adb: AdbWirelessLaunchTransport.WirelessAdbState
    ) {
        val nextStatus = LaunchTransportStatus(
            shizukuInstalled = shizuku.installed,
            shizukuRunning = shizuku.binderAlive,
            shizukuAuthorized = shizuku.authorized,
            adbPaired = adb.isPaired,
            adbConnected = adb.isConnected,
            adbConnecting = adb.isConnecting,
            adbLastError = adb.lastError
        )
        _status.value = nextStatus
        if (nextStatus.isPrivilegedReady && dpiController.hasPendingReset) {
            dpiController.resetIfOverriddenAsync { activePrivilegedCapabilities() }
        }
    }

    companion object {
        @Volatile
        private var instance: CoverLaunchTransportRouter? = null

        fun getOrCreate(context: Context): CoverLaunchTransportRouter {
            return instance ?: synchronized(this) {
                instance ?: CoverLaunchTransportRouter(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}

/** Alias referenced by [com.tyejaedon.coverscreenos.adb.pairing.AdbPairingReceiver]. */
typealias CoverLaunchTransportRegistry = CoverLaunchTransportRouter
