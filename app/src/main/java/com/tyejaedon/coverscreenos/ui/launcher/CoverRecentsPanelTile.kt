package com.tyejaedon.coverscreenos.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.models.AppModel
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.samsung.OneUiHaptics
import com.tyejaedon.coverscreenos.ui.CoverSearchUiTestTags
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverPanelCornerRadius
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUIType
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiEffectiveAccent
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiIconSquircle
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiPanel
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiSpring
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// Upward drag distance on a recent-app card required to dismiss it from Recents history.
private val RECENTS_CARD_DISMISS_THRESHOLD = 46.dp
// Fast upward flick velocity (dp/s) that dismisses a task card even with a shorter 22dp flick.
private val RECENTS_CARD_FLING_DISMISS_VELOCITY_DPS = 520.dp
private val RECENTS_CARD_MIN_FLICK_DISTANCE = 20.dp
// Downward pull distance on a task card that opens/expands the app (One UI Recents pull-down gesture).
private val RECENTS_CARD_PULL_OPEN_THRESHOLD = 40.dp
// Downward drag distance on the Recents sheet header/background that closes the Recents sheet.
private val RECENTS_SHEET_SWIPE_CLOSE_THRESHOLD = 44.dp

internal object RecentsPanelTestTags {
    const val CLEAR_ALL_BUTTON = "recents_clear_all_button"
    const val CLOSE_PANEL_BUTTON = "recents_close_panel_button"
    fun cardTag(packageName: String) = "recents_task_card_$packageName"
    fun lockTag(packageName: String) = "recents_task_lock_$packageName"
    fun dismissTag(packageName: String) = "recents_task_dismiss_$packageName"
}

/**
 * Samsung One UI 8 Cover Recents Task Switcher carousel displayed inside the cover launcher overlay.
 *
 * Gesture & customization capabilities:
 * - **Swipe up (or fast upward flick)** on a task card: dismisses the app from Recents with a
 *   spring snap-back if cancelled and a crisp haptic detent when crossing the commit threshold.
 * - **Swipe down** on a task card (or tap): launches/resumes that app on the cover display.
 * - **Pin / Keep-Open lock**: protects pinned apps from "Close All", matching Samsung One UI Recents.
 * - **Swipe down on the sheet / tap outside scrim**: closes the Recents overview.
 * - **High-contrast frosted palette**: always uses crisp light-on-dark tokens over the dark Haze
 *   frost layer so Light Mode never turns labels unreadable.
 */
@Composable
internal fun CoverRecentsPanelTile(
    recentApps: List<AppModel>,
    notifications: List<CoverNotificationModel>,
    onAppSelected: (AppModel) -> Unit,
    onDismissApp: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismissPanel: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    lockedPackages: Set<String> = emptySet(),
    onToggleLockApp: (String) -> Unit = {},
    hapticsEnabled: Boolean = true
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val accent = oneUiEffectiveAccent()
    val cardShape = RoundedCornerShape(LocalCoverPanelCornerRadius.current)
    val dismissThresholdPx = with(density) { RECENTS_CARD_DISMISS_THRESHOLD.toPx() }
    val minFlickPx = with(density) { RECENTS_CARD_MIN_FLICK_DISTANCE.toPx() }
    val flingVelocityPx = with(density) { RECENTS_CARD_FLING_DISMISS_VELOCITY_DPS.toPx() }
    val pullOpenThresholdPx = with(density) { RECENTS_CARD_PULL_OPEN_THRESHOLD.toPx() }
    val sheetCloseThresholdPx = with(density) { RECENTS_SHEET_SWIPE_CLOSE_THRESHOLD.toPx() }

    val latestNotificationByPackage = remember(notifications) {
        notifications
            .sortedByDescending { it.postTime }
            .associateBy { it.packageName }
    }
    val hasUnlockedApps = remember(recentApps, lockedPackages) {
        recentApps.any { it.packageName !in lockedPackages }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(CoverSearchUiTestTags.RECENTS_PANEL)
    ) {
        // Scrim behind the task switcher; tapping outside closes the Recents sheet.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissPanel
                )
        )

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .oneUiPanel(shape = cardShape, hazeState = hazeState, blurRadius = 26.dp)
                .background(Color(0xFF12141C).copy(alpha = 0.72f), cardShape)
                .pointerInput(sheetCloseThresholdPx) {
                    var sheetDragY = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, dragAmount -> sheetDragY += dragAmount },
                        onDragEnd = {
                            if (sheetDragY >= sheetCloseThresholdPx) {
                                onDismissPanel()
                            }
                            sheetDragY = 0f
                        },
                        onDragCancel = { sheetDragY = 0f }
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Recent Apps",
                        style = CoverOneUIType.sectionTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    if (recentApps.isNotEmpty()) {
                        Text(
                            text = "Swipe up to close · Pin to keep",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.66f)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (hasUnlockedApps) {
                        Box(
                            modifier = Modifier
                                .testTag(RecentsPanelTestTags.CLEAR_ALL_BUTTON)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.24f))
                                .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
                                .clickable {
                                    OneUiHaptics.perform(context, OneUiHaptics.Event.DISMISS_COMMIT, hapticsEnabled)
                                    onClearAll()
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Close all",
                                style = CoverOneUIType.chipLabel,
                                color = Color.White
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .testTag(RecentsPanelTestTags.CLOSE_PANEL_BUTTON)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .semantics {
                                role = Role.Button
                                contentDescription = "Close Recents"
                            }
                            .clickable(onClick = onDismissPanel),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (recentApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(116.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No recent cover apps",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                }
            } else {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items = recentApps, key = { it.packageName }) { app ->
                        val isLocked = app.packageName in lockedPackages
                        RecentTaskCard(
                            app = app,
                            notification = latestNotificationByPackage[app.packageName],
                            isLocked = isLocked,
                            accentColor = accent,
                            dismissThresholdPx = dismissThresholdPx,
                            minFlickPx = minFlickPx,
                            flingVelocityPx = flingVelocityPx,
                            pullOpenThresholdPx = pullOpenThresholdPx,
                            hapticsEnabled = hapticsEnabled,
                            onSelect = { onAppSelected(app) },
                            onToggleLock = {
                                OneUiHaptics.perform(context, OneUiHaptics.Event.CRISP_CLICK, hapticsEnabled)
                                onToggleLockApp(app.packageName)
                            },
                            onDismiss = {
                                OneUiHaptics.perform(context, OneUiHaptics.Event.DISMISS_COMMIT, hapticsEnabled)
                                onDismissApp(app.packageName)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentTaskCard(
    app: AppModel,
    notification: CoverNotificationModel?,
    isLocked: Boolean,
    accentColor: Color,
    dismissThresholdPx: Float,
    minFlickPx: Float,
    flingVelocityPx: Float,
    pullOpenThresholdPx: Float,
    hapticsEnabled: Boolean,
    onSelect: () -> Unit,
    onToggleLock: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val iconBitmap = rememberPackageIconBitmap(app.packageName)
    val dragOffsetY = remember(app.packageName) { Animatable(0f) }
    var crossedDismissDetent by remember(app.packageName) { mutableStateOf(false) }

    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestHaptics by rememberUpdatedState(hapticsEnabled)

    val fadeAlpha = (1f - ((-dragOffsetY.value) / (dismissThresholdPx * 1.8f)).coerceIn(0f, 0.72f))

    Box(
        modifier = Modifier
            .width(124.dp)
            .height(138.dp)
            .testTag(RecentsPanelTestTags.cardTag(app.packageName))
            .offset { IntOffset(0, dragOffsetY.value.roundToInt()) }
            .alpha(fadeAlpha)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = if (isLocked) 0.16f else 0.11f))
            .border(
                width = 1.dp,
                color = if (isLocked) accentColor.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.18f),
                shape = RoundedCornerShape(20.dp)
            )
            .pointerInput(app.packageName, dismissThresholdPx, pullOpenThresholdPx) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var totalDx = 0f
                    var totalDy = 0f
                    var verticalLocked = false
                    var horizontalAborted = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed && !verticalLocked) {
                            horizontalAborted = true
                            break
                        }

                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y
                        velocityTracker.addPosition(change.uptimeMillis, change.position)

                        if (!verticalLocked) {
                            if (abs(totalDx) > slop && abs(totalDx) > abs(totalDy) * 1.15f) {
                                // Yield horizontal drag cleanly to the parent LazyRow carousel!
                                horizontalAborted = true
                                break
                            }
                            if (abs(totalDy) > slop && abs(totalDy) >= abs(totalDx)) {
                                verticalLocked = true
                            }
                        }

                        if (verticalLocked) {
                            change.consume()
                            val clampedOffset = (dragOffsetY.value + delta.y)
                                .coerceIn(-dismissThresholdPx * 2.2f, pullOpenThresholdPx * 1.35f)
                            scope.launch { dragOffsetY.snapTo(clampedOffset) }

                            val nowPastDetent = clampedOffset <= -dismissThresholdPx
                            if (nowPastDetent && !crossedDismissDetent) {
                                crossedDismissDetent = true
                                OneUiHaptics.perform(context, OneUiHaptics.Event.DETENT_TICK, latestHaptics)
                            } else if (!nowPastDetent && crossedDismissDetent) {
                                crossedDismissDetent = false
                            }
                        }

                        if (!change.pressed) {
                            if (verticalLocked) {
                                val vy = velocityTracker.calculateVelocity().y
                                val currentY = dragOffsetY.value
                                val shouldDismiss = !isLocked && (
                                    currentY <= -dismissThresholdPx ||
                                        (currentY <= -minFlickPx && vy <= -flingVelocityPx)
                                    )
                                val shouldOpen = currentY >= pullOpenThresholdPx
                                crossedDismissDetent = false
                                when {
                                    shouldDismiss -> latestOnDismiss()
                                    shouldOpen -> {
                                        scope.launch { dragOffsetY.snapTo(0f) }
                                        latestOnSelect()
                                    }
                                    else -> {
                                        scope.launch {
                                            dragOffsetY.animateTo(0f, animationSpec = oneUiSpring())
                                        }
                                    }
                                }
                            }
                            break
                        }
                    }

                    if (horizontalAborted && dragOffsetY.value != 0f) {
                        crossedDismissDetent = false
                        scope.launch { dragOffsetY.animateTo(0f, animationSpec = oneUiSpring()) }
                    }
                }
            }
            .clickable(onClick = onSelect)
            .padding(8.dp)
    ) {
        // Top bar: One UI Keep-Open Pin/Lock toggle on start, Close button on end.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .testTag(RecentsPanelTestTags.lockTag(app.packageName))
                    .semantics {
                        role = Role.Button
                        contentDescription = if (isLocked) "Unlock ${app.name}" else "Keep ${app.name} open"
                    }
                    .clickable(onClick = onToggleLock),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(
                            if (isLocked) accentColor.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.36f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .testTag(RecentsPanelTestTags.dismissTag(app.packageName))
                    .semantics {
                        role = Role.Button
                        contentDescription = "Dismiss ${app.name}"
                    }
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = app.name,
                    modifier = Modifier
                        .size(42.dp)
                        .oneUiIconSquircle(13.dp)
                )
            } else {
                Spacer(modifier = Modifier.size(42.dp))
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = app.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )

            val snippet = notification?.previewText?.takeIf { it.isNotBlank() }
                ?: notification?.title?.takeIf { it.isNotBlank() }
                ?: if (isLocked) "Pinned open" else null
            if (snippet != null) {
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isLocked && notification == null) accentColor else Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
