package com.tyejaedon.coverscreenos.launch

import android.content.ComponentName
import android.content.Intent

/** Ordered transport tiers for bypassing One UI / MultiStar's 50-app cover display restriction. */
enum class LaunchTransportTier(val displayName: String, val priority: Int) {
    /** Tier 1: Direct Binder IPC via Shizuku (`IActivityTaskManager.startActivityAsUser`). */
    SHIZUKU("Shizuku Binder", 1),

    /** Tier 2: Built-in zero-external-app Wireless ADB (TLS 1.3 + persistent `shell,v2:` stream). */
    ADB_WIRELESS("Wireless ADB", 2),

    /** Tier 3: Zero-setup Android SDK + BAL-exempt AccessibilityService fallback. */
    NATIVE_ACCESSIBILITY("Standard Native", 3)
}

/** Diagnostic snapshot describing which privileged transports are currently available and ready. */
data class LaunchTransportStatus(
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuAuthorized: Boolean = false,
    val adbPaired: Boolean = false,
    val adbConnected: Boolean = false,
    val adbConnecting: Boolean = false,
    val adbLastError: String? = null
) {
    val activeTier: LaunchTransportTier
        get() = when {
            shizukuRunning && shizukuAuthorized -> LaunchTransportTier.SHIZUKU
            adbConnected || adbPaired -> LaunchTransportTier.ADB_WIRELESS
            else -> LaunchTransportTier.NATIVE_ACCESSIBILITY
        }

    val isPrivilegedReady: Boolean
        get() = (shizukuRunning && shizukuAuthorized) || adbConnected
}

/** Request parameters passed into [CoverLaunchTransport] and [CoverLaunchTransportRouter]. */
data class CoverLaunchRequest(
    val packageName: String,
    val componentName: ComponentName? = null,
    val userId: Int = 0,
    val targetDisplayId: Int,
    val explicitIntent: Intent? = null,
    val useMultipleTask: Boolean = false,
    val suppressOverlayViaService: Boolean = false
)

/** Strongly typed outcome replacing opaque booleans across the 3-tier launch pipeline. */
sealed interface CoverLaunchOutcome {
    val isDispatched: Boolean
        get() = this is LaunchedOnCover

    data class LaunchedOnCover(
        val transport: LaunchTransportTier,
        val displayId: Int,
        val component: ComponentName?,
        val userId: Int = 0
    ) : CoverLaunchOutcome

    data class BlockedByOemPolicy(
        val reason: String,
        val attemptedTier: LaunchTransportTier,
        val error: Throwable? = null
    ) : CoverLaunchOutcome

    data class RedirectedToInnerDisplay(
        val component: ComponentName?,
        val attemptedTier: LaunchTransportTier
    ) : CoverLaunchOutcome

    data class TransportUnavailable(
        val tier: LaunchTransportTier,
        val reason: String
    ) : CoverLaunchOutcome

    data class TargetUnavailable(
        val packageName: String,
        val reason: String
    ) : CoverLaunchOutcome
}
