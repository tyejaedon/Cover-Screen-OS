package com.tyejaedon.coverscreenos.notifications

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmPackageMatchersTest {

    @Test
    fun `alarm packages match Samsung, Google, and AOSP clock apps`() {
        assertTrue(AlarmPackageMatchers.isAlarmPackage("com.sec.android.app.clockpackage"))
        assertTrue(AlarmPackageMatchers.isAlarmPackage("com.google.android.deskclock"))
        assertTrue(AlarmPackageMatchers.isAlarmPackage("com.android.deskclock"))
        assertFalse(AlarmPackageMatchers.isAlarmPackage("com.android.chrome"))
    }

    @Test
    fun `alarm alert window matches ringing classes or active notification, ignores idle clock tabs`() {
        assertTrue(
            AlarmPackageMatchers.isAlarmAlertWindow(
                packageName = "com.sec.android.app.clockpackage",
                className = "com.sec.android.app.clockpackage.alarm.activity.AlarmAlertActivity",
                isAlarmNotificationActive = false
            )
        )
        assertTrue(
            AlarmPackageMatchers.isAlarmAlertWindow(
                packageName = "com.google.android.deskclock",
                className = "com.android.deskclock.timer.TimerAlertFullScreen",
                isAlarmNotificationActive = false
            )
        )
        assertFalse(
            AlarmPackageMatchers.isAlarmAlertWindow(
                packageName = "com.sec.android.app.clockpackage",
                className = "com.sec.android.app.clockpackage.ClockPackage",
                isAlarmNotificationActive = false
            )
        )
        assertTrue(
            AlarmPackageMatchers.isAlarmAlertWindow(
                packageName = "com.sec.android.app.clockpackage",
                className = "com.sec.android.app.clockpackage.ClockPackage",
                isAlarmNotificationActive = true
            )
        )
    }

    @Test
    fun `active alarm notification heuristic detects firing alarms and ignores passive upcoming alarms`() {
        assertTrue(
            AlarmPackageMatchers.isLikelyActiveAlarmNotification(
                packageName = "com.sec.android.app.clockpackage",
                category = Notification.CATEGORY_ALARM,
                flags = Notification.FLAG_ONGOING_EVENT,
                isOngoing = true,
                hasFullScreenIntent = true,
                mergedText = "Alarm 07:00"
            )
        )
        assertTrue(
            AlarmPackageMatchers.isLikelyActiveAlarmNotification(
                packageName = "com.google.android.deskclock",
                category = Notification.CATEGORY_ALARM,
                flags = Notification.FLAG_ONGOING_EVENT,
                isOngoing = true,
                hasFullScreenIntent = false,
                mergedText = "Timer",
                actionTitles = listOf("Stop", "Add 1 min")
            )
        )
        assertFalse(
            AlarmPackageMatchers.isLikelyActiveAlarmNotification(
                packageName = "com.google.android.deskclock",
                category = Notification.CATEGORY_ALARM,
                flags = 0,
                isOngoing = false,
                hasFullScreenIntent = false,
                mergedText = "Upcoming alarm 07:00"
            )
        )
    }
}
