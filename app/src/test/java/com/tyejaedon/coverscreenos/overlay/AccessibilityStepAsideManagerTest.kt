package com.tyejaedon.coverscreenos.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityStepAsideManagerTest {

    @Test
    fun removeAndRestorePackageServices_preservesOtherAccessibilityServices() {
        val initial = "com.other.service/.Svc:com.tyejaedon.coverscreenos/.overlay.CoverAccessibilityService:com.tyejaedon.coverscreenos/.overlay.input.CoverInputAccessibilityService"
        val (remaining, removed) = AccessibilityStepAsideManager.removePackageServices(
            enabledRaw = initial,
            selfPackage = "com.tyejaedon.coverscreenos",
        )
        assertEquals("com.other.service/.Svc", remaining)
        assertEquals(2, removed.size)

        val restored = AccessibilityStepAsideManager.restorePackageServices(remaining, removed)
        assertEquals(initial, restored)
    }
}
