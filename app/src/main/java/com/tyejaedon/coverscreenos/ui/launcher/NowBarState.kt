package com.tyejaedon.coverscreenos.ui.launcher

import android.app.Notification
import androidx.compose.ui.graphics.Color
import com.tyejaedon.coverscreenos.models.CoverNotificationAction
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.notifications.AlarmPackageMatchers
import com.tyejaedon.coverscreenos.notifications.CallPackageMatchers
import com.tyejaedon.coverscreenos.notifications.NowBriefCalendarEvent
import com.tyejaedon.coverscreenos.ui.theme.CoverOSBatteryChargingColor
import com.tyejaedon.coverscreenos.ui.theme.CoverOSCallActiveColor
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Semantic category & priority rank for Live Activities rendered inside the Now Bar.
 */
internal enum class NowBarActivityType(val basePriority: Int) {
    ACTIVE_CALL(100),
    TIMER_CHRONOMETER(90),
    NAVIGATION(80),
    MEDIA(70),
    LIVE_PROGRESS(60),
    CALENDAR_BRIEF(40),
    CHARGING_BRIEF(30)
}

/**
 * Unified UI model representing a single Live Activity or Now Brief card in the Now Bar carousel.
 */
internal data class NowBarActivity(
    val id: String,
    val type: NowBarActivityType,
    val priority: Int,
    val postTimeMs: Long,
    val title: String,
    val subtitle: String,
    val packageName: String?,
    val accentColor: Color,
    val notification: CoverNotificationModel? = null,
    val calendarEvent: NowBriefCalendarEvent? = null,
    val batteryStatus: BatteryStatusSnapshot? = null,
    val progressFraction: Float? = null,
    val isIndeterminateProgress: Boolean = false,
    val chronometerBaseMs: Long? = null,
    val isChronometerCountDown: Boolean = false,
    val actions: List<CoverNotificationAction> = emptyList()
)

private val NOW_BAR_BANNED_PACKAGES = setOf(
    "com.android.systemui",
    "com.samsung.systemui"
)

private val NAVIGATION_PACKAGES = setOf(
    "com.google.android.apps.maps",
    "com.waze",
    "com.here.app.maps",
    "net.osmand",
    "net.osmand.plus"
)

private val CALL_ACCENT = CoverOSCallActiveColor
private val TIMER_ACCENT = Color(0xFFFF9F43)
private val NAV_ACCENT = Color(0xFF4C8DFF)
private val MEDIA_ACCENT = Color(0xFF8E7CFF)
private val PROGRESS_ACCENT = Color(0xFF38BDF8)
private val CALENDAR_ACCENT = Color(0xFF2DD4BF)
private val CHARGING_ACCENT = CoverOSBatteryChargingColor

/**
 * Aggregates active notifications, battery charging state, and optional upcoming calendar events
 * into a prioritized, deduplicated list of [NowBarActivity] items.
 *
 * Returns an empty list when no live activity is active so the Now Bar hides automatically.
 */
internal fun buildNowBarActivities(
    notifications: List<CoverNotificationModel>,
    batteryStatus: BatteryStatusSnapshot?,
    calendarEvent: NowBriefCalendarEvent?,
    nowEpochMs: Long = System.currentTimeMillis(),
    isDeviceLocked: Boolean = false,
    redactSensitiveOnLockscreen: Boolean = true
): List<NowBarActivity> {
    val activities = mutableListOf<NowBarActivity>()

    notifications.forEach { model ->
        val pkg = model.packageName.trim().lowercase(Locale.ROOT)
        if (pkg in NOW_BAR_BANNED_PACKAGES ||
            pkg.startsWith("com.android.systemui.") ||
            pkg.startsWith("com.samsung.systemui.")
        ) {
            return@forEach
        }

        if (isDeviceLocked && model.visibility == android.app.Notification.VISIBILITY_SECRET) {
            return@forEach
        }

        val effectiveModel = if (
            isDeviceLocked &&
            redactSensitiveOnLockscreen &&
            !model.isMediaNotification &&
            model.visibility == android.app.Notification.VISIBILITY_PRIVATE
        ) {
            model.copy(
                title = "Live activity",
                previewText = model.publicPreviewText.ifBlank { "Unlock to view details" }
            )
        } else {
            model
        }

        val activity = classifyNotificationAsNowBarActivity(effectiveModel, pkg)
        if (activity != null) {
            activities += activity
        }
    }

    if (calendarEvent != null && calendarEvent.endTimeMs > nowEpochMs) {
        val redacted = isDeviceLocked && redactSensitiveOnLockscreen
        activities += NowBarActivity(
            id = "calendar:${calendarEvent.eventId}:${calendarEvent.startTimeMs}",
            type = NowBarActivityType.CALENDAR_BRIEF,
            priority = NowBarActivityType.CALENDAR_BRIEF.basePriority,
            postTimeMs = calendarEvent.startTimeMs,
            title = if (redacted) "Upcoming event" else calendarEvent.title,
            subtitle = if (redacted) "Unlock to view details" else calendarEvent.location.orEmpty(),
            packageName = null,
            accentColor = CALENDAR_ACCENT,
            calendarEvent = calendarEvent
        )
    }

    if (batteryStatus != null && batteryStatus.isCharging) {
        activities += NowBarActivity(
            id = "charging:device",
            type = NowBarActivityType.CHARGING_BRIEF,
            priority = NowBarActivityType.CHARGING_BRIEF.basePriority,
            postTimeMs = 0L,
            title = if (batteryStatus.levelPercent >= 100) "Fully charged" else "Charging",
            subtitle = "${batteryStatus.levelPercent}%",
            packageName = null,
            accentColor = CHARGING_ACCENT,
            batteryStatus = batteryStatus,
            progressFraction = (batteryStatus.levelPercent / 100f).coerceIn(0f, 1f)
        )
    }

    return activities.sortedWith(
        compareByDescending<NowBarActivity> { it.priority }
            .thenByDescending { it.postTimeMs }
    )
}

private fun classifyNotificationAsNowBarActivity(
    model: CoverNotificationModel,
    normalizedPackage: String
): NowBarActivity? {
    if (model.isMediaNotification) {
        val media = model.media
        val isPlaying = media?.isPlaying == true
        val title = media?.title?.takeIf { it.isNotBlank() } ?: model.title
        val subtitle = media?.artist?.takeIf { it.isNotBlank() }
            ?: model.previewText.ifBlank { if (isPlaying) "Playing" else "Paused" }
        return NowBarActivity(
            id = "media:${model.notificationKey}",
            type = NowBarActivityType.MEDIA,
            priority = NowBarActivityType.MEDIA.basePriority + if (isPlaying) 5 else 0,
            postTimeMs = model.postTime,
            title = title,
            subtitle = subtitle,
            packageName = model.packageName,
            accentColor = resolveAccentColor(model.accentColorArgb, MEDIA_ACCENT),
            notification = model
        )
    }

    if (isActiveCallModel(model, normalizedPackage)) {
        return NowBarActivity(
            id = "notif:${model.notificationKey}",
            type = NowBarActivityType.ACTIVE_CALL,
            priority = NowBarActivityType.ACTIVE_CALL.basePriority,
            postTimeMs = model.postTime,
            title = model.title.ifBlank { "Active call" },
            subtitle = model.previewText.ifBlank { model.subText.ifBlank { "Ongoing call" } },
            packageName = model.packageName,
            accentColor = resolveAccentColor(model.accentColorArgb, CALL_ACCENT),
            notification = model,
            chronometerBaseMs = model.whenTimestampMs.takeIf { model.usesChronometer && it > 0L },
            isChronometerCountDown = model.isChronometerCountDown,
            actions = model.actions
        )
    }

    if (isTimerOrStopwatchModel(model, normalizedPackage)) {
        return NowBarActivity(
            id = "notif:${model.notificationKey}",
            type = NowBarActivityType.TIMER_CHRONOMETER,
            priority = NowBarActivityType.TIMER_CHRONOMETER.basePriority,
            postTimeMs = model.postTime,
            title = model.title.ifBlank { "Timer" },
            subtitle = model.previewText.ifBlank { model.subText },
            packageName = model.packageName,
            accentColor = resolveAccentColor(model.accentColorArgb, TIMER_ACCENT),
            notification = model,
            chronometerBaseMs = model.whenTimestampMs.takeIf { it > 0L },
            isChronometerCountDown = model.isChronometerCountDown,
            actions = model.actions
        )
    }

    if (isNavigationModel(model, normalizedPackage)) {
        return NowBarActivity(
            id = "notif:${model.notificationKey}",
            type = NowBarActivityType.NAVIGATION,
            priority = NowBarActivityType.NAVIGATION.basePriority,
            postTimeMs = model.postTime,
            title = model.title.ifBlank { "Navigation" },
            subtitle = model.previewText.ifBlank { model.subText.ifBlank { "In progress" } },
            packageName = model.packageName,
            accentColor = resolveAccentColor(model.accentColorArgb, NAV_ACCENT),
            notification = model,
            actions = model.actions
        )
    }

    if (isLiveProgressModel(model)) {
        val fraction = if (!model.isProgressIndeterminate && model.progressMax > 0 && model.progress >= 0) {
            (model.progress.toFloat() / model.progressMax.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
        val fallbackSubtitle = fraction?.let { "${(it * 100f).roundToInt()}%" } ?: "Live update"
        return NowBarActivity(
            id = "notif:${model.notificationKey}",
            type = NowBarActivityType.LIVE_PROGRESS,
            priority = NowBarActivityType.LIVE_PROGRESS.basePriority,
            postTimeMs = model.postTime,
            title = model.title.ifBlank { "Live update" },
            subtitle = model.previewText.ifBlank { model.subText.ifBlank { fallbackSubtitle } },
            packageName = model.packageName,
            accentColor = resolveAccentColor(model.accentColorArgb, PROGRESS_ACCENT),
            notification = model,
            progressFraction = fraction,
            isIndeterminateProgress = model.isProgressIndeterminate || fraction == null,
            actions = model.actions
        )
    }

    return null
}

private fun isActiveCallModel(model: CoverNotificationModel, normalizedPackage: String): Boolean {
    if (!model.isOngoing) return false
    if (model.category == Notification.CATEGORY_CALL) return true
    if (CallPackageMatchers.isIncomingCallPackage(normalizedPackage)) {
        val combined = "${model.title} ${model.previewText} ${model.subText}".lowercase(Locale.ROOT)
        if (!combined.contains("missed")) return true
    }
    return false
}

private val TIMER_BODY_KEYWORDS = arrayOf("timer", "stopwatch", "paused")
private val TIMER_ACTION_KEYWORDS = arrayOf("resume", "pause", "reset")

private fun isTimerOrStopwatchModel(model: CoverNotificationModel, normalizedPackage: String): Boolean {
    if (!model.isOngoing) return false
    if (model.category == "stopwatch") return true

    val mergedLower = "${model.title} ${model.previewText} ${model.subText}".lowercase(Locale.ROOT)
    val isPassiveUpcoming = mergedLower.contains("upcoming alarm")
    if (isPassiveUpcoming) return false

    val isAlarmPkg = AlarmPackageMatchers.isAlarmPackage(normalizedPackage)
    val isActiveAlarm = isAlarmPkg &&
        AlarmPackageMatchers.isLikelyActiveAlarmNotification(
            packageName = model.packageName,
            category = model.category,
            flags = 0,
            isOngoing = model.isOngoing,
            hasFullScreenIntent = false,
            mergedText = "${model.title} ${model.previewText} ${model.subText}",
            actionTitles = model.actions.map { it.label }
        )
    if (isActiveAlarm) return true
    if (model.usesChronometer) return true

    if (isAlarmPkg) {
        val hasTimerKeyword = TIMER_BODY_KEYWORDS.any { mergedLower.contains(it) }
        val hasTimerAction = model.actions.any { action ->
            val labelLower = action.label.trim().lowercase(Locale.ROOT)
            TIMER_ACTION_KEYWORDS.any { labelLower.contains(it) }
        }
        if (hasTimerKeyword || hasTimerAction) return true
    }
    return false
}

private fun isNavigationModel(model: CoverNotificationModel, normalizedPackage: String): Boolean {
    if (!model.isOngoing) return false
    if (model.category == Notification.CATEGORY_NAVIGATION) return true
    if (normalizedPackage in NAVIGATION_PACKAGES) {
        val combined = "${model.title} ${model.previewText} ${model.subText}".lowercase(Locale.ROOT)
        return combined.contains("min") ||
            combined.contains("km") ||
            combined.contains("mi") ||
            combined.contains("eta") ||
            combined.contains("exit") ||
            model.actions.isNotEmpty()
    }
    return false
}

private fun isLiveProgressModel(model: CoverNotificationModel): Boolean {
    if (model.isProgressStyleTemplate) return true
    if (!model.isOngoing) return false
    if (model.category == Notification.CATEGORY_PROGRESS) return true
    return model.progressMax > 0 || model.isProgressIndeterminate
}

private fun resolveAccentColor(accentColorArgb: Int?, fallback: Color): Color {
    if (accentColorArgb == null || accentColorArgb == 0) return fallback
    val candidate = Color(accentColorArgb)
    return if (candidate.alpha < 0.5f) fallback else candidate.copy(alpha = 1f)
}

/**
 * Formats a live chronometer delta against [nowEpochMs] as `m:ss` or `h:mm:ss`.
 */
internal fun formatChronometerDuration(
    targetEpochMs: Long,
    nowEpochMs: Long,
    isCountDown: Boolean
): String {
    val diffMs = if (isCountDown) {
        (targetEpochMs - nowEpochMs).coerceAtLeast(0L)
    } else {
        (nowEpochMs - targetEpochMs).coerceAtLeast(0L)
    }
    val totalSeconds = diffMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/**
 * Formats a concise relative countdown label for an upcoming calendar event.
 */
internal fun formatCalendarCountdown(
    startTimeMs: Long,
    nowEpochMs: Long
): String {
    val diffMinutes = ((startTimeMs - nowEpochMs) / 60_000L)
    return when {
        diffMinutes <= 0L -> "Now"
        diffMinutes == 1L -> "in 1m"
        else -> "in ${diffMinutes}m"
    }
}
