package com.tyejaedon.coverscreenos.overlay

import android.os.Looper
import android.os.SystemClock
import com.tyejaedon.coverscreenos.helpers.CoverDisplayHelper
import com.tyejaedon.coverscreenos.helpers.CoverFoldPosture
import com.tyejaedon.coverscreenos.overlay.input.CoverInputAccessibilityService
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForegroundServiceSuppressionTest {
    private lateinit var service: ForegroundService
    private lateinit var displayHelper: CoverDisplayHelper
    private lateinit var state: OverlaySuppressionState
    private var foregroundPackage: String? = null
    private var foregroundEventAgeMs = 0L
    private var launcherForegroundPackage: String? = null
    private var launcherEventAgeMs = 0L

    @Before
    fun setUp() {
        mockkObject(CoverInputAccessibilityService.Companion)
        mockkObject(CoverAccessibilityService.Companion)
        every { CoverInputAccessibilityService.currentForegroundPackage() } answers { foregroundPackage }
        every { CoverInputAccessibilityService.currentForegroundPackageEventAgeMs(any()) } answers {
            foregroundEventAgeMs
        }
        every { CoverAccessibilityService.currentForegroundPackage() } answers { launcherForegroundPackage }
        every { CoverAccessibilityService.currentForegroundPackageEventAgeMs(any()) } answers {
            launcherEventAgeMs
        }

        service = Robolectric.buildService(ForegroundService::class.java).create().get()
        displayHelper = mockk(relaxed = true)
        setField("coverDisplayHelper", displayHelper)
        setField("overlayWindowController", mockk<OverlayWindowController>(relaxed = true))
        setField("overlayRequested", true)
        state = getField("suppressionState")
    }

    @After
    fun tearDown() {
        service.onDestroy()
        unmockkObject(CoverInputAccessibilityService.Companion)
        unmockkObject(CoverAccessibilityService.Companion)
    }

    @Test
    fun `locked cover resumes without foreground event`() {
        startSuppression("com.example.first")
        every { displayHelper.getDisplayLockStatus() } returns true

        resume()

        assertFalse(state.isOverlaySuppressedForAppLaunch)
        assertEquals(null, state.launchSuppressedPackageName)
    }

    @Test
    fun `launched app and unrelated apps cannot prematurely resume overlay`() {
        startSuppression("com.example.first")
        foregroundPackage = "com.example.first"
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)

        foregroundPackage = "com.example.other"
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `required launcher service resumes without optional input service`() {
        startSuppression("com.example.first")
        launcherForegroundPackage = "com.sec.android.app.launcher"
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)
        resume()
        assertFalse(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `fresh launched app from input service wins over stale launcher event`() {
        startSuppression("com.example.first")
        launcherForegroundPackage = "com.sec.android.app.launcher"
        launcherEventAgeMs = 2_000L
        foregroundPackage = "com.example.first"
        foregroundEventAgeMs = 0L
        resume()
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `stale launcher event cannot resume but fresh stable launcher can`() {
        startSuppression("com.example.first", elapsedMs = 1_000L)
        foregroundPackage = "com.sec.android.app.launcher"
        foregroundEventAgeMs = 3_000L
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)

        foregroundEventAgeMs = 0L
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)
        resume()
        assertFalse(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `launcher remains gated during launch handoff`() {
        startSuppression("com.example.first", elapsedMs = 150L)
        foregroundPackage = "com.sec.android.app.launcher"
        resume()

        assertTrue(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `explicit reclaim unblocks a suppressed launch without waiting for poll stability`() {
        startSuppression("com.example.first")
        foregroundPackage = "com.android.systemui"

        invoke("maybeResumeOverlayAfterAppLaunch", "reclaim:home")

        assertFalse(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `failed launch restores suppression and a later launch tracks its own package`() {
        startSuppression("com.example.first")
        invoke("restoreOverlayAfterLaunchFailure", "com.example.first")
        assertFalse(state.isOverlaySuppressedForAppLaunch)

        startSuppression("com.example.second")
        foregroundPackage = "com.example.second"
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)

        foregroundPackage = "com.sec.android.app.launcher"
        resume()
        assertTrue(state.isOverlaySuppressedForAppLaunch)
        resume()
        assertFalse(state.isOverlaySuppressedForAppLaunch)
        assertEquals(null, state.launchSuppressedPackageName)
    }

    @Test
    fun `new suppression cycle discards stable signals from previous launch`() {
        startSuppression("com.example.first")
        assertFalse(state.hasStableResumeSignal("com.sec.android.app.launcher", requiredCount = 2))
        assertTrue(state.hasStableResumeSignal("com.sec.android.app.launcher", requiredCount = 2))

        startSuppression("com.example.second")

        assertFalse(state.hasStableResumeSignal("com.sec.android.app.launcher", requiredCount = 2))
        assertEquals(1, state.resumeSignalStableCount)
    }

    @Test
    fun `secondary user app above cover home blocks reclaim when launched app closes`() {
        startSuppression("com.example.first")
        every { getField<OverlayWindowController>("overlayWindowController").getActiveDisplayId() } returns null
        every { displayHelper.getCoverDisplayId() } returns 5
        every {
            CoverAccessibilityService.inspectDisplayWindowState(5, "com.example.first")
        } returns CoverAccessibilityService.Companion.CoverWindowSnapshot(
            hasLaunchedAppWindow = false,
            hasAnyUserAppWindowAboveHome = true,
            activeUserAppPackage = "com.google.android.permissioncontroller",
            coverHomePackage = "com.android.systemui",
            coverHomeClassName = "com.android.systemui.subscreen.SubHomeActivity"
        )
        foregroundPackage = "com.sec.android.app.launcher"

        invoke("maybeResumeOverlayAfterAppLaunch", "poll")
        invoke("maybeResumeOverlayAfterAppLaunch", "poll")

        assertTrue(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `unfolding device while suppressed for app launch transitions to posture suppression until closed`() {
        val postureFlow = MutableStateFlow(CoverFoldPosture.CLOSED)
        every { displayHelper.foldPosture } returns postureFlow
        startSuppression("com.example.first")

        ForegroundService::class.java.getDeclaredMethod("startFoldPostureObservation").apply {
            isAccessible = true
        }.invoke(service)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        postureFlow.value = CoverFoldPosture.FLAT
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(OverlaySuppressionReason.POSTURE_UNFOLDED, state.suppressionReason)

        foregroundPackage = "com.sec.android.app.launcher"
        invoke("maybeResumeOverlayAfterAppLaunch", "poll")
        invoke("maybeResumeOverlayAfterAppLaunch", "poll")
        assertTrue(state.isOverlaySuppressedForAppLaunch)
        assertEquals(OverlaySuppressionReason.POSTURE_UNFOLDED, state.suppressionReason)

        postureFlow.value = CoverFoldPosture.CLOSED
        invoke("maybeResumeOverlayAfterAppLaunch", "poll")
        assertFalse(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `mid-app incoming call preserves prior app and downgrades back to app launch when call ends`() {
        startSuppression("com.example.first")
        state.markSuppressionStarted(
            packageName = "com.samsung.android.incallui",
            reason = OverlaySuppressionReason.INCOMING_CALL,
            nowElapsedMs = SystemClock.elapsedRealtime() - 1_000L
        )
        assertEquals("com.example.first", state.priorAppLaunchPackageName)

        // Call ended (no active call passthrough/notification) and pre-call app is in foreground.
        state.incomingCallPassthroughPackage = null
        state.callNotificationActive = false
        foregroundPackage = "com.example.first"
        foregroundEventAgeMs = 0L

        invoke("maybeResumeOverlayAfterAppLaunch", "poll")

        assertTrue(state.isOverlaySuppressedForAppLaunch)
        assertEquals(OverlaySuppressionReason.APP_LAUNCH, state.suppressionReason)
        assertEquals("com.example.first", state.launchSuppressedPackageName)
        assertEquals(null, state.priorAppLaunchPackageName)
    }

    @Test
    fun `poll recovers from sustained generic SystemUI foreground without AOD event`() {
        startSuppression("com.example.first", elapsedMs = 1_000L)
        foregroundPackage = "com.android.systemui"
        every { CoverInputAccessibilityService.currentForegroundClassName() } returns "android.widget.FrameLayout"

        invoke("maybeResumeOverlayAfterAppLaunch", "poll")
        assertTrue(state.isOverlaySuppressedForAppLaunch)

        ShadowSystemClock.advanceBy(Duration.ofMillis(1_300L))
        invoke("maybeResumeOverlayAfterAppLaunch", "poll")

        assertFalse(state.isOverlaySuppressedForAppLaunch)
    }

    @Test
    fun `requestCoverRecents delegates to native recents while custom Cover Recents is disabled`() {
        mockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        try {
            every { com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper.hasCoreOverlayPermissions(any()) } returns true
            every { CoverAccessibilityService.performGlobalRecentsOnActiveService() } returns true

            val tracker = getField<CoverRecentAppsTracker>("recentAppsTracker")
            val requestMethod = ForegroundService::class.java.getDeclaredMethod(
                "requestCoverRecentsInternal"
            ).apply { isAccessible = true }

            val handled = requestMethod.invoke(service) as Boolean
            assertTrue(handled)
            assertFalse(tracker.isRecentsSheetVisible.value)
            assertTrue(state.isOverlaySuppressedForAppLaunch)
            assertEquals(SystemRecentsMenuController.NATIVE_RECENTS_SENTINEL_PACKAGE, state.launchSuppressedPackageName)
            io.mockk.verify(exactly = 1) { CoverAccessibilityService.performGlobalRecentsOnActiveService() }
        } finally {
            unmockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        }
    }

    @Test
    fun `requestCoverRecents falls back to custom Cover Recents in AUTO_FALLBACK and stays closed in SYSTEM_ONLY`() {
        mockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        try {
            every { com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper.hasCoreOverlayPermissions(any()) } returns true
            every { CoverAccessibilityService.performGlobalRecentsOnActiveService() } returns false
            val tracker = getField<CoverRecentAppsTracker>("recentAppsTracker")
            val requestMethod = ForegroundService::class.java.getDeclaredMethod(
                "requestCoverRecentsInternal"
            ).apply { isAccessible = true }

            // Default AUTO_FALLBACK opens Cover Recents when native Recents is unavailable.
            startSuppression(packageName = "com.example.userapp")
            assertTrue(state.isOverlaySuppressedForAppLaunch)

            val autoHandled = requestMethod.invoke(service) as Boolean
            assertTrue(autoHandled)
            assertTrue(tracker.isRecentsSheetVisible.value)
            assertFalse(state.isOverlaySuppressedForAppLaunch)

            // SYSTEM_ONLY respects user override and never opens custom Cover Recents.
            tracker.setRecentsSheetVisible(false)
            setField(
                "latestLauncherSettings",
                com.tyejaedon.coverscreenos.datastore.LauncherSettings(
                    recentsMode = com.tyejaedon.coverscreenos.datastore.CoverRecentsMode.SYSTEM_ONLY
                )
            )
            startSuppression(packageName = "com.example.userapp")

            val systemOnlyHandled = requestMethod.invoke(service) as Boolean
            assertFalse(systemOnlyHandled)
            assertFalse(tracker.isRecentsSheetVisible.value)
            assertFalse(state.isOverlaySuppressedForAppLaunch)
        } finally {
            unmockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        }
    }

    @Test
    fun `gesture_bar_home reclaim immediately clears app launch suppression even while user app window is on top`() {
        mockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        try {
            every { com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper.hasCoreOverlayPermissions(any()) } returns true
            startSuppression(packageName = "com.example.userapp")
            foregroundPackage = "com.example.userapp"
            assertTrue(state.isOverlaySuppressedForAppLaunch)

            invoke("requestOverlayReclaimInternal", "gesture_bar_home")

            assertFalse(state.isOverlaySuppressedForAppLaunch)
            assertEquals(null, state.launchSuppressedPackageName)
        } finally {
            unmockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        }
    }

    @Test
    fun `volume control passthrough suppresses active overlay and restores after hold window`() {
        mockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        try {
            every { com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper.hasCoreOverlayPermissions(any()) } returns true
            invoke("requestVolumeControlPassthroughInternal", false)

            assertTrue(state.isOverlaySuppressedForAppLaunch)
            assertEquals(OverlaySuppressionReason.VOLUME_CONTROL, state.suppressionReason)

            ShadowSystemClock.advanceBy(Duration.ofMillis(1_000L))
            invoke("maybeResumeOverlayAfterAppLaunch", "poll")
            assertTrue(state.isOverlaySuppressedForAppLaunch)

            ShadowSystemClock.advanceBy(Duration.ofMillis(2_500L))
            invoke("maybeResumeOverlayAfterAppLaunch", "poll")
            assertFalse(state.isOverlaySuppressedForAppLaunch)
            assertEquals(OverlaySuppressionReason.NONE, state.suppressionReason)
        } finally {
            unmockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        }
    }

    @Test
    fun `alarm clock passthrough suppresses overlay while alarm notification active and restores when dismissed`() {
        mockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        try {
            every { com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper.hasCoreOverlayPermissions(any()) } returns true
            val updateMethod = ForegroundService::class.java.getDeclaredMethod(
                "updateAlarmNotificationStateInternal",
                Boolean::class.javaPrimitiveType,
                String::class.java
            ).apply { isAccessible = true }

            updateMethod.invoke(service, true, "com.sec.android.app.clockpackage")
            assertTrue(state.isOverlaySuppressedForAppLaunch)
            assertEquals(OverlaySuppressionReason.ALARM_CLOCK, state.suppressionReason)

            ShadowSystemClock.advanceBy(Duration.ofMillis(500L))
            invoke("maybeResumeOverlayAfterAppLaunch", "poll")
            assertTrue(state.isOverlaySuppressedForAppLaunch)

            ShadowSystemClock.advanceBy(Duration.ofMillis(3_500L))
            updateMethod.invoke(service, false, null)
            assertFalse(state.isOverlaySuppressedForAppLaunch)
            assertEquals(OverlaySuppressionReason.NONE, state.suppressionReason)
        } finally {
            unmockkObject(com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper)
        }
    }

    @Test
    fun `mid-app alarm clock preserves prior app and downgrades back to app launch when alarm ends`() {
        startSuppression("com.example.first")
        state.markSuppressionStarted(
            packageName = "com.sec.android.app.clockpackage",
            reason = OverlaySuppressionReason.ALARM_CLOCK,
            nowElapsedMs = SystemClock.elapsedRealtime() - 1_000L
        )
        assertEquals("com.example.first", state.priorAppLaunchPackageName)

        state.alarmPassthroughPackage = null
        state.alarmNotificationActive = false
        foregroundPackage = "com.example.first"
        foregroundEventAgeMs = 0L

        invoke("maybeResumeOverlayAfterAppLaunch", "poll")

        assertTrue(state.isOverlaySuppressedForAppLaunch)
        assertEquals(OverlaySuppressionReason.APP_LAUNCH, state.suppressionReason)
        assertEquals("com.example.first", state.launchSuppressedPackageName)
    }

    @Test
    fun `native recents from overlay tiles ignores stale pre-recents SubHomeActivity signal`() {
        startSuppression(SystemRecentsMenuController.NATIVE_RECENTS_SENTINEL_PACKAGE, elapsedMs = 800L)
        launcherForegroundPackage = "com.android.systemui"
        every { CoverAccessibilityService.currentForegroundClassName() } returns "com.android.systemui.subscreen.SubHomeActivity"
        launcherEventAgeMs = 2_000L

        invoke("maybeResumeOverlayAfterAppLaunch", "poll")
        invoke("maybeResumeOverlayAfterAppLaunch", "poll")

        assertTrue(state.isOverlaySuppressedForAppLaunch)
        assertEquals(SystemRecentsMenuController.NATIVE_RECENTS_SENTINEL_PACKAGE, state.launchSuppressedPackageName)
    }

    private fun startSuppression(packageName: String, elapsedMs: Long = 1_000L) {
        state.markSuppressionStarted(
            packageName,
            OverlaySuppressionReason.APP_LAUNCH,
            SystemClock.elapsedRealtime() - elapsedMs
        )
    }

    private fun resume() {
        invoke("maybeResumeOverlayAfterAppLaunch", "test")
    }

    private fun invoke(name: String, argument: String) {
        ForegroundService::class.java.getDeclaredMethod(name, String::class.java).apply {
            isAccessible = true
        }.invoke(service, argument)
    }

    private fun invoke(name: String, argument: Boolean) {
        ForegroundService::class.java.getDeclaredMethod(name, Boolean::class.javaPrimitiveType).apply {
            isAccessible = true
        }.invoke(service, argument)
    }

    private fun setField(name: String, value: Any) {
        ForegroundService::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }.set(service, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> getField(name: String): T {
        return ForegroundService::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }.get(service) as T
    }
}
