package com.tyejaedon.coverscreenos.ui.dashboard

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.launch.CoverLaunchTransportRouter
import com.tyejaedon.coverscreenos.samsung.SamsungCoverHalBridge
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme

/**
 * Expandable summary card on [DashboardScreen] displaying overall [DashboardStatus], required
 * permission progress, and the primary action hint.
 *
 * Tapping toggles inline [DashboardStatusDetails] and updates TalkBack `stateDescription`.
 */
@Composable
fun DashboardHeroCard(state: DashboardState, modifier: Modifier = Modifier) {
    // Toggles whether the detailed diagnostic breakdown (missing items, uptime, last event) is expanded.
    var expanded by remember { mutableStateOf(false) }
    // True on short viewports (<= 480dp) so card padding and line spacing tighten to fit better.
    val isCompactHeight = LocalConfiguration.current.screenHeightDp <= 480
    val colors = OneUITheme.colors
    Card(
        onClick = { expanded = !expanded },
        shape = OneUITheme.shapes.cardLarge,
        colors = CardDefaults.cardColors(
            containerColor = colors.cardSurface,
            contentColor = colors.textPrimary
        ),
        border = BorderStroke(1.dp, colors.hairlineBorder),
        modifier = modifier.fillMaxWidth().semantics {
            stateDescription = "${state.title}, ${if (expanded) "expanded" else "collapsed"}"
        }
    ) {
        Column(
            Modifier.padding(if (isCompactHeight) 14.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 8.dp else 12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    imageVector = when (state.status) {
                        DashboardStatus.ACTIVE -> Icons.Filled.CheckCircle
                        DashboardStatus.SETUP_NEEDED -> Icons.Filled.PendingActions
                        DashboardStatus.STOPPED -> Icons.Filled.Error
                    },
                    contentDescription = null,
                    tint = when (state.status) {
                        DashboardStatus.ACTIVE -> MaterialTheme.colorScheme.secondary
                        DashboardStatus.SETUP_NEEDED -> MaterialTheme.colorScheme.tertiary
                        DashboardStatus.STOPPED -> MaterialTheme.colorScheme.error
                    }
                )
                Column(Modifier.weight(1f)) {
                    Text(state.title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${state.permissions.grantedCount} of ${state.permissions.totalCount} required permissions ready",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Text(
                when {
                    state.permissions.missing.isNotEmpty() -> "Complete setup to run the cover launcher."
                    !state.runtime.serviceActive -> "Start the service to run the cover launcher."
                    !state.runtime.launcherHostActive -> "Waiting for the launcher accessibility host."
                    !state.runtime.overlayActive -> "Runtime ready; overlay is not currently visible."
                    else -> "Launcher runtime and accessibility host are connected."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            if (expanded) DashboardStatusDetails(state)
            Text(
                if (expanded) "Hide details" else "Show details",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * Renders detailed runtime diagnostics (missing permissions, service/accessibility-host/overlay
 * state, uptime computed from [SystemClock.elapsedRealtime], and the latest overlay event).
 *
 * Reused by both [DashboardHeroCard] and [TopBarStatusChip][com.tyejaedon.coverscreenos.ui.appshell.TopBarStatusChip].
 */
@Composable
fun DashboardStatusDetails(state: DashboardState) {
    val context = LocalContext.current
    val transportRouter = remember(context) { CoverLaunchTransportRouter.getOrCreate(context) }
    val transportStatus by transportRouter.status.collectAsState()
    val samsungProfile = remember(context) { SamsungCoverHalBridge.inspect(context) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (samsungProfile.isSamsungDevice) {
            val oneUiTag = samsungProfile.oneUiVersionLabel ?: "Samsung One UI"
            val policyTag = samsungProfile.subDisplayPolicy?.let { " · SubDisplay: $it" }.orEmpty()
            Text(
                "Hardware HAL: $oneUiTag$policyTag",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        Text(
            "Launch engine: ${transportStatus.activeTier.displayName}" +
                if (transportStatus.isPrivilegedReady) " (Unlimited)" else " (MultiStar 50-app limit may apply)",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Missing: ${state.permissions.missing.joinToString().ifEmpty { "None" }}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Service: ${if (state.runtime.serviceActive) "Running" else "Stopped"}; " +
                "Launcher host: ${if (state.runtime.launcherHostActive) "Connected" else "Disconnected"}; " +
                "Overlay: ${if (state.runtime.overlayActive) "Visible" else "Not visible"}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Uptime: ${state.runtime.startedElapsedRealtimeMs?.let {
                "${((SystemClock.elapsedRealtime() - it).coerceAtLeast(0L) / 1000L)} seconds at last update"
            } ?: "Not running"}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Last event: ${state.runtime.events.firstOrNull()?.description ?: "No runtime events yet"}",
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
