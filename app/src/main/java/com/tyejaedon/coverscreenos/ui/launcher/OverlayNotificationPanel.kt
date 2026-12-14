package com.tyejaedon.coverscreenos.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.notifications.CoverNotificationListenerService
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

private const val NOTIFICATION_RECENT_WINDOW_MS = 60L * 60L * 1000L // "Now" vs "Earlier" boundary.

internal object NotificationPanelTestTags {
    const val HEADER_TITLE = "notification_panel_header"
    const val HEADER_COUNT = "notification_panel_header_count"
    const val CLEAR_ALL_BUTTON = "notification_panel_clear_all"
    const val ONGOING_TOGGLE = "notification_panel_ongoing_toggle"
    const val ONGOING_HIDDEN_HINT = "notification_panel_ongoing_hidden_hint"
    fun groupHeaderTag(packageName: String) = "notification_group_header_$packageName"
    fun groupExpandTag(packageName: String) = "notification_group_expand_$packageName"
}

@Immutable
private data class NotificationPanelPalette(
    val isGlass: Boolean,
    val backdropColor: Color,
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
                headerText = Color.White,
                sectionText = Color.White.copy(alpha = 0.80f),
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

// Fade + spring-slide transitions when expanding or collapsing stacked notifications inside an app card.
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

/**
 * Groups active notifications originating from a single app (`packageName`), ordered newest-first.
 */
private data class NotificationProviderGroup(
    val packageName: String,
    val notifications: List<CoverNotificationModel>
)

/**
 * Aggregates flat [notifications] into per-package groups sorted by Android shade rank
 * (`systemRank` ascending), with `postTime` descending as tie-breaker both within each app card
 * and across the resulting list of provider groups.
 */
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

private fun formatNotificationRelativeTime(postTimeMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (postTimeMs <= 0L) return ""
    val diffMs = (nowMs - postTimeMs).coerceAtLeast(0L)
    return when {
        diffMs < DateUtils.MINUTE_IN_MILLIS -> "Now"
        diffMs < DateUtils.HOUR_IN_MILLIS -> "${diffMs / DateUtils.MINUTE_IN_MILLIS}m"
        diffMs < DateUtils.DAY_IN_MILLIS -> "${diffMs / DateUtils.HOUR_IN_MILLIS}h"
        else -> "${diffMs / DateUtils.DAY_IN_MILLIS}d"
    }
}

/** One UI tonal pill toggle allowing the user to collapse or expand ongoing/non-clearable notifications. */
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

/** Sticky One UI bucket header ("Now" or "Earlier") displayed above grouped notification cards. */
@Composable
private fun NotificationSectionHeader(
    title: String,
    palette: NotificationPanelPalette
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = title,
            style = OneUITheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = palette.sectionText
        )
    }
}

/** One UI header bar anchoring the cover notification shade with an unread count and Clear all pill. */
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
 * Uses solid One UI 8 card surfaces by default ([useGlassmorphism] = `false`) or frosted Haze blur
 * when opted in, keeps ongoing/non-clearable items collapsed by default ([hideOngoingNotifications]),
 * and persists toggle state via [onToggleHideOngoing].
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
    }
) {
    val effectiveHazeState = if (useGlassmorphism) hazeState else null
    val palette = rememberNotificationPanelPalette(isGlass = effectiveHazeState != null)

    // Media playback sessions live in the Now Bar, so keep them out of the notification list.
    val panelNotifications = remember(notifications) {
        notifications.filterNot { it.isMediaNotification }
    }
    // Partition incoming alerts into persistent/non-clearable items vs. normal dismissible items.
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
    // Group notifications by sender app so multiple messages from one app collapse into one card.
    val ongoingGroupedNotifications = remember(ongoingNotifications) {
        groupNotificationsByProvider(ongoingNotifications)
    }
    val importantGroupedNotifications = remember(importantNotifications) {
        groupNotificationsByProvider(importantNotifications)
    }
    // Bucket dismissible app groups into "Now" (posted within the last hour) vs. "Earlier".
    val nowGroups = remember(importantGroupedNotifications) {
        importantGroupedNotifications.filter { isRecentGroup(it) }
    }
    val earlierGroups = remember(importantGroupedNotifications) {
        importantGroupedNotifications.filterNot { isRecentGroup(it) }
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
                    onClearAll = onClearAllNotifications
                )
            }

            if (ongoingNotifications.isNotEmpty()) {
                item(key = "ongoing_toggle") {
                    OngoingCollapseToggle(
                        collapseOngoing = hideOngoingNotifications,
                        ongoingCount = ongoingNotifications.size,
                        palette = palette,
                        onToggle = { onToggleHideOngoing(!hideOngoingNotifications) }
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
                            onNotificationOpen = onNotificationOpen,
                            onDismissNotification = onDismissNotification,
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
                        onNotificationOpen = onNotificationOpen,
                        onDismissNotification = onDismissNotification,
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
                        onNotificationOpen = onNotificationOpen,
                        onDismissNotification = onDismissNotification,
                        hazeState = effectiveHazeState
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

/**
 * Returns `true` if the newest notification in [group] was posted within [NOTIFICATION_RECENT_WINDOW_MS].
 */
private fun isRecentGroup(group: NotificationProviderGroup): Boolean {
    val latestPostTime = group.notifications.maxOfOrNull { it.postTime } ?: return true
    return (System.currentTimeMillis() - latestPostTime) <= NOTIFICATION_RECENT_WINDOW_MS
}

/**
 * One UI grouped notification card for a single source app (`group.packageName`).
 */
@Composable
private fun NotificationProviderGroupCard(
    group: NotificationProviderGroup,
    palette: NotificationPanelPalette,
    onNotificationOpen: (CoverNotificationModel) -> Unit,
    onDismissNotification: (String) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null
) {
    val cardShape = RoundedCornerShape(LocalCoverPanelCornerRadius.current)
    val providerIcon = rememberPackageIconBitmap(group.packageName)
    val providerLabel = rememberPackageLabel(group.packageName)
    var isExpanded by remember(group.packageName) { mutableStateOf(false) }
    val providerNotifications = group.notifications
    val latestPostTime = providerNotifications.maxOfOrNull { it.postTime } ?: 0L
    val timeLabel = remember(latestPostTime) { formatNotificationRelativeTime(latestPostTime) }

    // Collapse multi-notification apps to 1 top preview row by default (matching One UI cards).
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
                    NotificationGroupRow(
                        notification = notification,
                        palette = palette,
                        onOpen = { onNotificationOpen(notification) },
                        onDismiss = { onDismissNotification(notification.notificationKey) }
                    )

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
 * Wraps the row in Material 3's `SwipeToDismissBox` (start-to-end swipe enabled only when
 * `notification.isClearable` is true, requiring a 60% drag threshold) and invokes [onOpen] on tap
 * or [onDismiss] once settled in the dismissed state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationGroupRow(
    notification: CoverNotificationModel,
    palette: NotificationPanelPalette,
    onOpen: () -> Unit,
    onDismiss: () -> Unit
) {
    // Require a 60% horizontal drag before committing dismissal to prevent accidental swipes while scrolling.
    val dismissState = rememberSwipeToDismissBoxState(
        initialValue = SwipeToDismissBoxValue.Settled,
        positionalThreshold = { totalDistance -> totalDistance * 0.6f }
    )

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.StartToEnd) {
            onDismiss()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromEndToStart = false,
        enableDismissFromStartToEnd = notification.isClearable,
        backgroundContent = {
            val color by animateColorAsState(
                targetValue = when (dismissState.targetValue) {
                    SwipeToDismissBoxValue.StartToEnd -> CoverOSDestructiveColor.copy(alpha = 0.65f)
                    else -> Color.Transparent
                },
                animationSpec = oneUiSpring(),
                label = "dismissColor"
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(CoverOneUITokens.radiusChip))
                    .background(color)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (dismissState.targetValue == SwipeToDismissBoxValue.StartToEnd) {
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CoverOneUITokens.radiusChip))
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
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
                        text = notification.previewText.ifBlank { "Tap to open" },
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
                }
            }
        }
    )
}
