package com.tyejaedon.coverscreenos.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.tyejaedon.coverscreenos.models.CoverMediaModel
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.ui.theme.CoverOSTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayNotificationPanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `ongoing notifications are hidden by default and toggle persists via callback`() {
        var hideOngoing by mutableStateOf(true)
        var toggleCalls = 0
        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "ongoing_1",
                packageName = "com.example.vpn",
                title = "VPN Connected",
                previewText = "Active tunnel",
                isClearable = false,
                isOngoing = true,
                postTime = System.currentTimeMillis(),
                isMediaNotification = false,
                media = null
            )
        )

        composeRule.setContent {
            CoverOSTheme {
                NotificationsPanelTile(
                    notifications = notifications,
                    onNotificationOpen = {},
                    useGlassmorphism = false,
                    hideOngoingNotifications = hideOngoing,
                    onToggleHideOngoing = { next ->
                        toggleCalls += 1
                        hideOngoing = next
                    }
                )
            }
        }

        composeRule.onNodeWithTag(NotificationPanelTestTags.HEADER_TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationPanelTestTags.ONGOING_TOGGLE).assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationPanelTestTags.ONGOING_HIDDEN_HINT).assertIsDisplayed()
        composeRule.onNodeWithText("VPN Connected").assertDoesNotExist()

        composeRule.onNodeWithTag(NotificationPanelTestTags.ONGOING_TOGGLE).performClick()
        composeRule.waitForIdle()

        assertEquals(1, toggleCalls)
        assertEquals(false, hideOngoing)
        composeRule.onNodeWithText("VPN Connected").assertIsDisplayed()
    }

    @Test
    fun `solid One UI notification panel renders regular notifications and clear all action`() {
        var cleared = false
        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "msg_1",
                packageName = "com.example.chat",
                title = "Alex",
                previewText = "On my way!",
                isClearable = true,
                isOngoing = false,
                postTime = System.currentTimeMillis(),
                isMediaNotification = false,
                media = null
            )
        )

        composeRule.setContent {
            CoverOSTheme {
                NotificationsPanelTile(
                    notifications = notifications,
                    onNotificationOpen = {},
                    useGlassmorphism = false,
                    hideOngoingNotifications = true,
                    onClearAllNotifications = { cleared = true }
                )
            }
        }

        composeRule.onNodeWithText("Alex").assertIsDisplayed()
        composeRule.onNodeWithText("On my way!").assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationPanelTestTags.CLEAR_ALL_BUTTON).performClick()
        assertTrue(cleared)
    }

    @Test
    fun `sorts by systemRank excludes media and collapses multi-message apps to one row`() {
        val now = System.currentTimeMillis()
        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "media_1",
                packageName = "com.spotify.music",
                title = "Playing Track",
                previewText = "Artist",
                isClearable = false,
                isOngoing = true,
                postTime = now,
                isMediaNotification = true,
                media = CoverMediaModel("Playing Track", "Artist", true, true, true, true, null),
                systemRank = 0
            ),
            CoverNotificationModel(
                notificationKey = "chat_3",
                packageName = "com.example.chat",
                title = "Msg 3 (newest but lower rank)",
                previewText = "Third",
                isClearable = true,
                isOngoing = false,
                postTime = now - 1_000L,
                isMediaNotification = false,
                media = null,
                systemRank = 4
            ),
            CoverNotificationModel(
                notificationKey = "chat_1",
                packageName = "com.example.chat",
                title = "Msg 1 (highest rank)",
                previewText = "First",
                isClearable = true,
                isOngoing = false,
                postTime = now - 10_000L,
                isMediaNotification = false,
                media = null,
                systemRank = 1
            ),
            CoverNotificationModel(
                notificationKey = "chat_2",
                packageName = "com.example.chat",
                title = "Msg 2",
                previewText = "Second",
                isClearable = true,
                isOngoing = false,
                postTime = now - 5_000L,
                isMediaNotification = false,
                media = null,
                systemRank = 2
            ),
            CoverNotificationModel(
                notificationKey = "ongoing_hidden",
                packageName = "com.example.vpn",
                title = "VPN Active",
                previewText = "Connected",
                isClearable = false,
                isOngoing = true,
                postTime = now - 2_000L,
                isMediaNotification = false,
                media = null,
                systemRank = 5
            )
        )

        composeRule.setContent {
            CoverOSTheme {
                NotificationsPanelTile(
                    notifications = notifications,
                    onNotificationOpen = {},
                    useGlassmorphism = false,
                    hideOngoingNotifications = true
                )
            }
        }

        // Media sessions live in the Now Bar and should not appear in the notification list.
        composeRule.onNodeWithText("Playing Track").assertDoesNotExist()
        // Header badge reflects only the 3 visible non-ongoing, non-media notifications.
        composeRule.onNodeWithTag(NotificationPanelTestTags.HEADER_COUNT).assertTextEquals("3")

        // Collapsed multi-message card shows only the top-ranked 1 row ("Msg 1") + "Show 2 more".
        composeRule.onNodeWithText("Msg 1 (highest rank)").assertIsDisplayed()
        composeRule.onNodeWithText("Msg 2").assertDoesNotExist()
        composeRule.onNodeWithText("Msg 3 (newest but lower rank)").assertDoesNotExist()
        composeRule.onNodeWithText("Show 2 more").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Expanded shows all 3 rows, and tapping app header collapses back to 1 row.
        composeRule.onNodeWithText("Msg 2").assertIsDisplayed()
        composeRule.onNodeWithText("Msg 3 (newest but lower rank)").assertIsDisplayed()
        composeRule.onNodeWithText("Show less").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag(NotificationPanelTestTags.groupHeaderTag("com.example.chat")).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Msg 2").assertDoesNotExist()
        assertEquals(1, composeRule.onAllNodesWithText("Msg 1 (highest rank)").fetchSemanticsNodes().size)
    }
}
