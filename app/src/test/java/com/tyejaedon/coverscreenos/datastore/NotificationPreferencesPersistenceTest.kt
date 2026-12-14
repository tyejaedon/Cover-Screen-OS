package com.tyejaedon.coverscreenos.datastore

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationPreferencesPersistenceTest {
    @Test
    fun `ongoing notifications default to hidden and glassmorphism defaults to off and persist toggles`() = runBlocking {
        val store = LauncherSettingsStore(RuntimeEnvironment.getApplication())
        val initial = store.settings.first()
        try {
            assertTrue(initial.hideOngoingNotifications)
            assertFalse(initial.notificationGlassmorphismEnabled)

            store.setHideOngoingNotifications(false)
            store.setNotificationGlassmorphismEnabled(true)

            val updated = store.settings.first()
            assertFalse(updated.hideOngoingNotifications)
            assertTrue(updated.notificationGlassmorphismEnabled)

            store.setHideOngoingNotifications(true)
            store.setNotificationGlassmorphismEnabled(false)

            val restored = store.settings.first()
            assertTrue(restored.hideOngoingNotifications)
            assertFalse(restored.notificationGlassmorphismEnabled)
        } finally {
            store.setHideOngoingNotifications(initial.hideOngoingNotifications)
            store.setNotificationGlassmorphismEnabled(initial.notificationGlassmorphismEnabled)
        }
    }
}
