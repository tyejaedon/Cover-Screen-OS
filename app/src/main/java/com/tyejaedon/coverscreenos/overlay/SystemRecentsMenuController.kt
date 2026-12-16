package com.tyejaedon.coverscreenos.overlay

import com.tyejaedon.coverscreenos.datastore.CoverRecentsMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * Coordinates cover-display Recents requests across three user-selectable [CoverRecentsMode]s:
 *
 * - [CoverRecentsMode.AUTO_FALLBACK] (default): Dispatches Android/One UI's native
 *   `GLOBAL_ACTION_RECENTS` and verifies whether a native Recents window actually appeared on the
 *   cover display within [NATIVE_RECENTS_VERIFY_DELAY_MS]. When One UI cover firmware ignores
 *   `GLOBAL_ACTION_RECENTS`, caches [nativeRecentsUnsupportedOnCover] for the session and opens the
 *   in-overlay One UI 8 Cover Recents Task Switcher (`CoverRecentsPanelTile`) with `0ms` latency on
 *   all subsequent gestures.
 * - [CoverRecentsMode.COVER_OVERVIEW]: Always opens the in-overlay One UI 8 Cover Recents carousel
 *   immediately without yielding to SystemUI.
 * - [CoverRecentsMode.SYSTEM_ONLY]: Dispatches `GLOBAL_ACTION_RECENTS` without custom fallback.
 */
internal class SystemRecentsMenuController(
    private val serviceScope: CoroutineScope,
    private val recentAppsTracker: CoverRecentAppsTracker,
    private val isOverlaySuppressedForAppLaunch: () -> Boolean,
    private val launchSuppressedPackageName: () -> String?,
    private val isRecentsWindowVisible: () -> Boolean = { false },
    private val suppressForNativeRecents: (packageName: String) -> Unit,
    private val completeSuppressionAndRetarget: (reason: String) -> Unit,
    private val scheduleRetarget: (reason: String) -> Unit,
    private val allowCoverRecentsFallback: Boolean = true,
    private val recentsModeProvider: () -> CoverRecentsMode = {
        if (allowCoverRecentsFallback) CoverRecentsMode.AUTO_FALLBACK else CoverRecentsMode.SYSTEM_ONLY
    },
    private val dispatchGlobalRecents: () -> Boolean = {
        CoverAccessibilityService.performGlobalRecentsOnActiveService()
    },
    private val currentForegroundClassProvider: () -> String? = {
        CoverAccessibilityService.currentForegroundClassName()
    }
) {
    private var pendingVerifyJob: Job? = null

    @Volatile
    internal var nativeRecentsUnsupportedOnCover: Boolean = false
        private set

    fun cancelPendingVerification() {
        pendingVerifyJob?.cancel()
        pendingVerifyJob = null
    }

    fun resetSessionCache() {
        nativeRecentsUnsupportedOnCover = false
    }

    fun requestSystemRecents(): Boolean {
        cancelPendingVerification()

        val mode = recentsModeProvider()
        if (mode == CoverRecentsMode.COVER_OVERVIEW ||
            (mode == CoverRecentsMode.AUTO_FALLBACK && nativeRecentsUnsupportedOnCover)
        ) {
            return openCoverRecentsOverlay(reason = "instant_cover_recents_${mode.name.lowercase()}")
        }

        val allowFallback = mode == CoverRecentsMode.AUTO_FALLBACK
        recentAppsTracker.setRecentsSheetVisible(false)
        suppressForNativeRecents(NATIVE_RECENTS_SENTINEL_PACKAGE)

        val dispatched = dispatchGlobalRecents()
        if (dispatched) {
            pendingVerifyJob = serviceScope.launch {
                delay(NATIVE_RECENTS_VERIFY_DELAY_MS.milliseconds)
                if (!isOverlaySuppressedForAppLaunch() ||
                    launchSuppressedPackageName() != NATIVE_RECENTS_SENTINEL_PACKAGE
                ) {
                    return@launch
                }
                val latestClass = currentForegroundClassProvider()
                if (CoverHomeSurfaceMatcher.isRecentsSurfaceClassName(latestClass) || isRecentsWindowVisible()) {
                    nativeRecentsUnsupportedOnCover = false
                    return@launch
                }
                if (allowFallback) {
                    nativeRecentsUnsupportedOnCover = true
                    recentAppsTracker.setRecentsSheetVisible(true)
                }
                completeSuppressionAndRetarget("native_recents_no_op_fallback")
            }
            return true
        }

        if (allowFallback) {
            nativeRecentsUnsupportedOnCover = true
            return openCoverRecentsOverlay(reason = "fallback_cover_recents")
        }
        completeSuppressionAndRetarget("native_recents_unavailable")
        return false
    }

    private fun openCoverRecentsOverlay(reason: String): Boolean {
        recentAppsTracker.setRecentsSheetVisible(true)
        if (isOverlaySuppressedForAppLaunch()) {
            completeSuppressionAndRetarget(reason)
        } else {
            scheduleRetarget(reason)
        }
        return true
    }

    companion object {
        internal const val NATIVE_RECENTS_SENTINEL_PACKAGE = "com.android.systemui.recents"
        internal const val NATIVE_RECENTS_VERIFY_DELAY_MS = 420L
    }
}
