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
        if (!isValidPackageName(packageName)) return false
        val result = executeCommand("appwidget grantbind --package ${shellQuote(packageName)} --user 0") ?: return false
        return result.first == 0
    }

    /** Applies a temporary display density override on [displayId] (must be paired with [resetDisplayDensity]). */
    suspend fun applyDisplayDensity(displayId: Int, densityDpi: Int): Boolean {
        if (displayId <= 0 || densityDpi !in 120..960) return false
        val result = executeCommand("wm density $densityDpi -d $displayId") ?: return false
        return result.first == 0
    }

    /** Restores default display density on [displayId]. */
    suspend fun resetDisplayDensity(displayId: Int): Boolean {
        if (displayId <= 0) return false
        val result = executeCommand("wm density reset -d $displayId") ?: return false
        return result.first == 0
    }

    /** Locks cover display [displayId] to [rotation] (`0..3`) via `cmd window`. */
    suspend fun applyCoverRotation(displayId: Int, rotation: Int): Boolean {
        if (displayId <= 0 || rotation !in 0..3) return false
        val fixed = executeCommand("cmd window fixed-to-user-rotation -d $displayId enabled") ?: return false
        if (fixed.first != 0) return false
        val locked = executeCommand("cmd window user-rotation -d $displayId lock $rotation") ?: return false
        return locked.first == 0
    }

    /** Restores free rotation on cover display [displayId]. */
    suspend fun resetCoverRotation(displayId: Int): Boolean {
        if (displayId <= 0) return false
        val free = executeCommand("cmd window user-rotation -d $displayId free") ?: return false
        executeCommand("cmd window fixed-to-user-rotation -d $displayId disabled")
        return free.first == 0
    }

    /** Enables Cover-Screen-OS's T9 IME via shell so users skip nested keyboard settings. */
    suspend fun enableCoverIme(imeComponent: String): Boolean {
        if (!isValidComponentName(imeComponent)) return false
        val result = executeCommand("ime enable ${shellQuote(imeComponent)}") ?: return false
        return result.first == 0
    }

    /** Grants `WRITE_SECURE_SETTINGS` to [packageName] for reboot-resilient MultiStar sync. */
    suspend fun grantWriteSecureSettings(packageName: String): Boolean {
        if (!isValidPackageName(packageName)) return false
        val result = executeCommand("pm grant ${shellQuote(packageName)} android.permission.WRITE_SECURE_SETTINGS")
            ?: return false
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

    /** Executes an arbitrary privileged shell command and returns true if exit code is 0. */
    suspend fun executeShell(command: String): Boolean {
        val result = executeCommand(command) ?: return false
        return result.first == 0
    }

    /**
     * Checks `dumpsys usb` for `screen_unlocked_functions=` (`RakinRkz/flip-ctl` reliability check).
     * Anything other than `none` causes Android to restart `adbd` on lock, killing Wireless ADB / Shizuku.
     */
    suspend fun isUsbDefaultConfigSafe(): Boolean? {
        val result = executeCommand("dumpsys usb") ?: return null
        if (result.first != 0) return null
        val match = Regex("""screen_unlocked_functions=([^\s,]+)""").find(result.second) ?: return true
        val value = match.groupValues[1].trim()
        return value.isEmpty() || value.equals("none", ignoreCase = true)
    }

    /** Overrides Android `device_state` (e.g. `0`=CLOSED, `1`=TENT, `null`=reset). */
    suspend fun setDeviceState(stateId: Int?): Boolean {
        val cmd = if (stateId == null) {
            "cmd device_state state reset"
        } else {
            if (stateId !in 0..5) return false
            "cmd device_state state $stateId"
        }
        val result = executeCommand(cmd) ?: return false
        return result.first == 0
    }

    /** Returns `cmd device_state print-states` diagnostic output when supported. */
    suspend fun queryDeviceStateSummary(): String? {
        val result = executeCommand("cmd device_state print-states") ?: return null
        return if (result.first == 0) result.second.trim() else null
    }

    companion object {
        private val DISPLAY_BLOCK_REGEX = Regex("""mDisplayId=(\d+)""")
        private val TYPE_INTERNAL_REGEX = Regex("""type[=\s]+INTERNAL\b""")
        private val PACKAGE_NAME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$""")
        private val COMPONENT_NAME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+/[A-Za-z0-9_.$]+$""")

        internal fun isValidPackageName(packageName: String): Boolean =
            PACKAGE_NAME_REGEX.matches(packageName)

        internal fun isValidComponentName(component: String): Boolean =
            COMPONENT_NAME_REGEX.matches(component)

        internal fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\"'\"'") + "'"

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
