package com.tyejaedon.coverscreenos.samsung

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.tyejaedon.coverscreenos.models.AppModel
import com.tyejaedon.coverscreenos.repository.PackageManagerAppScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Clean-room MIT implementation of Samsung MultiStar cover-app allowlist synchronization via
 * `Settings.Secure` (`multistar_setting_repository`, `/` slot index 25).
 *
 * When `WRITE_SECURE_SETTINGS` is held (granted once via Tier 1 Shizuku or Tier 2 Wireless ADB),
 * keeps all installed multi-profile apps plus `com.sec.android.app.launcher,0` synced so apps
 * continue launching natively on the cover display even after a reboot before Shizuku/WADB starts.
 */
object SamsungMultiStarSyncManager {
    private const val TAG = "MultiStarSync"
    const val SECURE_KEY_MULTISTAR_REPO = "multistar_setting_repository"
    const val MULTISTAR_COVER_APPS_SLOT_INDEX = 25
    private const val ONE_UI_LAUNCHER_ENTRY = "com.sec.android.app.launcher,0"

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context.applicationContext,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    internal fun buildSlot26Payload(apps: List<AppModel>): String {
        val entries = LinkedHashSet<String>()
        entries.add(ONE_UI_LAUNCHER_ENTRY)
        apps.forEach { app ->
            val pkg = app.packageName.trim()
            if (pkg.isNotEmpty()) {
                entries.add("$pkg,${app.userId}")
            }
        }
        return entries.joinToString(";")
    }

    internal fun mergeSlot26IntoRepository(existingRaw: String?, slot26Payload: String): String {
        val slots = if (existingRaw.isNullOrEmpty()) {
            mutableListOf()
        } else {
            existingRaw.split("/").toMutableList()
        }
        while (slots.size <= MULTISTAR_COVER_APPS_SLOT_INDEX) {
            slots.add("")
        }
        slots[MULTISTAR_COVER_APPS_SLOT_INDEX] = slot26Payload
        return slots.joinToString("/")
    }

    suspend fun syncNow(
        context: Context,
        repository: PackageManagerAppScannerRepository = PackageManagerAppScannerRepository(context.applicationContext),
    ): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!hasWriteSecureSettings(appContext)) return@withContext false
        val apps = runCatching { repository.scanInstalledApplications(includeIcons = false) }
            .getOrDefault(emptyList())
        if (apps.isEmpty()) return@withContext false

        val payload = buildSlot26Payload(apps)
        runCatching {
            val cr = appContext.contentResolver
            val existing = Settings.Secure.getString(cr, SECURE_KEY_MULTISTAR_REPO)
            val updated = mergeSlot26IntoRepository(existing, payload)
            if (updated == existing) return@runCatching true
            Settings.Secure.putString(cr, SECURE_KEY_MULTISTAR_REPO, updated)
        }.onFailure { error ->
            Log.w(TAG, "MultiStar sync failed: ${error.message}")
        }.getOrDefault(false)
    }
}
