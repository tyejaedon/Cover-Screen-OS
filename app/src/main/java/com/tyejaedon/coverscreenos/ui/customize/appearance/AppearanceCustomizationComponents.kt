package com.tyejaedon.coverscreenos.ui.customize.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.datastore.ThemePreference
import com.tyejaedon.coverscreenos.ui.theme.coverMinimumTouchTarget
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import com.tyejaedon.coverscreenos.ui.theme.oneui.components.OneUICardGroup

/**
 * Reusable Samsung One UI 8 pill-track single-choice selector row.
 */
@Composable
internal fun <T> OneUISegmentedPillSelector(
    options: List<T>,
    selectedOption: T,
    labelFor: (T) -> String,
    onOptionSelected: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = OneUITheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.cardSurfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            val selected = option == selectedOption
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) colors.accent else Color.Transparent)
                    .then(
                        if (selected) {
                            Modifier.border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                        } else {
                            Modifier
                        }
                    )
                    .clickable(role = Role.RadioButton) { onOptionSelected(option) }
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelFor(option),
                    style = OneUITheme.typography.bodyMedium.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (selected) Color.White else colors.textPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Samsung One UI 8 card allowing the user to select the cover UI [ThemePreference] (System, Light, or Dark).
 */
@Composable
internal fun AppearanceCustomizationCard(
    themePreference: ThemePreference,
    onThemePreferenceSelected: (ThemePreference) -> Unit,
    modifier: Modifier = Modifier,
    useSegmentedButtons: Boolean = false
) {
    val colors = OneUITheme.colors
    OneUICardGroup(
        header = "Theme Mode",
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Appearance",
                style = OneUITheme.typography.bodyLarge,
                color = colors.textPrimary
            )
            Text(
                text = "Follow One UI system night mode or force cool-gray light / true-black OLED dark.",
                style = OneUITheme.typography.bodyMedium,
                color = colors.textSecondary
            )

            if (useSegmentedButtons) {
                OneUISegmentedPillSelector(
                    options = ThemePreference.entries,
                    selectedOption = themePreference,
                    labelFor = { option ->
                        option.name.lowercase().replaceFirstChar { it.uppercase() }
                    },
                    onOptionSelected = onThemePreferenceSelected
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemePreference.entries.forEach { option ->
                        val label = when (option) {
                            ThemePreference.SYSTEM -> "System"
                            ThemePreference.LIGHT -> "Light"
                            ThemePreference.DARK -> "Dark"
                        }
                        val selected = themePreference == option
                        if (selected) {
                            Button(
                                onClick = { onThemePreferenceSelected(option) },
                                modifier = Modifier
                                    .weight(1f)
                                    .coverMinimumTouchTarget()
                            ) {
                                Text(label)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onThemePreferenceSelected(option) },
                                modifier = Modifier
                                    .weight(1f)
                                    .coverMinimumTouchTarget()
                            ) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
    }
}
