package com.tyejaedon.coverscreenos.ui.permissions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tyejaedon.coverscreenos.adb.pairing.AdbPairingClient
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.datastore.PreferredLaunchTransport
import com.tyejaedon.coverscreenos.launch.CoverLaunchTransportRouter
import com.tyejaedon.coverscreenos.ui.theme.coverMinimumTouchTarget
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import kotlinx.coroutines.launch

/**
 * Setup and status card inside [PermissionsScreen] enabling Unlimited Cover App Launching
 * beyond One UI / MultiStar's 50-app cap via built-in Wireless ADB (TLS 1.3 + SPAKE2+)
 * or Shizuku Binder IPC.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnlimitedLaunchCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val router = remember(context) { CoverLaunchTransportRouter.getOrCreate(context) }
    val settingsStore = remember(context) { LauncherSettingsStore(context.applicationContext) }

    val status by router.status.collectAsState()
    val adbState by router.adbTransport.state.collectAsState()
    val settings by settingsStore.settings.collectAsState(initial = LauncherSettings())

    var pairingCodeInput by remember { mutableStateOf("") }
    var showInlinePinBox by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var freeformConflict by remember { mutableStateOf<Boolean?>(null) }
    var usbConfigSafe by remember { mutableStateOf<Boolean?>(null) }

    DisposableEffect(lifecycleOwner, router) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                router.refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            router.stopWirelessPairing()
        }
    }

    LaunchedEffect(status.isPrivilegedReady) {
        router.refreshStatus()
        if (status.isPrivilegedReady) {
            freeformConflict = router.isOneUiFreeformConflictDetected()
            usbConfigSafe = router.isUsbDefaultConfigSafe()
        } else {
            usbConfigSafe = null
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (status.isPrivilegedReady) Icons.Filled.CheckCircle else Icons.Filled.RocketLaunch,
                contentDescription = null,
                tint = if (status.isPrivilegedReady) OneUITheme.colors.accent else OneUITheme.colors.textSecondary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        status.shizukuRunning && status.shizukuAuthorized -> "Tier 1 Active: Shizuku Binder"
                        status.adbConnected -> "Tier 2 Active: Built-in Wireless ADB"
                        status.adbPaired -> "Tier 2 Paired (Connect via Wireless Debugging)"
                        else -> "Standard Native (MultiStar 50-App Limit Applies)"
                    },
                    style = OneUITheme.typography.titleLarge
                )
                Text(
                    text = if (status.isPrivilegedReady) {
                        "100% of installed, work-profile, and Dual-Messenger apps launch onto your cover screen."
                    } else {
                        "Pair built-in Wireless ADB once (no extra app) or authorize Shizuku to unlock every app."
                    },
                    style = OneUITheme.typography.bodyMedium,
                    color = OneUITheme.colors.textSecondary
                )
            }
        }

        if (adbState.vaultSnapshot.keystoreInvalidated) {
            Text(
                text = "Device security keys changed — tap Reset & Re-pair Wireless ADB.",
                style = OneUITheme.typography.bodyMedium,
                color = androidx.compose.material3.MaterialTheme.colorScheme.error
            )
        }

        if (freeformConflict == true) {
            Text(
                text = "One UI freeform mode on secondary displays is enabled and may open apps as pop-ups. Disable it in Developer Options -> Enable freeform windows on secondary display.",
                style = OneUITheme.typography.bodyMedium,
                color = OneUITheme.colors.textSecondary
            )
        }

        if (usbConfigSafe == false) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "USB Default Config is not set to 'No data transfer' — Android will restart adbd when locking unplugged, dropping Wireless ADB / Shizuku.",
                    style = OneUITheme.typography.bodyMedium,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.error
                )
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            )
                        }
                    }
                ) {
                    Text("Open Developer Options -> Default USB configuration", color = OneUITheme.colors.accent)
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = {
                    val opened = router.startWirelessPairing()
                    showInlinePinBox = true
                    feedbackMessage = if (opened) {
                        "Tap Wireless debugging -> Pair with code, then reply in the shade notification (or enter code below)."
                    } else {
                        "Open Developer Options -> Wireless debugging -> Pair device with pairing code."
                    }
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = OneUITheme.colors.accent),
                modifier = Modifier.coverMinimumTouchTarget()
            ) {
                Text(
                    text = if (status.adbPaired) "Re-pair Wireless ADB" else "Pair Wireless ADB",
                    color = Color.White
                )
            }

            if (status.shizukuInstalled) {
                OutlinedButton(
                    onClick = {
                        val requested = router.requestShizukuPermission()
                        feedbackMessage = if (requested) {
                            "Requested Shizuku authorization."
                        } else {
                            "Start the Shizuku service first, then tap Authorize Shizuku."
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier.coverMinimumTouchTarget()
                ) {
                    Text(if (status.shizukuAuthorized) "Shizuku Ready" else "Authorize Shizuku")
                }
            }

            if (status.adbPaired && !status.adbConnected) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val ok = router.adbTransport.ensureConnected()
                            feedbackMessage = if (ok) {
                                "Connected to local Wireless ADB daemon."
                            } else {
                                "Turn on Wireless Debugging in Developer Options and try again."
                            }
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier.coverMinimumTouchTarget()
                ) {
                    Text("Connect ADB")
                }
            }

            if (status.isPrivilegedReady) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val ok = router.grantPrivilegedCoverExtras()
                            feedbackMessage = if (ok) {
                                "Granted silent widget binding and enabled Cover T9 Keyboard."
                            } else {
                                "Could not apply privileged grants; ensure ADB/Shizuku is active."
                            }
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier.coverMinimumTouchTarget()
                ) {
                    Text("Enable Silent Widgets & IME")
                }

                if (android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val granted = com.tyejaedon.coverscreenos.samsung.SamsungMultiStarSyncManager
                                    .hasWriteSecureSettings(context) || router.grantWriteSecureSettings()
                                val synced = if (granted) {
                                    com.tyejaedon.coverscreenos.samsung.SamsungMultiStarSyncManager.syncNow(context)
                                } else {
                                    false
                                }
                                feedbackMessage = if (synced) {
                                    "MultiStar cover allowlist synced for reboot resilience."
                                } else {
                                    "Could not sync MultiStar allowlist; ensure ADB/Shizuku is active."
                                }
                            }
                        },
                        shape = CircleShape,
                        modifier = Modifier.coverMinimumTouchTarget()
                    ) {
                        Text("Sync MultiStar Allowlist")
                    }
                }
            }
        }

        if (showInlinePinBox || adbState.isPairingDiscoveryActive) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = pairingCodeInput,
                    onValueChange = { value ->
                        pairingCodeInput = value.filter { it.isDigit() }.take(6)
                    },
                    label = { Text("6-digit code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    enabled = pairingCodeInput.length == 6,
                    onClick = {
                        scope.launch {
                            val result = router.submitWirelessPairingCode(pairingCodeInput)
                            feedbackMessage = when (result) {
                                is AdbPairingClient.PairingResult.Paired -> {
                                    showInlinePinBox = false
                                    pairingCodeInput = ""
                                    "Paired cleanly with ${result.deviceLabel}."
                                }
                                is AdbPairingClient.PairingResult.Failed -> result.reason
                            }
                        }
                    },
                    shape = CircleShape
                ) {
                    Text("Pair")
                }
            }
        }

        // Engine priority selector
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                PreferredLaunchTransport.AUTO to "Auto",
                PreferredLaunchTransport.SHIZUKU_FIRST to "Shizuku First",
                PreferredLaunchTransport.ADB_FIRST to "ADB First",
                PreferredLaunchTransport.NATIVE_ONLY to "Native Only"
            ).forEach { (option, label) ->
                FilterChip(
                    selected = settings.preferredLaunchTransport == option,
                    onClick = {
                        scope.launch { settingsStore.setPreferredLaunchTransport(option) }
                    },
                    label = { Text(label) }
                )
            }
        }

        val detailStatus = feedbackMessage ?: adbState.lastError
        if (!detailStatus.isNullOrBlank()) {
            Text(
                text = detailStatus,
                style = OneUITheme.typography.bodyMedium,
                color = OneUITheme.colors.textSecondary
            )
        }

        if (status.adbPaired || adbState.vaultSnapshot.hasIdentity || adbState.vaultSnapshot.keystoreInvalidated) {
            val peerCount = adbState.vaultSnapshot.trustedPeers.size
            val peerLabel = if (peerCount == 1) "1 peer pinned" else "$peerCount peers pinned"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Security,
                        contentDescription = null,
                        tint = OneUITheme.colors.textSecondary
                    )
                    Text(
                        text = "Hardware Keystore vault ($peerLabel)",
                        style = OneUITheme.typography.bodyMedium,
                        color = OneUITheme.colors.textSecondary
                    )
                }
                TextButton(
                    onClick = {
                        scope.launch {
                            router.adbTransport.resetPairingAndKeys()
                            feedbackMessage = "ADB keys and trusted peer fingerprints cleared."
                        }
                    }
                ) {
                    Text("Reset Keys")
                }
            }
        }
    }
}
