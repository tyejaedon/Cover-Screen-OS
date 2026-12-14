package com.tyejaedon.coverscreenos.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.ui.launcher.QuickSettingsPanelTile
import dev.chrisbanes.haze.HazeState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OverlayQuickSettingsPanelTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `renders expanded 16-toggle grid brightness and media volume slider`() {
        composeTestRule.setContent {
            Box(modifier = Modifier.size(360.dp, 300.dp)) {
                QuickSettingsPanelTile(
                    onDismiss = {},
                    swipeUpThresholdPx = 100f,
                    hazeState = HazeState()
                )
            }
        }

        val expectedLabels = listOf(
            "WiFi",
            "Bluetooth",
            "Flashlight",
            "Sound",
            "DND",
            "Rotate",
            "Data",
            "Airplane",
            "Location",
            "Power Save",
            "Hotspot",
            "Adaptive",
            "Dark Mode",
            "Sync",
            "NFC",
            "Brightness",
            "Media Volume"
        )
        expectedLabels.forEach { label ->
            composeTestRule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
    }
}
