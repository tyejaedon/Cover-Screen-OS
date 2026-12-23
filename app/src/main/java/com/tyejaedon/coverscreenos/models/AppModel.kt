package com.tyejaedon.coverscreenos.models

import android.content.ComponentName
import android.graphics.drawable.Drawable

/**
 * Lightweight descriptor for a launchable Android application discovered by
 * [android.content.pm.LauncherApps] or [android.content.pm.PackageManager].
 *
 * @property name Localized launcher display label resolved from the app's manifest/resources.
 * @property packageName Unique Android application package ID used for launching and dock persistence.
 * @property iconDrawable Optional launcher icon [Drawable]; `null` when scanned in metadata-only mode
 * to avoid allocating bitmap/vector drawables unnecessarily.
 * @property userId Android profile user ID (0 for primary user, >0 for Work Profile / Dual Messenger / Private Space).
 * @property componentName Explicit launcher activity component when discovered via LauncherApps/PackageManager.
 * @property isWorkProfile True when this entry belongs to a non-primary user profile.
 */
data class AppModel(
    // Human-readable app title shown beneath the icon in the drawer and dock picker.
    val name: String,
    // Unique Android package ID (e.g. "com.android.chrome") used as a stable key and launch target.
    val packageName: String,
    // Preloaded launcher icon; stays null during fast metadata-only scans to save memory.
    val iconDrawable: Drawable? = null,
    // Android profile user ID (0 = owner; >0 = Work / Dual Messenger / Private Space).
    val userId: Int = 0,
    // Explicit launcher ComponentName when available so multi-activity & profile launches target accurately.
    val componentName: ComponentName? = null,
    // True when residing in a secondary user profile (Work Profile, Private Space, Dual Messenger).
    val isWorkProfile: Boolean = false
) {
    /** Unique key across user profiles and multi-activity packages for Compose lazy lists. */
    val stableKey: String
        get() = "$userId|$packageName|${componentName?.flattenToShortString().orEmpty()}"
}

