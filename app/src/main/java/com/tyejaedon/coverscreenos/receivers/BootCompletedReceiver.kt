package com.tyejaedon.coverscreenos.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.tyejaedon.coverscreenos.helpers.ForegroundServiceHelper

/**
 * Manifest-registered [BroadcastReceiver] that restores the Cover-Screen-OS foreground service
 * automatically after device startup (post-credential unlock) or self-package updates.
 *
 * Listens for:
 * - [Intent.ACTION_BOOT_COMPLETED]: Standard boot broadcast after the user unlocks credential-encrypted storage.
 * - [Intent.ACTION_MY_PACKAGE_REPLACED]: Broadcast delivered exclusively to this app after an update.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val shouldStart = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED

        if (!shouldStart) return

        val userManager = context.getSystemService(UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) return

        ForegroundServiceHelper.startForegroundService(context)
    }
}
