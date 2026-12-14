package com.tyejaedon.coverscreenos.ui.launcher

import android.app.Notification
import com.tyejaedon.coverscreenos.models.CoverMediaModel
import com.tyejaedon.coverscreenos.models.CoverNotificationAction
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.notifications.NowBriefCalendarEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NowBarStateTest {

    @Test
    fun `returns empty list when no live activity is active`() {
        val standardNotification = CoverNotificationModel(
            notificationKey = "msg1",
            packageName = "com.whatsapp",
            title = "Alex",
            previewText = "Hey!",
            isClearable = true,
            isOngoing = false,
            postTime = 1000L,
            isMediaNotification = false,
            media = null
        )

        val activities = buildNowBarActivities(
            notifications = listOf(standardNotification),
            batteryStatus = BatteryStatusSnapshot(levelPercent = 80, isCharging = false),
            calendarEvent = null,
            nowEpochMs = 2000L
        )

        assertTrue(activities.isEmpty())
    }

    @Test
    fun `prioritizes call over timer navigation media progress calendar and charging`() {
        val charging = BatteryStatusSnapshot(levelPercent = 54, isCharging = true)
        val calendar = NowBriefCalendarEvent(
            eventId = 42L,
            title = "Design Sync",
            location = "Room 3B",
            startTimeMs = 10_000L + 15 * 60_000L,
            endTimeMs = 10_000L + 45 * 60_000L
        )
        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "progress_1",
                packageName = "com.android.providers.downloads",
                title = "System Update",
                previewText = "Downloading",
                isClearable = false,
                isOngoing = true,
                postTime = 100L,
                isMediaNotification = false,
                media = null,
                isProgressStyleTemplate = true,
                progress = 45,
                progressMax = 100
            ),
            CoverNotificationModel(
                notificationKey = "media_1",
                packageName = "com.spotify.music",
                title = "Spotify",
                previewText = "Artist",
                isClearable = false,
                isOngoing = true,
                postTime = 200L,
                isMediaNotification = true,
                media = CoverMediaModel(
                    title = "Midnight City",
                    artist = "M83",
                    isPlaying = true,
                    canPlayPause = true,
                    canSkipPrevious = true,
                    canSkipNext = true,
                    artworkBitmap = null
                )
            ),
            CoverNotificationModel(
                notificationKey = "nav_1",
                packageName = "com.google.android.apps.maps",
                title = "Turn right onto Main St",
                previewText = "12 min · 4.2 km",
                isClearable = false,
                isOngoing = true,
                postTime = 300L,
                isMediaNotification = false,
                media = null,
                category = Notification.CATEGORY_NAVIGATION
            ),
            CoverNotificationModel(
                notificationKey = "timer_1",
                packageName = "com.sec.android.app.clockpackage",
                title = "Timer",
                previewText = "04:12 remaining",
                isClearable = false,
                isOngoing = true,
                postTime = 400L,
                isMediaNotification = false,
                media = null,
                usesChronometer = true,
                isChronometerCountDown = true,
                whenTimestampMs = 10_000L + 252_000L,
                actions = listOf(CoverNotificationAction(0, "Pause"), CoverNotificationAction(1, "Cancel"))
            ),
            CoverNotificationModel(
                notificationKey = "call_1",
                packageName = "com.samsung.android.incallui",
                title = "Jane Doe",
                previewText = "Ongoing call",
                isClearable = false,
                isOngoing = true,
                postTime = 500L,
                isMediaNotification = false,
                media = null,
                category = Notification.CATEGORY_CALL
            )
        )

        val activities = buildNowBarActivities(
            notifications = notifications,
            batteryStatus = charging,
            calendarEvent = calendar,
            nowEpochMs = 10_000L
        )

        assertEquals(
            listOf(
                NowBarActivityType.ACTIVE_CALL,
                NowBarActivityType.TIMER_CHRONOMETER,
                NowBarActivityType.NAVIGATION,
                NowBarActivityType.MEDIA,
                NowBarActivityType.LIVE_PROGRESS,
                NowBarActivityType.CALENDAR_BRIEF,
                NowBarActivityType.CHARGING_BRIEF
            ),
            activities.map { it.type }
        )
    }

    @Test
    fun `ignores systemui and passive upcoming alarm notifications`() {
        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "sys_1",
                packageName = "com.android.systemui",
                title = "System",
                previewText = "Running",
                isClearable = false,
                isOngoing = true,
                postTime = 100L,
                isMediaNotification = false,
                media = null,
                usesChronometer = true
            ),
            CoverNotificationModel(
                notificationKey = "upcoming_alarm",
                packageName = "com.sec.android.app.clockpackage",
                title = "Upcoming alarm",
                previewText = "7:00 AM",
                isClearable = true,
                isOngoing = false,
                postTime = 200L,
                isMediaNotification = false,
                media = null,
                category = Notification.CATEGORY_ALARM
            )
        )

        val activities = buildNowBarActivities(
            notifications = notifications,
            batteryStatus = null,
            calendarEvent = null,
            nowEpochMs = 1000L
        )

        assertTrue(activities.isEmpty())
    }

    @Test
    fun `formats countdown chronometer and calendar delta accurately`() {
        assertEquals(
            "01:30",
            formatChronometerDuration(targetEpochMs = 100_000L, nowEpochMs = 10_000L, isCountDown = true)
        )
        assertEquals(
            "1:01:05",
            formatChronometerDuration(targetEpochMs = 10_000L, nowEpochMs = 3_675_000L, isCountDown = false)
        )
        assertEquals("Now", formatCalendarCountdown(startTimeMs = 10_000L, nowEpochMs = 10_000L))
        assertEquals("in 12m", formatCalendarCountdown(startTimeMs = 730_000L, nowEpochMs = 10_000L))
    }

    @Test
    fun `keeps paused clock timer with resume action and avoids duplicate calendar subtitle`() {
        val pausedTimer = CoverNotificationModel(
            notificationKey = "paused_timer",
            packageName = "com.sec.android.app.clockpackage",
            title = "Timer",
            previewText = "03:45",
            isClearable = false,
            isOngoing = true,
            postTime = 500L,
            isMediaNotification = false,
            media = null,
            usesChronometer = false,
            actions = listOf(CoverNotificationAction(0, "Resume"), CoverNotificationAction(1, "Reset"))
        )
        val calendar = NowBriefCalendarEvent(
            eventId = 7L,
            title = "Standup",
            location = null,
            startTimeMs = 10_000L + 10 * 60_000L,
            endTimeMs = 10_000L + 40 * 60_000L
        )

        val activities = buildNowBarActivities(
            notifications = listOf(pausedTimer),
            batteryStatus = null,
            calendarEvent = calendar,
            nowEpochMs = 10_000L
        )

        assertEquals(2, activities.size)
        assertEquals(NowBarActivityType.TIMER_CHRONOMETER, activities[0].type)
        assertEquals(NowBarActivityType.CALENDAR_BRIEF, activities[1].type)
        assertEquals("", activities[1].subtitle)
    }
}
