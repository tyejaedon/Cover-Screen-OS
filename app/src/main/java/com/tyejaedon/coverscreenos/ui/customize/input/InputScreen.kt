package com.tyejaedon.coverscreenos.ui.customize.input

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.BuildConfig
import com.tyejaedon.coverscreenos.datastore.BottomBarHeightPreset
import com.tyejaedon.coverscreenos.datastore.BottomBarSwipeAction
import com.tyejaedon.coverscreenos.datastore.CoverAppKeyboardStrategy
import com.tyejaedon.coverscreenos.datastore.CoverRecentsMode
import com.tyejaedon.coverscreenos.datastore.HapticStrength
import com.tyejaedon.coverscreenos.datastore.KeyboardAnchor
import com.tyejaedon.coverscreenos.datastore.KeyboardStrategy
import com.tyejaedon.coverscreenos.datastore.LauncherSettings
import com.tyejaedon.coverscreenos.keyboard.floris.FlorisSmartbar
import com.tyejaedon.coverscreenos.ui.customize.appearance.OneUISegmentedPillSelector
import com.tyejaedon.coverscreenos.ui.customize.appearance.OneUISettingSwitchRow
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUICardGroup
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUIInternalDivider

/**
 * Input, Navigation Gestures & Recents customization category screen.
 */
@Composable
internal fun InputScreen(
    settings: LauncherSettings,
    onStrategy: (KeyboardStrategy) -> Unit,
    onDefaultCoverAppStrategy: (CoverAppKeyboardStrategy) -> Unit,
    onCoverAppStrategyForPackage: (String, CoverAppKeyboardStrategy?) -> Unit,
    onClearCoverAppStrategies: () -> Unit,
    onPicker: () -> Unit,
    onSettings: () -> Unit,
    onResetModes: () -> Unit,
    onHapticStrength: (HapticStrength) -> Unit,
    onKeyPressSoundEnabledChanged: (Boolean) -> Unit,
    onSuggestionStripVisibleChanged: (Boolean) -> Unit,
    onAutocorrectEnabledChanged: (Boolean) -> Unit,
    onPopupKeyPreviewEnabledChanged: (Boolean) -> Unit,
    onKeyboardExtraHeightChanged: (Float) -> Unit,
    onKeyboardOneHandedEnabledChanged: (Boolean) -> Unit,
    onKeyboardOneHandedAnchorChanged: (KeyboardAnchor) -> Unit,
    refreshNonce: Int,
    onRecentsModeChanged: (CoverRecentsMode) -> Unit = {},
    onBottomBarHeightPresetChanged: (BottomBarHeightPreset) -> Unit = {},
    onBottomBarPillVisibleChanged: (Boolean) -> Unit = {},
    onBottomBarSwipeLeftActionChanged: (BottomBarSwipeAction) -> Unit = {},
    onBottomBarSwipeRightActionChanged: (BottomBarSwipeAction) -> Unit = {},
    onSystemHapticsEnabledChanged: (Boolean) -> Unit = {}
) {
    val colors = OneUITheme.colors

    OneUICardGroup(header = "Cover Gestures & Recents") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Recents switcher mode",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            Text(
                text = "Auto tries One UI native Recents and opens the Cover Switcher carousel automatically if firmware blocks it.",
                style = OneUITheme.typography.bodyMedium,
                color = colors.textSecondary
            )
            OneUISegmentedPillSelector(
                options = CoverRecentsMode.entries,
                selectedOption = settings.recentsMode,
                labelFor = { it.label },
                onOptionSelected = onRecentsModeChanged
            )

            OneUIInternalDivider(indent = 0.dp)

            Text(
                text = "Bottom gesture zone height",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            OneUISegmentedPillSelector(
                options = BottomBarHeightPreset.entries,
                selectedOption = settings.bottomBarHeightPreset,
                labelFor = { it.label },
                onOptionSelected = onBottomBarHeightPresetChanged
            )

            OneUISettingSwitchRow(
                title = "Show gesture handle pill",
                subtitle = "Keep bottom swipe-up Home / hold Recents active even when pill is hidden",
                checked = settings.bottomBarPillVisible,
                onCheckedChange = onBottomBarPillVisibleChanged
            )

            OneUIInternalDivider(indent = 0.dp)

            Text(
                text = "Bottom bar swipe left",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            BottomBarActionChips(
                selected = settings.bottomBarSwipeLeftAction,
                onSelected = onBottomBarSwipeLeftActionChanged
            )

            Text(
                text = "Bottom bar swipe right",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            BottomBarActionChips(
                selected = settings.bottomBarSwipeRightAction,
                onSelected = onBottomBarSwipeRightActionChanged
            )

            OneUIInternalDivider(indent = 0.dp)

            OneUISettingSwitchRow(
                title = "Cover system haptics",
                subtitle = "Crisp One UI hardware tactile detents for gestures, notifications, and recents",
                checked = settings.systemHapticsEnabled,
                onCheckedChange = onSystemHapticsEnabledChanged
            )
        }
    }

    InputCustomizationCard(
        keyboardStrategy = settings.keyboardStrategy,
        onKeyboardStrategySelected = onStrategy,
        defaultCoverAppKeyboardStrategy = settings.defaultCoverAppKeyboardStrategy,
        onDefaultCoverAppKeyboardStrategySelected = onDefaultCoverAppStrategy,
        coverKeyboardStrategyByPackage = settings.coverKeyboardStrategyByPackage,
        onCoverAppKeyboardStrategyChanged = onCoverAppStrategyForPackage,
        onClearCoverAppKeyboardStrategies = onClearCoverAppStrategies,
        onOpenKeyboardPicker = onPicker,
        onOpenKeyboardSettings = onSettings,
        onResetSavedKeyboardModes = onResetModes,
        hapticStrength = settings.hapticStrength,
        onHapticStrengthSelected = onHapticStrength,
        keyPressSoundEnabled = settings.keyPressSoundEnabled,
        onKeyPressSoundEnabledChanged = onKeyPressSoundEnabledChanged,
        suggestionStripVisible = settings.suggestionStripVisible,
        onSuggestionStripVisibleChanged = onSuggestionStripVisibleChanged,
        autocorrectEnabled = settings.autocorrectEnabled,
        onAutocorrectEnabledChanged = onAutocorrectEnabledChanged,
        popupKeyPreviewEnabled = settings.popupKeyPreviewEnabled,
        onPopupKeyPreviewEnabledChanged = onPopupKeyPreviewEnabledChanged,
        keyboardExtraHeightDp = settings.keyboardExtraHeightDp,
        onKeyboardExtraHeightChanged = onKeyboardExtraHeightChanged,
        keyboardOneHandedEnabled = settings.keyboardOneHandedEnabled,
        onKeyboardOneHandedEnabledChanged = onKeyboardOneHandedEnabledChanged,
        keyboardOneHandedAnchor = settings.keyboardOneHandedAnchor,
        onKeyboardOneHandedAnchorChanged = onKeyboardOneHandedAnchorChanged,
        capabilityRefreshNonce = refreshNonce
    )

    if (BuildConfig.DEBUG) {
        var showPreview by rememberSaveable { mutableStateOf(false) }
        var sampleText by rememberSaveable { mutableStateOf("") }
        OutlinedButton(onClick = { showPreview = !showPreview }) {
            Text(if (showPreview) "Hide QA keyboard preview" else "Show QA keyboard preview")
        }
        if (showPreview) {
            Column {
                Text("Keyboard smartbar preview (does not change your input method)")
                Text("Sample: $sampleText")
                FlorisSmartbar(
                    candidates = listOf("hello", "help", "held"),
                    onCandidateSelected = { _, word -> sampleText = word }
                )
            }
        }
    }
}

@Composable
private fun BottomBarActionChips(
    selected: BottomBarSwipeAction,
    onSelected: (BottomBarSwipeAction) -> Unit
) {
    val colors = OneUITheme.colors
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BottomBarSwipeAction.entries.forEach { action ->
            val isSelected = action == selected
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isSelected) colors.accent else colors.cardSurfaceVariant)
                    .border(
                        1.dp,
                        if (isSelected) colors.accent else colors.hairlineBorder,
                        CircleShape
                    )
                    .clickable { onSelected(action) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = action.label,
                    style = OneUITheme.typography.bodyMedium.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (isSelected) Color.White else colors.textPrimary,
                    maxLines = 1
                )
            }
        }
    }
}
