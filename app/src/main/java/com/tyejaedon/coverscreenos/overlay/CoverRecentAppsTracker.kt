package com.tyejaedon.coverscreenos.overlay

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe, most-recent-first ring history of user apps opened on the cover display,
 * paired with visibility and One UI "Keep open" lock state for the Cover Recents Task Switcher.
 *
 * Filters out system chrome (`com.android.systemui`, `com.samsung.systemui`, AOD), stock
 * launchers, and Cover-Screen-OS itself so only launchable cover apps appear in Recents.
 */
internal class CoverRecentAppsTracker(
    private val selfPackageName: String = "",
    private val maxEntries: Int = MAX_RECENT_APPS
) {
    private val lock = Any()

    private val mutableRecentPackages = MutableStateFlow<List<String>>(emptyList())

    /** Ordered list of recently opened user-app packages (newest at index 0). */
    val recentPackages: StateFlow<List<String>> = mutableRecentPackages.asStateFlow()

    private val mutableLockedPackages = MutableStateFlow<Set<String>>(emptySet())

    /** Set of package names pinned with One UI "Keep open" lock so "Close All" preserves them. */
    val lockedPackages: StateFlow<Set<String>> = mutableLockedPackages.asStateFlow()

    private val mutableIsRecentsSheetVisible = MutableStateFlow(false)

    /** Observable visibility flag for the Cover Recents sheet inside CoverAppGridOverlay. */
    val isRecentsSheetVisible: StateFlow<Boolean> = mutableIsRecentsSheetVisible.asStateFlow()

    /**
     * Records [packageName] as the most recently active cover app (moving any prior occurrence
     * to index 0 and trimming to [maxEntries] while retaining pinned packages where possible).
     */
    fun recordAppActive(packageName: String) {
        val normalized = packageName.trim()
        if (!isTrackableRecentApp(normalized)) return

        synchronized(lock) {
            val locked = mutableLockedPackages.value
            val current = mutableRecentPackages.value
            val updated = buildList(maxEntries) {
                add(normalized)
                for (existing in current) {
                    if (existing != normalized && size < maxEntries) {
                        add(existing)
                    }
                }
            }.toMutableList()
            // Ensure pinned apps are not evicted by unpinned overflow when capacity is tight.
            for (pinned in current) {
                if (pinned in locked && pinned !in updated) {
                    val evictIndex = updated.indexOfLast { it !in locked && it != normalized }
                    if (evictIndex >= 0) {
                        updated[evictIndex] = pinned
                    }
                }
            }
            mutableRecentPackages.value = updated
        }
    }

    /** Removes [packageName] from recent-apps history (and clears its lock pin if swiped away explicitly). */
    fun removeApp(packageName: String) {
        val normalized = packageName.trim()
        if (normalized.isEmpty()) return

        synchronized(lock) {
            val current = mutableRecentPackages.value
            if (normalized !in current) return
            mutableRecentPackages.value = current.filterNot { it == normalized }
            if (normalized in mutableLockedPackages.value) {
                mutableLockedPackages.value = mutableLockedPackages.value - normalized
            }
        }
    }

    /** Toggles One UI "Keep open" pin state for [packageName]. Returns `true` if now locked. */
    fun toggleLockApp(packageName: String): Boolean {
        val normalized = packageName.trim()
        if (!isTrackableRecentApp(normalized)) return false
        synchronized(lock) {
            val currentLocked = mutableLockedPackages.value
            val nowLocked = if (normalized in currentLocked) {
                mutableLockedPackages.value = currentLocked - normalized
                false
            } else {
                mutableLockedPackages.value = currentLocked + normalized
                true
            }
            return nowLocked
        }
    }

    /**
     * Clears recorded recent cover apps ("Close All" / "Clear All" action), preserving any
     * packages pinned in [lockedPackages] unless [includeLocked] is `true`.
     *
     * @return List of package names that were removed by this clear operation.
     */
    fun clearAll(includeLocked: Boolean = false): List<String> {
        synchronized(lock) {
            val current = mutableRecentPackages.value
            if (current.isEmpty()) return emptyList()
            if (includeLocked || mutableLockedPackages.value.isEmpty()) {
                mutableRecentPackages.value = emptyList()
                if (includeLocked) {
                    mutableLockedPackages.value = emptySet()
                }
                return current
            }
            val locked = mutableLockedPackages.value
            val removed = current.filterNot { it in locked }
            mutableRecentPackages.value = current.filter { it in locked }
            return removed
        }
    }

    /**
     * Resolves the target package for a bottom-bar Quick Switch ("Last App") gesture:
     * - When [currentForegroundPackage] matches the newest entry (`index 0`), returns `index 1`
     *   so the user toggles seamlessly between their two most recent cover apps.
     * - When on the cover home screen (`currentForegroundPackage` is null or non-user), returns
     *   `index 0` to resume the last active cover app.
     */
    fun resolveQuickSwitchTarget(currentForegroundPackage: String?): String? {
        val currentApp = currentForegroundPackage?.trim().takeUnless { it.isNullOrEmpty() }
        val list = mutableRecentPackages.value
        if (list.isEmpty()) return null
        return if (currentApp != null && list.first() == currentApp) {
            list.getOrNull(1)
        } else {
            list.first()
        }
    }

    /** Shows or hides the in-overlay Cover Recents sheet. */
    fun setRecentsSheetVisible(visible: Boolean) {
        mutableIsRecentsSheetVisible.value = visible
    }

    private fun isTrackableRecentApp(packageName: String): Boolean {
        if (packageName.isEmpty()) return false
        if (selfPackageName.isNotEmpty() && packageName == selfPackageName) return false
        if (EXCLUDED_PACKAGE_PREFIXES.any { packageName.startsWith(it) }) return false
        return true
    }

    companion object {
        internal const val MAX_RECENT_APPS = 10

        private val EXCLUDED_PACKAGE_PREFIXES = arrayOf(
            "com.android.systemui",
            "com.samsung.systemui",
            "com.samsung.android.app.aodservice",
            "com.sec.android.app.launcher",
            "com.android.launcher",
            "com.google.android.apps.nexuslauncher",
            "com.tyejaedon.coverscreenos"
        )
    }
}
