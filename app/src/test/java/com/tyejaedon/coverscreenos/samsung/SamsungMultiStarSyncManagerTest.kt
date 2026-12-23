package com.tyejaedon.coverscreenos.samsung

import com.tyejaedon.coverscreenos.models.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SamsungMultiStarSyncManagerTest {

    @Test
    fun buildSlot26Payload_includesOneUiLauncherAndMultiProfileApps() {
        val apps = listOf(
            AppModel(name = "Maps", packageName = "com.google.android.apps.maps", userId = 0),
            AppModel(name = "Work Slack", packageName = "com.Slack", userId = 10),
        )
        val payload = SamsungMultiStarSyncManager.buildSlot26Payload(apps)
        val entries = payload.split(";")
        assertTrue(entries.contains("com.sec.android.app.launcher,0"))
        assertTrue(entries.contains("com.google.android.apps.maps,0"))
        assertTrue(entries.contains("com.Slack,10"))
    }

    @Test
    fun mergeSlot26IntoRepository_preservesUnrelatedSlotsByteForByte() {
        val existing = (0..27).joinToString("/") { idx -> if (idx == 25) "old.pkg,0" else "slot$idx" }
        val merged = SamsungMultiStarSyncManager.mergeSlot26IntoRepository(existing, "com.sec.android.app.launcher,0;com.test,0")
        val slots = merged.split("/")
        assertEquals(28, slots.size)
        for (i in 0..27) {
            if (i == 25) {
                assertEquals("com.sec.android.app.launcher,0;com.test,0", slots[i])
            } else {
                assertEquals("slot$i", slots[i])
            }
        }
    }
}
