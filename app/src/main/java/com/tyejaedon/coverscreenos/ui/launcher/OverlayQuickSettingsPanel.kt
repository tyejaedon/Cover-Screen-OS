package com.tyejaedon.coverscreenos.ui.launcher

import android.content.Context
import android.hardware.camera2.CameraManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DoNotDisturbOff
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.ScreenLockRotation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tyejaedon.coverscreenos.helpers.QuickSettingsController
import com.tyejaedon.coverscreenos.ui.CoverSearchUiTestTags
import com.tyejaedon.coverscreenos.ui.theme.CoverOSTextStyles
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverPanelCornerRadius
import com.tyejaedon.coverscreenos.ui.theme.coverMinimumTouchTarget
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUIType
import com.tyejaedon.coverscreenos.ui.theme.oneui.CoverOneUITokens
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiChip
import com.tyejaedon.coverscreenos.ui.theme.oneui.oneUiPanel
import dev.chrisbanes.haze.HazeState

/**
 * One-UI-style "pull down" Quick Settings sheet: WiFi / Bluetooth / Flashlight toggles that
 * reflect live system state, plus a brightness slider. Anchored to the top of the lock page
 * and revealed by a vertical swipe-down (see `openQuickSettingsFromLockscreen` in
 * `CoverAppGridOverlay`).
 */
@Composable
internal fun QuickSettingsPanelTile(
    onDismiss: () -> Unit,
    swipeUpThresholdPx: Float,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    onOpenCustomize: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val panelScope = rememberCoroutineScope()

    // Snapshot initial hardware/system states synchronously so the first frame reflects current values.
    var wifiEnabled by remember { mutableStateOf(QuickSettingsController.isWifiEnabled(context)) }
    var bluetoothEnabled by remember { mutableStateOf(QuickSettingsController.isBluetoothEnabled(context)) }
    var flashlightEnabled by remember { mutableStateOf(false) }
    var soundMode by remember { mutableStateOf(QuickSettingsController.getSoundMode(context)) }
    var dndEnabled by remember { mutableStateOf(QuickSettingsController.isDoNotDisturbEnabled(context)) }
    var autoRotateEnabled by remember { mutableStateOf(QuickSettingsController.isAutoRotateEnabled(context)) }
    var mobileDataEnabled by remember { mutableStateOf(QuickSettingsController.isMobileDataEnabled(context)) }
    var airplaneModeEnabled by remember { mutableStateOf(QuickSettingsController.isAirplaneModeEnabled(context)) }
    var locationEnabled by remember { mutableStateOf(QuickSettingsController.isLocationEnabled(context)) }
    var powerSaverEnabled by remember { mutableStateOf(QuickSettingsController.isPowerSaverEnabled(context)) }
    var hotspotEnabled by remember { mutableStateOf(QuickSettingsController.isHotspotEnabled(context)) }
    var adaptiveBrightnessEnabled by remember { mutableStateOf(QuickSettingsController.isAdaptiveBrightnessEnabled(context)) }
    var darkModeEnabled by remember { mutableStateOf(QuickSettingsController.isDarkModeEnabled(context)) }
    var screenTimeoutMs by remember { mutableIntStateOf(QuickSettingsController.getScreenTimeoutMs(context)) }
    var autoSyncEnabled by remember { mutableStateOf(QuickSettingsController.isAutoSyncEnabled()) }
    val nfcAvailable = remember { QuickSettingsController.isNfcAvailable(context) }
    var nfcEnabled by remember { mutableStateOf(QuickSettingsController.isNfcEnabled(context)) }
    var keepAwakeEnabled by remember {
        mutableStateOf(com.tyejaedon.coverscreenos.overlay.CoverAccessibilityService.isKeepScreenOnActiveService())
    }
    var canWriteSettings by remember { mutableStateOf(QuickSettingsController.canWriteSystemSettings(context)) }
    var brightnessPercent by remember { mutableFloatStateOf(QuickSettingsController.getBrightnessPercent(context)) }
    var mediaVolumePercent by remember { mutableFloatStateOf(QuickSettingsController.getMediaVolumePercent(context)) }
    val torchCameraId = remember { QuickSettingsController.resolveTorchCameraId(context) }

    // The overlay stays alive (just hidden) while a system Settings fallback screen is on
    // top, so re-read live state off the main thread whenever this composition resumes.
    fun refreshSystemState() {
        panelScope.launch {
            val snapshot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                object {
                    val wifi = QuickSettingsController.isWifiEnabled(context)
                    val bluetooth = QuickSettingsController.isBluetoothEnabled(context)
                    val sound = QuickSettingsController.getSoundMode(context)
                    val dnd = QuickSettingsController.isDoNotDisturbEnabled(context)
                    val autoRotate = QuickSettingsController.isAutoRotateEnabled(context)
                    val mobileData = QuickSettingsController.isMobileDataEnabled(context)
                    val airplane = QuickSettingsController.isAirplaneModeEnabled(context)
                    val location = QuickSettingsController.isLocationEnabled(context)
                    val powerSaver = QuickSettingsController.isPowerSaverEnabled(context)
                    val hotspot = QuickSettingsController.isHotspotEnabled(context)
                    val adaptiveBrightness = QuickSettingsController.isAdaptiveBrightnessEnabled(context)
                    val darkMode = QuickSettingsController.isDarkModeEnabled(context)
                    val screenTimeout = QuickSettingsController.getScreenTimeoutMs(context)
                    val autoSync = QuickSettingsController.isAutoSyncEnabled()
                    val nfc = QuickSettingsController.isNfcEnabled(context)
                    val keepAwake = com.tyejaedon.coverscreenos.overlay.CoverAccessibilityService.isKeepScreenOnActiveService()
                    val writeSettings = QuickSettingsController.canWriteSystemSettings(context)
                    val brightness = QuickSettingsController.getBrightnessPercent(context)
                    val mediaVolume = QuickSettingsController.getMediaVolumePercent(context)
                }
            }
            wifiEnabled = snapshot.wifi
            bluetoothEnabled = snapshot.bluetooth
            soundMode = snapshot.sound
            dndEnabled = snapshot.dnd
            autoRotateEnabled = snapshot.autoRotate
            mobileDataEnabled = snapshot.mobileData
            airplaneModeEnabled = snapshot.airplane
            locationEnabled = snapshot.location
            powerSaverEnabled = snapshot.powerSaver
            hotspotEnabled = snapshot.hotspot
            adaptiveBrightnessEnabled = snapshot.adaptiveBrightness
            darkModeEnabled = snapshot.darkMode
            screenTimeoutMs = snapshot.screenTimeout
            autoSyncEnabled = snapshot.autoSync
            nfcEnabled = snapshot.nfc
            keepAwakeEnabled = snapshot.keepAwake
            canWriteSettings = snapshot.writeSettings
            brightnessPercent = snapshot.brightness
            mediaVolumePercent = snapshot.mediaVolume
        }
    }

    // Observe Compose lifecycle ON_RESUME to resync toggles after user returns from Android Settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshSystemState()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep the flashlight tile honest if the torch is toggled elsewhere (e.g. camera app).
    DisposableEffect(torchCameraId) {
        val cameraManager = QuickSettingsController.cameraManager(context)
        if (cameraManager == null || torchCameraId == null) {
            onDispose {}
        } else {
            val callback = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchCameraId) flashlightEnabled = enabled
                }
            }
            // Passing null Handler delivers callbacks on the current looper/main thread.
            cameraManager.registerTorchCallback(callback, null)
            onDispose { cameraManager.unregisterTorchCallback(callback) }
        }
    }

    val cardShape = RoundedCornerShape(LocalCoverPanelCornerRadius.current)

    Box(modifier = modifier.fillMaxSize().testTag(CoverSearchUiTestTags.QUICK_SETTINGS_PANEL)) {
        // Scrim: tapping anywhere outside the sheet dismisses it, mirroring the system
        // quick-settings/notification shade pattern.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(12.dp)
                // Apply One UI frosted-glass backdrop blur sourced from the parent HazeState.
                .oneUiPanel(shape = cardShape, hazeState = hazeState, blurRadius = 26.dp)
                // Swallow taps on the sheet itself so they don't fall through to the scrim
                // without merging all child accessibility/scroll semantics into one clickable node.
                .pointerInput(Unit) {
                    detectTapGestures { }
                }
                // Allow a quick swipe-up gesture on the panel to close the sheet.
                .pointerInput(swipeUpThresholdPx) {
                    var cumulativeDrag = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, dragAmount -> cumulativeDrag += dragAmount },
                        onDragEnd = {
                            if (cumulativeDrag <= -swipeUpThresholdPx) onDismiss()
                            cumulativeDrag = 0f
                        },
                        onDragCancel = { cumulativeDrag = 0f }
                    )
                }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quick Settings",
                    style = CoverOSTextStyles.SectionLabelText,
                    color = Color.White
                )
                Spacer(modifier = Modifier.weight(1f))
                if (onOpenCustomize != null) {
                    IconButton(onClick = onOpenCustomize, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Palette,
                            contentDescription = "Customize",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close quick settings",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            val tiles = listOf(
                QuickSettingsTileSpec(
                    label = "WiFi",
                    icon = if (wifiEnabled) Icons.Filled.Wifi else Icons.Filled.WifiOff,
                    isEnabled = wifiEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleWifi(context)
                        wifiEnabled = QuickSettingsController.isWifiEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Bluetooth",
                    icon = if (bluetoothEnabled) Icons.Filled.Bluetooth else Icons.Filled.BluetoothDisabled,
                    isEnabled = bluetoothEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleBluetooth(context)
                        bluetoothEnabled = QuickSettingsController.isBluetoothEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Flashlight",
                    icon = if (flashlightEnabled) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                    isEnabled = flashlightEnabled,
                    isAvailable = torchCameraId != null,
                    onClick = {
                        val cameraId = torchCameraId ?: return@QuickSettingsTileSpec
                        val targetEnabled = !flashlightEnabled
                        if (QuickSettingsController.setTorchEnabled(context, cameraId, targetEnabled)) {
                            flashlightEnabled = targetEnabled
                        }
                    }
                ),
                QuickSettingsTileSpec(
                    label = when (soundMode) {
                        QuickSettingsController.SoundMode.NORMAL -> "Sound"
                        QuickSettingsController.SoundMode.VIBRATE -> "Vibrate"
                        QuickSettingsController.SoundMode.SILENT -> "Mute"
                    },
                    icon = when (soundMode) {
                        QuickSettingsController.SoundMode.NORMAL -> Icons.Filled.VolumeUp
                        QuickSettingsController.SoundMode.VIBRATE -> Icons.Filled.Vibration
                        QuickSettingsController.SoundMode.SILENT -> Icons.Filled.VolumeOff
                    },
                    isEnabled = soundMode != QuickSettingsController.SoundMode.SILENT,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.cycleSoundMode(context)
                        soundMode = QuickSettingsController.getSoundMode(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "DND",
                    icon = if (dndEnabled) Icons.Filled.DoNotDisturbOn else Icons.Filled.DoNotDisturbOff,
                    isEnabled = dndEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleDoNotDisturb(context)
                        dndEnabled = QuickSettingsController.isDoNotDisturbEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Rotate",
                    icon = if (autoRotateEnabled) Icons.Filled.ScreenRotation else Icons.Filled.ScreenLockRotation,
                    isEnabled = autoRotateEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleAutoRotate(context)
                        autoRotateEnabled = QuickSettingsController.isAutoRotateEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Data",
                    icon = Icons.Filled.SignalCellularAlt,
                    isEnabled = mobileDataEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleMobileData(context)
                        mobileDataEnabled = QuickSettingsController.isMobileDataEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Airplane",
                    icon = Icons.Filled.AirplanemodeActive,
                    isEnabled = airplaneModeEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleAirplaneMode(context)
                        airplaneModeEnabled = QuickSettingsController.isAirplaneModeEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Location",
                    icon = if (locationEnabled) Icons.Filled.LocationOn else Icons.Filled.LocationOff,
                    isEnabled = locationEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleLocation(context)
                        locationEnabled = QuickSettingsController.isLocationEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Power Save",
                    icon = Icons.Filled.BatterySaver,
                    isEnabled = powerSaverEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.togglePowerSaver(context)
                        powerSaverEnabled = QuickSettingsController.isPowerSaverEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Hotspot",
                    icon = Icons.Filled.WifiTethering,
                    isEnabled = hotspotEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleHotspot(context)
                        hotspotEnabled = QuickSettingsController.isHotspotEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Adaptive",
                    icon = Icons.Filled.BrightnessAuto,
                    isEnabled = adaptiveBrightnessEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleAdaptiveBrightness(context)
                        adaptiveBrightnessEnabled = QuickSettingsController.isAdaptiveBrightnessEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Dark Mode",
                    icon = Icons.Filled.DarkMode,
                    isEnabled = darkModeEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleDarkMode(context)
                        darkModeEnabled = QuickSettingsController.isDarkModeEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Timeout ${QuickSettingsController.formatScreenTimeoutLabel(screenTimeoutMs)}",
                    icon = Icons.Filled.Timer,
                    isEnabled = true,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.cycleScreenTimeout(context)
                        screenTimeoutMs = QuickSettingsController.getScreenTimeoutMs(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Sync",
                    icon = if (autoSyncEnabled) Icons.Filled.Sync else Icons.Filled.SyncDisabled,
                    isEnabled = autoSyncEnabled,
                    isAvailable = true,
                    onClick = {
                        QuickSettingsController.toggleAutoSync(context)
                        autoSyncEnabled = QuickSettingsController.isAutoSyncEnabled()
                    }
                ),
                QuickSettingsTileSpec(
                    label = "NFC",
                    icon = Icons.Filled.Nfc,
                    isEnabled = nfcEnabled,
                    isAvailable = nfcAvailable,
                    onClick = {
                        QuickSettingsController.toggleNfc(context)
                        nfcEnabled = QuickSettingsController.isNfcEnabled(context)
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Screenshot",
                    icon = Icons.Filled.CameraAlt,
                    isEnabled = false,
                    isAvailable = true,
                    onClick = {
                        onDismiss()
                        panelScope.launch {
                            kotlinx.coroutines.delay(240L)
                            com.tyejaedon.coverscreenos.overlay.CoverAccessibilityService
                                .captureCoverScreenshotOnActiveService()
                        }
                    }
                ),
                QuickSettingsTileSpec(
                    label = "Keep Awake",
                    icon = Icons.Filled.Visibility,
                    isEnabled = keepAwakeEnabled,
                    isAvailable = true,
                    onClick = {
                        val next = !keepAwakeEnabled
                        if (com.tyejaedon.coverscreenos.overlay.CoverAccessibilityService
                                .setKeepScreenOnActiveService(next)
                        ) {
                            keepAwakeEnabled = next
                        }
                    }
                )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                tiles.chunked(4).forEach { rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowTiles.forEach { tile ->
                            QuickSettingsToggleTile(
                                label = tile.label,
                                icon = tile.icon,
                                isEnabled = tile.isEnabled,
                                isAvailable = tile.isAvailable,
                                modifier = Modifier.weight(1f),
                                onClick = tile.onClick
                            )
                        }
                    }
                }

                QuickSettingsBrightnessControl(
                    brightnessPercent = brightnessPercent,
                    canWriteSettings = canWriteSettings,
                    onBrightnessChanged = { updatedPercent ->
                        brightnessPercent = updatedPercent
                        adaptiveBrightnessEnabled = false
                        QuickSettingsController.setBrightnessPercent(context, updatedPercent)
                    },
                    onRequestWritePermission = {
                        QuickSettingsController.launchSettingsIntent(
                            context,
                            QuickSettingsController.createWriteSettingsPermissionIntent(context)
                        )
                    }
                )

                QuickSettingsVolumeControl(
                    volumePercent = mediaVolumePercent,
                    onVolumeChanged = { updatedPercent ->
                        mediaVolumePercent = updatedPercent
                        QuickSettingsController.setMediaVolumePercent(context, updatedPercent)
                    }
                )
            }
        }
    }
}

/**
 * Individual One-UI-styled square toggle chip in the Quick Settings grid, adjusting background,
 * border, and icon/text alpha across unavailable, off, and active states.
 */
@Composable
private fun QuickSettingsToggleTile(
    label: String,
    icon: ImageVector,
    isEnabled: Boolean,
    isAvailable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(CoverOneUITokens.radiusChip)
    // Visual prominence tokens: bright fill/border when active, dimmed when off or hardware-unavailable.
    val fillAlpha = if (!isAvailable) 0.04f else if (isEnabled) 0.30f else 0.08f
    val borderAlpha = if (!isAvailable) 0.08f else if (isEnabled) 0.4f else 0.14f
    val contentTint = when {
        !isAvailable -> Color.White.copy(alpha = 0.3f)
        isEnabled -> Color.White
        else -> Color.White.copy(alpha = 0.75f)
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(Color.White.copy(alpha = fillAlpha))
            .border(1.dp, Color.White.copy(alpha = borderAlpha), shape)
            .then(
                if (isAvailable) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .coverMinimumTouchTarget()
            .padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentTint,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Screen brightness row inside [QuickSettingsPanelTile].
 *
 * Displays a live Material 3 [Slider] when `Settings.System.canWrite` ([canWriteSettings]) is
 * granted; otherwise renders a prompt chip that launches Android's `ACTION_MANAGE_WRITE_SETTINGS`
 * permission screen via [onRequestWritePermission].
 */
@Composable
private fun QuickSettingsBrightnessControl(
    brightnessPercent: Float,
    canWriteSettings: Boolean,
    onBrightnessChanged: (Float) -> Unit,
    onRequestWritePermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.BrightnessHigh,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Brightness",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.85f)
            )
        }

        if (canWriteSettings) {
            Slider(
                value = brightnessPercent,
                onValueChange = onBrightnessChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .coverMinimumTouchTarget(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                )
            )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .oneUiChip()
                        .clickable(onClick = onRequestWritePermission)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Tap to allow brightness control",
                        style = CoverOneUIType.chipLabel,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }

private data class QuickSettingsTileSpec(
    val label: String,
    val icon: ImageVector,
    val isEnabled: Boolean,
    val isAvailable: Boolean,
    val onClick: () -> Unit
)

/**
 * Media volume slider row inside [QuickSettingsPanelTile].
 */
@Composable
private fun QuickSettingsVolumeControl(
    volumePercent: Float,
    onVolumeChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.VolumeUp,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Media Volume",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.85f)
            )
        }
        Slider(
            value = volumePercent,
            onValueChange = onVolumeChanged,
            modifier = Modifier
                .fillMaxWidth()
                .coverMinimumTouchTarget(),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
            )
        )
    }
}
