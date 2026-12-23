package com.tyejaedon.coverscreenos.ui

import com.tyejaedon.coverscreenos.ui.launcher.rememberPackageIconBitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.datastore.CoverGridDensity
import com.tyejaedon.coverscreenos.models.AppModel
import com.tyejaedon.coverscreenos.ui.theme.CoverOSTextStyles
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverOverlayAccent
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverOverlayOnAccent
import com.tyejaedon.coverscreenos.ui.theme.coverMinimumTouchTarget
import com.tyejaedon.coverscreenos.ui.theme.coverScreenPadding
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUIType
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUITokens
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiIconSquircle
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiPanel
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Fixed column count for each cover launcher app-grid page. */
private const val GRID_COLUMNS = 4

/** Fixed row count for each cover launcher app-grid page. */
private const val GRID_ROWS = 3

/** Total slots rendered per 4x3 grid page (12), driving pagination and placeholder padding. */
private const val APPS_PER_GRID_PAGE = GRID_COLUMNS * GRID_ROWS

/** Number of pinned shortcut slots rendered inside the One UI bottom dock pill. */
private const val DOCK_SLOT_COUNT = 4

/** Scrub speed multiplier so short horizontal thumb drags span across all pager dots smoothly. */
private const val INDICATOR_SCRUB_SENSITIVITY = 1.45f

/** Minimum uptime milliseconds between scrub page jumps to avoid jittery rapid pager updates. */
private const val INDICATOR_SCRUB_INTERVAL_MS = 42L

/** Uniform horizontal and vertical gap between tiles in the 4x3 app grid. */
private val GRID_TILE_GAP = 6.dp

/** Inner padding around each 4x3 app grid page, clearing top pager chrome while keeping bottom compact. */
private val GRID_CONTENT_PADDING = PaddingValues(start = 6.dp, top = 14.dp, end = 6.dp, bottom = 2.dp)

/**
 * Renders one fixed 4x3 (`GRID_COLUMNS` x `GRID_ROWS`) non-scrollable app grid page inside the
 * cover screen's `HorizontalPager`.
 *
 * Shows [APPS_PER_GRID_PAGE] lightweight placeholder dots while [deferHydration] is `true` so the
 * initial overlay frame commits quickly, displays [emptyStateLabel] when no apps match, and pads
 * partial trailing pages with [AppGridPlaceholderTile]s to preserve consistent row/column spacing.
 * Accepts [hazeState] to match the shared pager tile signature.
 */
@Composable
internal fun AppGridPageTile(
    apps: List<AppModel>,
    deferHydration: Boolean,
    emptyStateLabel: String = "No launchable apps",
    onAppSelected: (AppModel) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    gridDensity: CoverGridDensity = CoverGridDensity.GRID_4X3,
    showAppLabels: Boolean = true,
    topClearancePaddingDp: Int = 14
) {
    val columns = gridDensity.columns
    val appsPerPage = gridDensity.appsPerPage
    val contentPadding = PaddingValues(
        start = 6.dp,
        top = topClearancePaddingDp.dp,
        end = 6.dp,
        bottom = 2.dp
    )
    if (deferHydration) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = modifier,
            contentPadding = contentPadding,
            userScrollEnabled = false,
            horizontalArrangement = Arrangement.spacedBy(GRID_TILE_GAP),
            verticalArrangement = Arrangement.spacedBy(GRID_TILE_GAP)
        ) {
            repeat(appsPerPage) {
                item { AppGridPlaceholderTile(gridDensity = gridDensity) }
            }
        }
        return
    }

    if (apps.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = emptyStateLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f)
            )
        }
        return
    }

    val displaySlots = remember(apps, appsPerPage) {
        val placeholderCount = (appsPerPage - apps.size).coerceAtLeast(0)
        apps.map { it as AppModel? } + List(placeholderCount) { null }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier,
        contentPadding = contentPadding,
        userScrollEnabled = false,
        horizontalArrangement = Arrangement.spacedBy(GRID_TILE_GAP),
        verticalArrangement = Arrangement.spacedBy(GRID_TILE_GAP)
    ) {
        itemsIndexed(
            items = displaySlots,
            key = { index, app -> app?.stableKey ?: "placeholder_$index" }
        ) { _, app ->
            if (app == null) {
                AppGridPlaceholderTile(gridDensity = gridDensity)
            } else {
                AppGridTile(
                    app = app,
                    onClick = { onAppSelected(app) },
                    hazeState = hazeState,
                    gridDensity = gridDensity,
                    showLabel = showAppLabels
                )
            }
        }
    }
}

/**
 * Floating circular alphabetical badge shown during pager swipes or indicator scrubbing to
 * preview the starting letter of the target app grid page.
 */
@Composable
internal fun GridPageLetterTooltip(letter: String?, visible: Boolean, modifier: Modifier = Modifier) {
    if (!visible || letter == null) return
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(LocalCoverOverlayAccent.current),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = LocalCoverOverlayOnAccent.current,
            maxLines = 1
        )
    }
}

/**
 * Returns the uppercase leading character of the first app on [pagerPageIndex], or `null` when
 * [pagerPageIndex] points to a non-grid page (notifications, lockscreen, or widget host).
 */
internal fun gridPageStartLetterForPagerPage(
    pagerPageIndex: Int,
    appPages: List<List<AppModel>>,
    firstAppGridPageIndex: Int
): String? {
    // Zero-based index into appPages; negative indices point to non-app pages (notifications/lock/widgets).
    val appPageIndex = pagerPageIndex - firstAppGridPageIndex
    if (appPageIndex < 0) return null
    // Leading character of the first app on this grid page, falling back to "#" when empty.
    val firstAppName = appPages.getOrNull(appPageIndex)?.firstOrNull()?.name?.trim().orEmpty()
    if (firstAppName.isEmpty()) return "#"
    val firstChar = firstAppName.first()
    return if (firstChar.isLetter()) firstChar.uppercaseChar().toString() else firstChar.toString()
}

/**
 * Interactive dot-and-pill pager indicator synchronized with [pagerState].
 *
 * Tracks continuous scroll progress (`currentPage + currentPageOffsetFraction`) to glide the
 * accent pill across dots, and supports both tap-to-jump and accelerated horizontal drag
 * scrubbing ([INDICATOR_SCRUB_SENSITIVITY], throttled by [INDICATOR_SCRUB_INTERVAL_MS]) while
 * reporting scrub state via [onScrubActiveChanged].
 */
@Composable
internal fun PageIndicator(
    pagerState: PagerState,
    pageCount: Int,
    modifier: Modifier = Modifier,
    onScrubActiveChanged: (Boolean) -> Unit = {}
) {
    if (pageCount <= 1) return

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    // Keep pointerInput coroutines reading the latest callback without restarting gesture detectors.
    val latestOnScrubActiveChanged by androidx.compose.runtime.rememberUpdatedState(onScrubActiveChanged)

    // True while actively dragging across the indicator strip; widens the active pill for tactile feedback.
    var isDragging by remember { mutableStateOf(false) }
    // Measured pixel width of the inner dot track (excluding touch padding) for tap/drag fraction math.
    var indicatorWidthPx by remember { mutableIntStateOf(0) }
    // Last page jumped to during the active drag so duplicate scrollToPage calls are skipped.
    var lastScrubbedPage by remember { androidx.compose.runtime.mutableIntStateOf(pagerState.currentPage) }
    // Uptime timestamp of the last scrub jump used to throttle updates to INDICATOR_SCRUB_INTERVAL_MS.
    var lastScrubTimestampMs by remember { mutableLongStateOf(0L) }

    // Visual dot/pill sizes and expanded hit-target padding around the compact indicator dots.
    val dotDiameter = 5.dp
    val dotSpacing = 6.dp
    val hitAreaHorizontalPadding = 14.dp
    val hitAreaVerticalPadding = 8.dp

    fun requestPageScroll(targetPage: Int) {
        if (targetPage != pagerState.currentPage) {
            scope.launch { pagerState.scrollToPage(targetPage) }
        }
    }

    // Continuous fractional pager position (page + offset) driving smooth pill gliding across dots.
    val currentProgress = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, (pageCount - 1).toFloat())
    // Expanded active indicator pill width while dragging so the active position stays easy to see.
    val activePillWidth = if (isDragging) 18.dp else 14.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .wrapContentWidth()
                .height(20.dp)
                .onSizeChanged {
                    indicatorWidthPx = (it.width - (hitAreaHorizontalPadding.value * 2 * density.density).roundToInt()).coerceAtLeast(0)
                }
                .pointerInput(pageCount) {
                    detectTapGestures(
                        onPress = { offset ->
                            latestOnScrubActiveChanged(true)
                            if (indicatorWidthPx > 0) {
                                val localX = offset.x - with(density) { hitAreaHorizontalPadding.toPx() }
                                val fraction = (localX / indicatorWidthPx).coerceIn(0f, 1f)
                                val targetPage = (fraction * (pageCount - 1)).roundToInt()
                                requestPageScroll(targetPage)
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            // tryAwaitRelease() returns true if the user actually released (a real
                            // tap) and false if the gesture was cancelled — which happens when the
                            // sibling horizontal-drag gesture takes over the pointer. In that case
                            // the drag gesture's onDragEnd/onDragCancel is responsible for the
                            // scrub=false transition, so do NOT emit false here (otherwise we get
                            // a transient true→false→true blip that trips the tooltip hide delay
                            // and makes the grid letter disappear mid-drag).
                            val released = tryAwaitRelease()
                            if (released) {
                                latestOnScrubActiveChanged(false)
                            }
                        }
                    )
                }
                .pointerInput(pageCount) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            latestOnScrubActiveChanged(true)
                            lastScrubbedPage = pagerState.currentPage
                            if (indicatorWidthPx > 0) {
                                val localX = offset.x - with(density) { hitAreaHorizontalPadding.toPx() }
                                val fraction = (localX / indicatorWidthPx).coerceIn(0f, 1f)
                                val targetPage = (fraction * (pageCount - 1)).roundToInt()
                                if (targetPage != lastScrubbedPage) {
                                    lastScrubbedPage = targetPage
                                    requestPageScroll(targetPage)
                                }
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val now = SystemClock.uptimeMillis()
                            if ((now - lastScrubTimestampMs) < INDICATOR_SCRUB_INTERVAL_MS) return@detectHorizontalDragGestures

                            if (indicatorWidthPx > 0) {
                                val localX = change.position.x - with(density) { hitAreaHorizontalPadding.toPx() }
                                val baseFraction = (localX / indicatorWidthPx).coerceIn(0f, 1f)
                                val centered = baseFraction - 0.5f
                                val adjustedFraction = ((centered * INDICATOR_SCRUB_SENSITIVITY) + 0.5f).coerceIn(0f, 1f)
                                val targetPage = (adjustedFraction * (pageCount - 1)).roundToInt()

                                if (targetPage != lastScrubbedPage) {
                                    lastScrubbedPage = targetPage
                                    lastScrubTimestampMs = now
                                    requestPageScroll(targetPage)
                                }
                            }
                        },
                        onDragEnd = {
                            isDragging = false
                            latestOnScrubActiveChanged(false)
                        },
                        onDragCancel = {
                            isDragging = false
                            latestOnScrubActiveChanged(false)
                        }
                    )
                }
                .padding(horizontal = hitAreaHorizontalPadding, vertical = hitAreaVerticalPadding),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(dotSpacing),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(pageCount) {
                    Box(
                        modifier = Modifier
                            .size(dotDiameter)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.35f))
                    )
                }
            }

            // Center the wider active pill over the interpolated dot position for smooth page transitions.
            val stepDistancePx = with(density) { (dotDiameter + dotSpacing).toPx() }
            val activePillWidthPx = with(density) { activePillWidth.toPx() }
            val dotDiameterPx = with(density) { dotDiameter.toPx() }
            // Horizontal pixel translation keeping the pill centered over the current fractional dot slot.
            val pillOffsetPx = (currentProgress * stepDistancePx) - ((activePillWidthPx - dotDiameterPx) / 2f)

            Box(
                modifier = Modifier
                    .offset { IntOffset(x = pillOffsetPx.roundToInt(), y = 0) }
                    .width(activePillWidth)
                    .height(dotDiameter)
                    .clip(RoundedCornerShape(3.dp))
                    .background(LocalCoverOverlayAccent.current)
            )
        }
    }
}

/**
 * Pill-shaped bottom dock hosting [DOCK_SLOT_COUNT] (4) pinned application slots on the
 * lockscreen tile.
 *
 * When [slotFourAllApps] is enabled, the fourth slot acts as an `"All apps"` shortcut invoking
 * [onOpenAllApps] instead of launching a pinned package.
 */
@Composable
internal fun OneUiDockRow(
    dockSlots: List<AppModel?>,
    onAppSelected: (AppModel) -> Unit,
    modifier: Modifier = Modifier,
    slotFourAllApps: Boolean = false,
    onOpenAllApps: () -> Unit = {},
    hazeState: HazeState? = null
) {
    val pillShape = RoundedCornerShape(percent = 50)

    Row(
        modifier = modifier
            .fillMaxWidth(0.9f)
            .height(76.dp)
            .oneUiPanel(shape = pillShape, hazeState = hazeState)
            .coverScreenPadding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(DOCK_SLOT_COUNT) { index ->
            val app = dockSlots.getOrNull(index)
            val isAllApps = index == DOCK_SLOT_COUNT - 1 && slotFourAllApps
            val isSlotEnabled = isAllApps || app != null

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .coverMinimumTouchTarget()
                    .oneUiIconSquircle(15.dp)
                    .clickable(enabled = isSlotEnabled) {
                        if (isAllApps) onOpenAllApps() else app?.let(onAppSelected)
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isAllApps) {
                    Text(
                        text = "All apps",
                        style = CoverOneUIType.chipLabel,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                } else if (app != null) {
                    val iconBitmap = rememberPackageIconBitmap(app.packageName)
                    if (iconBitmap != null) {
                        Image(
                            bitmap = iconBitmap,
                            contentDescription = app.name,
                            modifier = Modifier
                                .size(48.dp)
                                .oneUiIconSquircle(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppGridPlaceholderTile(gridDensity: CoverGridDensity = CoverGridDensity.GRID_4X3) {
    val minTileHeight = when (gridDensity) {
        CoverGridDensity.GRID_3X3 -> 86.dp
        CoverGridDensity.GRID_4X3 -> 76.dp
        CoverGridDensity.GRID_4X4 -> 60.dp
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minTileHeight),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .padding(top = 20.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.15f))
        )
    }
}

/**
 * Individual app launcher cell displaying a cached package icon (`rememberPackageIconBitmap`)
 * inside a continuous One UI superellipse squircle mask and optional single-line label pill.
 */
@Composable
internal fun AppGridTile(
    app: AppModel,
    onClick: () -> Unit,
    hazeState: HazeState? = null,
    gridDensity: CoverGridDensity = CoverGridDensity.GRID_4X3,
    showLabel: Boolean = true
) {
    val hapticFeedback = LocalHapticFeedback.current
    val iconBitmap = rememberPackageIconBitmap(app.packageName, app.userId)
    val (minTileHeight, boxSize, iconSize, squircleRadius) = when (gridDensity) {
        CoverGridDensity.GRID_3X3 -> listOf(86.dp, 58.dp, 54.dp, 16.dp)
        CoverGridDensity.GRID_4X3 -> listOf(76.dp, 48.dp, 44.dp, 13.dp)
        CoverGridDensity.GRID_4X4 -> listOf(58.dp, 42.dp, 38.dp, 11.dp)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (showLabel) minTileHeight else boxSize + 8.dp)
            .coverMinimumTouchTarget()
            .clickable {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .coverScreenPadding(horizontal = 2.dp, vertical = if (gridDensity == CoverGridDensity.GRID_4X4) 2.dp else 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (gridDensity == CoverGridDensity.GRID_4X4) 2.dp else 4.dp)
        ) {
            Box(
                modifier = Modifier.size(boxSize),
                contentAlignment = Alignment.Center
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = app.name,
                        modifier = Modifier
                            .size(iconSize)
                            .oneUiIconSquircle(squircleRadius)
                    )
                }
            }

            if (showLabel) {
                val labelBackdrop = Modifier.background(
                    color = Color.Black.copy(alpha = 0.52f),
                    shape = RoundedCornerShape(CoverOneUITokens.radiusChip)
                )

                Text(
                    text = app.name,
                    style = CoverOSTextStyles.AppLabelText,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .wrapContentWidth()
                        .then(labelBackdrop)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
