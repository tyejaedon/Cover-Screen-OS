@file:Suppress("FrequentlyChangingValue")

package com.tyejaedon.coverscreenos.ui.launcher

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.tyejaedon.coverscreenos.datastore.DEFAULT_KEYBOARD_STRATEGY
import com.tyejaedon.coverscreenos.datastore.DEFAULT_WALLPAPER_BLUR_RADIUS_DP
import com.tyejaedon.coverscreenos.datastore.DEFAULT_WALLPAPER_DIM_AMOUNT
import com.tyejaedon.coverscreenos.datastore.InputTelemetryStore
import com.tyejaedon.coverscreenos.datastore.KeyboardStrategy
import com.tyejaedon.coverscreenos.datastore.WallpaperScaleMode
import com.tyejaedon.coverscreenos.models.AppModel
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.repository.PackageManagerAppScannerRepository
import com.tyejaedon.coverscreenos.notifications.CoverNotificationListenerService
import com.tyejaedon.coverscreenos.ui.AppGridPageTile
import com.tyejaedon.coverscreenos.ui.CoverSearchUiTestTags
import com.tyejaedon.coverscreenos.ui.CoverWallpaperLayer
import com.tyejaedon.coverscreenos.ui.GridPageLetterTooltip
import com.tyejaedon.coverscreenos.ui.NotificationsPanelTile
import com.tyejaedon.coverscreenos.ui.PageIndicator
import com.tyejaedon.coverscreenos.ui.filterAppsForSearchQuery
import com.tyejaedon.coverscreenos.ui.gridPageStartLetterForPagerPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import com.tyejaedon.coverscreenos.datastore.BottomBarHeightPreset
import com.tyejaedon.coverscreenos.datastore.BottomBarSwipeAction
import com.tyejaedon.coverscreenos.datastore.CoverClockFormat
import com.tyejaedon.coverscreenos.datastore.CoverClockStyle
import com.tyejaedon.coverscreenos.datastore.CoverGridDensity
import com.tyejaedon.coverscreenos.overlay.CoverBottomGestureBar
import com.tyejaedon.coverscreenos.ui.launcher.WidgetGridPageTile
import com.tyejaedon.coverscreenos.ui.launcher.rememberVoiceInputHandle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/** Fixed 4x3 cover launcher app grid dimensions and derived 12-app page capacity. */
private const val GRID_COLUMNS = 4
private const val GRID_ROWS = 3
private const val APPS_PER_GRID_PAGE = GRID_COLUMNS * GRID_ROWS

/** Number of shortcut slots displayed in the bottom One UI dock row. */
private const val DOCK_SLOT_COUNT = 4

/** Cooldown in milliseconds throttling haptic ticks when swiping rapidly across pager pages. */
private const val PAGER_HAPTIC_INTERVAL_MS = 150L

/** Logcat tag for overlay startup hydration timing and IME picker diagnostics. */
private const val OVERLAY_PERF_LOG_TAG = "CoverOverlayPerf"

/** Delay after the first frame commits before launching the background PackageManager app scan. */
private const val APP_SCAN_DEFER_AFTER_FIRST_FRAME_MS = 120L

/** Batched icon prewarm configuration covering the first two app-grid pages without IO spikes. */
private const val ICON_PREWARM_COUNT = APPS_PER_GRID_PAGE * 2
private const val ICON_PREWARM_BATCH_SIZE = 6
private const val ICON_PREWARM_BATCH_DELAY_MS = 32L

// Fixed leading pager pages: 0 = Notifications, 1 = Lock/Dock, 2 = Widget Host, 3+ = App Grid pages.
private const val NOTIFICATION_PANEL_PAGE_INDEX = 0
private const val LOCK_PAGER_PAGE_INDEX = 1
private const val WIDGET_HOST_PAGE_INDEX = 2
private const val FIRST_APP_GRID_PAGE_INDEX = 3

/** Hard character cap applied to search queries from T9, system IME, and voice input. */
private const val SEARCH_QUERY_MAX_LENGTH = 64

/** Upward/downward swipe distance required to dismiss the search sheet or quick settings panel. */
private val WIDGET_TILE_VERTICAL_SWIPE_THRESHOLD = 72.dp

/** Vertical drag distance on the lockscreen page to open quick settings (up) or system shade (down). */
private val QUICK_SETTINGS_VERTICAL_SWIPE_THRESHOLD = 44.dp

/** Forward horizontal drag distance on the locked screen required to trigger unlock on release. */
private val LOCKED_SWIPE_UNLOCK_THRESHOLD = 36.dp

/**
 * Limits the horizontal pager's exposed page count while the device is locked.
 *
 * When [isDeviceLocked] is `true`, only pages up through [LOCK_PAGER_PAGE_INDEX] (notifications and
 * lockscreen/dock) remain reachable so widgets and the full app drawer stay hidden until unlocked.
 */
internal fun resolveAccessiblePageCount(isDeviceLocked: Boolean, totalPageCount: Int): Int {
    val safeTotal = totalPageCount.coerceAtLeast(1)
    return if (isDeviceLocked) {
        (LOCK_PAGER_PAGE_INDEX + 1).coerceAtMost(safeTotal)
    } else {
        safeTotal
    }
}

/**
 * Root Compose overlay for the cover screen launcher, hosted inside the secondary-display
 * accessibility window.
 *
 * Coordinates staged startup hydration (`LaunchedEffect` + `withFrameNanos` deferral before
 * running `PackageManagerAppScannerRepository.scanInstalledApplications()` via `produceState`),
 * live clock/date tickers, sticky battery monitoring ([rememberBatteryStatus]), active
 * notification flow collection, batched background icon prewarming into `OverlayBitmapIconCache`,
 * shared `HazeState` blur sourcing (`hazeSource`) on [CoverWallpaperLayer], and multi-page
 * [HorizontalPager] state initialized at [LOCK_PAGER_PAGE_INDEX].
 */
@Composable
fun CoverAppGridOverlay(
    repository: PackageManagerAppScannerRepository,
    onAppSelected: (AppModel) -> Unit,
    isDeviceLocked: Boolean,
    modifier: Modifier = Modifier,
    dockPackageSlots: List<String?> = List(DOCK_SLOT_COUNT) { null },
    dockSlotFourAllApps: Boolean = false,
    isDockVisible: Boolean = true,
    wallpaperUri: String? = null,
    wallpaperScaleMode: WallpaperScaleMode = WallpaperScaleMode.CROP,
    wallpaperDimAmount: Float = DEFAULT_WALLPAPER_DIM_AMOUNT,
    wallpaperBlurRadiusDp: Float = DEFAULT_WALLPAPER_BLUR_RADIUS_DP,
    wallpaperCropX: Float = 0f,
    wallpaperCropY: Float = 0f,
    wallpaperZoom: Float = 1f,
    wallpaperRotation: Int = 0,
    keyboardStrategy: KeyboardStrategy = DEFAULT_KEYBOARD_STRATEGY,
    onKeyboardStrategyChanged: (KeyboardStrategy) -> Unit = {},
    widgetIds: List<Int> = emptyList(),
    widgetHostManager: com.tyejaedon.coverscreenos.ui.widgets.CoverAppWidgetHostManager? = null,
    onRemoveWidget: (Int) -> Unit = {},
    onAddWidgetRequest: () -> Unit = {},
    onRequestUnlock: () -> Unit = {},
    onRequestScreenOff: () -> Unit = {},
    onRequestSystemShade: () -> Unit = {},
    onRequestCoverScreenshot: () -> Unit = {},
    onQuickSwitchLastApp: () -> Unit = {},
    onOpenCustomize: () -> Unit = {},
    recentAppPackages: List<String> = emptyList(),
    lockedRecentAppPackages: Set<String> = emptySet(),
    isRecentsVisible: Boolean = false,
    onRequestRecents: () -> Unit = {},
    onToggleLockRecentApp: (String) -> Unit = {},
    onDismissRecentApp: (String) -> Unit = {},
    onClearAllRecentApps: () -> Unit = {},
    onDismissRecents: () -> Unit = {},
    hideOngoingNotifications: Boolean = true,
    notificationGlassmorphismEnabled: Boolean = false,
    redactNotificationsOnLockscreen: Boolean = false,
    clockStyle: CoverClockStyle = CoverClockStyle.COMPACT_LEFT,
    clockFormat: CoverClockFormat = CoverClockFormat.SYSTEM,
    appGridDensity: CoverGridDensity = CoverGridDensity.GRID_4X3,
    showAppLabels: Boolean = true,
    bottomBarHeightPreset: BottomBarHeightPreset = BottomBarHeightPreset.STANDARD,
    bottomBarPillVisible: Boolean = true,
    bottomBarSwipeLeftAction: BottomBarSwipeAction = BottomBarSwipeAction.BACK,
    bottomBarSwipeRightAction: BottomBarSwipeAction = BottomBarSwipeAction.RECENTS,
    systemHapticsEnabled: Boolean = true,
    hiddenPackages: Set<String> = emptySet(),
    onHideOngoingNotificationsChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val packageManager = remember(context) { context.packageManager }
    // Uses the caller-provided AppWidgetHostManager or creates a fallback scoped to this Context.
    val resolvedWidgetHostManager = remember(context, widgetHostManager) {
        widgetHostManager ?: com.tyejaedon.coverscreenos.ui.widgets.CoverAppWidgetHostManager(context)
    }
    // Uptime timestamp captured at initial composition to measure time-to-first-frame hydration.
    val overlayComposeStartMs = remember { SystemClock.uptimeMillis() }

    // Flips true after the first frame commits so grid pages swap skeleton placeholders for real app tiles.
    var isGridHydrated by remember { mutableStateOf(false) }
    // Gates PackageManager app scanning until after the initial lockscreen frame finishes drawing.
    var shouldLoadApps by remember { mutableStateOf(false) }

    // Defer heavy PackageManager scanning until after the first frame commits so the lockscreen
    // overlay appears immediately without stalling initial layout/draw.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        delay(APP_SCAN_DEFER_AFTER_FIRST_FRAME_MS.milliseconds)
        shouldLoadApps = true
        isGridHydrated = true
        Log.d(OVERLAY_PERF_LOG_TAG, "firstFrameCommittedMs=${SystemClock.uptimeMillis() - overlayComposeStartMs}")
    }

    val appCacheVersion by com.tyejaedon.coverscreenos.repository.PackageManagerAppScannerRepository
        .cacheVersionFlow
        .collectAsStateWithLifecycle()

    // Async state holding the scanned launchable apps list once shouldLoadApps transitions to true.
    val appsState = produceState(
        initialValue = emptyList<AppModel>(),
        key1 = repository,
        key2 = shouldLoadApps,
        key3 = appCacheVersion
    ) {
        if (!shouldLoadApps) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching { repository.scanInstalledApplications() }.getOrDefault(emptyList())
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    // Periodic wall-clock and date tickers respecting the user's CoverClockFormat preference.
    val timeLabel by produceState(
        initialValue = currentCoverTime(context, clockFormat),
        key1 = clockFormat,
        key2 = lifecycleOwner
    ) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = currentCoverTime(context, clockFormat)
                delay(30_000L.milliseconds)
            }
        }
    }
    // Formatted short local date string refreshed every 60s beneath the lockscreen clock.
    val dateLabel by produceState(initialValue = currentCoverDate(), key1 = lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = currentCoverDate()
                delay(60_000L.milliseconds)
            }
        }
    }
    // Remembered live battery percentage and charging status from sticky/broadcast updates.
    val batteryStatus = rememberBatteryStatus()

    // Current scanned app list (excluding hidden packages while locked) and live active notifications.
    val apps = remember(appsState.value, hiddenPackages, isDeviceLocked) {
        if (hiddenPackages.isEmpty()) {
            appsState.value
        } else {
            appsState.value.filterNot { it.packageName in hiddenPackages }
        }
    }
    val notifications by CoverNotificationListenerService.activeNotificationsFlow().collectAsStateWithLifecycle()
    // Active search filter shared across the search overlay (T9/IME/voice) and app grid pagination.
    var searchQuery by remember { mutableStateOf("") }
    // Tracks whether the built-in Cover keyboard panel should remain expanded inside the search overlay.
    var isCoverKeyboardVisible by remember(keyboardStrategy) {
        mutableStateOf(keyboardStrategy == KeyboardStrategy.T9)
    }

    // Prewarm icon bitmaps into LRU (and disk thumbnail cache) in small IO batches to avoid spikes.
    LaunchedEffect(apps) {
        if (apps.isEmpty()) return@LaunchedEffect
        val targets = apps.take(ICON_PREWARM_COUNT).filter { OverlayBitmapIconCache.get(it.packageName) == null }
        if (targets.isEmpty()) return@LaunchedEffect

        withContext(Dispatchers.IO) {
            val chunks = targets.chunked(ICON_PREWARM_BATCH_SIZE)
            chunks.forEachIndexed { index, batch ->
                batch.forEach { resolvePackageIconBitmap(context, packageManager, it.packageName) }
                if (index < chunks.lastIndex) delay(ICON_PREWARM_BATCH_DELAY_MS.milliseconds)
            }
        }
    }

    // Resolved 4-slot AppModel list matching configured dock packages (or default leading apps).
    val dockApps = remember(apps, dockPackageSlots) {
        resolveDockSlots(apps = apps, dockPackageSlots = dockPackageSlots)
    }
    // Scanned apps matching searchQuery, displayed inside the search overlay area.
    val filteredApps = remember(apps, searchQuery) {
        filterAppsForSearchQuery(
            apps = apps,
            query = searchQuery
        )
    }
    // Paginated slices of all apps sized dynamically to the chosen CoverGridDensity (3x3, 4x3, 4x4).
    val appPages = remember(apps, appGridDensity) {
        if (apps.isEmpty()) listOf(emptyList()) else apps.chunked(appGridDensity.appsPerPage)
    }
    // Total pager pages across fixed panels + app grid, and lock-restricted reachable page count.
    val totalPageCount = FIRST_APP_GRID_PAGE_INDEX + appPages.size
    val accessiblePageCount = resolveAccessiblePageCount(
        isDeviceLocked = isDeviceLocked,
        totalPageCount = totalPageCount
    )
    // Shared HorizontalPager state anchored initially on LOCK_PAGER_PAGE_INDEX and bounded by lock state.
    val pagerState = rememberPagerState(
        initialPage = LOCK_PAGER_PAGE_INDEX,
        pageCount = { accessiblePageCount }
    )


    val displayPolishSpec = rememberCoverDisplayPolishSpec()

    val hapticFeedback = LocalHapticFeedback.current
    // Guards against emitting a haptic tick on first composition and rate-limits rapid page swipes.
    var hasInitializedPager by remember { mutableStateOf(false) }
    var lastPagerHapticTimestampMs by remember { mutableStateOf(0L) }

    // Emit throttled haptic ticks when settling onto a new page, skipping initial composition.
    LaunchedEffect(pagerState.currentPage) {
        if (!hasInitializedPager) {
            hasInitializedPager = true
            return@LaunchedEffect
        }
        if (pagerState.pageCount > 1) {
            val now = SystemClock.uptimeMillis()
            if ((now - lastPagerHapticTimestampMs) >= PAGER_HAPTIC_INTERVAL_MS) {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                lastPagerHapticTimestampMs = now
            }
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Shared HazeState: the wallpaper below is the blur "source"; app tiles &
        // notification cards apply hazeEffect on top so their text stays legible
        // against arbitrary wallpapers.
        val hazeState = remember { HazeState() }
        Box(modifier = Modifier.fillMaxSize()) {
            CoverWallpaperLayer(
                wallpaperUri = wallpaperUri,
                wallpaperScaleMode = wallpaperScaleMode,
                wallpaperCropX = wallpaperCropX,
                wallpaperCropY = wallpaperCropY,
                wallpaperZoom = wallpaperZoom,
                wallpaperRotation = wallpaperRotation,
                wallpaperDimAmount = wallpaperDimAmount,
                wallpaperBlurRadiusDp = wallpaperBlurRadiusDp,
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = hazeState)
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            isCoverKeyboardVisible = false
                        }
                    )
            ) {
                val recentApps = remember(apps, recentAppPackages) {
                    val appByPkg = apps.associateBy { it.packageName }
                    recentAppPackages.map { pkg ->
                        appByPkg[pkg] ?: AppModel(
                            name = pkg.substringAfterLast('.').ifBlank { pkg },
                            packageName = pkg
                        )
                    }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    InteractiveSection(
                        notifications = notifications,
                        appPages = appPages,
                        deferGridHydration = !isGridHydrated,
                        dockApps = dockApps,
                        displayPolishSpec = displayPolishSpec,
                        onAppSelected = onAppSelected,
                        isDeviceLocked = isDeviceLocked,
                        isDockVisible = isDockVisible,
                        dockSlotFourAllApps = dockSlotFourAllApps,
                        timeLabel = timeLabel,
                        dateLabel = dateLabel,
                        totalPageCount = accessiblePageCount,
                        batteryStatus = batteryStatus,
                        searchQuery = searchQuery,
                        filteredApps = filteredApps,
                        onSearchQueryChanged = { updatedQuery ->
                            searchQuery = updatedQuery.take(SEARCH_QUERY_MAX_LENGTH)
                        },
                        isCoverKeyboardVisible = isCoverKeyboardVisible,
                        onCoverKeyboardVisibilityChanged = { visible ->
                            isCoverKeyboardVisible = visible
                        },
                        keyboardStrategy = keyboardStrategy,
                        onKeyboardStrategyChanged = onKeyboardStrategyChanged,
                        widgetIds = widgetIds,
                        widgetHostManager = resolvedWidgetHostManager,
                        onRemoveWidget = onRemoveWidget,
                        onAddWidgetRequest = onAddWidgetRequest,
                        onRequestUnlock = onRequestUnlock,
                        onRequestScreenOff = onRequestScreenOff,
                        onRequestSystemShade = onRequestSystemShade,
                        onRequestCoverScreenshot = onRequestCoverScreenshot,
                        onQuickSwitchLastApp = onQuickSwitchLastApp,
                        onOpenCustomize = onOpenCustomize,
                        recentApps = recentApps,
                        lockedRecentAppPackages = lockedRecentAppPackages,
                        isRecentsVisible = isRecentsVisible,
                        onRequestRecents = onRequestRecents,
                        onToggleLockRecentApp = onToggleLockRecentApp,
                        onDismissRecentApp = onDismissRecentApp,
                        onClearAllRecentApps = onClearAllRecentApps,
                        onDismissRecents = onDismissRecents,
                        hideOngoingNotifications = hideOngoingNotifications,
                        notificationGlassmorphismEnabled = notificationGlassmorphismEnabled,
                        redactNotificationsOnLockscreen = redactNotificationsOnLockscreen,
                        clockStyle = clockStyle,
                        appGridDensity = appGridDensity,
                        showAppLabels = showAppLabels,
                        bottomBarHeightPreset = bottomBarHeightPreset,
                        bottomBarPillVisible = bottomBarPillVisible,
                        bottomBarSwipeLeftAction = bottomBarSwipeLeftAction,
                        bottomBarSwipeRightAction = bottomBarSwipeRightAction,
                        systemHapticsEnabled = systemHapticsEnabled,
                        onHideOngoingNotificationsChanged = onHideOngoingNotificationsChanged,
                        pagerState = pagerState,
                        hazeState = hazeState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * Interactive pager container and gesture/sheet coordinator for the cover overlay.
 *
 * Hosts the multi-page [HorizontalPager] (notifications, lock/dock, widget host, and chunked 4x3
 * app grid pages), attaches a [NestedScrollConnection] for system shade pull-down and locked
 * swipe-to-unlock gestures, coordinates slide-over search (`WidgetGridPageTile`) and quick-settings
 * (`QuickSettingsPanelTile`) sheets with Haze glassmorphism (`hazeState`), and binds [PageIndicator]
 * scrubbing to the floating [GridPageLetterTooltip].
 */
@Composable
private fun InteractiveSection(
    notifications: List<CoverNotificationModel>,
    appPages: List<List<AppModel>>,
    deferGridHydration: Boolean,
    dockApps: List<AppModel?>,
    displayPolishSpec: CoverDisplayPolishSpec,
    onAppSelected: (AppModel) -> Unit,
    isDeviceLocked: Boolean,
    isDockVisible: Boolean,
    dockSlotFourAllApps: Boolean,
    timeLabel: String,
    dateLabel: String,
    totalPageCount: Int,
    batteryStatus: BatteryStatusSnapshot?,
    searchQuery: String,
    filteredApps: List<AppModel>,
    onSearchQueryChanged: (String) -> Unit,
    isCoverKeyboardVisible: Boolean,
    onCoverKeyboardVisibilityChanged: (Boolean) -> Unit,
    keyboardStrategy: KeyboardStrategy,
    onKeyboardStrategyChanged: (KeyboardStrategy) -> Unit,
    widgetIds: List<Int>,
    widgetHostManager: com.tyejaedon.coverscreenos.ui.widgets.CoverAppWidgetHostManager,
    onRemoveWidget: (Int) -> Unit,
    onAddWidgetRequest: () -> Unit,
    onRequestUnlock: () -> Unit,
    onRequestScreenOff: () -> Unit,
    onRequestSystemShade: () -> Unit,
    onRequestCoverScreenshot: () -> Unit,
    onQuickSwitchLastApp: () -> Unit,
    onOpenCustomize: () -> Unit,
    recentApps: List<AppModel>,
    lockedRecentAppPackages: Set<String>,
    isRecentsVisible: Boolean,
    onRequestRecents: () -> Unit,
    onToggleLockRecentApp: (String) -> Unit,
    onDismissRecentApp: (String) -> Unit,
    onClearAllRecentApps: () -> Unit,
    onDismissRecents: () -> Unit,
    hideOngoingNotifications: Boolean,
    notificationGlassmorphismEnabled: Boolean,
    redactNotificationsOnLockscreen: Boolean,
    clockStyle: CoverClockStyle,
    appGridDensity: CoverGridDensity,
    showAppLabels: Boolean,
    bottomBarHeightPreset: BottomBarHeightPreset,
    bottomBarPillVisible: Boolean,
    bottomBarSwipeLeftAction: BottomBarSwipeAction,
    bottomBarSwipeRightAction: BottomBarSwipeAction,
    systemHapticsEnabled: Boolean,
    onHideOngoingNotificationsChanged: (Boolean) -> Unit,
    pagerState: PagerState,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    // Density-converted pixel drag thresholds for vertical sheet dismissals, quick settings/shade, and swipe-unlock.
    val widgetSwipeThresholdPx = with(density) { WIDGET_TILE_VERTICAL_SWIPE_THRESHOLD.toPx() }
    val quickSettingsSwipeThresholdPx = with(density) { QUICK_SETTINGS_VERTICAL_SWIPE_THRESHOLD.toPx() }
    val lockedSwipeThresholdPx = with(density) { LOCKED_SWIPE_UNLOCK_THRESHOLD.toPx() }
    // Keep fresh lock/callback references for long-lived remembered gesture and scroll handlers.
    val latestIsDeviceLocked by androidx.compose.runtime.rememberUpdatedState(isDeviceLocked)
    val latestOnRequestUnlock by androidx.compose.runtime.rememberUpdatedState(onRequestUnlock)
    val latestOnRequestSystemShade by androidx.compose.runtime.rememberUpdatedState(onRequestSystemShade)
    // FocusRequester driving immediate focus/soft-keyboard display when SYSTEM_IME strategy opens.
    val searchFieldFocusRequester = remember { FocusRequester() }
    // Controls visibility of the floating alphabetical letter badge while scrolling or scrubbing pages.
    var showPageLetterTooltip by remember { mutableStateOf(false) }
    // True while the user is pressing/dragging the bottom PageIndicator strip.
    var isIndicatorScrubbing by remember { mutableStateOf(false) }
    // Upper page clamp and nearest rounded page target used to look up the alphabetical tooltip letter.
    val maxPagerPage = (totalPageCount - 1).coerceAtLeast(0)
    var hintedPagerPage by remember { mutableIntStateOf(0) }
    // Transient voice-search status/error hint and active SpeechRecognizer listening flag.
    var voiceHintMessage by remember { mutableStateOf<String?>(null) }
    var isVoiceListening by remember { mutableStateOf(false) }
    // Modal sheet visibility toggles for the slide-up app search sheet and slide-down quick settings drawer.
    var isWidgetTileVisible by remember { mutableStateOf(false) }
    var isQuickSettingsVisible by remember { mutableStateOf(false) }
    // True while the user is actively dragging horizontally on a notification card (locks HorizontalPager).
    var isNotificationCardSwipeActive by remember { mutableStateOf(false) }
    // Live activity aggregation for the One UI 7 Now Bar (lockscreen pill + unlocked status mini-pill).
    val upcomingCalendarEvent = com.tyejaedon.coverscreenos.notifications.rememberUpcomingCalendarEvent()
    val nowBarActivities = remember(
        notifications,
        batteryStatus,
        upcomingCalendarEvent,
        isDeviceLocked,
        redactNotificationsOnLockscreen
    ) {
        buildNowBarActivities(
            notifications = notifications,
            batteryStatus = batteryStatus,
            calendarEvent = upcomingCalendarEvent,
            isDeviceLocked = isDeviceLocked,
            redactSensitiveOnLockscreen = redactNotificationsOnLockscreen
        )
    }
    var expandedNowBarActivityId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(nowBarActivities) {
        if (nowBarActivities.isEmpty()) {
            expandedNowBarActivityId = null
        } else if (expandedNowBarActivityId != null && nowBarActivities.none { it.id == expandedNowBarActivityId }) {
            expandedNowBarActivityId = nowBarActivities.first().id
        }
    }
    // DataStore telemetry helper recording IME picker launch attempts.
    val inputTelemetryStore = remember(context) { InputTelemetryStore(context.applicationContext) }

    val voiceInputHandle = rememberVoiceInputHandle(
        onPartialResult = { partialResult ->
            onSearchQueryChanged(partialResult.take(SEARCH_QUERY_MAX_LENGTH))
            voiceHintMessage = "Listening..."
        },
        onFinalResult = { finalResult ->
            onSearchQueryChanged(finalResult.take(SEARCH_QUERY_MAX_LENGTH))
            voiceHintMessage = null
        },
        onListeningStateChanged = { isListening ->
            isVoiceListening = isListening
        },
        onError = { errorMessage ->
            voiceHintMessage = errorMessage
        }
    )

    fun dismissSearchInput() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onCoverKeyboardVisibilityChanged(false)
        voiceInputHandle.stopListening()
    }

    fun showSystemImePicker() {
        val pickerShown = runCatching {
            val inputMethodManager = context.getSystemService<InputMethodManager>()
                ?: return@runCatching false
            inputMethodManager.showInputMethodPicker()
            true
        }.getOrElse { error ->
            Log.w(OVERLAY_PERF_LOG_TAG, "IME picker request failed: ${error.message}")
            false
        }

        if (!pickerShown) {
            voiceHintMessage = "Keyboard picker is unavailable on this device."
        }

        uiScope.launch {
            runCatching { inputTelemetryStore.recordImeShowRequest(success = pickerShown) }
        }
    }

    fun openWidgetTileFromLockscreen() {
        if (pagerState.currentPage != LOCK_PAGER_PAGE_INDEX || isWidgetTileVisible || isQuickSettingsVisible || isRecentsVisible || expandedNowBarActivityId != null) return
        if (latestIsDeviceLocked) {
            dismissSearchInput()
            latestOnRequestUnlock()
            return
        }
        isWidgetTileVisible = true
    }

    fun openQuickSettingsFromLockscreen() {
        if (pagerState.currentPage != LOCK_PAGER_PAGE_INDEX || isQuickSettingsVisible || isWidgetTileVisible || isRecentsVisible || expandedNowBarActivityId != null) return
        isQuickSettingsVisible = true
    }

    fun closeQuickSettings() {
        isQuickSettingsVisible = false
    }

    fun returnToLockscreenFromWidgetTile() {
        dismissSearchInput()
        onSearchQueryChanged("")
        voiceHintMessage = null
        isWidgetTileVisible = false
        uiScope.launch {
            if (pagerState.currentPage != LOCK_PAGER_PAGE_INDEX) {
                pagerState.scrollToPage(LOCK_PAGER_PAGE_INDEX)
            }
        }
    }

    // Collapse unlocked-only search/widget/recents overlays and snap back to the lock page when locked.
    LaunchedEffect(isDeviceLocked) {
        if (!isDeviceLocked) return@LaunchedEffect
        onDismissRecents()
        if (isWidgetTileVisible) {
            dismissSearchInput()
            onSearchQueryChanged("")
            voiceHintMessage = null
            isWidgetTileVisible = false
        }
        if (pagerState.currentPage > LOCK_PAGER_PAGE_INDEX) {
            pagerState.scrollToPage(LOCK_PAGER_PAGE_INDEX)
        }
    }

    // Reset focus, soft keyboard, and voice listening cleanly whenever the search tile toggles.
    LaunchedEffect(isWidgetTileVisible, keyboardStrategy) {
        if (!isWidgetTileVisible) {
            dismissSearchInput()
            return@LaunchedEffect
        }
        voiceInputHandle.stopListening()
        if (keyboardStrategy == KeyboardStrategy.T9) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            onCoverKeyboardVisibilityChanged(true)
        } else {
            onCoverKeyboardVisibilityChanged(false)
        }
    }

    // Allow the overlay window to accept IME focus only while search is open with SYSTEM_IME.
    androidx.compose.runtime.DisposableEffect(isWidgetTileVisible, keyboardStrategy) {
        val imeFocusable = isWidgetTileVisible && keyboardStrategy == KeyboardStrategy.SYSTEM_IME
        com.tyejaedon.coverscreenos.overlay.CoverAccessibilityService
            .setLauncherImeFocusableOnActiveService(imeFocusable)
        onDispose {
            com.tyejaedon.coverscreenos.overlay.CoverAccessibilityService
                .setLauncherImeFocusableOnActiveService(false)
        }
    }

    // Symmetric with the T9 path's onCoverKeyboardVisibilityChanged(true): when the
    // active strategy is SYSTEM_IME (either on initial tile open or after a mid-session
    // toggle), request focus and show the soft keyboard so Gboard/Samsung Keyboard
    // appears immediately instead of requiring a second manual tap on the field.
    LaunchedEffect(keyboardStrategy, isWidgetTileVisible) {
        if (isWidgetTileVisible && keyboardStrategy == KeyboardStrategy.SYSTEM_IME) {
            runCatching {
                searchFieldFocusRequester.requestFocus()
                keyboardController?.show()
            }
        }
    }
    // First letter of the first app on hintedPagerPage (null when pointing at non-app pages).
    val hintedGridLetter = remember(hintedPagerPage, appPages) {
        gridPageStartLetterForPagerPage(
            hintedPagerPage,
            appPages,
            FIRST_APP_GRID_PAGE_INDEX
        )
    }

    // Track the nearest integer page continuously during drags/scrubs for the alphabetical tooltip.
    LaunchedEffect(pagerState, maxPagerPage) {
        snapshotFlow {
            ((pagerState.currentPage + pagerState.currentPageOffsetFraction).roundToInt()).coerceIn(0, maxPagerPage)
        }.collect { hintedPage ->
            hintedPagerPage = hintedPage
        }
    }

    // Keep the alphabetical tooltip visible while paging or scrubbing, with a brief settle delay.
    LaunchedEffect(pagerState.isScrollInProgress, isIndicatorScrubbing) {
        if (pagerState.isScrollInProgress || isIndicatorScrubbing) {
            showPageLetterTooltip = true
        } else {
            delay(280.milliseconds)
            if (!pagerState.isScrollInProgress && !isIndicatorScrubbing) showPageLetterTooltip = false
        }
    }

    // Empty-state copy distinguishing an unscanned/empty device list from a search query with zero matches.
    val appGridEmptyStateLabel = if (searchQuery.isBlank()) {
        "No launchable apps"
    } else {
        "No apps match \"$searchQuery\""
    }

    // Intercept unconsumed downward drags to open the system notification shade, unconsumed upward
    // drags on the lock page to open Quick Settings (even over the scrollable clock column), and
    // forward horizontal swipes on the locked home page to trigger unlock without revealing apps.
    val systemShadeNestedScrollConnection = remember(quickSettingsSwipeThresholdPx, lockedSwipeThresholdPx) {
        object : NestedScrollConnection {
            private var unconsumedDownwardDrag = 0f
            private var unconsumedUpwardDrag = 0f
            private var triggered = false
            private var lockedForwardDrag = 0f
            private var pendingUnlockOnRelease = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || isWidgetTileVisible || isQuickSettingsVisible || isRecentsVisible) {
                    return Offset.Zero
                }
                if (!latestIsDeviceLocked) {
                    lockedForwardDrag = 0f
                    pendingUnlockOnRelease = false
                    return Offset.Zero
                }
                val onLockEdge = pagerState.currentPage == LOCK_PAGER_PAGE_INDEX &&
                    pagerState.currentPageOffsetFraction >= -0.01f
                if (!onLockEdge) {
                    lockedForwardDrag = 0f
                    pendingUnlockOnRelease = false
                    return Offset.Zero
                }
                if (available.x < 0f) {
                    lockedForwardDrag += -available.x
                    if (lockedForwardDrag >= lockedSwipeThresholdPx) {
                        pendingUnlockOnRelease = true
                    }
                    return Offset(available.x, 0f)
                } else if (available.x > 0f) {
                    lockedForwardDrag = 0f
                    pendingUnlockOnRelease = false
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || isWidgetTileVisible || isQuickSettingsVisible || isRecentsVisible) {
                    return Offset.Zero
                }
                if (available.y > 0f) {
                    unconsumedUpwardDrag = 0f
                    unconsumedDownwardDrag += available.y
                    if (!triggered && unconsumedDownwardDrag >= quickSettingsSwipeThresholdPx) {
                        triggered = true
                        latestOnRequestSystemShade()
                    }
                } else if (available.y < 0f) {
                    unconsumedDownwardDrag = 0f
                    if (pagerState.currentPage == LOCK_PAGER_PAGE_INDEX) {
                        unconsumedUpwardDrag += -available.y
                        if (!triggered && unconsumedUpwardDrag >= quickSettingsSwipeThresholdPx) {
                            triggered = true
                            dismissSearchInput()
                            isQuickSettingsVisible = true
                        }
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pendingUnlockOnRelease &&
                    latestIsDeviceLocked &&
                    !isWidgetTileVisible &&
                    !isQuickSettingsVisible &&
                    !isRecentsVisible &&
                    pagerState.currentPage == LOCK_PAGER_PAGE_INDEX
                ) {
                    pendingUnlockOnRelease = false
                    lockedForwardDrag = 0f
                    dismissSearchInput()
                    latestOnRequestUnlock()
                }
                unconsumedDownwardDrag = 0f
                unconsumedUpwardDrag = 0f
                triggered = false
                lockedForwardDrag = 0f
                pendingUnlockOnRelease = false
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                unconsumedDownwardDrag = 0f
                unconsumedUpwardDrag = 0f
                triggered = false
                lockedForwardDrag = 0f
                pendingUnlockOnRelease = false
                return Velocity.Zero
            }
        }
    }

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = displayPolishSpec.cutoutStartPadding,
                    top = displayPolishSpec.cutoutTopPadding,
                    end = displayPolishSpec.cutoutEndPadding,
                    bottom = displayPolishSpec.cutoutBottomPadding
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .nestedScroll(systemShadeNestedScrollConnection)
            ) {
                // beyondViewportPageCount = 0 avoids composing offscreen pages on the compact cover display;
                // horizontal paging freezes while search/quick-settings/recents modal overlays are visible.
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(CoverSearchUiTestTags.OVERLAY_PAGER),
                    userScrollEnabled = !isWidgetTileVisible &&
                        !isQuickSettingsVisible &&
                        !isRecentsVisible &&
                        !isNotificationCardSwipeActive,
                    pageSpacing = 10.dp,
                    beyondViewportPageCount = 0
                ) { pageIndex ->
                    val pageAccent = when (pageIndex) {
                        NOTIFICATION_PANEL_PAGE_INDEX -> com.tyejaedon.coverscreenos.ui.theme.oneui.OverlayPageAccent.NOTIFICATIONS
                        LOCK_PAGER_PAGE_INDEX -> com.tyejaedon.coverscreenos.ui.theme.oneui.OverlayPageAccent.LOCK_DOCK
                        WIDGET_HOST_PAGE_INDEX -> com.tyejaedon.coverscreenos.ui.theme.oneui.OverlayPageAccent.MEDIA
                        else -> com.tyejaedon.coverscreenos.ui.theme.oneui.OverlayPageAccent.APP_GRID
                    }
                    val hasTopNowPill = !isDeviceLocked &&
                        pageIndex >= WIDGET_HOST_PAGE_INDEX &&
                        nowBarActivities.isNotEmpty()
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.tyejaedon.coverscreenos.ui.theme.oneui.LocalOverlayAccent provides pageAccent
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                        when (pageIndex) {
                            NOTIFICATION_PANEL_PAGE_INDEX -> {
                                NotificationsPanelTile(
                                    notifications = notifications,
                                    onNotificationOpen = { model ->
                                        dismissSearchInput()
                                        CoverNotificationListenerService.openNotificationFromOverlay(
                                            context,
                                            model
                                        )
                                    },
                                    hazeState = hazeState,
                                    useGlassmorphism = notificationGlassmorphismEnabled,
                                    hideOngoingNotifications = hideOngoingNotifications,
                                    onToggleHideOngoing = onHideOngoingNotificationsChanged,
                                    isDeviceLocked = isDeviceLocked,
                                    redactOnLockscreen = redactNotificationsOnLockscreen,
                                    hapticsEnabled = systemHapticsEnabled,
                                    onCardGestureActiveChanged = { active ->
                                        isNotificationCardSwipeActive = active
                                    },
                                    onRequestUnlock = {
                                        dismissSearchInput()
                                        onRequestUnlock()
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            LOCK_PAGER_PAGE_INDEX -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag(CoverSearchUiTestTags.LOCKSCREEN_TILE_PAGE)
                                        // Swipe up opens cover quick settings; swipe down expands the system shade.
                                        .pointerInput(isQuickSettingsVisible, quickSettingsSwipeThresholdPx) {
                                            // Total vertical drag delta across the gesture to distinguish up vs down swipes.
                                            var cumulativeDrag = 0f
                                            detectVerticalDragGestures(
                                                onVerticalDrag = { _, dragAmount ->
                                                    cumulativeDrag += dragAmount
                                                },
                                                onDragEnd = {
                                                    if (cumulativeDrag <= -quickSettingsSwipeThresholdPx) {
                                                        openQuickSettingsFromLockscreen()
                                                    } else if (cumulativeDrag >= quickSettingsSwipeThresholdPx) {
                                                        onRequestSystemShade()
                                                    }
                                                    cumulativeDrag = 0f
                                                },
                                                onDragCancel = { cumulativeDrag = 0f }
                                            )
                                        }
                                        // Double tap on empty space turns the screen off. Long press
                                        // opens customize. Buttons, apps and notifications consume
                                        // their own taps first.
                                        .pointerInput(isQuickSettingsVisible, isWidgetTileVisible) {
                                            detectTapGestures(
                                                onDoubleTap = {
                                                    if (!isQuickSettingsVisible && !isWidgetTileVisible) {
                                                        dismissSearchInput()
                                                        onRequestScreenOff()
                                                    }
                                                },
                                                onLongPress = {
                                                    if (!isQuickSettingsVisible && !isWidgetTileVisible) {
                                                        dismissSearchInput()
                                                        onOpenCustomize()
                                                    }
                                                }
                                            )
                                        }
                                ) {
                                    LockAndDockTile(
                                        notifications = notifications,
                                        nowBarActivities = nowBarActivities,
                                        timeLabel = timeLabel,
                                        dateLabel = dateLabel,
                                        batteryStatus = batteryStatus,
                                        displayPolishSpec = displayPolishSpec,
                                        isDeviceLocked = isDeviceLocked,
                                        isDockVisible = isDockVisible,
                                        dockSlots = dockApps,
                                        dockSlotFourAllApps = dockSlotFourAllApps,
                                        onOpenAllApps = {
                                            if (latestIsDeviceLocked) {
                                                dismissSearchInput()
                                                latestOnRequestUnlock()
                                            } else {
                                                uiScope.launch {
                                                    pagerState.animateScrollToPage(FIRST_APP_GRID_PAGE_INDEX)
                                                }
                                            }
                                        },
                                        onNotificationOpen = { model ->
                                            dismissSearchInput()
                                            CoverNotificationListenerService.openNotificationFromOverlay(context, model)
                                        },
                                        onExpandNowBar = { activityId ->
                                            dismissSearchInput()
                                            expandedNowBarActivityId = activityId
                                        },
                                        onAppSelected = { app ->
                                            dismissSearchInput()
                                            onAppSelected(app)
                                        },
                                        onOpenSearch = { openWidgetTileFromLockscreen() },
                                        onRequestUnlock = {
                                            dismissSearchInput()
                                            onRequestUnlock()
                                        },
                                        clockStyle = clockStyle,
                                        hazeState = hazeState,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            WIDGET_HOST_PAGE_INDEX -> {
                                com.tyejaedon.coverscreenos.ui.widgets.CoverAppWidgetHostTile(
                                    widgetIds = widgetIds,
                                    widgetHostManager = widgetHostManager,
                                    onRemoveWidget = onRemoveWidget,
                                    onAddWidgetRequest = onAddWidgetRequest,
                                    onLaunchWidgetApp = { packageName ->
                                        dismissSearchInput()
                                        onAppSelected(
                                            AppModel(
                                                name = packageName,
                                                packageName = packageName
                                            )
                                        )
                                    },
                                    hazeState = hazeState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(top = if (hasTopNowPill) 34.dp else 0.dp)
                                )
                            }
                            else -> {
                                // Zero-based index into appPages after skipping the fixed leading pager pages.
                                val gridIndex = pageIndex - FIRST_APP_GRID_PAGE_INDEX
                                AppGridPageTile(
                                    apps = appPages.getOrElse(gridIndex) { emptyList() },
                                    deferHydration = deferGridHydration,
                                    emptyStateLabel = appGridEmptyStateLabel,
                                    onAppSelected = { app ->
                                        dismissSearchInput()
                                        onAppSelected(app)
                                    },
                                    hazeState = hazeState,
                                    gridDensity = appGridDensity,
                                    showAppLabels = showAppLabels,
                                    topClearancePaddingDp = if (hasTopNowPill) 40 else 14,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = isWidgetTileVisible,
                    enter = slideInVertically(initialOffsetY = { fullHeight -> fullHeight }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { fullHeight -> fullHeight }) + fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    WidgetGridPageTile(
                        searchQuery = searchQuery,
                        filteredApps = filteredApps,
                        onAppSelected = { app ->
                            returnToLockscreenFromWidgetTile()
                            onAppSelected(app)
                        },
                        onQueryChanged = { updatedQuery ->
                            onSearchQueryChanged(updatedQuery.take(SEARCH_QUERY_MAX_LENGTH))
                            voiceHintMessage = null
                        },
                        onSearchFieldTapped = {
                            if (keyboardStrategy == KeyboardStrategy.T9) {
                                onCoverKeyboardVisibilityChanged(true)
                            } else {
                                searchFieldFocusRequester.requestFocus()
                                keyboardController?.show()
                            }
                        },
                        onVoiceInputTap = {
                            if (ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                voiceHintMessage =
                                    "Grant microphone permission in setup for voice search."
                                return@WidgetGridPageTile
                            }

                            if (!voiceInputHandle.isAvailable) {
                                voiceHintMessage = "Voice recognition unavailable on this device."
                                return@WidgetGridPageTile
                            }

                            if (isVoiceListening) {
                                voiceInputHandle.stopListening()
                            } else {
                                voiceHintMessage = "Listening..."
                                voiceInputHandle.startListening()
                            }
                        },
                        isVoiceListening = isVoiceListening,
                        voiceHintMessage = voiceHintMessage,
                        focusRequester = searchFieldFocusRequester,
                        onDismissInputTap = { dismissSearchInput() },
                        onDismissTileTap = { returnToLockscreenFromWidgetTile() },
                        onSwipeUpToReturn = { returnToLockscreenFromWidgetTile() },
                        swipeThresholdPx = widgetSwipeThresholdPx,
                        keyboardStrategy = keyboardStrategy,
                        onKeyboardStrategyToggle = {
                            // Reset any in-flight input state so the two strategies never
                            // fight over focus / soft-keyboard visibility.
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            voiceInputHandle.stopListening()

                            val nextStrategy = keyboardStrategy.toggled()
                            onCoverKeyboardVisibilityChanged(nextStrategy == KeyboardStrategy.T9)
                            onKeyboardStrategyChanged(nextStrategy)
                        },
                        onOpenImePicker = { showSystemImePicker() },
                        isCoverKeyboardVisible = isCoverKeyboardVisible,
                        onDonePressed = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onCoverKeyboardVisibilityChanged(false)
                        },
                        modifier = Modifier.fillMaxSize(),
                        hazeState = hazeState

                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = isQuickSettingsVisible,
                    enter = slideInVertically(initialOffsetY = { fullHeight -> -fullHeight }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { fullHeight -> -fullHeight }) + fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    QuickSettingsPanelTile(
                        onDismiss = { closeQuickSettings() },
                        swipeUpThresholdPx = widgetSwipeThresholdPx,
                        hazeState = hazeState,
                        onOpenCustomize = {
                            closeQuickSettings()
                            onOpenCustomize()
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = isRecentsVisible && !isDeviceLocked,
                    enter = slideInVertically(initialOffsetY = { fullHeight -> fullHeight }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { fullHeight -> fullHeight }) + fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    CoverRecentsPanelTile(
                        recentApps = recentApps,
                        notifications = notifications,
                        lockedPackages = lockedRecentAppPackages,
                        onToggleLockApp = onToggleLockRecentApp,
                        hapticsEnabled = systemHapticsEnabled,
                        onAppSelected = { app ->
                            onDismissRecents()
                            dismissSearchInput()
                            onAppSelected(app)
                        },
                        onDismissApp = onDismissRecentApp,
                        onClearAll = onClearAllRecentApps,
                        onDismissPanel = onDismissRecents,
                        hazeState = hazeState,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                GridPageLetterTooltip(
                    letter = hintedGridLetter,
                    visible = !isWidgetTileVisible && !isQuickSettingsVisible && !isRecentsVisible && expandedNowBarActivityId == null && showPageLetterTooltip && hintedGridLetter != null,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                )

                if (!isDeviceLocked &&
                    pagerState.currentPage >= WIDGET_HOST_PAGE_INDEX &&
                    !isWidgetTileVisible &&
                    !isQuickSettingsVisible &&
                    !isRecentsVisible &&
                    expandedNowBarActivityId == null &&
                    !(showPageLetterTooltip && hintedGridLetter != null) &&
                    nowBarActivities.isNotEmpty()
                ) {
                    CoverStatusBarNowPill(
                        activities = nowBarActivities,
                        onClick = { activityId ->
                            dismissSearchInput()
                            expandedNowBarActivityId = activityId
                        },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                            .padding(top = 6.dp)
                    )
                }

                ExpandedNowBarModal(
                    activities = nowBarActivities,
                    selectedActivityId = expandedNowBarActivityId,
                    isDeviceLocked = isDeviceLocked,
                    onSelectActivity = { activityId -> expandedNowBarActivityId = activityId },
                    onDismiss = { expandedNowBarActivityId = null },
                    onMediaAction = { media, action ->
                        CoverNotificationListenerService.performMediaTransportAction(
                            media.notificationKey,
                            action
                        )
                    },
                    onNotificationAction = { notificationKey, actionIndex ->
                        CoverNotificationListenerService.performNotificationAction(
                            notificationKey = notificationKey,
                            actionIndex = actionIndex
                        )
                    },
                    onOpenNotification = { model ->
                        CoverNotificationListenerService.openNotificationFromOverlay(context, model)
                    },
                    onLaunchPackage = { packageName ->
                        CoverNotificationListenerService.launchNotificationSourceApp(context, packageName)
                    },
                    onOpenCalendar = {
                        com.tyejaedon.coverscreenos.notifications.openCalendarOnCoverDisplay(context)
                    },
                    onRequestUnlock = {
                        dismissSearchInput()
                        onRequestUnlock()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (!isWidgetTileVisible && !isQuickSettingsVisible && !isRecentsVisible && expandedNowBarActivityId == null) {
                PageIndicator(
                    pagerState = pagerState,
                    pageCount = totalPageCount,
                    modifier = Modifier.fillMaxWidth().padding(bottom = if (isDeviceLocked) 32.dp else 12.dp),
                    onScrubActiveChanged = { active -> isIndicatorScrubbing = active }
                )
            }
            if (!isDeviceLocked) {
                fun closeAnyModalOrGoLock(): Boolean {
                    return when {
                        expandedNowBarActivityId != null -> {
                            expandedNowBarActivityId = null
                            true
                        }
                        isQuickSettingsVisible -> {
                            closeQuickSettings()
                            true
                        }
                        isWidgetTileVisible -> {
                            returnToLockscreenFromWidgetTile()
                            true
                        }
                        isRecentsVisible -> {
                            onDismissRecents()
                            true
                        }
                        else -> false
                    }
                }
                fun executeLauncherBottomBarAction(action: BottomBarSwipeAction) {
                    when (action) {
                        BottomBarSwipeAction.BACK -> {
                            if (!closeAnyModalOrGoLock() && pagerState.currentPage != LOCK_PAGER_PAGE_INDEX) {
                                uiScope.launch { pagerState.animateScrollToPage(LOCK_PAGER_PAGE_INDEX) }
                            }
                        }
                        BottomBarSwipeAction.RECENTS -> {
                            expandedNowBarActivityId = null
                            if (isQuickSettingsVisible) closeQuickSettings()
                            if (isWidgetTileVisible) returnToLockscreenFromWidgetTile()
                            if (!isRecentsVisible) onRequestRecents()
                        }
                        BottomBarSwipeAction.QUICK_SWITCH_LAST_APP -> {
                            closeAnyModalOrGoLock()
                            onQuickSwitchLastApp()
                        }
                        BottomBarSwipeAction.NOTIFICATIONS -> {
                            closeAnyModalOrGoLock()
                            onRequestSystemShade()
                        }
                        BottomBarSwipeAction.SCREENSHOT -> {
                            onRequestCoverScreenshot()
                        }
                        BottomBarSwipeAction.HOME -> {
                            if (!closeAnyModalOrGoLock()) {
                                uiScope.launch { pagerState.animateScrollToPage(LOCK_PAGER_PAGE_INDEX) }
                            }
                        }
                    }
                }
                CoverBottomGestureBar(
                    onHomeGesture = { executeLauncherBottomBarAction(BottomBarSwipeAction.HOME) },
                    onRecentsGesture = { executeLauncherBottomBarAction(BottomBarSwipeAction.RECENTS) },
                    onBackGesture = { executeLauncherBottomBarAction(BottomBarSwipeAction.BACK) },
                    barHeight = bottomBarHeightPreset.heightDp.dp,
                    pillVisible = bottomBarPillVisible,
                    hapticsEnabled = systemHapticsEnabled,
                    onSwipeLeft = { executeLauncherBottomBarAction(bottomBarSwipeLeftAction) },
                    onSwipeRight = { executeLauncherBottomBarAction(bottomBarSwipeRightAction) },
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }
    }
}


/**
 * Resolves the 4 dock slots to matching [AppModel] entries, falling back to the first
 * [DOCK_SLOT_COUNT] scanned apps when no custom dock packages have been configured.
 */
private fun resolveDockSlots(apps: List<AppModel>, dockPackageSlots: List<String?>): List<AppModel?> {
    // Fast lookup table mapping installed package names to their scanned AppModel metadata.
    val appByPackageName = apps.associateBy { it.packageName }
    // True when the user configured at least one custom dock slot instead of using default leading apps.
    val hasCustomSelection = dockPackageSlots.any { !it.isNullOrBlank() }
    if (!hasCustomSelection) {
        val defaults = apps.take(DOCK_SLOT_COUNT)
        return List(DOCK_SLOT_COUNT) { defaults.getOrNull(it) }
    }

    return List(DOCK_SLOT_COUNT) { index ->
        dockPackageSlots.getOrNull(index)?.trim()?.takeUnless { it.isEmpty() }?.let { appByPackageName[it] }
    }
}
