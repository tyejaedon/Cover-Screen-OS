package com.tyejaedon.coverscreenos.notifications

import android.app.Notification
import android.app.NotificationManager
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import java.util.Locale

/**
 * Pure filtering and group-summary deduplication policy mirroring stock Android / One UI
 * notification shade visibility rules while preserving live activities required by the Now Bar.
 */
internal object NotificationVisibilityFilter {

    private val ALWAYS_SUPPRESSED_PACKAGES = setOf(
        "com.samsung.android.app.aodservice",
        "com.samsung.android.app.cocktailbarservice",
        "com.android.systemui",
        "com.samsung.systemui"
    )

    private val LOW_IMPORTANCE_SYSTEM_PACKAGES = setOf(
        "android",
        "com.samsung.android.app.routines",
        "com.samsung.android.mtpapplication",
        "com.google.android.gms"
    )

    private val SYSTEM_BACKGROUND_CATEGORIES = setOf(
        Notification.CATEGORY_SYSTEM,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_STATUS
    )

    /**
     * Returns `true` when an incoming notification should remain visible in the cover stream.
     *
     * Drops Cover-Screen-OS's own service notification, AOD/SystemUI/Edge chrome, suspended or
     * blocked (`IMPORTANCE_NONE`) channels, and stock-hidden `isAmbient` / `IMPORTANCE_MIN`
     * alerts unless they represent an active Live Activity needed by the Now Bar.
     */
    fun shouldInclude(
        packageName: String,
        selfPackageName: String,
        category: String?,
        importance: Int,
        isAmbient: Boolean,
        isSuspended: Boolean,
        isOngoing: Boolean,
        isLiveActivity: Boolean
    ): Boolean {
        val normalized = packageName.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false

        val normalizedSelf = selfPackageName.trim().lowercase(Locale.ROOT)
        if (normalizedSelf.isNotEmpty() && normalized == normalizedSelf) return false

        if (normalized in ALWAYS_SUPPRESSED_PACKAGES ||
            normalized.startsWith("com.android.systemui.") ||
            normalized.startsWith("com.samsung.systemui.")
        ) {
            return false
        }

        if (isSuspended) return false
        if (importance == NotificationManager.IMPORTANCE_NONE) return false

        if (normalized in LOW_IMPORTANCE_SYSTEM_PACKAGES && !isLiveActivity) {
            val isLowOrBackground = importance <= NotificationManager.IMPORTANCE_LOW ||
                isOngoing ||
                category in SYSTEM_BACKGROUND_CATEGORIES
            if (isLowOrBackground) return false
        }

        if ((isAmbient || importance <= NotificationManager.IMPORTANCE_MIN) && !isLiveActivity) {
            return false
        }

        return true
    }

    /**
     * Removes redundant Android `FLAG_GROUP_SUMMARY` container notifications whenever at least one
     * non-summary child notification shares the same `groupKey`.
     */
    fun filterRedundantGroupSummaries(
        notifications: List<CoverNotificationModel>
    ): List<CoverNotificationModel> {
        val groupKeysWithChildren = notifications
            .asSequence()
            .filterNot { it.isGroupSummary }
            .mapNotNull { it.groupKey?.takeIf { key -> key.isNotBlank() } }
            .toSet()

        if (groupKeysWithChildren.isEmpty()) return notifications

        return notifications.filterNot { model ->
            model.isGroupSummary && model.groupKey != null && model.groupKey in groupKeysWithChildren
        }
    }
}
