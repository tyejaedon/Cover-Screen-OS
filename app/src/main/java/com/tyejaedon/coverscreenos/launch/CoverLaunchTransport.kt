package com.tyejaedon.coverscreenos.launch

import android.content.Context

/**
 * Abstraction for an execution backend capable of launching an activity onto a specific display ID.
 */
interface CoverLaunchTransport {
    val tier: LaunchTransportTier

    /** Returns true if this transport is ready to dispatch launches immediately. */
    fun isReady(context: Context): Boolean

    /** Dispatches [request] onto [CoverLaunchRequest.targetDisplayId]. */
    suspend fun launch(context: Context, request: CoverLaunchRequest): CoverLaunchOutcome
}

/**
 * Optional privileged shell / binder capabilities unlocked when Tier 1 (Shizuku) or Tier 2
 * (Built-in Wireless ADB) is active.
 */
interface PrivilegedCoverCapabilities {
    /** Executes a single shell command and returns `(exitCode, output)` or null on transport failure. */
    suspend fun executeCommand(command: String): Pair<Int, String>?

    /** Grants `BIND_APPWIDGET` permission to Cover-Screen-OS for silent widget binding. */
    suspend fun grantAppWidgetBind(packageName: String): Boolean {
        val result = executeCommand("appwidget grantbind --package $packageName --user 0") ?: return false
        return result.first == 0
    }

    /** Applies a temporary display density override on [displayId] (must be paired with [resetDisplayDensity]). */
    suspend fun applyDisplayDensity(displayId: Int, densityDpi: Int): Boolean {
        val result = executeCommand("wm density $densityDpi -d $displayId") ?: return false
        return result.first == 0
    }

    /** Restores default display density on [displayId]. */
    suspend fun resetDisplayDensity(displayId: Int): Boolean {
        val result = executeCommand("wm density reset -d $displayId") ?: return false
        return result.first == 0
    }

    /** Enables Cover-Screen-OS's T9 IME via shell so users skip nested keyboard settings. */
    suspend fun enableCoverIme(imeComponent: String): Boolean {
        val result = executeCommand("ime enable $imeComponent") ?: return false
        return result.first == 0
    }

    /** Checks One UI's secondary-display freeform toggle that can turn launched apps into pop-ups. */
    suspend fun isFreeformSecondaryEnabled(): Boolean? {
        val result = executeCommand("settings get global enable_freeform_support") ?: return null
        if (result.first != 0) return null
        val trimmed = result.second.trim()
        return trimmed == "1" || trimmed.equals("true", ignoreCase = true)
    }

    /** Resolves internal physical secondary display IDs via `dumpsys display` when DisplayManager hides them. */
    suspend fun probeInternalSecondaryDisplayId(): Int? {
        val result = executeCommand("dumpsys display") ?: return null
        if (result.first != 0) return null
        return parseInternalSecondaryDisplayId(result.second)
    }

    companion object {
        private val DISPLAY_BLOCK_REGEX = Regex("""mDisplayId=(\d+)""")
        private val TYPE_INTERNAL_REGEX = Regex("""type=INTERNAL""")

        internal fun parseInternalSecondaryDisplayId(dumpsysOutput: String): Int? {
            if (dumpsysOutput.isBlank()) return null
            val chunks = dumpsysOutput.split("Display ")
            for (chunk in chunks) {
                if (!TYPE_INTERNAL_REGEX.containsMatchIn(chunk)) continue
                val idMatch = DISPLAY_BLOCK_REGEX.find(chunk) ?: continue
                val id = idMatch.groupValues[1].toIntOrNull() ?: continue
                if (id != 0) return id
            }
            return null
        }
    }
}
