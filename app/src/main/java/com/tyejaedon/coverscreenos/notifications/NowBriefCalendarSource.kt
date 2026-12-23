package com.tyejaedon.coverscreenos.notifications

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/**
 * Upcoming calendar event surfaced in the Now Bar "Now Brief" when `READ_CALENDAR` is granted.
 */
internal data class NowBriefCalendarEvent(
    val eventId: Long,
    val title: String,
    val location: String?,
    val startTimeMs: Long,
    val endTimeMs: Long
)

/**
 * Queries [CalendarContract.Instances] for the next non-all-day, non-declined event starting
 * within [windowMinutes] (or started within the last 15 minutes and still ongoing).
 *
 * Returns `null` immediately if `READ_CALENDAR` is not granted so cover-screen UX never blocks.
 */
internal fun queryNextUpcomingCalendarEvent(
    context: Context,
    nowMs: Long = System.currentTimeMillis(),
    windowMinutes: Long = 60L
): NowBriefCalendarEvent? {
    val hasPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CALENDAR
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) return null

    val lookbackMs = 15L * 60_000L
    val windowEndMs = nowMs + windowMinutes.coerceAtLeast(1L) * 60_000L
    val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
    ContentUris.appendId(builder, nowMs - lookbackMs)
    ContentUris.appendId(builder, windowEndMs)

    val projection = arrayOf(
        CalendarContract.Instances.EVENT_ID,
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.EVENT_LOCATION,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY,
        CalendarContract.Instances.SELF_ATTENDEE_STATUS
    )
    val selection = "${CalendarContract.Instances.ALL_DAY} = 0 AND " +
        "${CalendarContract.Instances.SELF_ATTENDEE_STATUS} != ?"
    val selectionArgs = arrayOf(
        CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED.toString()
    )
    val sortOrder = "${CalendarContract.Instances.BEGIN} ASC"

    return runCatching {
        context.contentResolver.query(
            builder.build(),
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
            val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
            val locIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
            val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
            val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)

            while (cursor.moveToNext()) {
                val title = if (titleIdx >= 0) cursor.getString(titleIdx)?.trim().orEmpty() else ""
                if (title.isEmpty()) continue
                val begin = if (beginIdx >= 0) cursor.getLong(beginIdx) else 0L
                val end = if (endIdx >= 0) cursor.getLong(endIdx) else begin
                if (end <= nowMs || begin > windowEndMs) continue

                val eventId = if (idIdx >= 0) cursor.getLong(idIdx) else begin
                val location = if (locIdx >= 0) {
                    cursor.getString(locIdx)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                return@use NowBriefCalendarEvent(
                    eventId = eventId,
                    title = title,
                    location = location,
                    startTimeMs = begin,
                    endTimeMs = end
                )
            }
            null
        }
    }.getOrNull()
}

/**
 * Periodically polls [queryNextUpcomingCalendarEvent] on [Dispatchers.IO] without touching the
 * main thread. Emits `null` when permission is missing or no event falls inside the 60-minute window.
 */
@Composable
internal fun rememberUpcomingCalendarEvent(
    refreshIntervalMs: Long = 60_000L
): NowBriefCalendarEvent? {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val eventState by produceState<NowBriefCalendarEvent?>(
        initialValue = null,
        key1 = context,
        key2 = refreshIntervalMs,
        key3 = lifecycleOwner
    ) {
        androidx.lifecycle.repeatOnLifecycle(lifecycleOwner.lifecycle, androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                value = withContext(Dispatchers.IO) {
                    queryNextUpcomingCalendarEvent(context = context)
                }
                delay(refreshIntervalMs.milliseconds)
            }
        }
    }
    return eventState
}

/**
 * Resolves and launches the default Calendar app on the cover display via
 * [CoverNotificationListenerService.launchNotificationSourceApp].
 */
internal fun openCalendarOnCoverDisplay(context: Context): Boolean {
    val packageManager = context.packageManager
    val calendarMainIntent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_APP_CALENDAR)
    }
    val packageName = runCatching {
        packageManager.resolveActivity(
            calendarMainIntent,
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
        )?.activityInfo?.packageName
    }.getOrNull() ?: runCatching {
        packageManager.resolveActivity(
            Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI),
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
        )?.activityInfo?.packageName
    }.getOrNull() ?: return false

    return CoverNotificationListenerService.launchNotificationSourceApp(context, packageName)
}
