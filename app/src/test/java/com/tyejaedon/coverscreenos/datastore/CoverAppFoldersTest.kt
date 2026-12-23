package com.tyejaedon.coverscreenos.datastore

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoverAppFoldersTest {

    @Test
    fun encodeDecodeCoverAppFolders_roundTripsCleanly() {
        val folders = listOf(
            CoverAppFolder(id = "social", title = "Social", packages = listOf("com.whatsapp", "org.telegram.messenger")),
            CoverAppFolder(id = "finance", title = "Finance", packages = listOf("com.paypal.android.p2pmobile")),
        )
        val encoded = LauncherSettingsStore.encodeCoverAppFolders(folders)
        val decoded = LauncherSettingsStore.decodeCoverAppFolders(encoded)
        assertEquals(folders, decoded)
    }

    @Test
    fun encodeDecodeHiddenPackages_roundTripsSortedDistinctSet() {
        val hidden = setOf("com.secret.app", "com.bank.app")
        val encoded = LauncherSettingsStore.encodeHiddenPackages(hidden)
        val decoded = LauncherSettingsStore.decodeHiddenPackages(encoded)
        assertEquals(hidden, decoded)
    }
}
