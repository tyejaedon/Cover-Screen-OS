package com.tyejaedon.coverscreenos.overlay

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Clean-room banking / anti-cheat / DRM accessibility step-aside manager.
 *
 * When `WRITE_SECURE_SETTINGS` is held, temporarily removes Cover-Screen-OS services from
 * `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` while an allowlisted sensitive app is in
 * the foreground, and automatically restores them on exit, screen-off, or service shutdown.
 */
object AccessibilityStepAsideManager {
    private const val TAG = "A11yStepAside"

    @Volatile
    private var suspendedServicesSnapshot: List<String> = emptyList()

    @Volatile
    private var activeStepAsidePackage: String? = null

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isSteppedAside(): Boolean = activeStepAsidePackage != null

    internal fun removePackageServices(enabledRaw: String?, selfPackage: String): Pair<String, List<String>> {
        val entries = enabledRaw
            ?.split(':')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        val removed = entries.filter { it.startsWith("$selfPackage/") }
        val remaining = entries.filterNot { it.startsWith("$selfPackage/") }
        return remaining.joinToString(":") to removed
    }

    internal fun restorePackageServices(enabledRaw: String?, servicesToRestore: List<String>): String {
        val entries = enabledRaw
            ?.split(':')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toMutableList()
            ?: mutableListOf()
        servicesToRestore.forEach { component ->
            if (component.isNotEmpty() && component !in entries) {
                entries.add(component)
            }
        }
        return entries.joinToString(":")
    }

    fun suspendForPackage(context: Context, packageName: String): Boolean {
        val appContext = context.applicationContext
        if (!hasWriteSecureSettings(appContext)) return false
        if (activeStepAsidePackage == packageName) return true
        return runCatching {
            val cr = appContext.contentResolver
            val current = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val (updated, removed) = removePackageServices(current, appContext.packageName)
            if (removed.isEmpty()) return@runCatching false
            suspendedServicesSnapshot = removed
            activeStepAsidePackage = packageName
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)
            true
        }.onFailure { error ->
            Log.w(TAG, "Step-aside suspend failed: ${error.message}")
        }.getOrDefault(false)
    }

    fun restoreIfSuspended(context: Context): Boolean {
        val toRestore = suspendedServicesSnapshot
        if (toRestore.isEmpty() && activeStepAsidePackage == null) return false
        val appContext = context.applicationContext
        if (!hasWriteSecureSettings(appContext)) return false
        return runCatching {
            val cr = appContext.contentResolver
            val current = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val updated = restorePackageServices(current, toRestore)
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)
            suspendedServicesSnapshot = emptyList()
            activeStepAsidePackage = null
            true
        }.onFailure { error ->
            Log.w(TAG, "Step-aside restore failed: ${error.message}")
        }.getOrDefault(false)
    }
}
