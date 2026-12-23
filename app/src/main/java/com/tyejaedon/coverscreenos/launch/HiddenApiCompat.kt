package com.tyejaedon.coverscreenos.launch

import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe, one-shot initializer granting ART hidden-API reflection access strictly for the
 * Android / Samsung framework classes needed by Tier 1 Shizuku Binder IPC, hotspot state checks,
 * and Samsung cover HAL introspection.
 */
object HiddenApiCompat {
    private const val LOG_TAG = "HiddenApiCompat"
    private val initialized = AtomicBoolean(false)

    private val EXEMPT_PREFIXES = arrayOf(
        "Landroid/app/IActivityTaskManager",
        "Landroid/net/wifi/WifiManager",
        "Lcom/samsung/android/"
    )

    fun ensureExemptions() {
        if (initialized.get()) return
        if (!initialized.compareAndSet(false, true)) return
        runCatching {
            HiddenApiBypass.addHiddenApiExemptions(*EXEMPT_PREFIXES)
        }.onFailure { error ->
            Log.d(LOG_TAG, "HiddenApiBypass skipped (${error.javaClass.simpleName}): ${error.message}")
        }
    }
}
