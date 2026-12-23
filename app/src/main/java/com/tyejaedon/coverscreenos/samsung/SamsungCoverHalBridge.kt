package com.tyejaedon.coverscreenos.samsung

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Hardware and framework introspection bridge for Samsung One UI / Sem* HAL surfaces.
 *
 * Uses defensive reflection with cached lookups so Cover-Screen-OS unlocks Samsung-specific
 * capabilities (One UI platform version, `SemFloatingFeature` sub-display policy,
 * `SemWindowManager` hardware fold state, and Good Lock MultiStar detection) on Galaxy Z Flip
 * devices while degrading cleanly on Motorola Razr, Pixel Fold, AOSP, and Robolectric.
 */
object SamsungCoverHalBridge {

    private const val MULTISTAR_PACKAGE = "com.samsung.android.multistar"
    private const val SEM_FLOATING_FEATURE_CLASS = "com.samsung.android.feature.SemFloatingFeature"
    private const val SEM_WINDOW_MANAGER_CLASS = "com.samsung.android.view.SemWindowManager"

    private const val FEATURE_FOLDABLE_FLIP =
        "SEC_FLOATING_FEATURE_FRAMEWORK_SUPPORT_FOLDABLE_TYPE_FLIP"
    private const val FEATURE_SUBDISPLAY_POLICY =
        "SEC_FLOATING_FEATURE_LOCKSCREEN_CONFIG_SUBDISPLAY_POLICY"

    /** Snapshot of detected Samsung One UI & cover hardware capabilities. */
    data class SamsungHardwareProfile(
        val isSamsungDevice: Boolean,
        val semPlatformInt: Int?,
        val oneUiVersionLabel: String?,
        val isClamshellFlipFeature: Boolean,
        val subDisplayPolicy: String?,
        val hasLargeCoverScreen: Boolean,
        val isMultiStarInstalled: Boolean
    )

    @Volatile
    private var cachedStaticProfile: SamsungHardwareProfile? = null

    /** Returns `true` when running on Samsung hardware (`Build.MANUFACTURER` or `Build.BRAND`). */
    fun isSamsungDevice(): Boolean {
        val mfr = Build.MANUFACTURER.orEmpty()
        val brand = Build.BRAND.orEmpty()
        return mfr.equals("samsung", ignoreCase = true) || brand.equals("samsung", ignoreCase = true)
    }

    /**
     * Reads `Build.VERSION.SEM_PLATFORM_INT` (e.g., `150000` -> One UI 6.0, `160000` -> One UI 7.0,
     * `170000` -> One UI 8.0) when available on Samsung firmware.
     */
    fun readSemPlatformInt(): Int? {
        return runCatching {
            val field = Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT")
            field.isAccessible = true
            (field.get(null) as? Int)?.takeIf { it >= 90_000 }
        }.getOrNull()
    }

    /** Formats a Samsung `SEM_PLATFORM_INT` value into a human-readable One UI version label. */
    internal fun formatOneUiVersion(semPlatformInt: Int?): String? {
        val raw = semPlatformInt ?: return null
        if (raw < 90_000) return null
        val major = (raw - 90_000) / 10_000
        val minor = ((raw - 90_000) % 10_000) / 100
        return if (major >= 1) "One UI $major.$minor" else null
    }

    private data class FloatingFeatureHandles(
        val instance: Any,
        val getString: java.lang.reflect.Method,
        val getBoolean: java.lang.reflect.Method
    )

    private data class SemWindowHandles(
        val instance: Any,
        val isFolded: java.lang.reflect.Method
    )

    private val floatingFeatureHandles: FloatingFeatureHandles? by lazy {
        runCatching {
            val clazz = Class.forName(SEM_FLOATING_FEATURE_CLASS)
            val instance = clazz.getMethod("getInstance").invoke(null) ?: return@runCatching null
            FloatingFeatureHandles(
                instance = instance,
                getString = clazz.getMethod("getString", String::class.java),
                getBoolean = clazz.getMethod("getBoolean", String::class.java)
            )
        }.getOrNull()
    }

    private val semWindowHandles: SemWindowHandles? by lazy {
        runCatching {
            val clazz = Class.forName(SEM_WINDOW_MANAGER_CLASS)
            val instance = clazz.getMethod("getInstance").invoke(null) ?: return@runCatching null
            SemWindowHandles(
                instance = instance,
                isFolded = clazz.getMethod("isFolded")
            )
        }.getOrNull()
    }

    /**
     * Queries `SemFloatingFeature.getInstance().getString(tag)` on Samsung One UI firmware.
     */
    fun readFloatingFeatureString(tag: String): String? {
        val handles = floatingFeatureHandles ?: return null
        return runCatching {
            val raw = handles.getString.invoke(handles.instance, tag) as? String
            raw?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /**
     * Queries `SemFloatingFeature.getInstance().getBoolean(tag)` on Samsung One UI firmware.
     */
    fun readFloatingFeatureBoolean(tag: String): Boolean? {
        val handles = floatingFeatureHandles ?: return null
        return runCatching {
            handles.getBoolean.invoke(handles.instance, tag) as? Boolean
        }.getOrNull()
    }

    /**
     * Queries `SemWindowManager.getInstance().isFolded()` directly from Samsung's window manager
     * service. Returns `true` when folded closed, `false` when open, or `null` on non-Samsung builds.
     */
    fun querySemFoldedState(): Boolean? {
        val handles = semWindowHandles ?: return null
        return runCatching {
            handles.isFolded.invoke(handles.instance) as? Boolean
        }.getOrNull()
    }

    /** Returns `true` when Good Lock's MultiStar module (`com.samsung.android.multistar`) is installed. */
    fun isMultiStarInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(
                MULTISTAR_PACKAGE,
                PackageManager.PackageInfoFlags.of(0L)
            )
            true
        }.getOrDefault(false)
    }

    /** Builds a complete [SamsungHardwareProfile] snapshot for diagnostics, HAL routing, and UI hints. */
    fun inspect(context: Context): SamsungHardwareProfile {
        val base = cachedStaticProfile ?: run {
            val samsung = isSamsungDevice()
            val semInt = if (samsung) readSemPlatformInt() else null
            val flipFeature = if (samsung) {
                readFloatingFeatureBoolean(FEATURE_FOLDABLE_FLIP) ?: false
            } else {
                false
            }
            val subPolicy = if (samsung) readFloatingFeatureString(FEATURE_SUBDISPLAY_POLICY) else null
            SamsungHardwareProfile(
                isSamsungDevice = samsung,
                semPlatformInt = semInt,
                oneUiVersionLabel = formatOneUiVersion(semInt),
                isClamshellFlipFeature = flipFeature || subPolicy?.contains("COVER", ignoreCase = true) == true,
                subDisplayPolicy = subPolicy,
                hasLargeCoverScreen = subPolicy?.contains("LARGESCREEN", ignoreCase = true) == true,
                isMultiStarInstalled = false
            ).also { cachedStaticProfile = it }
        }
        return base.copy(isMultiStarInstalled = isMultiStarInstalled(context))
    }
}
