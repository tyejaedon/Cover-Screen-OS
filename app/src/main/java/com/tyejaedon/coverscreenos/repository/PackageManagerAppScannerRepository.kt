package com.tyejaedon.coverscreenos.repository

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import com.tyejaedon.coverscreenos.models.AppModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Repository that queries Android's [LauncherApps] (multi-profile aware: primary, Work Profile,
 * Private Space, Samsung Dual Messenger) with [PackageManager] fallback for user-launchable
 * applications populating the cover-screen app drawer and dock picker.
 *
 * Metadata-only scans (`includeIcons = false`) share a process-wide in-memory TTL cache so repeated
 * opens remain fast without retaining heavy icon [android.graphics.drawable.Drawable] instances.
 *
 * @param context Android context used to access [LauncherApps], [UserManager], and [PackageManager].
 * @param ioDispatcher Dispatcher on which IPC-heavy package queries run (defaults to [Dispatchers.IO]).
 * @param elapsedRealtimeProvider Monotonic clock supplier (injectable for deterministic unit tests).
 */
class PackageManagerAppScannerRepository(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val elapsedRealtimeProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtime() }
            .getOrElse { System.nanoTime() / 1_000_000L }
    }
) {

    /** Process-wide short-lived cache for icon-less app metadata scans. */
    companion object {
        // Cache freshness window (2 minutes) so repeated drawer opens avoid redundant IPC calls.
        private const val APP_SCAN_CACHE_TTL_MS = 120_000L
        // Synchronization monitor protecting cachedApps and cachedAtElapsedMs across coroutine threads.
        private val cacheLock = Any()
        // Shared icon-less app list cached across screens without pinning heavy Drawables in memory.
        @JvmStatic
        private var cachedApps: List<AppModel>? = null
        // Monotonic elapsedRealtime timestamp marking when cachedApps was last refreshed.
        @JvmStatic
        private var cachedAtElapsedMs: Long = 0L

        private val _cacheVersion = kotlinx.coroutines.flow.MutableStateFlow(0L)
        val cacheVersionFlow: kotlinx.coroutines.flow.StateFlow<Long> = _cacheVersion

        /** Clears the shared metadata cache (e.g., on package install/uninstall/profile change). */
        fun invalidateCache() {
            synchronized(cacheLock) {
                cachedApps = null
                cachedAtElapsedMs = 0L
            }
            _cacheVersion.value = _cacheVersion.value + 1L
        }

        /** Extracts the integer Android userId from a [UserHandle] via its Parcel wire representation. */
        internal fun extractUserId(userHandle: UserHandle): Int {
            return runCatching {
                val parcel = Parcel.obtain()
                try {
                    userHandle.writeToParcel(parcel, 0)
                    parcel.setDataPosition(0)
                    parcel.readInt()
                } finally {
                    parcel.recycle()
                }
            }.getOrDefault(0)
        }
    }

    /**
     * Queries installed launcher activities across accessible user profiles via [LauncherApps]
     * (falling back to [PackageManager.queryIntentActivities] when unavailable) and returns
     * deduplicated [AppModel] entries sorted alphabetically by display label.
     */
    suspend fun scanInstalledApplications(includeIcons: Boolean = false): List<AppModel> = withContext(ioDispatcher) {
        val now = elapsedRealtimeProvider()
        if (!includeIcons) {
            synchronized(cacheLock) {
                val apps = cachedApps
                if (apps != null && (now - cachedAtElapsedMs) <= APP_SCAN_CACHE_TTL_MS) {
                    return@withContext apps
                }
            }
        }

        val selfPackageName = runCatching { context.packageName }.getOrNull()
        val multiProfileApps = scanViaLauncherApps(
            includeIcons = includeIcons,
            selfPackageName = selfPackageName
        )

        val scannedApps = if (multiProfileApps != null) {
            multiProfileApps
        } else {
            scanViaPackageManager(
                includeIcons = includeIcons,
                selfPackageName = selfPackageName
            )
        }

        if (!includeIcons) {
            synchronized(cacheLock) {
                cachedApps = scannedApps
                cachedAtElapsedMs = elapsedRealtimeProvider()
            }
        }

        scannedApps
    }

    private fun scanViaLauncherApps(
        includeIcons: Boolean,
        selfPackageName: String?
    ): List<AppModel>? {
        val launcherApps = runCatching {
            context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        }.getOrNull() ?: return null
        val userManager = runCatching {
            context.getSystemService(Context.USER_SERVICE) as? UserManager
        }.getOrNull()
        val myProfile = runCatching { Process.myUserHandle() }.getOrNull()
        val profiles = runCatching { userManager?.userProfiles }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(myProfile)
        if (profiles.isEmpty()) return null

        val primaryUserId = myProfile?.let(::extractUserId) ?: 0
        val collected = mutableListOf<AppModel>()
        val seenKeys = HashSet<String>()

        for (profile in profiles) {
            val userId = extractUserId(profile)
            val isWorkProfile = userId != primaryUserId
            val activities: List<LauncherActivityInfo> = runCatching {
                launcherApps.getActivityList(null, profile)
            }.getOrDefault(emptyList())

            for (info in activities) {
                val component = info.componentName
                val pkg = component.packageName
                if (pkg == selfPackageName) continue

                val dedupKey = "$userId|$pkg|${component.className}"
                if (!seenKeys.add(dedupKey)) continue

                val baseLabel = runCatching { info.label?.toString()?.trim() }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?: pkg
                val displayLabel = if (isWorkProfile) "$baseLabel (Work)" else baseLabel
                val icon = if (includeIcons) {
                    runCatching { info.getBadgedIcon(0) }.getOrNull()
                } else {
                    null
                }

                collected += AppModel(
                    name = displayLabel,
                    packageName = pkg,
                    iconDrawable = icon,
                    userId = userId,
                    componentName = component,
                    isWorkProfile = isWorkProfile
                )
            }
        }

        // If LauncherApps returned nothing (e.g. unstubbed test environment), fall back to PackageManager.
        if (collected.isEmpty()) return null

        return collected.sortedWith(
            compareBy<AppModel, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.name }
                .thenBy { it.userId }
        )
    }

    private fun scanViaPackageManager(
        includeIcons: Boolean,
        selfPackageName: String?
    ): List<AppModel> {
        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val launcherActivities = packageManager.queryIntentActivities(
            launcherIntent,
            PackageManager.ResolveInfoFlags.of(0)
        )
        val defaultIcon = if (includeIcons) packageManager.defaultActivityIcon else null

        return launcherActivities
            .asSequence()
            .mapNotNull { resolveInfo ->
                val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
                val appInfo = activityInfo.applicationInfo ?: return@mapNotNull null
                val packageName = appInfo.packageName
                if (packageName == selfPackageName) return@mapNotNull null

                val resolvedIcon = if (includeIcons) {
                    runCatching {
                        resolveInfo.loadIcon(packageManager)
                    }.getOrElse {
                        runCatching { packageManager.getApplicationIcon(packageName) }
                            .getOrDefault(defaultIcon)
                    }
                } else {
                    null
                }

                val label = runCatching { resolveInfo.loadLabel(packageManager).toString() }
                    .getOrNull()
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: packageManager.getApplicationLabel(appInfo).toString()

                AppModel(
                    name = label,
                    packageName = packageName,
                    iconDrawable = resolvedIcon,
                    userId = 0,
                    componentName = ComponentName(packageName, activityInfo.name),
                    isWorkProfile = false
                )
            }
            .distinctBy { model -> "${model.packageName}|${model.componentName?.className.orEmpty()}" }
            .sortedWith(
                compareBy<AppModel, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.name }
            )
            .toList()
    }
}

