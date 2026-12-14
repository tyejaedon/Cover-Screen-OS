package com.tyejaedon.coverscreenos.helpers

import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.location.LocationManager
import android.media.AudioManager
import android.os.PowerManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QuickSettingsControllerTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `cycleSoundMode toggles between normal and vibrate when policy access is absent`() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL

        assertEquals(QuickSettingsController.SoundMode.NORMAL, QuickSettingsController.getSoundMode(context))
        assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.cycleSoundMode(context))
        assertEquals(QuickSettingsController.SoundMode.VIBRATE, QuickSettingsController.getSoundMode(context))
        assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.cycleSoundMode(context))
        assertEquals(QuickSettingsController.SoundMode.NORMAL, QuickSettingsController.getSoundMode(context))
    }

    @Test
    fun `cycleSoundMode includes silent when notification policy access is granted`() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE

        assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.cycleSoundMode(context))
        assertEquals(QuickSettingsController.SoundMode.SILENT, QuickSettingsController.getSoundMode(context))
        assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.cycleSoundMode(context))
        assertEquals(QuickSettingsController.SoundMode.NORMAL, QuickSettingsController.getSoundMode(context))
    }

    @Test
    fun `do not disturb toggles interruption filter when policy access is granted`() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm: ShadowNotificationManager = shadowOf(nm)
        shadowNm.setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)

        assertFalse(QuickSettingsController.isDoNotDisturbEnabled(context))
        assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.toggleDoNotDisturb(context))
        assertTrue(QuickSettingsController.isDoNotDisturbEnabled(context))
        assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.toggleDoNotDisturb(context))
        assertFalse(QuickSettingsController.isDoNotDisturbEnabled(context))
    }

    @Test
    fun `auto rotate adaptive brightness and screen timeout mutate system settings when write permission held`() {
        mockkObject(QuickSettingsController)
        try {
            every { QuickSettingsController.canWriteSystemSettings(any()) } returns true
            Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 15_000)

            assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.toggleAutoRotate(context))
            assertTrue(QuickSettingsController.isAutoRotateEnabled(context))

            assertEquals(
                QuickSettingsController.ToggleOutcome.Changed,
                QuickSettingsController.toggleAdaptiveBrightness(context)
            )
            assertTrue(QuickSettingsController.isAdaptiveBrightnessEnabled(context))

            assertEquals(QuickSettingsController.ToggleOutcome.Changed, QuickSettingsController.cycleScreenTimeout(context))
            assertEquals(30_000, QuickSettingsController.getScreenTimeoutMs(context))
            assertEquals("30s", QuickSettingsController.formatScreenTimeoutLabel(30_000))
            assertEquals("2m", QuickSettingsController.formatScreenTimeoutLabel(120_000))
        } finally {
            unmockkObject(QuickSettingsController)
        }
    }

    @Test
    fun `media volume get and set clamp cleanly`() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        assertTrue(maxVol > 0)

        assertTrue(QuickSettingsController.setMediaVolumePercent(context, 1.5f))
        assertEquals(1f, QuickSettingsController.getMediaVolumePercent(context), 0.01f)

        assertTrue(QuickSettingsController.setMediaVolumePercent(context, 0f))
        assertEquals(0f, QuickSettingsController.getMediaVolumePercent(context), 0.01f)
    }

    @Test
    fun `reads airplane mode mobile data power saver location and dark mode flags`() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 1)
        Settings.Global.putInt(context.contentResolver, "mobile_data", 1)
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIsPowerSaveMode(true)
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(locationManager).setLocationEnabled(true)
        context.resources.configuration.uiMode =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_YES

        assertTrue(QuickSettingsController.isAirplaneModeEnabled(context))
        assertTrue(QuickSettingsController.isMobileDataEnabled(context))
        assertTrue(QuickSettingsController.isPowerSaverEnabled(context))
        assertTrue(QuickSettingsController.isLocationEnabled(context))
        assertTrue(QuickSettingsController.isDarkModeEnabled(context))
    }
}
