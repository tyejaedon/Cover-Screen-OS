package com.tyejaedon.coverscreenos.helpers

import android.os.PowerManager
import com.tyejaedon.coverscreenos.ui.launcher.computeAodPixelShiftDp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverThermalGuardTest {

    @Test
    fun shouldThrottleEffects_triggersOnModerateThermalOrHighBatteryTemp() {
        assertFalse(
            CoverThermalGuard.shouldThrottleEffects(
                thermalStatus = PowerManager.THERMAL_STATUS_LIGHT,
                batteryTempTenthsC = 360,
            )
        )
        assertTrue(
            CoverThermalGuard.shouldThrottleEffects(
                thermalStatus = PowerManager.THERMAL_STATUS_MODERATE,
                batteryTempTenthsC = 350,
            )
        )
        assertTrue(
            CoverThermalGuard.shouldThrottleEffects(
                thermalStatus = PowerManager.THERMAL_STATUS_NONE,
                batteryTempTenthsC = 425,
            )
        )
    }

    @Test
    fun computeAodPixelShiftDp_staysWithinSafeOledBounds() {
        for (step in 0..10) {
            val (x, y) = computeAodPixelShiftDp(step)
            assertTrue(x in -8..8)
            assertTrue(y in -8..8)
        }
    }
}
