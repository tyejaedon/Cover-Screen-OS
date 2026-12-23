package com.tyejaedon.coverscreenos.notifications

import android.app.Notification

/**
 * Identifies Android clock/alarm packages and active alarm/timer alert windows so the cover
 * screen overlay yields visibility when an alarm or timer rings on top.
 */
internal object AlarmPackageMatchers {
    private val ALARM_PACKAGE_PREFIXES = arrayOf(
        "com.sec.android.app.clockpackage",
        "com.google.android.deskclock",
        "com.android.deskclock"
    )

    private val ALARM_ALERT_CLASS_TOKENS = arrayOf(
        "alarmalert",
        "alarmactivity",
        "alertactivity",
        "timeralert",
        "clockalert",
        "fullscreenalarm",
        "ringing"
    )

    private val FIRING_ACTION_TOKENS = arrayOf("dismiss", "snooze", "stop")

    /** Returns `true` when [packageName] belongs to a recognized system/OEM Clock app. */
    fun isAlarmPackage(packageName: String): Boolean {
        val normalized = packageName.trim().lowercase()
        if (normalized.isEmpty()) return false
        return ALARM_PACKAGE_PREFIXES.any { prefix ->
            normalized == prefix || normalized.startsWith("$prefix.")
        }
    }

    /**
     * Returns `true` when a foreground window belonging to [packageName]/[className] represents
     * an active firing/ringing alarm or timer alert rather than an idle clock screen.
     */
    fun isAlarmAlertWindow(
        packageName: String,
        className: String?,
        isAlarmNotificationActive: Boolean = false
    ): Boolean {
        if (!isAlarmPackage(packageName)) return false
        if (isAlarmNotificationActive) return true
        val normalizedClass = className?.trim()?.lowercase()?.takeUnless { it.isEmpty() } ?: return false
        return ALARM_ALERT_CLASS_TOKENS.any { token -> normalizedClass.contains(token) }
    }

    /**
     * Returns `true` when a notification represents an actively firing/ringing alarm or timer alert,
     * explicitly ignoring passive `"Upcoming alarm"` pre-notifications so the overlay is not hidden hours early.
     */
    fun isLikelyActiveAlarmNotification(
        packageName: String,
        category: String?,
        flags: Int,
        isOngoing: Boolean,
        hasFullScreenIntent: Boolean,
        mergedText: String,
        actionTitles: List<String> = emptyList()
    ): Boolean {
        val isAlarmSource = category == Notification.CATEGORY_ALARM || isAlarmPackage(packageName)
        if (!isAlarmSource) return false

        val normalizedText = mergedText.trim().lowercase()
        if (normalizedText.contains("upcoming alarm") && !hasFullScreenIntent && (flags and Notification.FLAG_INSISTENT) == 0) {
            return false
        }

        if (hasFullScreenIntent) return true
        if ((flags and Notification.FLAG_INSISTENT) != 0) return true

        val ongoingLike = isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0
        if (!ongoingLike) return false

        if (normalizedText.contains("stopwatch")) {
            return false
        }

        if (category == Notification.CATEGORY_ALARM) {
            val hasFiringAction = actionTitles.any { title ->
                val lower = title.trim().lowercase()
                FIRING_ACTION_TOKENS.any { token -> lower.contains(token) }
            }
            if (hasFiringAction) return true
        }

        return normalizedText.contains("ringing") ||
            normalizedText.contains("time's up") ||
            normalizedText.contains("times up")
    }
}
