package com.tyejaedon.coverscreenos.adb.pairing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.tyejaedon.coverscreenos.launch.CoverLaunchTransportRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives the 6-digit Wireless Debugging pairing code from [AdbPairingNotificationHelper]'s
 * [RemoteInput] notification action and completes TLS 1.3 + SPAKE2+ pairing in the background
 * without leaving Android Developer Options.
 */
class AdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        val coordinator = CoverLaunchTransportRegistry.getOrCreate(appContext)

        when (action) {
            AdbPairingNotificationHelper.ACTION_CANCEL_PAIRING -> {
                coordinator.stopWirelessPairing()
                AdbPairingNotificationHelper.dismiss(appContext)
            }

            AdbPairingNotificationHelper.ACTION_SUBMIT_PAIRING_CODE -> {
                val bundle = RemoteInput.getResultsFromIntent(intent) ?: return
                val code = bundle.getCharSequence(AdbPairingNotificationHelper.KEY_PAIRING_CODE)
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        AdbPairingNotificationHelper.showPairingPrompt(
                            context = appContext,
                            statusTitle = "Pairing Wireless ADB…",
                            statusText = "Completing TLS 1.3 + SPAKE2+ handshake with local daemon."
                        )
                        val result = coordinator.submitWirelessPairingCode(code)
                        when (result) {
                            is AdbPairingClient.PairingResult.Paired -> {
                                AdbPairingNotificationHelper.showPairingFinished(
                                    context = appContext,
                                    success = true,
                                    message = "Paired with ${result.deviceLabel}. All apps can now launch on your cover screen."
                                )
                            }
                            is AdbPairingClient.PairingResult.Failed -> {
                                AdbPairingNotificationHelper.showPairingPrompt(
                                    context = appContext,
                                    statusTitle = "Pairing didn't match — retry",
                                    statusText = result.reason
                                )
                            }
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
