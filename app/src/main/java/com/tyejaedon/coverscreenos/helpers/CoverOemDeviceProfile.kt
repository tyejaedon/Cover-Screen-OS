package com.tyejaedon.coverscreenos.helpers

import android.os.Build

/**
 * Multi-OEM clamshell cover-display cutout & density presets (`RakinRkz/flip-ctl` &
 * `Ranaco/exCover` MIT patterns).
 */
enum class ClamshellOemProfile(
    val displayName: String,
    val defaultCoverDpi: Int,
    val cutoutSafeTopDp: Int,
    val cutoutSafeBottomDp: Int,
) {
    GALAXY_Z_FLIP(
        displayName = "Samsung Galaxy Z Flip",
        defaultCoverDpi = 360,
        cutoutSafeTopDp = 0,
        cutoutSafeBottomDp = 8,
    ),
    MOTOROLA_RAZR_ULTRA(
        displayName = "Motorola Razr Ultra",
        defaultCoverDpi = 400,
        cutoutSafeTopDp = 12,
        cutoutSafeBottomDp = 16,
    ),
    OPPO_FIND_N_FLIP(
        displayName = "Oppo Find N Flip",
        defaultCoverDpi = 380,
        cutoutSafeTopDp = 8,
        cutoutSafeBottomDp = 8,
    ),
    GENERIC_CLAMSHELL(
        displayName = "Generic Clamshell",
        defaultCoverDpi = 360,
        cutoutSafeTopDp = 4,
        cutoutSafeBottomDp = 8,
    );

    companion object {
        fun detectForDevice(
            manufacturer: String = Build.MANUFACTURER,
            model: String = Build.MODEL,
        ): ClamshellOemProfile {
            val mfg = manufacturer.lowercase()
            val mdl = model.lowercase()
            return when {
                mfg.contains("samsung") -> GALAXY_Z_FLIP
                mfg.contains("motorola") || mdl.contains("razr") -> MOTOROLA_RAZR_ULTRA
                mfg.contains("oppo") || mfg.contains("oneplus") -> OPPO_FIND_N_FLIP
                else -> GENERIC_CLAMSHELL
            }
        }
    }
}
