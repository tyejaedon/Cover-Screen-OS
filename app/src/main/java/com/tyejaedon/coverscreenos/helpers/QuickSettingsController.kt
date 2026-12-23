package com.tyejaedon.coverscreenos.helpers

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.tyejaedon.coverscreenos.overlay.ForegroundService
import kotlin.math.roundToInt

/**
 * Platform plumbing behind the Quick Settings overlay (WiFi, Bluetooth, flashlight,
 * brightness). Kept free of Compose so it can be unit tested and reused by both the
 * cover overlay and, eventually, the in-app settings surfaces.
 */
object QuickSettingsController {

    // Logcat tag for system settings, flashlight, and radio toggle warnings.
    private const val LOG_TAG = "QuickSettingsController"

    // Raw Android system brightness bounds (0..255) mapped to/from a 0.0..1.0 slider fraction.
    private const val MIN_BRIGHTNESS = 0
    private const val MAX_BRIGHTNESS = 255
    private const val DEFAULT_SCREEN_TIMEOUT_MS = 30_000
    private const val ACTION_TETHER_SETTINGS = "android.settings.TETHER_SETTINGS"

    /** Supported screen timeout steps (ms) cycled by the Screen Timeout Quick Settings tile. */
    val SCREEN_TIMEOUT_OPTIONS_MS = listOf(15_000, 30_000, 60_000, 120_000, 300_000)

    /** Ringer mode states surfaced by the Sound Mode Quick Settings tile. */
    enum class SoundMode {
        NORMAL,
        VIBRATE,
        SILENT
    }

    /** Outcome of a best-effort system toggle attempt. */
    sealed class ToggleOutcome {
        /** The platform applied the change directly - no UI left the overlay. */
        data object Changed : ToggleOutcome()

        /** Android blocked the direct call; the matching system settings screen was opened. */
        data object OpenedSystemSettings : ToggleOutcome()

        /** Neither the direct call nor the settings fallback could be attempted. */
        data object Failed : ToggleOutcome()
    }

    // ---------------------------------------------------------------------
    // WiFi
    // ---------------------------------------------------------------------

    /** Returns true when the system [WifiManager] reports WiFi is currently enabled. */
    fun isWifiEnabled(context: Context): Boolean {
        val wifiManager = wifiManager(context) ?: return false
        return runCatching { wifiManager.isWifiEnabled }.getOrDefault(false)
    }

    /**
     * Android 10+ (API 29+) blocks apps from silently flipping WiFi via
     * [WifiManager.setWifiEnabled] - the call simply returns `false`. We still attempt it
     * (harmless, and correct on the rare OEM/API combination where it works) and fall back
     * to the system WiFi settings screen so the user can finish the toggle themselves.
     */
    fun toggleWifi(context: Context): ToggleOutcome {
        val targetEnabled = !isWifiEnabled(context)
        if (tryPrivilegedShell(context, "cmd wifi set-wifi-enabled ${if (targetEnabled) "enabled" else "disabled"}")) {
            return ToggleOutcome.Changed
        }
        val wifiManager = wifiManager(context) ?: return openSettingsOrFail(context, createWifiSettingsIntent())
        val applied = runCatching {
            @Suppress("DEPRECATION")
            wifiManager.setWifiEnabled(targetEnabled)
        }.getOrDefault(false)

        return if (applied) ToggleOutcome.Changed else openSettingsOrFail(context, createWifiSettingsIntent())
    }

    /** Builds an [Intent] to open the system WiFi settings screen. */
    fun createWifiSettingsIntent(): Intent = Intent(Settings.ACTION_WIFI_SETTINGS)

    private fun wifiManager(context: Context): WifiManager? {
        return context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    // ---------------------------------------------------------------------
    // Bluetooth
    // ---------------------------------------------------------------------

    /** Returns true when [Manifest.permission.BLUETOOTH_CONNECT] is granted for adapter access. */
    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Returns true when [BluetoothAdapter.isEnabled] is true and [Manifest.permission.BLUETOOTH_CONNECT]
     * is held; returns false otherwise without throwing.
     */
    fun isBluetoothEnabled(context: Context): Boolean {
        if (!hasBluetoothConnectPermission(context)) return false
        val adapter = bluetoothAdapter(context) ?: return false
        return runCatching { adapter.isEnabled }.getOrDefault(false)
    }

    /**
     * Android 13+ requires BLUETOOTH_CONNECT to even query/enable the adapter, and
     * [BluetoothAdapter.enable]/[BluetoothAdapter.disable] are deprecated - still functional
     * when the permission is held, but may be refused by OEM policy. We try privileged shell,
     * then the direct call, and fall back to system Bluetooth settings whenever unavailable.
     */
    fun toggleBluetooth(context: Context): ToggleOutcome {
        val targetEnabled = !isBluetoothEnabled(context)
        if (tryPrivilegedShell(context, "cmd bluetooth_manager ${if (targetEnabled) "enable" else "disable"}")) {
            return ToggleOutcome.Changed
        }
        if (!hasBluetoothConnectPermission(context)) {
            return openSettingsOrFail(context, createBluetoothSettingsIntent())
        }
        val adapter = bluetoothAdapter(context)
            ?: return openSettingsOrFail(context, createBluetoothSettingsIntent())

        val applied = runCatching {
            @Suppress("DEPRECATION", "MissingPermission")
            if (targetEnabled) adapter.enable() else adapter.disable()
        }.getOrDefault(false)

        return if (applied) ToggleOutcome.Changed else openSettingsOrFail(context, createBluetoothSettingsIntent())
    }

    /** Builds an [Intent] to open the system Bluetooth settings screen. */
    fun createBluetoothSettingsIntent(): Intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)

    private fun bluetoothAdapter(context: Context): BluetoothAdapter? {
        val manager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    // ---------------------------------------------------------------------
    // Flashlight / torch
    // ---------------------------------------------------------------------

    /** Returns the system [CameraManager] obtained from `applicationContext`, or null if unavailable. */
    fun cameraManager(context: Context): CameraManager? {
        return context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    }

    /** First rear-facing camera that reports a flash unit, or null if the device has none. */
    fun resolveTorchCameraId(context: Context): String? {
        val cameraManager = cameraManager(context) ?: return null
        return runCatching {
            val ids = cameraManager.cameraIdList
            ids.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Unable to resolve torch camera: ${error.message}")
            null
        }
    }

    /**
     * Controls the device flashlight using [CameraManager.setTorchMode] for [cameraId].
     * Returns false if the camera service is unavailable or the hardware is busy.
     */
    fun setTorchEnabled(context: Context, cameraId: String, enabled: Boolean): Boolean {
        val cameraManager = cameraManager(context) ?: return false
        return runCatching {
            cameraManager.setTorchMode(cameraId, enabled)
            true
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Torch toggle failed: ${error.message}")
            false
        }
    }

    // ---------------------------------------------------------------------
    // Brightness
    // ---------------------------------------------------------------------

    /** Returns true when the app holds special `WRITE_SETTINGS` access via [Settings.System.canWrite]. */
    fun canWriteSystemSettings(context: Context): Boolean {
        return Settings.System.canWrite(context.applicationContext)
    }

    /** Builds an [Intent] to request `WRITE_SETTINGS` permission for this package in system Settings. */
    fun createWriteSettingsPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    }

    /** Current cover/screen brightness as a 0f..1f fraction (prefers Samsung `sub_screen_brightness`). */
    fun getBrightnessPercent(context: Context): Float {
        val cr = context.contentResolver
        val subRaw = if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            runCatching { Settings.System.getInt(cr, "sub_screen_brightness", -1) }.getOrDefault(-1)
        } else {
            -1
        }
        val raw = if (subRaw >= 0) {
            subRaw
        } else {
            runCatching {
                Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS)
            }.getOrDefault(MAX_BRIGHTNESS / 2)
        }
        return (raw.toFloat() / MAX_BRIGHTNESS).coerceIn(0f, 1f)
    }

    /** Requires [canWriteSystemSettings] to be true; writes Samsung `sub_screen_brightness` when available. */
    fun setBrightnessPercent(context: Context, percent: Float): Boolean {
        if (!canWriteSystemSettings(context)) return false

        val value = (percent.coerceIn(0f, 1f) * MAX_BRIGHTNESS).roundToInt()
            .coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)

        return runCatching {
            val cr = context.contentResolver
            if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                val existingSub = Settings.System.getInt(cr, "sub_screen_brightness", -1)
                if (existingSub >= 0) {
                    Settings.System.putInt(cr, "sub_screen_brightness", value)
                    return@runCatching true
                }
            }
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value)
            true
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Brightness write failed: ${error.message}")
            false
        }
    }

    // ---------------------------------------------------------------------
    // Sound Mode & Media Volume
    // ---------------------------------------------------------------------

    /** Returns the device's current ringer mode mapped to [SoundMode]. */
    fun getSoundMode(context: Context): SoundMode {
        val audio = audioManager(context) ?: return SoundMode.NORMAL
        return when (runCatching { audio.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)) {
            AudioManager.RINGER_MODE_VIBRATE -> SoundMode.VIBRATE
            AudioManager.RINGER_MODE_SILENT -> SoundMode.SILENT
            else -> SoundMode.NORMAL
        }
    }

    /**
     * Cycles ringer mode (`NORMAL -> VIBRATE -> SILENT -> NORMAL`).
     *
     * When Notification Policy access is not granted (required by Android to enter `SILENT` from
     * `NORMAL`/`VIBRATE`), cycles safely between `NORMAL` and `VIBRATE` without throwing.
     */
    fun cycleSoundMode(context: Context): ToggleOutcome {
        val audio = audioManager(context) ?: return ToggleOutcome.Failed
        val current = getSoundMode(context)
        val allowSilent = hasNotificationPolicyAccess(context)
        val next = when (current) {
            SoundMode.NORMAL -> SoundMode.VIBRATE
            SoundMode.VIBRATE -> if (allowSilent) SoundMode.SILENT else SoundMode.NORMAL
            SoundMode.SILENT -> SoundMode.NORMAL
        }
        val targetRingerMode = when (next) {
            SoundMode.NORMAL -> AudioManager.RINGER_MODE_NORMAL
            SoundMode.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
            SoundMode.SILENT -> AudioManager.RINGER_MODE_SILENT
        }
        return runCatching {
            audio.ringerMode = targetRingerMode
            ToggleOutcome.Changed
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Ringer mode update failed: ${error.message}")
            ToggleOutcome.Failed
        }
    }

    /** Current media stream (`STREAM_MUSIC`) volume as a `0f..1f` fraction. */
    fun getMediaVolumePercent(context: Context): Float {
        val audio = audioManager(context) ?: return 0.5f
        val maxVol = runCatching { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15)
        if (maxVol <= 0) return 0f
        val current = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        return (current.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
    }

    /** Sets media stream (`STREAM_MUSIC`) volume from a `0f..1f` fraction. */
    fun setMediaVolumePercent(context: Context, percent: Float): Boolean {
        val audio = audioManager(context) ?: return false
        val maxVol = runCatching { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        if (maxVol <= 0) return false
        val target = (percent.coerceIn(0f, 1f) * maxVol).roundToInt().coerceIn(0, maxVol)
        return runCatching {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            true
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Media volume write failed: ${error.message}")
            false
        }
    }

    private fun audioManager(context: Context): AudioManager? {
        return context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    // ---------------------------------------------------------------------
    // Do Not Disturb
    // ---------------------------------------------------------------------

    /** Returns true when the app is granted Notification Policy access for DND toggling. */
    fun hasNotificationPolicyAccess(context: Context): Boolean {
        val nm = notificationManager(context) ?: return false
        return runCatching { nm.isNotificationPolicyAccessGranted }.getOrDefault(false)
    }

    /** Returns true when Android Do Not Disturb interruption filter is active. */
    fun isDoNotDisturbEnabled(context: Context): Boolean {
        val nm = notificationManager(context) ?: return false
        val filter = runCatching { nm.currentInterruptionFilter }
            .getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    /** Toggles Do Not Disturb directly when policy access is held, otherwise opens DND access settings. */
    fun toggleDoNotDisturb(context: Context): ToggleOutcome {
        if (!hasNotificationPolicyAccess(context)) {
            return openSettingsOrFail(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        val nm = notificationManager(context)
            ?: return openSettingsOrFail(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        val targetFilter = if (isDoNotDisturbEnabled(context)) {
            NotificationManager.INTERRUPTION_FILTER_ALL
        } else {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY
        }
        return runCatching {
            nm.setInterruptionFilter(targetFilter)
            ToggleOutcome.Changed
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Do Not Disturb toggle failed: ${error.message}")
            openSettingsOrFail(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    private fun notificationManager(context: Context): NotificationManager? {
        return context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    }

    // ---------------------------------------------------------------------
    // Display & System Toggles (Auto-Rotate, Adaptive Brightness, Timeout)
    // ---------------------------------------------------------------------

    /** Returns true when screen auto-rotation (`ACCELEROMETER_ROTATION == 1`) is enabled. */
    fun isAutoRotateEnabled(context: Context): Boolean {
        return readSystemInt(context, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
    }

    /** Toggles screen auto-rotation when `WRITE_SETTINGS` is held, else opens permission settings. */
    fun toggleAutoRotate(context: Context): ToggleOutcome {
        val next = if (isAutoRotateEnabled(context)) 0 else 1
        return writeSystemIntOrRequestPermission(context, Settings.System.ACCELEROMETER_ROTATION, next)
    }

    /** Returns true when Adaptive Brightness (`SCREEN_BRIGHTNESS_MODE_AUTOMATIC`) is active. */
    fun isAdaptiveBrightnessEnabled(context: Context): Boolean {
        return readSystemInt(
            context,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }

    /** Toggles Adaptive Brightness when `WRITE_SETTINGS` is held, else opens permission settings. */
    fun toggleAdaptiveBrightness(context: Context): ToggleOutcome {
        val next = if (isAdaptiveBrightnessEnabled(context)) {
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        } else {
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        }
        return writeSystemIntOrRequestPermission(context, Settings.System.SCREEN_BRIGHTNESS_MODE, next)
    }

    /** Returns current screen-off timeout in milliseconds (defaults to 30 seconds if unreadable). */
    fun getScreenTimeoutMs(context: Context): Int {
        return readSystemInt(context, Settings.System.SCREEN_OFF_TIMEOUT, DEFAULT_SCREEN_TIMEOUT_MS)
            .coerceAtLeast(1_000)
    }

    /** Formats a millisecond timeout as a compact label (`15s`, `30s`, `1m`, `2m`, `5m`). */
    fun formatScreenTimeoutLabel(timeoutMs: Int): String {
        val seconds = (timeoutMs.coerceAtLeast(1_000)) / 1_000
        return if (seconds >= 60 && seconds % 60 == 0) {
            "${seconds / 60}m"
        } else if (seconds >= 60) {
            "${seconds / 60}m${seconds % 60}s"
        } else {
            "${seconds}s"
        }
    }

    /** Cycles through [SCREEN_TIMEOUT_OPTIONS_MS] when `WRITE_SETTINGS` is held. */
    fun cycleScreenTimeout(context: Context): ToggleOutcome {
        val currentMs = getScreenTimeoutMs(context)
        val nextMs = SCREEN_TIMEOUT_OPTIONS_MS.firstOrNull { it > currentMs }
            ?: SCREEN_TIMEOUT_OPTIONS_MS.first()
        return writeSystemIntOrRequestPermission(context, Settings.System.SCREEN_OFF_TIMEOUT, nextMs)
    }

    private fun readSystemInt(context: Context, key: String, defaultValue: Int): Int {
        return runCatching {
            Settings.System.getInt(context.contentResolver, key, defaultValue)
        }.getOrDefault(defaultValue)
    }

    private fun writeSystemIntOrRequestPermission(context: Context, key: String, value: Int): ToggleOutcome {
        if (!canWriteSystemSettings(context)) {
            return openSettingsOrFail(context, createWriteSettingsPermissionIntent(context))
        }
        val written = runCatching {
            Settings.System.putInt(context.contentResolver, key, value)
        }.getOrElse { error ->
            Log.w(LOG_TAG, "System setting write failed for $key: ${error.message}")
            false
        }
        return if (written) ToggleOutcome.Changed else openSettingsOrFail(
            context,
            createWriteSettingsPermissionIntent(context)
        )
    }

    // ---------------------------------------------------------------------
    // Auto-Sync, Connectivity, Location, Power & Appearance
    // ---------------------------------------------------------------------

    /** Returns true when Android master account auto-sync is enabled. */
    fun isAutoSyncEnabled(): Boolean {
        return runCatching { ContentResolver.getMasterSyncAutomatically() }.getOrDefault(false)
    }

    /** Toggles master account auto-sync directly, falling back to Sync Settings if blocked. */
    fun toggleAutoSync(context: Context): ToggleOutcome {
        val target = !isAutoSyncEnabled()
        return runCatching {
            ContentResolver.setMasterSyncAutomatically(target)
            ToggleOutcome.Changed
        }.getOrElse { error ->
            Log.w(LOG_TAG, "Auto-sync toggle failed: ${error.message}")
            openSettingsOrFail(context, Intent(Settings.ACTION_SYNC_SETTINGS))
        }
    }

    /** Returns true when Global `mobile_data` flag is enabled. */
    fun isMobileDataEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
        }.getOrDefault(false)
    }

    /** Toggles global `mobile_data` via privileged shell, falling back to Internet connectivity panel. */
    fun toggleMobileData(context: Context): ToggleOutcome {
        val targetEnabled = !isMobileDataEnabled(context)
        if (tryPrivilegedShell(context, "svc data ${if (targetEnabled) "enable" else "disable"}")) {
            return ToggleOutcome.Changed
        }
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
        }
        return openSettingsOrFail(context, intent)
    }

    /** Returns true when Airplane Mode is enabled. */
    fun isAirplaneModeEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        }.getOrDefault(false)
    }

    /** Toggles Airplane Mode via privileged shell, falling back to system Airplane Mode settings. */
    fun toggleAirplaneMode(context: Context): ToggleOutcome {
        val targetEnabled = !isAirplaneModeEnabled(context)
        if (tryPrivilegedShell(context, "cmd connectivity airplane-mode ${if (targetEnabled) "enable" else "disable"}")) {
            return ToggleOutcome.Changed
        }
        return openSettingsOrFail(context, Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
    }

    /** Returns true when device location services are enabled. */
    fun isLocationEnabled(context: Context): Boolean {
        val locationManager = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return runCatching { locationManager.isLocationEnabled }.getOrDefault(false)
    }

    /** Toggles Location mode via privileged shell, falling back to system Location settings. */
    fun toggleLocation(context: Context): ToggleOutcome {
        val targetMode = if (isLocationEnabled(context)) 0 else 3
        if (tryPrivilegedShell(context, "settings put secure location_mode $targetMode")) {
            return ToggleOutcome.Changed
        }
        return openSettingsOrFail(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    /** Returns true when the device exposes NFC hardware. */
    fun isNfcAvailable(context: Context): Boolean {
        return runCatching { NfcAdapter.getDefaultAdapter(context.applicationContext) != null }
            .getOrDefault(false)
    }

    /** Returns true when the NFC adapter is currently enabled. */
    fun isNfcEnabled(context: Context): Boolean {
        return runCatching { NfcAdapter.getDefaultAdapter(context.applicationContext)?.isEnabled == true }
            .getOrDefault(false)
    }

    /** Toggles NFC via privileged shell, falling back to system NFC settings. */
    fun toggleNfc(context: Context): ToggleOutcome {
        val targetEnabled = !isNfcEnabled(context)
        if (tryPrivilegedShell(context, "cmd nfc ${if (targetEnabled) "enable" else "disable"}")) {
            return ToggleOutcome.Changed
        }
        return openSettingsOrFail(context, Intent(Settings.ACTION_NFC_SETTINGS))
    }

    /** Returns true when Android Battery Saver / Power Save mode is active. */
    fun isPowerSaverEnabled(context: Context): Boolean {
        val powerManager = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return runCatching { powerManager.isPowerSaveMode }.getOrDefault(false)
    }

    /** Toggles Battery Saver via privileged shell, falling back to system Battery Saver settings. */
    fun togglePowerSaver(context: Context): ToggleOutcome {
        val target = if (isPowerSaverEnabled(context)) 0 else 1
        if (tryPrivilegedShell(context, "settings put global low_power $target")) {
            return ToggleOutcome.Changed
        }
        return openSettingsOrFail(context, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
    }

    /** Best-effort check for active Wi-Fi hotspot without invoking blocked hidden APIs. */
    fun isHotspotEnabled(context: Context): Boolean {
        return false
    }

    /** Opens Hotspot & Tethering settings (falling back to Wireless Settings if unsupported). */
    fun toggleHotspot(context: Context): ToggleOutcome {
        val outcome = openSettingsOrFail(context, Intent(ACTION_TETHER_SETTINGS))
        return if (outcome != ToggleOutcome.Failed) {
            outcome
        } else {
            openSettingsOrFail(context, Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
    }

    /** Returns true when system night/dark UI mode is currently active. */
    fun isDarkModeEnabled(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    /** Toggles Dark Mode via privileged shell, falling back to Display Settings. */
    fun toggleDarkMode(context: Context): ToggleOutcome {
        val target = if (isDarkModeEnabled(context)) "no" else "yes"
        if (tryPrivilegedShell(context, "cmd uimode night $target")) {
            return ToggleOutcome.Changed
        }
        return openSettingsOrFail(context, Intent(Settings.ACTION_DISPLAY_SETTINGS))
    }

    private fun tryPrivilegedShell(context: Context, command: String): Boolean {
        return runCatching {
            val router = com.tyejaedon.coverscreenos.launch.CoverLaunchTransportRouter
                .getOrCreate(context.applicationContext)
            if (!router.status.value.isPrivilegedReady) return@runCatching false
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                    router.executePrivilegedShell(command)
                } == true
            }
        }.getOrDefault(false)
    }

    // ---------------------------------------------------------------------
    // Settings launch (overlay runs on a non-Activity context, mirrors
    // CoverAppLauncher's suppress-then-launch pattern so the overlay hides cleanly
    // while the system settings screen is on top and resumes once it is dismissed).
    // ---------------------------------------------------------------------

    private fun openSettingsOrFail(context: Context, intent: Intent): ToggleOutcome {
        return if (launchSettingsIntent(context, intent)) {
            ToggleOutcome.OpenedSystemSettings
        } else {
            ToggleOutcome.Failed
        }
    }

    /**
     * Suppresses the cover overlay via [ForegroundService.createHideOverlayIntent] and launches
     * a system settings [intent] in a new task from a non-Activity context.
     */
    fun launchSettingsIntent(context: Context, intent: Intent): Boolean {
        val targetDisplayId = CoverDisplayHelper(context).getCoverDisplayId()
            ?: runCatching { context.display.displayId }.getOrNull()
        return com.tyejaedon.coverscreenos.ui.controllers.CoverAppLauncher.launchIntentOnDisplay(
            context = context,
            intent = intent,
            displayId = targetDisplayId,
            suppressOverlayViaService = true
        )
    }
}
