package com.tyejaedon.coverscreenos.ui.customize.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.RoundedCorner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.datastore.AccentColor
import com.tyejaedon.coverscreenos.datastore.CoverClockFormat
import com.tyejaedon.coverscreenos.datastore.CoverClockStyle
import com.tyejaedon.coverscreenos.datastore.CoverGridDensity
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.datastore.LauncherSettingsStore
import com.tyejaedon.coverscreenos.datastore.MAX_PANEL_CORNER_RADIUS_DP
import com.tyejaedon.coverscreenos.datastore.MIN_PANEL_CORNER_RADIUS_DP
import com.tyejaedon.coverscreenos.datastore.ThemePreference
import com.tyejaedon.coverscreenos.ui.theme.coverAccentScheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUiSquircleShape
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUICardGroup
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUIInternalDivider
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUIPillSlider
import kotlin.math.roundToInt

/**
 * Samsung One UI 8 Appearance & Cover Layout customization screen backed by [LauncherSettingsStore].
 *
 * Weaves One UI card containment ([OneUICardGroup]), indented hairlines ([OneUIInternalDivider]),
 * superellipse squircle swatches ([OneUiSquircleShape]), and deferred-commit [OneUIPillSlider]
 * controls across color palette, cover clock styles, app grid density, and lockscreen privacy.
 */
@Composable
internal fun AppearanceScreen(
    store: LauncherSettingsStore,
    settings: LauncherSettings,
    onAction: (String?, suspend () -> Unit) -> Unit
) {
    val colors = OneUITheme.colors
    val dark = when (settings.themePreference) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }
    var previewRadius by remember(settings.panelCornerRadiusDp) {
        mutableFloatStateOf(settings.panelCornerRadiusDp)
    }

    AppearanceCustomizationCard(
        themePreference = settings.themePreference,
        onThemePreferenceSelected = { choice -> onAction(null) { store.setThemePreference(choice) } },
        useSegmentedButtons = true
    )

    // 1. Samsung Color Palette & Squircle Accent Swatches
    OneUICardGroup(header = "Color Palette") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OneUISettingSwitchRow(
                title = "Samsung Color Palette",
                subtitle = "Match system wallpaper dynamic accent colors across app and cover screen",
                checked = settings.dynamicColorEnabled,
                onCheckedChange = { enabled ->
                    onAction(null) { store.setDynamicColorEnabled(enabled) }
                }
            )

            OneUIInternalDivider(indent = 0.dp)

            Text(
                text = "Accent color",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AccentColor.entries.forEach { accent ->
                    val selected = !settings.dynamicColorEnabled && settings.accentColor == accent
                    val swatchColor = coverAccentScheme(accent, dark).primary
                    val squircle = OneUiSquircleShape(cornerRadius = 15.dp)
                    val label = when (accent) {
                        AccentColor.DEFAULT -> "default"
                        AccentColor.ONE_UI_BLUE -> "one ui blue"
                        AccentColor.MINT -> "mint"
                        AccentColor.AMBER -> "amber"
                        AccentColor.ROSE -> "rose"
                        AccentColor.LAVENDER -> "lavender"
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(swatchColor, squircle)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) colors.textPrimary else colors.hairlineBorder,
                                shape = squircle
                            )
                            .semantics {
                                contentDescription = "$label accent"
                                this.selected = selected
                            }
                            .clickable {
                                onAction(null) {
                                    if (settings.dynamicColorEnabled) {
                                        store.setDynamicColorEnabled(false)
                                    }
                                    store.setAccentColor(accent)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = if (swatchColor.luminance() > 0.55f) Color.Black else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // 2. Cover Lock Clock & App Grid Layout
    OneUICardGroup(header = "Cover Clock & App Grid") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Clock style",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            OneUISegmentedPillSelector(
                options = CoverClockStyle.entries,
                selectedOption = settings.clockStyle,
                labelFor = { it.label },
                onOptionSelected = { style -> onAction(null) { store.setClockStyle(style) } }
            )

            Text(
                text = "Time format",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            OneUISegmentedPillSelector(
                options = CoverClockFormat.entries,
                selectedOption = settings.clockFormat,
                labelFor = { it.label },
                onOptionSelected = { fmt -> onAction(null) { store.setClockFormat(fmt) } }
            )

            OneUIInternalDivider(indent = 0.dp)

            Text(
                text = "App grid density",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            OneUISegmentedPillSelector(
                options = CoverGridDensity.entries,
                selectedOption = settings.appGridDensity,
                labelFor = { it.label },
                onOptionSelected = { density -> onAction(null) { store.setAppGridDensity(density) } }
            )

            OneUISettingSwitchRow(
                title = "Show app icon labels",
                subtitle = "Display single-line app names beneath cover grid squircle icons",
                checked = settings.showAppLabels,
                onCheckedChange = { show -> onAction(null) { store.setShowAppLabels(show) } }
            )
        }
    }

    // 3. Panels, Blur & Lockscreen Privacy
    OneUICardGroup(header = "Panels & Privacy") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Overlay panel corners",
                    style = OneUITheme.typography.bodyLarge,
                    color = colors.textPrimary
                )
                Text(
                    text = "${previewRadius.roundToInt()} dp",
                    style = OneUITheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accent
                )
            }
            OneUIPillSlider(
                value = previewRadius,
                onValueChange = { previewRadius = it },
                onValueChangeFinished = {
                    val committed = previewRadius
                    onAction(null) { store.setPanelCornerRadiusDp(committed) }
                },
                leadingIcon = Icons.Filled.RoundedCorner,
                valueRange = MIN_PANEL_CORNER_RADIUS_DP..MAX_PANEL_CORNER_RADIUS_DP
            )
            Box(
                modifier = Modifier
                    .size(width = 164.dp, height = 60.dp)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        RoundedCornerShape(previewRadius.dp)
                    )
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                        RoundedCornerShape(previewRadius.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "One UI Card Preview",
                    style = OneUITheme.typography.bodyMedium,
                    color = colors.textPrimary
                )
            }

            OneUIInternalDivider(indent = 0.dp)

            OneUISettingSwitchRow(
                title = "Notification panel glassmorphism",
                subtitle = "Off uses solid One UI cards for high-contrast legibility",
                checked = settings.notificationGlassmorphismEnabled,
                onCheckedChange = { enabled ->
                    onAction(null) { store.setNotificationGlassmorphismEnabled(enabled) }
                }
            )

            OneUIInternalDivider(indent = 0.dp)

            OneUISettingSwitchRow(
                title = "Hide sensitive notification content when locked",
                subtitle = "Redacts message text and hides quick-reply chips until unlocked",
                checked = settings.redactNotificationsOnLockscreen,
                onCheckedChange = { redact ->
                    onAction(null) { store.setRedactNotificationsOnLockscreen(redact) }
                }
            )
        }
    }
}

@Composable
internal fun OneUISettingSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = OneUITheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = OneUITheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
