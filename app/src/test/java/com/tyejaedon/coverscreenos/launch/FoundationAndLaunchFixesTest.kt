package com.tyejaedon.coverscreenos.launch

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.tyejaedon.coverscreenos.datastore.CoverAppProfile
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsJson
import com.tyejaedon.coverscreenos.datastore.PreferredLaunchTransport
import com.tyejaedon.coverscreenos.datastore.WallpaperMediaLimits
import com.tyejaedon.coverscreenos.datastore.WallpaperMediaType
import com.tyejaedon.coverscreenos.ui.controllers.CoverAppLauncher
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FoundationAndLaunchFixesTest {

    @Test
    fun `WallpaperMediaLimits classifies HEIC and AVIF as IMAGE instead of rejecting as video`() {
        val heicPrefix = "0000ftypheic".toByteArray(Charsets.US_ASCII)
        val avifPrefix = "0000ftypavif".toByteArray(Charsets.US_ASCII)
        val mp4Prefix = "0000ftypisom".toByteArray(Charsets.US_ASCII)

        assertEquals(WallpaperMediaType.IMAGE, WallpaperMediaLimits.detectMediaType(heicPrefix))
        assertEquals(WallpaperMediaType.IMAGE, WallpaperMediaLimits.detectMediaType(avifPrefix))
        assertEquals(WallpaperMediaType.VIDEO, WallpaperMediaLimits.detectMediaType(mp4Prefix))
    }

    @Test
    fun `LauncherSettingsJson roundtrips preferredLaunchTransport and perAppCoverProfiles`() {
        val settings = LauncherSettings(
            preferredLaunchTransport = PreferredLaunchTransport.ADB_FIRST,
            perAppCoverProfiles = mapOf(
                "com.example.maps" to CoverAppProfile(customDpi = 280, useMultipleTask = true)
            )
        )
        val encoded = LauncherSettingsJson.encode(settings)
        val decoded = LauncherSettingsJson.decode(encoded)
        assertEquals(PreferredLaunchTransport.ADB_FIRST, decoded.preferredLaunchTransport)
        assertEquals(
            CoverAppProfile(customDpi = 280, useMultipleTask = true),
            decoded.perAppCoverProfiles["com.example.maps"]
        )
    }

    @Test
    fun `resolveStrictCoverDisplayId returns null when only default display is active`() {
        val context = mockk<Context>(relaxed = true)
        val dm = mockk<DisplayManager>()
        val mainDisplay = mockk<Display>()
        every { mainDisplay.displayId } returns Display.DEFAULT_DISPLAY
        every { mainDisplay.isValid } returns true
        every { mainDisplay.state } returns Display.STATE_ON
        every { context.display } returns mainDisplay
        every { context.getSystemService(Context.DISPLAY_SERVICE) } returns dm
        every { dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION) } returns emptyArray()
        every { dm.displays } returns arrayOf(mainDisplay)

        assertNull(CoverAppLauncher.resolveStrictCoverDisplayId(context, null))
    }

    @Test
    fun `ShizukuLaunchTransport isStartResultSuccessful rejects codes 100 and above`() {
        org.junit.Assert.assertTrue(ShizukuLaunchTransport.isStartResultSuccessful(0))
        org.junit.Assert.assertTrue(ShizukuLaunchTransport.isStartResultSuccessful(2))
        org.junit.Assert.assertTrue(ShizukuLaunchTransport.isStartResultSuccessful(99))
        org.junit.Assert.assertFalse(ShizukuLaunchTransport.isStartResultSuccessful(-1))
        org.junit.Assert.assertFalse(ShizukuLaunchTransport.isStartResultSuccessful(100))
        org.junit.Assert.assertFalse(ShizukuLaunchTransport.isStartResultSuccessful(102))
    }

    @Test
    fun `CoverDisplayDpiController persists pending reset synchronously and clears on reset`() = kotlinx.coroutines.runBlocking {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
        val appliedCalls = mutableListOf<Pair<Int, Int>>()
        val resetCalls = mutableListOf<Int>()
        val fakeCaps = object : PrivilegedCoverCapabilities {
            override suspend fun executeCommand(command: String): Pair<Int, String> = 0 to ""
            override suspend fun applyDisplayDensity(displayId: Int, densityDpi: Int): Boolean {
                appliedCalls += displayId to densityDpi
                return true
            }
            override suspend fun resetDisplayDensity(displayId: Int): Boolean {
                resetCalls += displayId
                return true
            }
        }

        val controller = CoverDisplayDpiController(context)
        val ok = controller.applyOverride(displayId = 1, customDpi = 280) { fakeCaps }
        org.junit.Assert.assertTrue(ok)
        org.junit.Assert.assertTrue(controller.hasPendingReset)
        assertEquals(listOf(1 to 280), appliedCalls)

        // New instance simulates process restart after crash: must still see pending reset.
        val restarted = CoverDisplayDpiController(context)
        org.junit.Assert.assertTrue(restarted.hasPendingReset)
        org.junit.Assert.assertTrue(restarted.resetIfOverridden { fakeCaps })
        org.junit.Assert.assertFalse(restarted.hasPendingReset)
        assertEquals(listOf(1), resetCalls)
    }
}
