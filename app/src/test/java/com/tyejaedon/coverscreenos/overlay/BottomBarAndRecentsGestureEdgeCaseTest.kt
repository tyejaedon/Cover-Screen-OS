package com.tyejaedon.coverscreenos.overlay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tyejaedon.coverscreenos.datastore.CoverRecentsMode
import com.tyejaedon.coverscreenos.models.AppModel
import com.tyejaedon.coverscreenos.ui.launcher.CoverRecentsPanelTile
import com.tyejaedon.coverscreenos.ui.launcher.RecentsPanelTestTags
import com.tyejaedon.coverscreenos.ui.theme.CoverOSTheme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BottomBarAndRecentsGestureEdgeCaseTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createRecognizer() = BottomBarGestureRecognizer(
        swipeUpThresholdPx = 24f,
        horizontalThresholdPx = 36f,
        cancelCommitThresholdPx = 8f,
        minFlickUpDistancePx = 14f,
        flingUpVelocityThresholdPxPerSec = 420f,
        maxHoldDriftSpeedPxPerSec = 180f
    )

    @Test
    fun `multi-touch secondary pointer movements and lifts never hijack primary gesture`() {
        val recognizer = createRecognizer()
        val p1 = PointerId(1L)
        val p2 = PointerId(2L)

        recognizer.onDown(p1)
        // Secondary finger drags wildly right and up — must be completely ignored.
        assertEquals(BottomBarGestureResult.NONE, recognizer.onPointerMove(p2, dx = 120f, dy = -90f))
        assertEquals(0f, recognizer.totalDx, 0.001f)
        assertEquals(0f, recognizer.totalDy, 0.001f)

        // Primary finger swipes up cleanly past 24px threshold and releases.
        assertEquals(BottomBarGestureResult.NONE, recognizer.onPointerMove(p1, dx = 2f, dy = -28f))
        assertTrue(recognizer.lockedVerticalUp)
        assertEquals(BottomBarGestureResult.HOME, recognizer.onPrimaryUp(velocityY = -200f))
        // Subsequent duplicate up/cancel events are idempotent no-ops.
        assertEquals(BottomBarGestureResult.NONE, recognizer.onPrimaryUp(velocityY = -500f))
    }

    @Test
    fun `system SPY pilfer ACTION_CANCEL recovers upward and horizontal swipes above cancel threshold`() {
        // 1. Upward swipe pilfered at 11px (before 24px full threshold) commits HOME.
        val upPilfered = createRecognizer()
        val p1 = PointerId(1L)
        upPilfered.onDown(p1)
        upPilfered.onPointerMove(p1, dx = 1f, dy = -11f)
        assertEquals(BottomBarGestureResult.HOME, upPilfered.onCancel(wasPilferedBySystem = true))

        // 2. Rightward swipe pilfered at 16px (before 36px full threshold) commits SWIPE_RIGHT.
        val rightPilfered = createRecognizer()
        rightPilfered.onDown(p1)
        rightPilfered.onPointerMove(p1, dx = 16f, dy = -2f)
        assertEquals(BottomBarGestureResult.SWIPE_RIGHT, rightPilfered.onCancel(wasPilferedBySystem = true))

        // 3. Leftward swipe pilfered at -16px commits SWIPE_LEFT.
        val leftPilfered = createRecognizer()
        leftPilfered.onDown(p1)
        leftPilfered.onPointerMove(p1, dx = -16f, dy = 1f)
        assertEquals(BottomBarGestureResult.SWIPE_LEFT, leftPilfered.onCancel(wasPilferedBySystem = true))

        // 4. Non-pilfer window detach / fold cancel NEVER misfires a gesture even past threshold.
        val windowCancel = createRecognizer()
        windowCancel.onDown(p1)
        windowCancel.onPointerMove(p1, dx = 0f, dy = -20f)
        assertEquals(BottomBarGestureResult.NONE, windowCancel.onCancel(wasPilferedBySystem = false))
    }

    @Test
    fun `fast short upward flick triggers HOME while slow short drag aborts cleanly`() {
        val p1 = PointerId(1L)

        val fastFlick = createRecognizer()
        fastFlick.onDown(p1)
        fastFlick.onPointerMove(p1, dx = 1f, dy = -16f) // Below 24px static threshold, above 14px flick floor
        assertEquals(BottomBarGestureResult.HOME, fastFlick.onPrimaryUp(velocityY = -650f))

        val slowShort = createRecognizer()
        slowShort.onDown(p1)
        slowShort.onPointerMove(p1, dx = 1f, dy = -16f)
        assertEquals(BottomBarGestureResult.NONE, slowShort.onPrimaryUp(velocityY = -120f))
    }

    @Test
    fun `stationary hold promotes to RECENTS_HOLD while fast sweep defers and drag-back-down cancels`() {
        val p1 = PointerId(1L)
        val recognizer = createRecognizer()
        recognizer.onDown(p1)

        // Finger sweeps up rapidly at 900 px/s -> hold evaluation returns null (defer until finger dwells).
        recognizer.onPointerMove(p1, dx = 0f, dy = -30f, instantaneousSpeedPxPerSec = 900f)
        assertTrue(recognizer.lockedVerticalUp)
        assertNull(recognizer.evaluateHoldTimeout())

        // Finger slows down to dwell (40 px/s) -> promotes to RECENTS_HOLD!
        recognizer.onPointerMove(p1, dx = 0f, dy = -1f, instantaneousSpeedPxPerSec = 40f)
        assertEquals(BottomBarGestureResult.RECENTS_HOLD, recognizer.evaluateHoldTimeout())
        // Releasing after hold promotion does NOT double-fire HOME.
        assertEquals(BottomBarGestureResult.NONE, recognizer.onPrimaryUp(velocityY = 0f))

        // Drag-back-down cancellation test: swipe up -26px then back down +16px (net -10px < 12px hysteresis).
        val aborted = createRecognizer()
        aborted.onDown(p1)
        aborted.onPointerMove(p1, dx = 0f, dy = -26f, instantaneousSpeedPxPerSec = 50f)
        assertTrue(aborted.lockedVerticalUp)
        aborted.onPointerMove(p1, dx = 0f, dy = 16f, instantaneousSpeedPxPerSec = 50f)
        assertFalse(aborted.lockedVerticalUp)
        assertEquals(BottomBarGestureResult.NONE, aborted.evaluateHoldTimeout())
        assertEquals(BottomBarGestureResult.NONE, aborted.onPrimaryUp(velocityY = 0f))
    }

    @Test
    fun `SystemRecentsMenuController auto-falls back to Cover Recents and caches unsupported firmware`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val tracker = CoverRecentAppsTracker(selfPackageName = "com.tyejaedon.coverscreenos")
        var suppressed = false
        var suppressedPkg: String? = null
        var globalRecentsCalls = 0
        var mode = CoverRecentsMode.AUTO_FALLBACK

        val controller = SystemRecentsMenuController(
            serviceScope = scope,
            recentAppsTracker = tracker,
            isOverlaySuppressedForAppLaunch = { suppressed },
            launchSuppressedPackageName = { suppressedPkg },
            isRecentsWindowVisible = { false },
            suppressForNativeRecents = { pkg ->
                suppressed = true
                suppressedPkg = pkg
            },
            completeSuppressionAndRetarget = {
                suppressed = false
                suppressedPkg = null
            },
            scheduleRetarget = {},
            recentsModeProvider = { mode },
            dispatchGlobalRecents = {
                globalRecentsCalls += 1
                true
            },
            currentForegroundClassProvider = { "com.android.systemui.subscreen.SubHomeActivity" }
        )

        // First call tries native GLOBAL_ACTION_RECENTS, waits 420ms, detects no native Recents window,
        // caches nativeRecentsUnsupportedOnCover = true, and opens Cover Recents!
        assertTrue(controller.requestSystemRecents())
        assertEquals(1, globalRecentsCalls)
        assertFalse(tracker.isRecentsSheetVisible.value)

        scope.advanceTimeBy(SystemRecentsMenuController.NATIVE_RECENTS_VERIFY_DELAY_MS + 10L)
        scope.runCurrent()

        assertTrue(controller.nativeRecentsUnsupportedOnCover)
        assertTrue(tracker.isRecentsSheetVisible.value)
        assertFalse(suppressed)

        // Second call opens Cover Recents instantaneously (0ms) without re-invoking GLOBAL_ACTION_RECENTS!
        tracker.setRecentsSheetVisible(false)
        assertTrue(controller.requestSystemRecents())
        assertEquals(1, globalRecentsCalls)
        assertTrue(tracker.isRecentsSheetVisible.value)

        // Switching to SYSTEM_ONLY respects user override without opening custom Cover Recents.
        tracker.setRecentsSheetVisible(false)
        mode = CoverRecentsMode.SYSTEM_ONLY
        controller.resetSessionCache()
        assertTrue(controller.requestSystemRecents())
        assertEquals(2, globalRecentsCalls)
        scope.advanceTimeBy(SystemRecentsMenuController.NATIVE_RECENTS_VERIFY_DELAY_MS + 10L)
        scope.runCurrent()
        assertFalse(tracker.isRecentsSheetVisible.value)
    }

    @Test
    fun `CoverRecentAppsTracker preserves locked apps on Clear All and resolves Quick Switch targets`() {
        val tracker = CoverRecentAppsTracker(selfPackageName = "com.tyejaedon.coverscreenos")
        tracker.recordAppActive("com.spotify.music")
        tracker.recordAppActive("com.whatsapp")
        tracker.recordAppActive("com.google.android.youtube")

        // Most recent order: [youtube, whatsapp, spotify]
        // Quick switch while in youtube jumps to whatsapp; while on Home (null) resumes youtube.
        assertEquals("com.whatsapp", tracker.resolveQuickSwitchTarget("com.google.android.youtube"))
        assertEquals("com.google.android.youtube", tracker.resolveQuickSwitchTarget(null))

        // Pin Spotify ("Keep open") -> Clear All removes youtube & whatsapp but preserves spotify!
        assertTrue(tracker.toggleLockApp("com.spotify.music"))
        val removed = tracker.clearAll()
        assertEquals(listOf("com.google.android.youtube", "com.whatsapp"), removed)
        assertEquals(listOf("com.spotify.music"), tracker.recentPackages.value)
    }

    @Test
    fun `CoverRecentsPanelTile UI pins apps and preserves pinned cards on Close all`() {
        val tracker = CoverRecentAppsTracker(selfPackageName = "com.tyejaedon.coverscreenos")
        tracker.recordAppActive("com.spotify.music")
        tracker.recordAppActive("com.whatsapp")

        var recentPackages by mutableStateOf(tracker.recentPackages.value)
        var lockedPackages by mutableStateOf(tracker.lockedPackages.value)
        var selectedPkg: String? = null

        composeRule.setContent {
            CoverOSTheme {
                CoverRecentsPanelTile(
                    recentApps = recentPackages.map { pkg ->
                        AppModel(name = pkg.substringAfterLast('.'), packageName = pkg)
                    },
                    notifications = emptyList(),
                    lockedPackages = lockedPackages,
                    onToggleLockApp = { pkg ->
                        tracker.toggleLockApp(pkg)
                        lockedPackages = tracker.lockedPackages.value
                    },
                    onAppSelected = { selectedPkg = it.packageName },
                    onDismissApp = { pkg ->
                        tracker.removeApp(pkg)
                        recentPackages = tracker.recentPackages.value
                        lockedPackages = tracker.lockedPackages.value
                    },
                    onClearAll = {
                        tracker.clearAll()
                        recentPackages = tracker.recentPackages.value
                    },
                    onDismissPanel = {},
                    hazeState = HazeState(),
                    hapticsEnabled = false
                )
            }
        }

        composeRule.onNodeWithText("whatsapp").assertIsDisplayed()
        composeRule.onNodeWithText("music").assertIsDisplayed()

        // Lock Spotify ("music"), then tap "Close all" -> whatsapp is removed, music stays!
        composeRule.onNodeWithTag(RecentsPanelTestTags.lockTag("com.spotify.music")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(RecentsPanelTestTags.CLEAR_ALL_BUTTON).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("whatsapp").assertDoesNotExist()
        composeRule.onNodeWithText("music").assertIsDisplayed()

        // Tapping the surviving pinned card launches it.
        composeRule.onNodeWithTag(RecentsPanelTestTags.cardTag("com.spotify.music")).performClick()
        assertEquals("com.spotify.music", selectedPkg)
    }
}
