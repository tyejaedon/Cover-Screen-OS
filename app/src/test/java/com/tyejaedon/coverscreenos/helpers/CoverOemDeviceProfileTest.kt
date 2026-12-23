package com.tyejaedon.coverscreenos.helpers

import com.tyejaedon.coverscreenos.ui.launcher.CoverIconPackLoader
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoverOemDeviceProfileTest {

    @Test
    fun detectForDevice_selectsExpectedOemPreset() {
        assertEquals(ClamshellOemProfile.GALAXY_Z_FLIP, ClamshellOemProfile.detectForDevice("samsung", "SM-F741U"))
        assertEquals(ClamshellOemProfile.MOTOROLA_RAZR_ULTRA, ClamshellOemProfile.detectForDevice("motorola", "motorola razr 50 ultra"))
        assertEquals(ClamshellOemProfile.OPPO_FIND_N_FLIP, ClamshellOemProfile.detectForDevice("OPPO", "CPH2519"))
    }

    @Test
    fun parseAppFilterXml_extractsComponentMappings() {
        val xml = """
            <resources>
                <item component="ComponentInfo{com.whatsapp/com.whatsapp.Main}" drawable="whatsapp" />
                <item component="ComponentInfo{com.google.android.apps.maps/com.google.android.maps.MapsActivity}" drawable="google_maps" />
            </resources>
        """.trimIndent()
        val parsed = CoverIconPackLoader.parseAppFilterXml(ByteArrayInputStream(xml.toByteArray()))
        assertEquals("whatsapp", parsed["ComponentInfo{com.whatsapp/com.whatsapp.Main}"])
        assertEquals("google_maps", parsed["ComponentInfo{com.google.android.apps.maps/com.google.android.maps.MapsActivity}"])
    }
}
