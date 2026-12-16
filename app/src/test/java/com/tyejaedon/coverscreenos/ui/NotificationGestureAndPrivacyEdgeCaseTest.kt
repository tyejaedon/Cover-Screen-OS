package com.tyejaedon.coverscreenos.ui

import android.app.Notification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.tyejaedon.coverscreenos.models.CoverNotificationAction
import com.tyejaedon.coverscreenos.models.CoverNotificationModel
import com.tyejaedon.coverscreenos.ui.theme.CoverOSTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationGestureAndPrivacyEdgeCaseTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `swiping top row in expanded multi-notification group does NOT chain-dismiss sibling rows`() {
        val now = System.currentTimeMillis()
        val dismissedKeys = mutableListOf<String>()
        var items by mutableStateOf(
            listOf(
                CoverNotificationModel(
                    notificationKey = "wa_1",
                    packageName = "com.whatsapp",
                    title = "Alice",
                    previewText = "First message",
                    isClearable = true,
                    isOngoing = false,
                    postTime = now - 3_000L,
                    isMediaNotification = false,
                    media = null,
                    systemRank = 1
                ),
                CoverNotificationModel(
                    notificationKey = "wa_2",
                    packageName = "com.whatsapp",
                    title = "Bob",
                    previewText = "Second message",
                    isClearable = true,
                    isOngoing = false,
                    postTime = now - 2_000L,
                    isMediaNotification = false,
                    media = null,
                    systemRank = 2
                ),
                CoverNotificationModel(
                    notificationKey = "wa_3",
                    packageName = "com.whatsapp",
                    title = "Charlie",
                    previewText = "Third message",
                    isClearable = true,
                    isOngoing = false,
                    postTime = now - 1_000L,
                    isMediaNotification = false,
                    media = null,
                    systemRank = 3
                )
            )
        )

        composeRule.setContent {
            CoverOSTheme {
                NotificationsPanelTile(
                    notifications = items,
                    onNotificationOpen = {},
                    useGlassmorphism = false,
                    hapticsEnabled = false,
                    onDismissNotification = { key ->
                        dismissedKeys += key
                        items = items.filterNot { it.notificationKey == key }
                    }
                )
            }
        }

        // Expand all 3 grouped messages.
        composeRule.onNodeWithText("Show 2 more").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Alice").assertIsDisplayed()
        composeRule.onNodeWithText("Bob").assertIsDisplayed()
        composeRule.onNodeWithText("Charlie").assertIsDisplayed()

        // Swipe-dismiss the first row ("wa_1") to the right (StartToEnd).
        composeRule.onNodeWithTag(NotificationPanelTestTags.rowTag("wa_1"))
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()

        // ONLY wa_1 must be dismissed; Bob and Charlie must remain intact without inheriting settled state!
        assertEquals(listOf("wa_1"), dismissedKeys)
        composeRule.onNodeWithText("Bob").assertIsDisplayed()
        composeRule.onNodeWithText("Charlie").assertIsDisplayed()

        // Now test EndToStart (leftward) swipe dismissal on Bob ("wa_2")!
        composeRule.onNodeWithTag(NotificationPanelTestTags.rowTag("wa_2"))
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertEquals(listOf("wa_1", "wa_2"), dismissedKeys)
        composeRule.onNodeWithText("Charlie").assertIsDisplayed()
    }

    @Test
    fun `non-clearable ongoing notification resists bidirectional swipe and card swipe reports pager lock`() {
        val now = System.currentTimeMillis()
        val dismissedKeys = mutableListOf<String>()
        val gestureLockEvents = mutableListOf<Boolean>()

        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "ongoing_vpn",
                packageName = "com.wireguard.android",
                title = "WireGuard Tunnel",
                previewText = "Active",
                isClearable = false,
                isOngoing = true,
                postTime = now,
                isMediaNotification = false,
                media = null
            ),
            CoverNotificationModel(
                notificationKey = "clearable_mail",
                packageName = "com.google.android.gm",
                title = "Deploy Ready",
                previewText = "All checks green",
                isClearable = true,
                isOngoing = false,
                postTime = now,
                isMediaNotification = false,
                media = null
            )
        )

        composeRule.setContent {
            CoverOSTheme {
                NotificationsPanelTile(
                    notifications = notifications,
                    onNotificationOpen = {},
                    hideOngoingNotifications = false,
                    hapticsEnabled = false,
                    onDismissNotification = { dismissedKeys += it },
                    onCardGestureActiveChanged = { gestureLockEvents += it }
                )
            }
        }

        // Swiping ongoing non-clearable card in both directions must never dismiss it.
        composeRule.onNodeWithTag(NotificationPanelTestTags.rowTag("ongoing_vpn"))
            .performTouchInput { swipeRight() }
        composeRule.onNodeWithTag(NotificationPanelTestTags.rowTag("ongoing_vpn"))
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue(dismissedKeys.isEmpty())

        // Swiping clearable card locks pager during drag and dismisses cleanly.
        composeRule.onNodeWithTag(NotificationPanelTestTags.rowTag("clearable_mail"))
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertEquals(listOf("clearable_mail"), dismissedKeys)
        assertTrue("Expected card swipe to signal HorizontalPager lock", gestureLockEvents.contains(true))
    }

    @Test
    fun `lockscreen privacy hides VISIBILITY_SECRET redacts content and gates inline reply and snooze`() {
        val now = System.currentTimeMillis()
        var locked by mutableStateOf(true)
        var snoozedKey: String? = null
        var inlineReply: Triple<String, Int, String>? = null

        val notifications = listOf(
            CoverNotificationModel(
                notificationKey = "secret_bank",
                packageName = "com.example.bank",
                title = "OTP 948201",
                previewText = "Do not share",
                isClearable = true,
                isOngoing = false,
                postTime = now,
                isMediaNotification = false,
                media = null,
                visibility = Notification.VISIBILITY_SECRET
            ),
            CoverNotificationModel(
                notificationKey = "chat_dm",
                packageName = "com.example.messenger",
                title = "Jordan",
                previewText = "Gate code is 1234",
                isClearable = true,
                isOngoing = false,
                postTime = now,
                isMediaNotification = false,
                media = null,
                visibility = Notification.VISIBILITY_PUBLIC,
                actions = listOf(
                    CoverNotificationAction(
                        index = 0,
                        label = "Reply",
                        hasRemoteInput = true,
                        smartReplyChoices = listOf("On my way", "Thanks!")
                    )
                )
            )
        )

        composeRule.setContent {
            CoverOSTheme {
                NotificationsPanelTile(
                    notifications = notifications,
                    onNotificationOpen = {},
                    isDeviceLocked = locked,
                    redactOnLockscreen = true,
                    hapticsEnabled = false,
                    onSnoozeNotification = { snoozedKey = it },
                    onSendInlineReply = { key, idx, text -> inlineReply = Triple(key, idx, text) }
                )
            }
        }

        // While locked: VISIBILITY_SECRET is completely absent; chat_dm body is redacted and reply/snooze hidden!
        composeRule.onNodeWithText("OTP 948201").assertDoesNotExist()
        composeRule.onNodeWithText("Jordan").assertIsDisplayed()
        composeRule.onNodeWithText("Gate code is 1234").assertDoesNotExist()
        composeRule.onNodeWithText("Content hidden while locked").assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationPanelTestTags.snoozeTag("chat_dm")).assertDoesNotExist()
        composeRule.onNodeWithTag(NotificationPanelTestTags.replyChipTag("chat_dm", "On my way"))
            .assertDoesNotExist()

        // Unlock device -> secret notification, real message body, smart-reply chips, and snooze button appear!
        locked = false
        composeRule.waitForIdle()

        composeRule.onNodeWithText("OTP 948201").assertIsDisplayed()
        composeRule.onNodeWithText("Gate code is 1234").assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationPanelTestTags.replyChipTag("chat_dm", "On my way"))
            .assertIsDisplayed()
            .performClick()
        assertEquals(Triple("chat_dm", 0, "On my way"), inlineReply)

        composeRule.onNodeWithTag(NotificationPanelTestTags.snoozeTag("chat_dm"))
            .assertIsDisplayed()
            .performClick()
        assertEquals("chat_dm", snoozedKey)
        assertFalse(locked)
    }
}
