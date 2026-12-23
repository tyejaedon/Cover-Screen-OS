package com.tyejaedon.coverscreenos.ui.dashboard

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.datastore.CoverClockFormat
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.BuildConfig
import com.tyejaedon.coverscreenos.ui.appshell.TopBarStatusChip
import com.tyejaedon.coverscreenos.ui.permissions.FeatureDegradedNotice
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUICardGroup
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUINowPill
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUIScaffold

/**
 * Primary dashboard view hosted inside a [OneUIScaffold] with a live status pill ([OneUINowPill])
 * and top-bar [TopBarStatusChip].
 *
 * Presents [DashboardHeroCard], a dismissible [FeatureDegradedNotice] when required grants are
 * missing, [QuickActionsRow] controls, debug-only [RecentActivityCard], [TipsCarousel], and a
 * local [AlertDialog] cover-surface preview.
 *
 * @param onToggleService Starts or stops the foreground service and returns `false` if starting is
 *   blocked (for example due to missing required permissions).
 */
@Composable
fun DashboardScreen(
    state: DashboardState,
    onPermissions: () -> Unit,
    onToggleService: () -> Boolean,
    modifier: Modifier = Modifier,
    topBarActions: @Composable () -> Unit = {}
) {
    // Controls whether the local "Cover Surface Preview" mock dialog is displayed.
    var previewVisible by remember { mutableStateOf(false) }
    // True when tapping Start failed (e.g., missing required permissions), showing an error hint below Quick Controls.
    var startBlocked by remember { mutableStateOf(false) }
    // Remembers if the user dismissed the "Limited features" warning banner across rotation/folding.
    var noticeDismissed by rememberSaveable { mutableStateOf(false) }

    OneUIScaffold(
        title = "Cover Screen OS",
        subtitle = if (state.runtime.serviceActive) "Running • Clamshell Outer Display" else "Dormant • Tap to Start",
        actions = {
            topBarActions()
            TopBarStatusChip(state)
        },
        nowPill = {
            OneUINowPill(
                text = if (state.runtime.serviceActive) "Cover Active" else "Cover Dormant",
                icon = Icons.Filled.FiberManualRecord,
                iconTint = if (state.runtime.serviceActive) Color(0xFF6EE7C0) else Color(0xFFFFB870),
                onClick = { startBlocked = !onToggleService() }
            )
        },
        modifier = modifier
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            verticalArrangement = Arrangement.spacedBy(OneUITheme.dimensions.cardSpacing)
        ) {
            item {
                OneUICardGroup(header = "Status Overview") {
                    DashboardHeroCard(state)
                }
            }

            if (state.permissions.missing.isNotEmpty() && !noticeDismissed) {
                item {
                    // Names of still-missing required grants and matching singular/plural verb for the banner text.
                    val missingList = state.permissions.missing
                    val verb = if (missingList.size == 1) "is" else "are"
                    FeatureDegradedNotice(
                        message = "Cover launcher unavailable until ${missingList.joinToString()} $verb enabled. " +
                            "You can still use the other tabs.",
                        onPermissions = onPermissions,
                        onDismiss = { noticeDismissed = true }
                    )
                }
            }

            item {
                OneUICardGroup(header = "Quick Controls") {
                    QuickActionsRow(
                        running = state.runtime.serviceActive,
                        onToggleService = { startBlocked = !onToggleService() },
                        onPermissions = onPermissions,
                        onPreview = { previewVisible = true }
                    )
                }
            }

            // Surfaced when ForegroundServiceHelper refuses to start due to incomplete prerequisites.
            if (startBlocked) {
                item {
                    Text(
                        "Start blocked: grant required permissions first.",
                        color = MaterialTheme.colorScheme.error,
                        style = OneUITheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }

            // Restrict the raw overlay event stream card to debug builds.
            if (BuildConfig.DEBUG) {
                item {
                    OneUICardGroup(header = "Recent Activity") {
                        RecentActivityCard(state.runtime.events)
                    }
                }
            }

            item {
                OneUICardGroup(header = "Tips & Guidance") {
                    TipsCarousel()
                }
            }
        }
    }

    // Live scaled cover-aspect preview reflecting the user's current customization settings.
    if (previewVisible) {
        val context = LocalContext.current
        val settingsStore = remember(context) { LauncherSettingsStore(context.applicationContext) }
        val settings by settingsStore.settings.collectAsState(initial = LauncherSettings())
        val accentPreview = Color(settings.accentColor.argb.toInt())

        AlertDialog(
            onDismissRequest = { previewVisible = false },
            shape = OneUITheme.shapes.card,
            containerColor = OneUITheme.colors.cardSurface,
            title = {
                Text(
                    "Cover Surface Preview",
                    style = OneUITheme.typography.titleLarge,
                    color = OneUITheme.colors.textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.06f)
                            .clip(RoundedCornerShape(settings.panelCornerRadiusDp.dp))
                            .background(Color(0xFF0E1117).copy(alpha = (0.75f + settings.wallpaperDimAmount * 0.25f).coerceIn(0.6f, 1f)))
                            .padding(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = if (settings.clockFormat == CoverClockFormat.H24) "14:30" else "2:30 PM",
                                    style = OneUITheme.typography.titleLarge,
                                    color = Color.White
                                )
                                Text(
                                    text = "${settings.clockStyle.name.lowercase().replace('_', ' ')} • ${settings.appGridDensity.columns}×${settings.appGridDensity.rows}",
                                    style = OneUITheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.7f)
                                )
                            }
                            if (settings.isDockVisible) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            Color.White.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(settings.panelCornerRadiusDp.dp)
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    repeat(4) { idx ->
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .background(
                                                    if (idx == 3 && settings.dockSlotFourAllApps) accentPreview else Color.White.copy(alpha = 0.35f),
                                                    shape = CircleShape
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        "Accent: ${settings.accentColor.name} • Labels: ${if (settings.showAppLabels) "On" else "Off"} • Glass: ${if (settings.notificationGlassmorphismEnabled) "On" else "Off"}",
                        style = OneUITheme.typography.labelMedium,
                        color = OneUITheme.colors.textSecondary
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { previewVisible = false }) {
                    Text("Close", color = OneUITheme.colors.accent)
                }
            }
        )
    }
}

/**
 * Light and OLED Dark Mode Compose previews for [DashboardScreen] in an active, fully granted state.
 */
@Preview(name = "Light Mode", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Preview(name = "OLED Dark Mode", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun DashboardScreenPreview() {
    OneUITheme {
        DashboardScreen(
            state = DashboardState(
                permissions = DashboardPermissions(
                    notifications = true,
                    launcherAccessibility = true,
                    notificationListener = true,
                    batteryExemption = true,
                    inputAccessibility = true
                ),
                runtime = com.tyejaedon.coverscreenos.overlay.RuntimeSnapshot(
                    serviceActive = true,
                    launcherHostActive = true,
                    overlayActive = true,
                    events = emptyList()
                )
            ),
            onPermissions = {},
            onToggleService = { true }
        )
    }
}
