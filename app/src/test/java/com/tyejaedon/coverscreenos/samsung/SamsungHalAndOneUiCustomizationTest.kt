package com.tyejaedon.coverscreenos.samsung

import android.content.Context
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.tyejaedon.coverscreenos.datastore.AccentColor
import com.tyejaedon.coverscreenos.datastore.BottomBarHeightPreset
import com.tyejaedon.coverscreenos.datastore.BottomBarSwipeAction
import com.tyejaedon.coverscreenos.datastore.CoverClockFormat
import com.tyejaedon.coverscreenos.datastore.CoverClockStyle
import com.tyejaedon.coverscreenos.datastore.CoverGridDensity
import com.tyejaedon.coverscreenos.datastore.CoverRecentsMode
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsJson
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.helpers.CoverFoldPosture
import com.tyejaedon.coverscreenos.helpers.FoldPostureTracker
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUiSquircleShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SamsungHalAndOneUiCustomizationTest {

    @Test
    fun `FoldPostureTracker hardware hinge angle HAL enforces directional hysteresis and recovers after scope cancel`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tracker = FoldPostureTracker(context)

        // Start closed (0 deg) -> small flex (20 deg) stays CLOSED.
        tracker.onHingeAngleSample(0f)
        assertEquals(CoverFoldPosture.CLOSED, tracker.posture.value)
        tracker.onHingeAngleSample(20f)
        assertEquals(CoverFoldPosture.CLOSED, tracker.posture.value)

        // Open past 28 deg -> HALF_FOLDED; minor wobble back to 26 deg stays HALF_FOLDED (hysteresis 24 deg).
        tracker.onHingeAngleSample(32f)
        assertEquals(CoverFoldPosture.HALF_FOLDED, tracker.posture.value)
        tracker.onHingeAngleSample(26f)
        assertEquals(CoverFoldPosture.HALF_FOLDED, tracker.posture.value)
        tracker.onHingeAngleSample(22f)
        assertEquals(CoverFoldPosture.CLOSED, tracker.posture.value)

        // Unfold flat (165 deg) -> FLAT; slight dip to 150 deg stays FLAT (hysteresis 148 deg).
        tracker.onHingeAngleSample(165f)
        assertEquals(CoverFoldPosture.FLAT, tracker.posture.value)
        assertEquals(165f, tracker.hingeAngleDegrees.value ?: -1f, 0.01f)
        tracker.onHingeAngleSample(150f)
        assertEquals(CoverFoldPosture.FLAT, tracker.posture.value)
        tracker.onHingeAngleSample(140f)
        assertEquals(CoverFoldPosture.HALF_FOLDED, tracker.posture.value)

        // Scope cancellation without stopMonitoring() must NOT lock out future startMonitoring() calls.
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        tracker.startMonitoring(scope1)
        scope1.cancel()

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        tracker.startMonitoring(scope2)
        tracker.stopMonitoring()
        scope2.cancel()
    }

    @Test
    fun `SamsungCoverHalBridge decodes SEM_PLATFORM_INT into One UI major and minor labels`() {
        assertEquals("One UI 6.0", SamsungCoverHalBridge.formatOneUiVersion(150_000))
        assertEquals("One UI 6.1", SamsungCoverHalBridge.formatOneUiVersion(150_100))
        assertEquals("One UI 7.0", SamsungCoverHalBridge.formatOneUiVersion(160_000))
        assertEquals("One UI 8.0", SamsungCoverHalBridge.formatOneUiVersion(170_000))
        assertNull(SamsungCoverHalBridge.formatOneUiVersion(85_000))
        assertNull(SamsungCoverHalBridge.formatOneUiVersion(null))
    }

    @Test
    fun `OneUiSquircleShape generates valid continuous superellipse outlines across radii`() {
        val density = Density(2f)
        val standard = OneUiSquircleShape(cornerRadius = 14.dp, smoothness = 0.62f)
            .createOutline(Size(112f, 112f), LayoutDirection.Ltr, density)
        assertTrue(standard is Outline.Generic && !standard.path.isEmpty)

        val zero = OneUiSquircleShape(cornerRadius = 0.dp)
            .createOutline(Size(100f, 100f), LayoutDirection.Ltr, density)
        assertTrue(zero is Outline.Generic && !zero.path.isEmpty)

        val clampedOversized = OneUiSquircleShape(cornerRadius = 200.dp)
            .createOutline(Size(64f, 64f), LayoutDirection.Rtl, density)
        assertTrue(clampedOversized is Outline.Generic && !clampedOversized.path.isEmpty)
    }

    @Test
    fun `One UI 8 customization fields round-trip cleanly through DataStore and JSON backup`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LauncherSettingsStore(context)

        store.setAccentColor(AccentColor.ONE_UI_BLUE)
        store.setDynamicColorEnabled(true)
        store.setClockStyle(CoverClockStyle.STACKED_ONE_UI)
        store.setClockFormat(CoverClockFormat.TWENTY_FOUR_HOUR)
        store.setAppGridDensity(CoverGridDensity.GRID_3X3)
        store.setShowAppLabels(false)
        store.setRedactNotificationsOnLockscreen(true)
        store.setRecentsMode(CoverRecentsMode.COVER_OVERVIEW)
        store.setBottomBarHeightPreset(BottomBarHeightPreset.TALL)
        store.setBottomBarPillVisible(false)
        store.setBottomBarSwipeLeftAction(BottomBarSwipeAction.QUICK_SWITCH_LAST_APP)
        store.setBottomBarSwipeRightAction(BottomBarSwipeAction.SCREENSHOT)
        store.setSystemHapticsEnabled(false)

        val saved = store.settings.first()
        assertEquals(AccentColor.ONE_UI_BLUE, saved.accentColor)
        assertTrue(saved.dynamicColorEnabled)
        assertEquals(CoverClockStyle.STACKED_ONE_UI, saved.clockStyle)
        assertEquals(CoverClockFormat.TWENTY_FOUR_HOUR, saved.clockFormat)
        assertEquals(CoverGridDensity.GRID_3X3, saved.appGridDensity)
        assertFalse(saved.showAppLabels)
        assertTrue(saved.redactNotificationsOnLockscreen)
        assertEquals(CoverRecentsMode.COVER_OVERVIEW, saved.recentsMode)
        assertEquals(BottomBarHeightPreset.TALL, saved.bottomBarHeightPreset)
        assertFalse(saved.bottomBarPillVisible)
        assertEquals(BottomBarSwipeAction.QUICK_SWITCH_LAST_APP, saved.bottomBarSwipeLeftAction)
        assertEquals(BottomBarSwipeAction.SCREENSHOT, saved.bottomBarSwipeRightAction)
        assertFalse(saved.systemHapticsEnabled)

        // Verify JSON export + decode + reset + restore preserves every field.
        val exported = LauncherSettingsJson.encode(saved)
        val decoded = LauncherSettingsJson.decode(exported)
        assertEquals(saved.copy(wallpaperUri = null), decoded.copy(wallpaperUri = null))

        store.resetAppearanceCustomization()
        store.resetInputCustomization()
        val afterReset = store.settings.first()
        assertEquals(LauncherSettings().clockStyle, afterReset.clockStyle)
        assertEquals(LauncherSettings().recentsMode, afterReset.recentsMode)
        assertTrue(afterReset.systemHapticsEnabled)
    }
}
