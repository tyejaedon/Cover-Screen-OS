package com.tyejaedon.coverscreenos.launch

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Manages temporary per-app display density (`wm density <dpi> -d <coverDisplayId>`) overrides
 * with serialized, crash-safe persistence so `wm density reset -d <coverDisplayId>` is guaranteed
 * on screen off, device unfold, launch failure, overlay resume, and transport reconnect.
 */
class CoverDisplayDpiController(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    @Volatile
    private var activeOverriddenDisplayId: Int? = prefs.getInt(KEY_PENDING_RESET_DISPLAY_ID, -1)
        .takeIf { it > 0 }

    val hasPendingReset: Boolean
        get() = activeOverriddenDisplayId != null

    /** Applies a temporary cover density override synchronously under [mutex]. */
    suspend fun applyOverride(
        displayId: Int,
        customDpi: Int,
        capabilitiesProvider: () -> PrivilegedCoverCapabilities?
    ): Boolean {
        if (displayId <= 0 || customDpi !in MIN_COVER_DPI..MAX_COVER_DPI) return false
        return mutex.withLock {
            val caps = capabilitiesProvider() ?: return@withLock false
            activeOverriddenDisplayId = displayId
            // Use commit = true so the crash-recovery marker is flushed before wm density runs.
            prefs.edit(commit = true) { putInt(KEY_PENDING_RESET_DISPLAY_ID, displayId) }
            val ok = caps.applyDisplayDensity(displayId, customDpi)
            if (!ok) {
                Log.w(LOG_TAG, "Failed to apply density=$customDpi on display=$displayId")
                clearPendingMarkerLocked()
            }
            ok
        }
    }

    /** Restores cover density synchronously under [mutex] before tearing down privileged transports. */
    suspend fun resetIfOverridden(
        capabilitiesProvider: () -> PrivilegedCoverCapabilities?
    ): Boolean = mutex.withLock {
        val targetDisplayId = activeOverriddenDisplayId ?: return@withLock true
        if (targetDisplayId <= 0) {
            clearPendingMarkerLocked()
            return@withLock true
        }
        val caps = capabilitiesProvider() ?: return@withLock false
        val ok = caps.resetDisplayDensity(targetDisplayId)
        if (ok) {
            clearPendingMarkerLocked()
        }
        ok
    }

    fun applyOverrideAsync(
        displayId: Int,
        customDpi: Int,
        capabilitiesProvider: () -> PrivilegedCoverCapabilities?
    ) {
        scope.launch {
            applyOverride(displayId, customDpi, capabilitiesProvider)
        }
    }

    fun resetIfOverriddenAsync(capabilitiesProvider: () -> PrivilegedCoverCapabilities?) {
        if (activeOverriddenDisplayId == null) return
        scope.launch {
            resetIfOverridden(capabilitiesProvider)
        }
    }

    private fun clearPendingMarkerLocked() {
        activeOverriddenDisplayId = null
        prefs.edit(commit = true) { remove(KEY_PENDING_RESET_DISPLAY_ID) }
    }

    companion object {
        private const val LOG_TAG = "CoverDisplayDpiCtrl"
        private const val PREFS_NAME = "cover_display_dpi_guard"
        private const val KEY_PENDING_RESET_DISPLAY_ID = "pending_reset_display_id"
        const val MIN_COVER_DPI = 160
        const val MAX_COVER_DPI = 640
    }
}
