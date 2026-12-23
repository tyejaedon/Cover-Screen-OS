package com.tyejaedon.coverscreenos.ui

import android.app.Notification
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.notifications.CoverNotificationListenerService
import com.tyejaedon.coverscreenos.samsung.OneUiHaptics
import com.tyejaedon.coverscreenos.ui.launcher.rememberPackageIconBitmap
import com.tyejaedon.coverscreenos.ui.launcher.rememberPackageLabel
import com.tyejaedon.coverscreenos.ui.theme.CoverOSDestructiveColor
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverPanelCornerRadius
import com.tyejaedon.coverscreenos.ui.theme.coverScreenContentPadding
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUITokens
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUIType
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiEffectiveAccent
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiIconSquircle
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiPanel
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiSolidPanel
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiSpring
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlin.math.abs

private const val NOTIFICATION_RECENT_WINDOW_MS = 60L * 60L * 1000L // "Now" vs "Earlier" boundary.
private const val DISMISS_RESET_FALLBACK_DELAY_MS = 550L

internal object NotificationPanelTestTags {
    const val HEADER_TITLE = "notification_panel_header"
    const val HEADER_COUNT = "notification_panel_header_count"
    const val CLEAR_ALL_BUTTON = "notification_panel_clear_all"
    const val ONGOING_TOGGLE = "notification_panel_ongoing_toggle"
    const val ONGOING_HIDDEN_HINT = "notification_panel_ongoing_hidden_hint"
    fun groupHeaderTag(packageName: String) = "notification_group_header_$packageName"
    fun groupExpandTag(packageName: String) = "notification_group_expand_$packageName"
    fun rowTag(notificationKey: String) = "notification_row_$notificationKey"
    fun snoozeTag(notificationKey: String) = "notification_snooze_$notificationKey"
    fun replyChipTag(notificationKey: String, choice: String) =
        "notification_reply_${notificationKey}_$choice"
}

@Immutable
private data class NotificationPanelPalette(
    val isGlass: Boolean,
    val backdropColor: Color,
    val stickyHeaderBackdrop: Color,
    val headerText: Color,
    val sectionText: Color,
    val cardPrimaryText: Color,
    val cardSecondaryText: Color,
    val chipFill: Color,
    val chipBorder: Color,
    val dividerColor: Color,
    val iconWellFill: Color,
    val accentColor: Color
)

@Composable
private fun rememberNotificationPanelPalette(isGlass: Boolean): NotificationPanelPalette {
    val accent = oneUiEffectiveAccent()
    val colors = OneUITheme.colors
    return remember(isGlass, colors, accent) {
        if (isGlass) {
            NotificationPanelPalette(
                isGlass = true,
                backdropColor = Color.Transparent,
                stickyHeaderBackdrop = Color(0xFF10131B).copy(alpha = 0.78f),
                headerText = Color.White,
                sectionText = Color.White.copy(alpha = 0.82f),
                cardPrimaryText = Color.White,
                cardSecondaryText = Color.White.copy(alpha = 0.74f),
                chipFill = Color.White.copy(alpha = 0.14f),
                chipBorder = Color.White.copy(alpha = 0.24f),
                dividerColor = Color.White.copy(alpha = 0.10f),
                iconWellFill = Color.White.copy(alpha = 0.12f),
                accentColor = accent
            )
        } else {
            NotificationPanelPalette(
                isGlass = false,
                backdropColor = colors.canvasBackground.copy(alpha = 0.84f),
                stickyHeaderBackdrop = colors.canvasBackground.copy(alpha = 0.94f),
                headerText = colors.textPrimary,
                sectionText = colors.textSecondary,
                cardPrimaryText = colors.textPrimary,
                cardSecondaryText = colors.textSecondary,
                chipFill = colors.cardSurfaceVariant.copy(alpha = 0.92f),
                chipBorder = colors.hairlineBorder,
                dividerColor = colors.textPrimary.copy(alpha = 0.08f),
                iconWellFill = colors.cardSurfaceVariant.copy(alpha = 0.75f),
                accentColor = accent
            )
        }
    }
}

private val notificationGroupExpandEnter = fadeIn(animationSpec = tween(180, delayMillis = 50)) +
    expandVertically(
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    )

private val notificationGroupExpandExit = fadeOut(animationSpec = tween(120)) +
    shrinkVertically(
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    )

private data class NotificationProviderGroup(
    val packageName: String,
    val notifications: List<CoverNotificationModel>
)

private fun groupNotificationsByProvider(notifications: List<CoverNotificationModel>): List<NotificationProviderGroup> {
    val notificationComparator = compareBy<CoverNotificationModel> { it.systemRank }
        .thenByDescending { it.postTime }

    return notifications
        .sortedWith(notificationComparator)
        .groupBy { it.packageName }
        .map { (pkg, list) -> NotificationProviderGroup(pkg, list.sortedWith(notificationComparator)) }
        .sortedWith(
            compareBy<NotificationProviderGroup> { group ->
                group.notifications.minOfOrNull { it.systemRank } ?: Int.MAX_VALUE
            }.thenByDescending { group ->
                group.notifications.maxOfOrNull { it.postTime } ?: 0L
            }
        )
}

internal fun formatNotificationRelativeTime(postTimeMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (postTimeMs <= 0L) return ""
    val diffMs = (nowMs - postTimeMs).coerceAtLeast(0L)
    return when {
        diffMs < DateUtils.MINUTE_IN_MILLIS -> "Now"
        diffMs < DateUtils.HOUR_IN_MILLIS -> "${diffMs / DateUtils.MINUTE_IN_MILLIS}m"
        diffMs < DateUtils.DAY_IN_MILLIS -> "${diffMs / DateUtils.HOUR_IN_MILLIS}h"
        else -> "${diffMs / DateUtils.DAY_IN_MILLIS}d"
    }
}

@Composable
private fun OngoingCollapseToggle(
    collapseOngoing: Boolean,
    ongoingCount: Int,
    palette: NotificationPanelPalette,
    onToggle: () -> Unit
) {
    val label = if (collapseOngoing) "Ongoing · $ongoingCount" else "Hide ongoing · $ongoingCount"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.Start
    ) {
        Row(
            modifier = Modifier
                .testTag(NotificationPanelTestTags.ONGOING_TOGGLE)
                .clip(CircleShape)
                .background(palette.chipFill)
                .border(1.dp, palette.chipBorder, CircleShape)
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = CoverOneUIType.chipLabel.copy(letterSpacing = 0.2.sp),
                color = palette.cardPrimaryText
            )
            Icon(
                imageVector = if (collapseOngoing) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = if (collapseOngoing) "Show ongoing notifications" else "Hide ongoing notifications",
                tint = palette.sectionText,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/** Sticky One UI bucket header ("Now" or "Earlier") with an opaque/frosted pill backdrop so scrolling cards never bleed behind text. */
@Composable
private fun NotificationSectionHeader(
    title: String,
    palette: NotificationPanelPalette
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.stickyHeaderBackdrop, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = title,
            style = OneUITheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = palette.sectionText
        )
    }
}

@Composable
private fun NotificationPanelHeader(
    totalCount: Int,
    hasClearable: Boolean,
    palette: NotificationPanelPalette,
    onClearAll: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Notifications",
            style = CoverOneUIType.sectionTitle.copy(fontSize = 18.sp),
            color = palette.headerText,
            modifier = Modifier.testTag(NotificationPanelTestTags.HEADER_TITLE)
        )
        if (totalCount > 0) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.accentColor.copy(alpha = if (palette.isGlass) 0.28f else 0.16f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = totalCount.toString(),
                    style = CoverOneUIType.chipLabel.copy(letterSpacing = 0.sp),
                    color = if (palette.isGlass) Color.White else palette.accentColor,
                    modifier = Modifier.testTag(NotificationPanelTestTags.HEADER_COUNT)
                )
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        if (hasClearable) {
            Text(
                text = "Clear all",
                style = CoverOneUIType.chipLabel.copy(letterSpacing = 0.2.sp),
                color = palette.cardPrimaryText,
                modifier = Modifier
                    .testTag(NotificationPanelTestTags.CLEAR_ALL_BUTTON)
                    .clip(CircleShape)
                    .background(palette.chipFill)
                    .border(1.dp, palette.chipBorder, CircleShape)
                    .clickable(onClick = onClearAll)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

/**
 * Cover-screen notification shade panel rendered inside the overlay.
 *
 * Gesture & One UI capabilities:
 * - Bidirectional (`StartToEnd` and `EndToStart`) swipe-to-dismiss on clearable items with
 *   sandbox locking ([onCardGestureActiveChanged]) so `HorizontalPager` never steals card swipes.
 * - Keyed row composition (`key(notification.notificationKey)`) preventing multi-row positional
 *   chain-dismissal bugs, plus automatic reset if the OS rejects dismissal.
 * - Native Android `snoozeNotification` (15m) pill, `Notification.Action` chips, and 1-tap
 *   `RemoteInput` smart-reply chips when unlocked.
 * - Lockscreen privacy filtering (`VISIBILITY_SECRET` hidden, `VISIBILITY_PRIVATE` / user
 *   [redactOnLockscreen] redacted while [isDeviceLocked] is `true`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NotificationsPanelTile(
    notifications: List<CoverNotificationModel>,
    onNotificationOpen: (CoverNotificationModel) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    useGlassmorphism: Boolean = false,
    hideOngoingNotifications: Boolean = true,
    onToggleHideOngoing: (Boolean) -> Unit = {},
    onDismissNotification: (String) -> Unit = { key ->
        CoverNotificationListenerService.dismissNotificationFromOverlay(key)
    },
    onClearAllNotifications: () -> Unit = {
        CoverNotificationListenerService.clearAllNotificationsFromOverlay()
    },
    isDeviceLocked: Boolean = false,
    redactOnLockscreen: Boolean = false,
    hapticsEnabled: Boolean = true,
    onSnoozeNotification: (String) -> Unit = { key ->
        CoverNotificationListenerService.snoozeNotificationFromOverlay(key)
    },
    onPerformAction: (String, Int) -> Unit = { key, actionIndex ->
        CoverNotificationListenerService.performNotificationAction(key, actionIndex)
    },
    onSendInlineReply: (String, Int, String) -> Unit = { key, actionIndex, reply ->
        CoverNotificationListenerService.sendNotificationInlineReply(key, actionIndex, reply)
    },
    onCardGestureActiveChanged: (Boolean) -> Unit = {},
    onRequestUnlock: () -> Unit = {}
) {
    val context = LocalContext.current
    val effectiveHazeState = if (useGlassmorphism) hazeState else null
    val palette = rememberNotificationPanelPalette(isGlass = effectiveHazeState != null)

    // Live 60-second clock tick so "Now" -> "1m" -> "1h" and "Now"/"Earlier" buckets update while open.
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            nowEpochMs = System.currentTimeMillis()
            while (true) {
                delay(DateUtils.MINUTE_IN_MILLIS)
                nowEpochMs = System.currentTimeMillis()
            }
        }
    }

    // Track how many notification rows currently hold an active horizontal swipe gesture.
    val activeDraggingRows = remember { mutableSetOf<String>() }
    val latestOnCardGestureChanged by rememberUpdatedState(onCardGestureActiveChanged)
    fun setRowGestureActive(notificationKey: String, active: Boolean) {
        val changed = if (active) {
            activeDraggingRows.add(notificationKey)
        } else {
            activeDraggingRows.remove(notificationKey)
        }
        if (changed) {
            latestOnCardGestureChanged(activeDraggingRows.isNotEmpty())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (activeDraggingRows.isNotEmpty()) {
                activeDraggingRows.clear()
                latestOnCardGestureChanged(false)
            }
        }
    }

    // Media sessions live in the Now Bar, and VISIBILITY_SECRET alerts must stay hidden on the lockscreen.
    val panelNotifications = remember(notifications, isDeviceLocked) {
        notifications.filterNot { model ->
            model.isMediaNotification ||
                (isDeviceLocked && model.visibility == Notification.VISIBILITY_SECRET)
        }
    }
    val ongoingNotifications = remember(panelNotifications) {
        panelNotifications.filter { it.isOngoing || !it.isClearable }
    }
    val importantNotifications = remember(panelNotifications) {
        panelNotifications.filterNot { it.isOngoing || !it.isClearable }
    }
    val visiblePanelCount = if (hideOngoingNotifications) importantNotifications.size else panelNotifications.size
    val hasVisibleClearable = if (hideOngoingNotifications) {
        importantNotifications.any { it.isClearable }
    } else {
        panelNotifications.any { it.isClearable }
    }
    val ongoingGroupedNotifications = remember(ongoingNotifications) {
        groupNotificationsByProvider(ongoingNotifications)
    }
    val importantGroupedNotifications = remember(importantNotifications) {
        groupNotificationsByProvider(importantNotifications)
    }
    val nowGroups = remember(importantGroupedNotifications, nowEpochMs) {
        importantGroupedNotifications.filter { isRecentGroup(it, nowEpochMs) }
    }
    val earlierGroups = remember(importantGroupedNotifications, nowEpochMs) {
        importantGroupedNotifications.filterNot { isRecentGroup(it, nowEpochMs) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.backdropColor)
    ) {
        if (panelNotifications.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(palette.chipFill)
                            .border(1.dp, palette.chipBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsNone,
                            contentDescription = null,
                            tint = palette.sectionText,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = "No notifications",
                        style = OneUITheme.typography.bodyMedium,
                        color = palette.sectionText
                    )
                }
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = coverScreenContentPadding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "panel_header") {
                NotificationPanelHeader(
                    totalCount = visiblePanelCount,
                    hasClearable = hasVisibleClearable,
                    palette = palette,
                    onClearAll = {
                        OneUiHaptics.perform(context, OneUiHaptics.Event.DISMISS_COMMIT, hapticsEnabled)
                        onClearAllNotifications()
                    }
                )
            }

            if (ongoingNotifications.isNotEmpty()) {
                item(key = "ongoing_toggle") {
                    OngoingCollapseToggle(
                        collapseOngoing = hideOngoingNotifications,
                        ongoingCount = ongoingNotifications.size,
                        palette = palette,
                        onToggle = {
                            OneUiHaptics.perform(context, OneUiHaptics.Event.CRISP_CLICK, hapticsEnabled)
                            onToggleHideOngoing(!hideOngoingNotifications)
                        }
                    )
                }

                if (!hideOngoingNotifications) {
                    items(
                        items = ongoingGroupedNotifications,
                        key = { "ongoing_${it.packageName}" }
                    ) { group ->
                        NotificationProviderGroupCard(
                            group = group,
                            palette = palette,
                            nowEpochMs = nowEpochMs,
                            isDeviceLocked = isDeviceLocked,
                            redactOnLockscreen = redactOnLockscreen,
                            hapticsEnabled = hapticsEnabled,
                            onNotificationOpen = onNotificationOpen,
                            onDismissNotification = onDismissNotification,
                            onSnoozeNotification = onSnoozeNotification,
                            onPerformAction = onPerformAction,
                            onSendInlineReply = onSendInlineReply,
                            onRowGestureActiveChanged = ::setRowGestureActive,
                            onRequestUnlock = onRequestUnlock,
                            hazeState = effectiveHazeState
                        )
                    }
                } else if (nowGroups.isEmpty() && earlierGroups.isEmpty()) {
                    item(key = "ongoing_hidden_hint") {
                        val cardShape = RoundedCornerShape(LocalCoverPanelCornerRadius.current)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(NotificationPanelTestTags.ONGOING_HIDDEN_HINT)
                                .then(
                                    if (effectiveHazeState != null) {
                                        Modifier.oneUiPanel(shape = cardShape, hazeState = effectiveHazeState)
                                    } else {
                                        Modifier.oneUiSolidPanel(shape = cardShape)
                                    }
                                )
                                .padding(horizontal = 16.dp, vertical = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Ongoing notifications hidden",
                                style = OneUITheme.typography.bodyMedium,
                                color = palette.sectionText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            if (nowGroups.isNotEmpty()) {
                stickyHeader(key = "header_now") {
                    NotificationSectionHeader("Now", palette)
                }
                items(
                    items = nowGroups,
                    key = { "important_${it.packageName}" }
                ) { group ->
                    NotificationProviderGroupCard(
                        group = group,
                        palette = palette,
                        nowEpochMs = nowEpochMs,
                        isDeviceLocked = isDeviceLocked,
                        redactOnLockscreen = redactOnLockscreen,
                        hapticsEnabled = hapticsEnabled,
                        onNotificationOpen = onNotificationOpen,
                        onDismissNotification = onDismissNotification,
                        onSnoozeNotification = onSnoozeNotification,
                        onPerformAction = onPerformAction,
                        onSendInlineReply = onSendInlineReply,
                        onRowGestureActiveChanged = ::setRowGestureActive,
                        onRequestUnlock = onRequestUnlock,
                        hazeState = effectiveHazeState
                    )
                }
            }

            if (earlierGroups.isNotEmpty()) {
                stickyHeader(key = "header_earlier") {
                    NotificationSectionHeader("Earlier", palette)
                }
                items(
                    items = earlierGroups,
                    key = { "important_earlier_${it.packageName}" }
                ) { group ->
                    NotificationProviderGroupCard(
                        group = group,
                        palette = palette,
                        nowEpochMs = nowEpochMs,
                        isDeviceLocked = isDeviceLocked,
                        redactOnLockscreen = redactOnLockscreen,
                        hapticsEnabled = hapticsEnabled,
                        onNotificationOpen = onNotificationOpen,
                        onDismissNotification = onDismissNotification,
                        onSnoozeNotification = onSnoozeNotification,
                        onPerformAction = onPerformAction,
                        onSendInlineReply = onSendInlineReply,
                        onRowGestureActiveChanged = ::setRowGestureActive,
                        onRequestUnlock = onRequestUnlock,
                        hazeState = effectiveHazeState
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

private fun isRecentGroup(group: NotificationProviderGroup, nowEpochMs: Long): Boolean {
    val latestPostTime = group.notifications.maxOfOrNull { it.postTime } ?: return true
    return (nowEpochMs - latestPostTime) <= NOTIFICATION_RECENT_WINDOW_MS
}

@Composable
private fun NotificationProviderGroupCard(
    group: NotificationProviderGroup,
    palette: NotificationPanelPalette,
    nowEpochMs: Long,
    isDeviceLocked: Boolean,
    redactOnLockscreen: Boolean,
    hapticsEnabled: Boolean,
    onNotificationOpen: (CoverNotificationModel) -> Unit,
    onDismissNotification: (String) -> Unit,
    onSnoozeNotification: (String) -> Unit,
    onPerformAction: (String, Int) -> Unit,
    onSendInlineReply: (String, Int, String) -> Unit,
    onRowGestureActiveChanged: (String, Boolean) -> Unit,
    onRequestUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null
) {
    val cardShape = RoundedCornerShape(LocalCoverPanelCornerRadius.current)
    val providerIcon = rememberPackageIconBitmap(group.packageName)
    val providerLabel = rememberPackageLabel(group.packageName)
    var isExpanded by remember(group.packageName) { mutableStateOf(false) }
    val providerNotifications = group.notifications
    val latestPostTime = providerNotifications.maxOfOrNull { it.postTime } ?: 0L
    val timeLabel = remember(latestPostTime, nowEpochMs) {
        formatNotificationRelativeTime(latestPostTime, nowEpochMs)
    }

    val visibleNotifications = if (isExpanded || providerNotifications.size <= 1) {
        providerNotifications
    } else {
        providerNotifications.take(1)
    }

    val panelModifier = if (hazeState != null) {
        Modifier.oneUiPanel(shape = cardShape, hazeState = hazeState)
    } else {
        Modifier.oneUiSolidPanel(shape = cardShape)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(panelModifier)
            .animateContentSize(animationSpec = oneUiSpring()),
        color = Color.Transparent,
        shape = cardShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(NotificationPanelTestTags.groupHeaderTag(group.packageName))
                    .clip(RoundedCornerShape(CoverOneUITokens.radiusChip))
                    .then(
                        if (providerNotifications.size > 1) {
                            Modifier.clickable { isExpanded = !isExpanded }
                        } else {
                            Modifier
                        }
                    ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .oneUiIconSquircle(10.dp)
                        .background(palette.iconWellFill),
                    contentAlignment = Alignment.Center
                ) {
                    if (providerIcon != null) {
                        Image(
                            bitmap = providerIcon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Text(
                    text = providerLabel,
                    style = CoverOneUIType.tileSubtitle.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.sectionText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (timeLabel.isNotEmpty()) {
                    Text(
                        text = timeLabel,
                        style = CoverOneUIType.chipLabel.copy(
                            fontWeight = FontWeight.Normal,
                            letterSpacing = 0.sp
                        ),
                        color = palette.sectionText
                    )
                }

                if (providerNotifications.size > 1) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.accentColor.copy(alpha = if (palette.isGlass) 0.28f else 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = providerNotifications.size.toString(),
                            style = CoverOneUIType.chipLabel.copy(letterSpacing = 0.sp),
                            color = if (palette.isGlass) Color.White else palette.accentColor
                        )
                        Icon(
                            imageVector = if (isExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = if (isExpanded) "Collapse notifications" else "Expand notifications",
                            tint = if (palette.isGlass) Color.White else palette.accentColor,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                visibleNotifications.forEachIndexed { index, notification ->
                    // CRITICAL: Key each row by notificationKey so dismissing row 0 never transfers
                    // its settled/dismissed SwipeToDismissBoxState onto row 1!
                    key(notification.notificationKey) {
                        NotificationGroupRow(
                            notification = notification,
                            palette = palette,
                            showExtendedActions = isExpanded || providerNotifications.size == 1,
                            isDeviceLocked = isDeviceLocked,
                            redactOnLockscreen = redactOnLockscreen,
                            hapticsEnabled = hapticsEnabled,
                            onOpen = {
                                if (isDeviceLocked) onRequestUnlock() else onNotificationOpen(notification)
                            },
                            onDismiss = { onDismissNotification(notification.notificationKey) },
                            onSnooze = { onSnoozeNotification(notification.notificationKey) },
                            onPerformAction = { actionIdx ->
                                onPerformAction(notification.notificationKey, actionIdx)
                            },
                            onSendInlineReply = { actionIdx, reply ->
                                onSendInlineReply(notification.notificationKey, actionIdx, reply)
                            },
                            onGestureActiveChanged = { active ->
                                onRowGestureActiveChanged(notification.notificationKey, active)
                            }
                        )
                    }

                    if (index < visibleNotifications.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .height(0.75.dp)
                                .background(palette.dividerColor)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = providerNotifications.size > 1,
                enter = notificationGroupExpandEnter,
                exit = notificationGroupExpandExit
            ) {
                val hiddenCount = (providerNotifications.size - visibleNotifications.size).coerceAtLeast(0)
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isExpanded) "Show less" else "Show $hiddenCount more",
                        style = CoverOneUIType.chipLabel.copy(letterSpacing = 0.2.sp),
                        color = palette.cardPrimaryText,
                        modifier = Modifier
                            .testTag(NotificationPanelTestTags.groupExpandTag(group.packageName))
                            .clip(CircleShape)
                            .background(palette.chipFill)
                            .border(1.dp, palette.chipBorder, CircleShape)
                            .clickable { isExpanded = !isExpanded }
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

/**
 * Single notification item inside [NotificationProviderGroupCard].
 *
 * Supports bidirectional (`StartToEnd` and `EndToStart`) swipe-to-dismiss on clearable items,
 * isolates horizontal drags from `HorizontalPager` via [onGestureActiveChanged], triggers One UI
 * haptic detents, auto-resets if the OS does not remove the notification, and surfaces inline
 * smart replies, notification actions, and 15-minute snoozing when unlocked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationGroupRow(
    notification: CoverNotificationModel,
    palette: NotificationPanelPalette,
    showExtendedActions: Boolean,
    isDeviceLocked: Boolean,
    redactOnLockscreen: Boolean,
    hapticsEnabled: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onSnooze: () -> Unit,
    onPerformAction: (Int) -> Unit,
    onSendInlineReply: (Int, String) -> Unit,
    onGestureActiveChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val latestOnGestureActive by rememberUpdatedState(onGestureActiveChanged)
    val latestHaptics by rememberUpdatedState(hapticsEnabled)

    val dismissState = rememberSwipeToDismissBoxState(
        initialValue = SwipeToDismissBoxValue.Settled,
        positionalThreshold = { totalDistance -> totalDistance * 0.56f }
    )

    // Emit crisp detent tick when crossing into either dismiss target direction.
    var hadArmedTarget by remember { mutableStateOf(false) }
    LaunchedEffect(dismissState.targetValue) {
        val armed = dismissState.targetValue != SwipeToDismissBoxValue.Settled
        if (armed && !hadArmedTarget) {
            hadArmedTarget = true
            OneUiHaptics.perform(context, OneUiHaptics.Event.DETENT_TICK, latestHaptics)
        } else if (!armed && hadArmedTarget) {
            hadArmedTarget = false
        }
        latestOnGestureActive(armed || dismissState.currentValue != SwipeToDismissBoxValue.Settled)
    }

    // Dispatch dismissal and auto-reset back to Settled if the notification remains active (e.g. rejected cancel).
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.StartToEnd ||
            dismissState.currentValue == SwipeToDismissBoxValue.EndToStart
        ) {
            OneUiHaptics.perform(context, OneUiHaptics.Event.DISMISS_COMMIT, latestHaptics)
            onDismiss()
            delay(DISMISS_RESET_FALLBACK_DELAY_MS)
            if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                dismissState.reset()
            }
            latestOnGestureActive(false)
        }
    }

    DisposableEffect(Unit) {
        onDispose { latestOnGestureActive(false) }
    }

    val isContentRedacted = isDeviceLocked &&
        (redactOnLockscreen || notification.visibility == Notification.VISIBILITY_PRIVATE)
    val effectivePreviewText = when {
        isContentRedacted -> notification.publicPreviewText.ifBlank { "Content hidden while locked" }
        else -> notification.previewText.ifBlank { "Tap to open" }
    }

    SwipeToDismissBox(
        state = dismissState,
        modifier = Modifier
            .testTag(NotificationPanelTestTags.rowTag(notification.notificationKey))
            // Detect horizontal drags on the Initial pass inside clearable cards so HorizontalPager
            // freezes immediately before stealing a StartToEnd / EndToStart card swipe.
            .pointerInput(notification.notificationKey, notification.isClearable) {
                if (!notification.isClearable) return@pointerInput
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var dx = 0f
                    var dy = 0f
                    var lockedHorizontal = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val delta = change.positionChange()
                            dx += delta.x
                            dy += delta.y
                            if (!lockedHorizontal && abs(dx) > slop * 0.6f && abs(dx) >= abs(dy)) {
                                lockedHorizontal = true
                                latestOnGestureActive(true)
                            }
                            if (!change.pressed) break
                        }
                    } finally {
                        if (dismissState.targetValue == SwipeToDismissBoxValue.Settled &&
                            dismissState.currentValue == SwipeToDismissBoxValue.Settled
                        ) {
                            latestOnGestureActive(false)
                        }
                    }
                }
            },
        enableDismissFromEndToStart = notification.isClearable,
        enableDismissFromStartToEnd = notification.isClearable,
        backgroundContent = {
            val isDismissTarget = dismissState.targetValue == SwipeToDismissBoxValue.StartToEnd ||
                dismissState.targetValue == SwipeToDismissBoxValue.EndToStart
            val color by animateColorAsState(
                targetValue = if (isDismissTarget) {
                    CoverOSDestructiveColor.copy(alpha = 0.68f)
                } else {
                    Color.Transparent
                },
                animationSpec = oneUiSpring(),
                label = "dismissColor"
            )
            val iconAlignment = if (dismissState.targetValue == SwipeToDismissBoxValue.EndToStart) {
                Alignment.CenterEnd
            } else {
                Alignment.CenterStart
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(CoverOneUITokens.radiusChip))
                    .background(color)
                    .padding(horizontal = 12.dp),
                contentAlignment = iconAlignment
            ) {
                if (isDismissTarget) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Dismiss",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CoverOneUITokens.radiusChip))
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = notification.title,
                            style = CoverOneUIType.tileTitle.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = palette.cardPrimaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = effectivePreviewText,
                            style = CoverOneUIType.tileSubtitle,
                            color = palette.cardSecondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (notification.isOngoing || !notification.isClearable) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.chipFill)
                                .border(1.dp, palette.chipBorder, CircleShape)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Ongoing",
                                style = CoverOneUIType.chipLabel.copy(
                                    fontSize = 11.sp,
                                    letterSpacing = 0.2.sp
                                ),
                                color = palette.sectionText
                            )
                        }
                    } else if (!isDeviceLocked && showExtendedActions) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .testTag(NotificationPanelTestTags.snoozeTag(notification.notificationKey))
                                .clickable {
                                    OneUiHaptics.perform(context, OneUiHaptics.Event.CRISP_CLICK, latestHaptics)
                                    onSnooze()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(palette.chipFill)
                                    .border(1.dp, palette.chipBorder, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Snooze,
                                    contentDescription = "Snooze 15 minutes",
                                    tint = palette.sectionText,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                // Render One UI quick-action pills & 1-tap RemoteInput smart-reply chips when unlocked.
                if (!isDeviceLocked && showExtendedActions && notification.actions.isNotEmpty()) {
                    val replyAction = notification.actions.firstOrNull { it.hasRemoteInput }
                    val smartChoices = replyAction?.smartReplyChoices
                        ?.ifEmpty { notification.systemSmartReplies }
                        .orEmpty()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (replyAction != null && smartChoices.isNotEmpty()) {
                            smartChoices.forEach { choice ->
                                Box(
                                    modifier = Modifier
                                        .testTag(
                                            NotificationPanelTestTags.replyChipTag(
                                                notification.notificationKey,
                                                choice
                                            )
                                        )
                                        .clip(CircleShape)
                                        .background(palette.accentColor.copy(alpha = if (palette.isGlass) 0.26f else 0.14f))
                                        .border(1.dp, palette.accentColor.copy(alpha = 0.50f), CircleShape)
                                        .clickable {
                                            OneUiHaptics.perform(
                                                context,
                                                OneUiHaptics.Event.CRISP_CLICK,
                                                latestHaptics
                                            )
                                            onSendInlineReply(replyAction.index, choice)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = choice,
                                        style = CoverOneUIType.chipLabel.copy(fontSize = 11.sp),
                                        color = if (palette.isGlass) Color.White else palette.accentColor,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        notification.actions
                            .filterNot { it.hasRemoteInput && smartChoices.isNotEmpty() }
                            .forEach { action ->
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(palette.chipFill)
                                        .border(1.dp, palette.chipBorder, CircleShape)
                                        .clickable {
                                            OneUiHaptics.perform(
                                                context,
                                                OneUiHaptics.Event.CRISP_CLICK,
                                                latestHaptics
                                            )
                                            onPerformAction(action.index)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = action.label,
                                        style = CoverOneUIType.chipLabel.copy(fontSize = 11.sp),
                                        color = palette.cardPrimaryText,
                                        maxLines = 1
                                    )
                                }
                            }
                    }
                }
            }
        }
    )
}
