package com.tyejaedon.coverscreenos.notifications

import android.app.Notification
import android.app.NotificationManager
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationVisibilityFilterTest {

    @Test
    fun `drops self package aod systemui cocktailbar and suspended or min-importance noise`() {
        val selfPkg = "com.tyejaedon.coverscreenos"

        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = selfPkg,
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_SERVICE,
                importance = NotificationManager.IMPORTANCE_LOW,
                isAmbient = false,
                isSuspended = false,
                isOngoing = true,
                isLiveActivity = false
            )
        )
        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.samsung.android.app.aodservice",
                selfPackageName = selfPkg,
                category = null,
                importance = NotificationManager.IMPORTANCE_DEFAULT,
                isAmbient = false,
                isSuspended = false,
                isOngoing = true,
                isLiveActivity = true
            )
        )
        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.android.systemui",
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_STATUS,
                importance = NotificationManager.IMPORTANCE_HIGH,
                isAmbient = false,
                isSuspended = false,
                isOngoing = false,
                isLiveActivity = true
            )
        )
        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.samsung.android.app.cocktailbarservice",
                selfPackageName = selfPkg,
                category = null,
                importance = NotificationManager.IMPORTANCE_DEFAULT,
                isAmbient = false,
                isSuspended = false,
                isOngoing = false,
                isLiveActivity = false
            )
        )
        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.whatsapp",
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_MESSAGE,
                importance = NotificationManager.IMPORTANCE_MIN,
                isAmbient = true,
                isSuspended = false,
                isOngoing = false,
                isLiveActivity = false
            )
        )
        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.whatsapp",
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_MESSAGE,
                importance = NotificationManager.IMPORTANCE_HIGH,
                isAmbient = false,
                isSuspended = true,
                isOngoing = false,
                isLiveActivity = false
            )
        )
    }

    @Test
    fun `drops low importance android background status while keeping normal user apps and live activities`() {
        val selfPkg = "com.tyejaedon.coverscreenos"

        assertFalse(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "android",
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_SYSTEM,
                importance = NotificationManager.IMPORTANCE_LOW,
                isAmbient = false,
                isSuspended = false,
                isOngoing = true,
                isLiveActivity = false
            )
        )
        assertTrue(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.whatsapp",
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_MESSAGE,
                importance = NotificationManager.IMPORTANCE_HIGH,
                isAmbient = false,
                isSuspended = false,
                isOngoing = false,
                isLiveActivity = false
            )
        )
        assertTrue(
            NotificationVisibilityFilter.shouldInclude(
                packageName = "com.spotify.music",
                selfPackageName = selfPkg,
                category = Notification.CATEGORY_TRANSPORT,
                importance = NotificationManager.IMPORTANCE_MIN,
                isAmbient = true,
                isSuspended = false,
                isOngoing = true,
                isLiveActivity = true
            )
        )
    }

    @Test
    fun `removes group summary notifications when children exist and keeps orphaned summaries`() {
        val summaryWithChildren = CoverNotificationModel(
            notificationKey = "sum_1",
            packageName = "com.whatsapp",
            title = "3 new messages",
            previewText = "...",
            isClearable = true,
            isOngoing = false,
            postTime = 300L,
            isMediaNotification = false,
            media = null,
            groupKey = "grp_chat",
            isGroupSummary = true
        )
        val child1 = summaryWithChildren.copy(
            notificationKey = "child_1",
            title = "Alice",
            previewText = "Hi",
            postTime = 200L,
            isGroupSummary = false
        )
        val orphanedSummary = summaryWithChildren.copy(
            notificationKey = "sum_orphan",
            packageName = "com.slack",
            title = "Slack digest",
            groupKey = "grp_slack",
            isGroupSummary = true
        )

        val filtered = NotificationVisibilityFilter.filterRedundantGroupSummaries(
            listOf(summaryWithChildren, child1, orphanedSummary)
        )

        assertEquals(listOf("child_1", "sum_orphan"), filtered.map { it.notificationKey })
    }
}
