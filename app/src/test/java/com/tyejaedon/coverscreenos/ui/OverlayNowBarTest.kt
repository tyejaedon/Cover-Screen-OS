package com.tyejaedon.coverscreenos.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tyejaedon.coverscreenos.models.CoverMediaModel
import com.tyejaedon.coverscreenos.models.CoverNotificationAction
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.notifications.NowBriefCalendarEvent
import com.tyejaedon.coverscreenos.ui.launcher.BatteryStatusSnapshot
import com.tyejaedon.coverscreenos.ui.launcher.CoverNowBarPill
import com.tyejaedon.coverscreenos.ui.launcher.CoverStatusBarNowPill
import com.tyejaedon.coverscreenos.ui.launcher.ExpandedNowBarModal
import com.tyejaedon.coverscreenos.ui.launcher.NowBarActivity
import com.tyejaedon.coverscreenos.ui.launcher.NowBarActivityType
import com.tyejaedon.coverscreenos.ui.launcher.NowBarUiTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OverlayNowBarTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `lockscreen pill is hidden when activities list is empty`() {
        composeTestRule.setContent {
            CoverNowBarPill(
                activities = emptyList(),
                onExpandActivity = {}
            )
        }

        composeTestRule.onNodeWithTag(NowBarUiTestTags.LOCKSCREEN_NOW_BAR_PILL).assertDoesNotExist()
    }

    @Test
    fun `lockscreen pill shows stack indicator for multiple activities and expands on tap`() {
        var expandedId: String? = null
        val activities = listOf(
            NowBarActivity(
                id = "timer_1",
                type = NowBarActivityType.TIMER_CHRONOMETER,
                priority = 90,
                postTimeMs = 200L,
                title = "Pasta Timer",
                subtitle = "Kitchen",
                packageName = null,
                accentColor = Color(0xFFFF9F43)
            ),
            NowBarActivity(
                id = "charging:device",
                type = NowBarActivityType.CHARGING_BRIEF,
                priority = 30,
                postTimeMs = 0L,
                title = "Charging",
                subtitle = "82%",
                packageName = null,
                accentColor = Color(0xFF4ADE80),
                batteryStatus = BatteryStatusSnapshot(levelPercent = 82, isCharging = true),
                progressFraction = 0.82f
            )
        )

        composeTestRule.setContent {
            CoverNowBarPill(
                activities = activities,
                onExpandActivity = { expandedId = it }
            )
        }

        composeTestRule.onNodeWithTag(NowBarUiTestTags.LOCKSCREEN_NOW_BAR_PILL).assertIsDisplayed()
        composeTestRule.onNodeWithTag(NowBarUiTestTags.STACK_INDICATOR).assertIsDisplayed()
        composeTestRule.onNodeWithText("Pasta Timer").performClick()

        assertEquals("timer_1", expandedId)
    }

    @Test
    fun `status bar mini pill renders compact badge and triggers click`() {
        var clickedId: String? = null
        val activities = listOf(
            NowBarActivity(
                id = "media_1",
                type = NowBarActivityType.MEDIA,
                priority = 75,
                postTimeMs = 100L,
                title = "Starboy",
                subtitle = "The Weeknd",
                packageName = null,
                accentColor = Color(0xFF8E7CFF),
                notification = CoverNotificationModel(
                    notificationKey = "media_key",
                    packageName = "com.spotify.music",
                    title = "Starboy",
                    previewText = "The Weeknd",
                    isClearable = false,
                    isOngoing = true,
                    postTime = 100L,
                    isMediaNotification = true,
                    media = CoverMediaModel(
                        title = "Starboy",
                        artist = "The Weeknd",
                        isPlaying = true,
                        canPlayPause = true,
                        canSkipPrevious = true,
                        canSkipNext = true,
                        artworkBitmap = null
                    )
                )
            ),
            NowBarActivity(
                id = "charging:device",
                type = NowBarActivityType.CHARGING_BRIEF,
                priority = 30,
                postTimeMs = 0L,
                title = "Charging",
                subtitle = "65%",
                packageName = null,
                accentColor = Color(0xFF4ADE80),
                batteryStatus = BatteryStatusSnapshot(levelPercent = 65, isCharging = true)
            )
        )

        composeTestRule.setContent {
            CoverStatusBarNowPill(
                activities = activities,
                onClick = { clickedId = it }
            )
        }

        composeTestRule.onNodeWithTag(NowBarUiTestTags.STATUS_BAR_MINI_PILL).assertIsDisplayed()
        composeTestRule.onNodeWithText("Starboy").assertIsDisplayed()
        composeTestRule.onNodeWithText("+1").assertIsDisplayed()
        composeTestRule.onNodeWithTag(NowBarUiTestTags.STATUS_BAR_MINI_PILL).performClick()

        assertEquals("media_1", clickedId)
    }

    @Test
    fun `expanded modal dispatches notification action for timer activity`() {
        var dispatchedAction: Pair<String, Int>? = null
        val timerNotif = CoverNotificationModel(
            notificationKey = "timer_key",
            packageName = "com.sec.android.app.clockpackage",
            title = "Egg Timer",
            previewText = "Countdown active",
            isClearable = false,
            isOngoing = true,
            postTime = 100L,
            isMediaNotification = false,
            media = null,
            actions = listOf(CoverNotificationAction(index = 0, label = "Pause"))
        )
        val timerActivity = NowBarActivity(
            id = "notif:timer_key",
            type = NowBarActivityType.TIMER_CHRONOMETER,
            priority = 90,
            postTimeMs = 100L,
            title = "Egg Timer",
            subtitle = "Countdown active",
            packageName = null,
            accentColor = Color(0xFFFF9F43),
            notification = timerNotif,
            actions = timerNotif.actions
        )

        composeTestRule.setContent {
            ExpandedNowBarModal(
                activities = listOf(timerActivity),
                selectedActivityId = timerActivity.id,
                isDeviceLocked = false,
                onSelectActivity = {},
                onDismiss = {},
                onMediaAction = { _, _ -> },
                onNotificationAction = { key, idx -> dispatchedAction = key to idx },
                onOpenNotification = {},
                onLaunchPackage = {},
                onRequestUnlock = {}
            )
        }

        composeTestRule.onNodeWithTag(NowBarUiTestTags.EXPANDED_MODAL).assertIsDisplayed()
        composeTestRule.onNodeWithText("Pause").performClick()

        assertEquals("timer_key" to 0, dispatchedAction)
    }

    @Test
    fun `expanded modal renders Open Calendar button for calendar brief and invokes callback`() {
        var calendarOpened = false
        val calendarActivity = NowBarActivity(
            id = "calendar:7:10000",
            type = NowBarActivityType.CALENDAR_BRIEF,
            priority = 40,
            postTimeMs = 10_000L,
            title = "Standup",
            subtitle = "",
            packageName = null,
            accentColor = Color(0xFF2DD4BF),
            calendarEvent = NowBriefCalendarEvent(
                eventId = 7L,
                title = "Standup",
                location = "Room A",
                startTimeMs = System.currentTimeMillis() + 600_000L,
                endTimeMs = System.currentTimeMillis() + 1_800_000L
            )
        )

        composeTestRule.setContent {
            ExpandedNowBarModal(
                activities = listOf(calendarActivity),
                selectedActivityId = calendarActivity.id,
                isDeviceLocked = false,
                onSelectActivity = {},
                onDismiss = {},
                onMediaAction = { _, _ -> },
                onNotificationAction = { _, _ -> },
                onOpenNotification = {},
                onLaunchPackage = {},
                onOpenCalendar = { calendarOpened = true },
                onRequestUnlock = {}
            )
        }

        composeTestRule.onNodeWithText("Open Calendar").assertIsDisplayed().performClick()
        assertTrue(calendarOpened)
    }
}
