package com.tyejaedon.coverscreenos.launch

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Manages temporary per-app display density (`wm density <dpi> -d <coverDisplayId>`) overrides
 * with crash-safe persistence so `wm density reset -d <coverDisplayId>` is guaranteed on screen
 * off, device unfold, overlay resume, and process restart.
 */
class CoverDisplayDpiController(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeOverriddenDisplayId: Int? = prefs.getInt(KEY_PENDING_RESET_DISPLAY_ID, -1)
        .takeIf { it > 0 }

    fun applyOverrideAsync(
        displayId: Int,
        customDpi: Int,
        capabilitiesProvider: () -> PrivilegedCoverCapabilities?
    ) {
        if (displayId <= 0 || customDpi !in MIN_COVER_DPI..MAX_COVER_DPI) return
        scope.launch {
            val caps = capabilitiesProvider() ?: return@launch
            activeOverriddenDisplayId = displayId
            prefs.edit { putInt(KEY_PENDING_RESET_DISPLAY_ID, displayId) }
            val ok = caps.applyDisplayDensity(displayId, customDpi)
            if (!ok) {
                Log.w(LOG_TAG, "Failed to apply density=$customDpi on display=$displayId")
                clearPendingMarker()
            }
        }
    }

    fun resetIfOverriddenAsync(capabilitiesProvider: () -> PrivilegedCoverCapabilities?) {
        val targetDisplayId = activeOverriddenDisplayId ?: return
        scope.launch {
            val caps = capabilitiesProvider() ?: return@launch
            if (caps.resetDisplayDensity(targetDisplayId)) {
                clearPendingMarker()
            }
        }
    }

    private fun clearPendingMarker() {
        activeOverriddenDisplayId = null
        prefs.edit { remove(KEY_PENDING_RESET_DISPLAY_ID) }
    }

    companion object {
        private const val LOG_TAG = "CoverDisplayDpiCtrl"
        private const val PREFS_NAME = "cover_display_dpi_guard"
        private const val KEY_PENDING_RESET_DISPLAY_ID = "pending_reset_display_id"
        const val MIN_COVER_DPI = 160
        const val MAX_COVER_DPI = 640
    }
}
