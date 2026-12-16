package com.tyejaedon.coverscreenos.adb.pairing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.tyejaedon.coverscreenos.R

/**
 * Posts and updates the zero-switch Wireless ADB pairing notification featuring a [RemoteInput]
 * action so the user can enter the 6-digit pairing code directly in the notification shade without
 * dismissing Android's Wireless Debugging dialog (which would invalidate the pairing port).
 */
object AdbPairingNotificationHelper {

    const val CHANNEL_ID = "cover_os_adb_pairing"
    const val NOTIFICATION_ID = 4207
    const val ACTION_SUBMIT_PAIRING_CODE = "com.tyejaedon.coverscreenos.action.SUBMIT_ADB_PAIRING_CODE"
    const val ACTION_CANCEL_PAIRING = "com.tyejaedon.coverscreenos.action.CANCEL_ADB_PAIRING"
    const val KEY_PAIRING_CODE = "adb_pairing_code"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Wireless ADB Pairing",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Inline 6-digit code prompt for pairing Wireless Debugging without leaving Developer Options."
        }
        nm.createNotificationChannel(channel)
    }

    /** Starts notification prompt and opens Developer Options so the user can tap Pair device. */
    fun showPairingPromptAndOpenDevOptions(context: Context): Boolean {
        showPairingPrompt(
            context = context,
            statusTitle = "Pair Wireless Debugging",
            statusText = "Open Wireless debugging -> Pair with pairing code, then pull down and tap Enter Code."
        )
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(devIntent)
            true
        }.getOrDefault(false)
    }

    fun showPairingPrompt(
        context: Context,
        statusTitle: String,
        statusText: String
    ) {
        val appContext = context.applicationContext
        ensureChannel(appContext)
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("Enter 6-digit pairing code")
            .build()

        val replyIntent = Intent(appContext, AdbPairingReceiver::class.java).apply {
            action = ACTION_SUBMIT_PAIRING_CODE
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            appContext,
            1,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val cancelIntent = Intent(appContext, AdbPairingReceiver::class.java).apply {
            action = ACTION_CANCEL_PAIRING
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            appContext,
            2,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val enterCodeAction = NotificationCompat.Action.Builder(
            R.drawable.ic_launcher_foreground,
            "Enter 6-digit code",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(statusTitle)
            .setContentText(statusText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(enterCodeAction)
            .addAction(0, "Cancel", cancelPendingIntent)
            .build()

        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    fun showPairingFinished(context: Context, success: Boolean, message: String) {
        val appContext = context.applicationContext
        ensureChannel(appContext)
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(if (success) "Unlimited Cover Apps Ready" else "Wireless ADB Pairing Failed")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    fun dismiss(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIFICATION_ID) }
    }
}
