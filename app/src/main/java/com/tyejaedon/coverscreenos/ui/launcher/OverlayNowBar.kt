package com.tyejaedon.coverscreenos.ui.launcher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tyejaedon.coverscreenos.models.CoverMediaTransportAction
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.ui.NowBarAudioWaveform
import com.tyejaedon.coverscreenos.ui.NowBarExpandedMediaCard
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUITokens
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUIType
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiElevatedPanel
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiIconSquircle
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiPanel
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiSlideDown
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiSlideUp
import com.tyejaedon.coverscreenos.ui.usableMediaArtwork
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal object NowBarUiTestTags {
    const val LOCKSCREEN_NOW_BAR_PILL = "now_bar_lockscreen_pill"
    const val STACK_INDICATOR = "now_bar_stack_indicator"
    const val STATUS_BAR_MINI_PILL = "now_bar_status_mini_pill"
    const val EXPANDED_MODAL = "now_bar_expanded_modal"
    const val SWITCHER_ROW = "now_bar_switcher_row"
}

/**
 * Local 1-second epoch ticker used by chronometers and countdowns so Compose updates smoothly
 * without waking `NotificationListenerService` every second.
 */
@Composable
private fun rememberNowBarEpochTicker(enabled: Boolean): Long {
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var nowMs by remember(enabled) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(enabled, lifecycleOwner) {
        if (!enabled) return@LaunchedEffect
        androidx.lifecycle.repeatOnLifecycle(lifecycleOwner.lifecycle, androidx.lifecycle.Lifecycle.State.RESUMED) {
            nowMs = System.currentTimeMillis()
            while (true) {
                delay(1_000L)
                nowMs = System.currentTimeMillis()
            }
        }
    }
    return nowMs
}

/**
 * Samsung One UI 7 style bottom-anchored Now Bar pill for [LockAndDockTile].
 *
 * Automatically hides when [activities] is empty, supports vertical swipe through stacked live
 * activities via [VerticalPager], and invokes [onExpandActivity] on tap.
 */
@Composable
internal fun CoverNowBarPill(
    activities: List<NowBarActivity>,
    onExpandActivity: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = activities.isNotEmpty(),
        enter = fadeIn() + oneUiSlideUp(),
        exit = fadeOut() + oneUiSlideDown(),
        modifier = modifier
    ) {
        if (activities.isEmpty()) return@AnimatedVisibility

        val pagerState = rememberPagerState(pageCount = { activities.size })
        val needsTicker = remember(activities) {
            activities.any {
                it.chronometerBaseMs != null || it.type == NowBarActivityType.CALENDAR_BRIEF
            }
        }
        val nowEpochMs = rememberNowBarEpochTicker(enabled = needsTicker)
        val activeActivity = activities.getOrElse(pagerState.currentPage) { activities.first() }
        val pillShape = CircleShape

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(NowBarUiTestTags.LOCKSCREEN_NOW_BAR_PILL),
            contentAlignment = Alignment.BottomCenter
        ) {
            // Subtle One UI 7 stacked-card depth layer peeking underneath when >1 task is active.
            if (activities.size > 1) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .height(46.dp)
                        .padding(top = 4.dp)
                        .clip(pillShape)
                        .background(Color(0xFF14171F).copy(alpha = 0.62f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), pillShape)
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (activities.size > 1) 4.dp else 0.dp)
                    .height(46.dp)
                    .oneUiPanel(shape = pillShape)
                    .border(
                        width = 0.9.dp,
                        color = activeActivity.accentColor.copy(alpha = 0.42f),
                        shape = pillShape
                    ),
                color = Color.Transparent,
                shape = pillShape
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFF11141C).copy(alpha = 0.88f),
                                    Color(0xFF171B24).copy(alpha = 0.88f)
                                )
                            )
                        )
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VerticalPager(
                            state = pagerState,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) { page ->
                            val item = activities.getOrNull(page) ?: return@VerticalPager
                            CollapsedNowBarRow(
                                activity = item,
                                nowEpochMs = nowEpochMs,
                                onClick = { onExpandActivity(item.id) }
                            )
                        }

                        if (activities.size > 1) {
                            Column(
                                modifier = Modifier
                                    .testTag(NowBarUiTestTags.STACK_INDICATOR)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                repeat(activities.size.coerceAtMost(4)) { index ->
                                    Box(
                                        modifier = Modifier
                                            .size(if (index == pagerState.currentPage) 5.dp else 3.5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (index == pagerState.currentPage) {
                                                    Color.White
                                                } else {
                                                    Color.White.copy(alpha = 0.35f)
                                                }
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsedNowBarRow(
    activity: NowBarActivity,
    nowEpochMs: Long,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NowBarLeadingAvatar(activity = activity, size = 30.dp)

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = activity.title,
                style = CoverOneUIType.tileTitle.copy(fontSize = 13.sp),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier.basicMarquee()
            )
            if (activity.subtitle.isNotBlank()) {
                Text(
                    text = activity.subtitle,
                    style = CoverOneUIType.tileSubtitle.copy(fontSize = 11.sp),
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        NowBarTrailingLiveIndicator(activity = activity, nowEpochMs = nowEpochMs)
    }
}

/**
 * Compact top status-bar mini-pill shown when unlocked on non-lockscreen pages (Widgets, App Grid,
 * Notifications) while at least one live activity is active.
 */
@Composable
internal fun CoverStatusBarNowPill(
    activities: List<NowBarActivity>,
    onClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = activities.firstOrNull() ?: return
    val needsTicker = primary.chronometerBaseMs != null || primary.type == NowBarActivityType.CALENDAR_BRIEF
    val nowEpochMs = rememberNowBarEpochTicker(enabled = needsTicker)

    Surface(
        modifier = modifier
            .testTag(NowBarUiTestTags.STATUS_BAR_MINI_PILL)
            .height(28.dp)
            .widthIn(max = 220.dp)
            .clip(CircleShape)
            .border(0.8.dp, primary.accentColor.copy(alpha = 0.5f), CircleShape)
            .clickable { onClick(primary.id) },
        color = Color(0xFF131722).copy(alpha = 0.90f),
        shape = CircleShape
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NowBarLeadingAvatar(activity = primary, size = 16.dp)
            Text(
                text = resolveCompactMiniPillLabel(primary, nowEpochMs),
                style = CoverOneUIType.chipLabel.copy(fontSize = 11.sp),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (primary.type == NowBarActivityType.MEDIA && primary.notification?.media?.isPlaying == true) {
                NowBarAudioWaveform(isPlaying = true, color = primary.accentColor)
            }
            if (activities.size > 1) {
                Text(
                    text = "+${activities.size - 1}",
                    style = CoverOneUIType.chipLabel.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    color = primary.accentColor
                )
            }
        }
    }
}

private fun resolveCompactMiniPillLabel(activity: NowBarActivity, nowEpochMs: Long): String {
    val chronoBase = activity.chronometerBaseMs
    if (chronoBase != null) {
        val elapsed = formatChronometerDuration(chronoBase, nowEpochMs, activity.isChronometerCountDown)
        return "${activity.title} · $elapsed"
    }
    return when (activity.type) {
        NowBarActivityType.CALENDAR_BRIEF -> {
            val start = activity.calendarEvent?.startTimeMs ?: nowEpochMs
            "${activity.title} · ${formatCalendarCountdown(start, nowEpochMs)}"
        }
        NowBarActivityType.CHARGING_BRIEF -> {
            val pct = activity.batteryStatus?.levelPercent ?: 0
            "Charging $pct%"
        }
        else -> activity.title
    }
}

/**
 * Full-screen interactive Now Bar modal rendered over the cover overlay.
 *
 * Switches cleanly between Media playback controls, Timer/Call/Navigation/Progress live cards,
 * and Calendar/Charging Now Brief cards.
 */
@Composable
internal fun ExpandedNowBarModal(
    activities: List<NowBarActivity>,
    selectedActivityId: String?,
    isDeviceLocked: Boolean,
    onSelectActivity: (String) -> Unit,
    onDismiss: () -> Unit,
    onMediaAction: (CoverNotificationModel, CoverMediaTransportAction) -> Unit,
    onNotificationAction: (String, Int) -> Unit,
    onOpenNotification: (CoverNotificationModel) -> Unit,
    onLaunchPackage: (String) -> Unit,
    onOpenCalendar: () -> Unit = {},
    onRequestUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeActivity = remember(activities, selectedActivityId) {
        activities.firstOrNull { it.id == selectedActivityId } ?: activities.firstOrNull()
    }
    val visible = selectedActivityId != null && activeActivity != null

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + oneUiSlideUp(),
        exit = fadeOut() + oneUiSlideDown(),
        modifier = modifier.fillMaxSize()
    ) {
        val activity = activeActivity ?: return@AnimatedVisibility
        val needsTicker = activity.chronometerBaseMs != null || activity.type == NowBarActivityType.CALENDAR_BRIEF
        val nowEpochMs = rememberNowBarEpochTicker(enabled = needsTicker)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag(NowBarUiTestTags.EXPANDED_MODAL)
                .background(Color.Black.copy(alpha = 0.56f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            val modalMaxHeight = maxHeight
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (activities.size > 1) {
                    Row(
                        modifier = Modifier
                            .testTag(NowBarUiTestTags.SWITCHER_ROW)
                            .fillMaxWidth(0.94f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                    ) {
                        activities.forEach { item ->
                            val isSelected = item.id == activity.id
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) {
                                    item.accentColor.copy(alpha = 0.28f)
                                } else {
                                    Color(0xFF191D28).copy(alpha = 0.85f)
                                },
                                modifier = Modifier
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) item.accentColor else Color.White.copy(alpha = 0.16f),
                                        shape = CircleShape
                                    )
                                    .clip(CircleShape)
                                    .clickable { onSelectActivity(item.id) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    NowBarLeadingAvatar(activity = item, size = 14.dp)
                                    Text(
                                        text = item.title,
                                        style = CoverOneUIType.chipLabel,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 90.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                val mediaNotif = activity.notification
                if (activity.type == NowBarActivityType.MEDIA && mediaNotif != null) {
                    val mediaAvailableHeight = if (activities.size > 1) {
                        (modalMaxHeight - 44.dp).coerceAtLeast(240.dp)
                    } else {
                        modalMaxHeight
                    }
                    NowBarExpandedMediaCard(
                        mediaNotification = mediaNotif,
                        maxHeight = mediaAvailableHeight,
                        onDismiss = onDismiss,
                        onLaunchSourceApp = { media ->
                            if (isDeviceLocked) {
                                onDismiss()
                                onRequestUnlock()
                            } else {
                                onLaunchPackage(media.packageName)
                            }
                        },
                        onAction = onMediaAction,
                        onOpenNotification = { media ->
                            if (isDeviceLocked) {
                                onDismiss()
                                onRequestUnlock()
                            } else {
                                onOpenNotification(media)
                            }
                        }
                    )
                } else {
                    ExpandedNonMediaNowBarCard(
                        activity = activity,
                        nowEpochMs = nowEpochMs,
                        isDeviceLocked = isDeviceLocked,
                        onDismiss = onDismiss,
                        onNotificationAction = onNotificationAction,
                        onOpenNotification = onOpenNotification,
                        onLaunchPackage = onLaunchPackage,
                        onOpenCalendar = onOpenCalendar,
                        onRequestUnlock = onRequestUnlock
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpandedNonMediaNowBarCard(
    activity: NowBarActivity,
    nowEpochMs: Long,
    isDeviceLocked: Boolean,
    onDismiss: () -> Unit,
    onNotificationAction: (String, Int) -> Unit,
    onOpenNotification: (CoverNotificationModel) -> Unit,
    onLaunchPackage: (String) -> Unit,
    onOpenCalendar: () -> Unit,
    onRequestUnlock: () -> Unit
) {
    val cardShape = RoundedCornerShape(CoverOneUITokens.radiusHero)
    Surface(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .oneUiElevatedPanel(shape = cardShape)
            .clip(cardShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        color = Color.Transparent,
        shape = cardShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF1B202C),
                            Color(0xFF12151E)
                        )
                    )
                )
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NowBarLeadingAvatar(activity = activity, size = 24.dp)
                    Text(
                        text = activityTypeBadgeLabel(activity.type),
                        style = MaterialTheme.typography.labelMedium,
                        color = activity.accentColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = activity.title,
                style = CoverOneUIType.sectionTitle,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            val chronoBase = activity.chronometerBaseMs
            if (chronoBase != null) {
                Text(
                    text = formatChronometerDuration(chronoBase, nowEpochMs, activity.isChronometerCountDown),
                    style = CoverOneUIType.sectionTitle.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
                    color = activity.accentColor
                )
            }

            if (activity.type == NowBarActivityType.CALENDAR_BRIEF && activity.calendarEvent != null) {
                val event = activity.calendarEvent
                val timeRange = remember(event.startTimeMs, event.endTimeMs) {
                    val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
                    "${fmt.format(Date(event.startTimeMs))} – ${fmt.format(Date(event.endTimeMs))}"
                }
                Text(
                    text = "${formatCalendarCountdown(event.startTimeMs, nowEpochMs)} · $timeRange",
                    style = CoverOneUIType.tileTitle,
                    color = activity.accentColor
                )
                event.location?.let { location ->
                    Text(
                        text = location,
                        style = CoverOneUIType.tileSubtitle,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (activity.subtitle.isNotBlank()) {
                Text(
                    text = activity.subtitle,
                    style = CoverOneUIType.tileSubtitle,
                    color = Color.White.copy(alpha = 0.85f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (activity.progressFraction != null || activity.isIndeterminateProgress) {
                val fraction = activity.progressFraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = activity.accentColor,
                        trackColor = Color.White.copy(alpha = 0.18f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                } else {
                    LinearProgressIndicator(
                        color = activity.accentColor,
                        trackColor = Color.White.copy(alpha = 0.18f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                }
            }

            val notif = activity.notification
            if (activity.actions.isNotEmpty() && notif != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    activity.actions.forEach { action ->
                        Surface(
                            shape = CircleShape,
                            color = activity.accentColor.copy(alpha = 0.22f),
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .border(1.dp, activity.accentColor.copy(alpha = 0.55f), CircleShape)
                                .clip(CircleShape)
                                .clickable {
                                    if (isDeviceLocked) {
                                        onDismiss()
                                        onRequestUnlock()
                                    } else {
                                        onNotificationAction(notif.notificationKey, action.index)
                                    }
                                }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = action.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            val isCalendarBrief = activity.type == NowBarActivityType.CALENDAR_BRIEF
            if (notif != null || activity.packageName != null || isCalendarBrief) {
                Spacer(modifier = Modifier.height(2.dp))
                val actionLabel = when {
                    isCalendarBrief -> if (isDeviceLocked) "Unlock to open Calendar" else "Open Calendar"
                    isDeviceLocked -> "Unlock to open app"
                    else -> "Open app"
                }
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier
                        .align(Alignment.End)
                        .clip(CircleShape)
                        .clickable {
                            when {
                                isDeviceLocked -> {
                                    onDismiss()
                                    onRequestUnlock()
                                }
                                isCalendarBrief -> {
                                    onDismiss()
                                    onOpenCalendar()
                                }
                                notif != null -> {
                                    onDismiss()
                                    onOpenNotification(notif)
                                }
                                activity.packageName != null -> {
                                    onDismiss()
                                    onLaunchPackage(activity.packageName)
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun NowBarLeadingAvatar(activity: NowBarActivity, size: androidx.compose.ui.unit.Dp) {
    val artwork = usableMediaArtwork(activity.notification?.media?.artworkBitmap)
    val appIcon = activity.packageName?.let { rememberPackageIconBitmap(it) }

    when {
        artwork != null -> {
            Image(
                bitmap = artwork.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.size(size).oneUiIconSquircle(size * 0.32f)
            )
        }
        appIcon != null -> {
            Image(
                bitmap = appIcon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.size(size).oneUiIconSquircle(size * 0.32f)
            )
        }
        else -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(activity.accentColor.copy(alpha = 0.24f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = activityTypeIcon(activity.type),
                    contentDescription = null,
                    tint = activity.accentColor,
                    modifier = Modifier.size(size * 0.62f)
                )
            }
        }
    }
}

@Composable
private fun NowBarTrailingLiveIndicator(activity: NowBarActivity, nowEpochMs: Long) {
    val chronoBase = activity.chronometerBaseMs
    if (chronoBase != null) {
        Text(
            text = formatChronometerDuration(chronoBase, nowEpochMs, activity.isChronometerCountDown),
            style = CoverOneUIType.chipLabel.copy(fontWeight = FontWeight.SemiBold),
            color = activity.accentColor,
            maxLines = 1
        )
        return
    }

    when (activity.type) {
        NowBarActivityType.MEDIA -> {
            val isPlaying = activity.notification?.media?.isPlaying == true
            if (isPlaying) {
                NowBarAudioWaveform(isPlaying = true, color = activity.accentColor)
            } else {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = "Paused",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        NowBarActivityType.LIVE_PROGRESS -> {
            val fraction = activity.progressFraction
            if (fraction != null) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { fraction },
                        color = activity.accentColor,
                        trackColor = Color.White.copy(alpha = 0.2f),
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "${(fraction * 100f).roundToInt()}",
                        style = CoverOneUIType.chipLabel.copy(fontSize = 8.sp),
                        color = Color.White
                    )
                }
            } else {
                CircularProgressIndicator(
                    color = activity.accentColor,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        NowBarActivityType.CALENDAR_BRIEF -> {
            val start = activity.calendarEvent?.startTimeMs ?: nowEpochMs
            Surface(
                shape = CircleShape,
                color = activity.accentColor.copy(alpha = 0.22f)
            ) {
                Text(
                    text = formatCalendarCountdown(start, nowEpochMs),
                    style = CoverOneUIType.chipLabel,
                    color = activity.accentColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        NowBarActivityType.CHARGING_BRIEF -> {
            val pct = activity.batteryStatus?.levelPercent ?: 0
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.BatteryChargingFull,
                    contentDescription = null,
                    tint = activity.accentColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "$pct%",
                    style = CoverOneUIType.chipLabel,
                    color = activity.accentColor
                )
            }
        }
        NowBarActivityType.ACTIVE_CALL,
        NowBarActivityType.TIMER_CHRONOMETER,
        NowBarActivityType.NAVIGATION -> {
            Icon(
                imageVector = activityTypeIcon(activity.type),
                contentDescription = null,
                tint = activity.accentColor,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun activityTypeIcon(type: NowBarActivityType): ImageVector = when (type) {
    NowBarActivityType.ACTIVE_CALL -> Icons.Filled.Call
    NowBarActivityType.TIMER_CHRONOMETER -> Icons.Filled.Timer
    NowBarActivityType.NAVIGATION -> Icons.Filled.Navigation
    NowBarActivityType.MEDIA -> Icons.Filled.Pause
    NowBarActivityType.LIVE_PROGRESS -> Icons.Filled.Download
    NowBarActivityType.CALENDAR_BRIEF -> Icons.Filled.CalendarToday
    NowBarActivityType.CHARGING_BRIEF -> Icons.Filled.BatteryChargingFull
}

private fun activityTypeBadgeLabel(type: NowBarActivityType): String = when (type) {
    NowBarActivityType.ACTIVE_CALL -> "Active call"
    NowBarActivityType.TIMER_CHRONOMETER -> "Timer"
    NowBarActivityType.NAVIGATION -> "Navigation"
    NowBarActivityType.MEDIA -> "Now playing"
    NowBarActivityType.LIVE_PROGRESS -> "Live update"
    NowBarActivityType.CALENDAR_BRIEF -> "Now Brief · Calendar"
    NowBarActivityType.CHARGING_BRIEF -> "Now Brief · Battery"
}
