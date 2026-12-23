package com.tyejaedon.coverscreenos.helpers

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import com.tyejaedon.coverscreenos.receivers.LockStatusReceiver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Discovers usable secondary displays and publishes the device's keyguard state.
 *
 * Display discovery is based on [DisplayManager], not a hinge sensor. The runtime
 * owns topology listeners and pairs [startLockStatusMonitoring] with
 * [stopLockStatusMonitoring] to release this helper's receiver and polling work.
 */
class CoverDisplayHelper(private val context: Context) {

    private companion object {
        // Backup check every 10s so lock status still catches up if an OEM drops a broadcast.
        private const val LOCK_STATUS_POLL_INTERVAL_MS = 10_000L

        // Screen power modes where the outer cover display is awake or half-awake enough to keep our UI attached.
        private val USABLE_COVER_STATES = intArrayOf(
            Display.STATE_ON,
            Display.STATE_VR,
            Display.STATE_ON_SUSPEND,
            Display.STATE_DOZE
        )
    }

    // Android's screen directory service, used to list attached displays and check their power state.
    private val displayManager: DisplayManager by lazy {
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    }

    // Active broadcast listener catching screen-lock and unlock events from Android.
    @Volatile
    private var lockStatusReceiver: LockStatusReceiver? = null

    // Tracks whether lockStatusReceiver is currently registered so stopping monitoring stays safe and idempotent.
    @Volatile
    private var isLockStatusReceiverRegistered = false

    // Tracks whether the device screen is interactive so background lock polling pauses while asleep.
    @Volatile
    private var isScreenInteractive = true

    // Main-thread scheduler used to run the 10-second fallback lock-status check.
    private val mainHandler: Handler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Handler(Looper.getMainLooper())
    }

    // Repeating task scheduled on mainHandler while monitoring is active; null when stopped.
    private var lockStatusPoller: Runnable? = null

    // Internal mutable lock flag; starts true (locked) so nothing bypasses security before the first read.
    private val _isDeviceLocked = MutableStateFlow(true)
    /** Reactive keyguard lock state updated by [LockStatusReceiver] and fallback polling. */
    val isDeviceLocked: StateFlow<Boolean> = _isDeviceLocked.asStateFlow()

    // Dedicated tracker listening to Jetpack WindowManager for hinge open/close angles.
    private val foldPostureTracker: FoldPostureTracker by lazy {
        FoldPostureTracker(context)
    }
    /** Current physical fold posture reported by Jetpack WindowManager via [FoldPostureTracker]. */
    val foldPosture: StateFlow<CoverFoldPosture>
        get() = foldPostureTracker.posture

    /** Begins collecting Jetpack [androidx.window.layout.WindowLayoutInfo] posture transitions in [scope]. */
    fun startPostureMonitoring(scope: kotlinx.coroutines.CoroutineScope) {
        foldPostureTracker.startMonitoring(scope)
    }

    /** Stops fold posture collection and cancels the underlying tracker job. */
    fun stopPostureMonitoring() {
        foldPostureTracker.stopMonitoring()
    }

    /** Returns true only when the clamshell hinge is [CoverFoldPosture.CLOSED]. */
    fun isPosturePermittedForCover(): Boolean {
        return foldPosture.value == CoverFoldPosture.CLOSED
    }

    /** Test-only hook to override the observed [CoverFoldPosture]. */
    internal fun setPostureForTest(posture: CoverFoldPosture) {
        foldPostureTracker.setPostureForTest(posture)
    }

    /**
     * Returns the first usable non-default display, preferring presentation displays.
     *
     * Candidates must be valid and in ON, VR, ON_SUSPEND, or DOZE state. This
     * tolerates transient power changes during fold/unfold without selecting the
     * default display as a fallback. A secondary display is not necessarily an
     * OEM cover panel; callers must validate the target on supported hardware.
     *
     * @return a usable secondary display, or null when none is available.
     */
    fun getCoverDisplay(): Display? {
        val builtInDisplays = runCatching {
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_BUILT_IN_DISPLAYS)
        }.getOrNull().orEmpty().filter { it.isUsableCoverDisplay() }
        pickPreferredCoverDisplay(builtInDisplays)?.let { return it }

        val presentationDisplays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.isUsableCoverDisplay() }
        pickPreferredCoverDisplay(presentationDisplays)?.let { return it }

        val allDisplays = displayManager.displays.filter { it.isUsableCoverDisplay() }
        return pickPreferredCoverDisplay(allDisplays)
    }

    /**
     * Strictly excludes private, virtual, cast, HDMI, DeX, and screen-sharing displays so the
     * cover overlay never attaches to an external or virtual display (AGENTS.md Rule #2).
     */
    private fun pickPreferredCoverDisplay(candidates: List<Display>): Display? {
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { display ->
            val flags = runCatching { display.flags }.getOrDefault(0)
            val name = runCatching { display.name }.getOrNull().orEmpty().lowercase()
            val isPrivate = (flags and Display.FLAG_PRIVATE) != 0
            val looksExternalOrVirtual = name.contains("virtual") ||
                name.contains("cast") ||
                name.contains("miracast") ||
                name.contains("hdmi") ||
                name.contains("dex") ||
                name.contains("scrcpy") ||
                name.contains("smart view") ||
                name.contains("android auto") ||
                name.contains("simulated") ||
                name.contains("media_projection")
            !isPrivate && !looksExternalOrVirtual
        }
    }

    /** Returns the [Display.getDisplayId] of the active usable cover display, or null if none is ready. */
    fun getCoverDisplayId(): Int? {
        return getCoverDisplay()?.displayId
    }

    /**
     * Registers [LockStatusReceiver] (non-exported) and starts low-frequency fallback polling
     * so [isDeviceLocked] stays synchronized with system keyguard changes.
     */
    @Synchronized
    fun startLockStatusMonitoring() {
        if (isLockStatusReceiverRegistered) {
            _isDeviceLocked.value = LockStatusReceiver.currentLockStatus(context)
            return
        }

        val receiver = LockStatusReceiver { isLocked ->
            _isDeviceLocked.value = isLocked
        }

        _isDeviceLocked.value = LockStatusReceiver.currentLockStatus(context)
        context.registerReceiver(
            receiver,
            LockStatusReceiver.getIntentFilter(),
            Context.RECEIVER_NOT_EXPORTED
        )

        lockStatusReceiver = receiver
        isLockStatusReceiverRegistered = true
        if (isScreenInteractive) {
            startLockStatusPolling()
        }
    }

    /** Unregisters [LockStatusReceiver] and stops the fallback polling runnable if active. */
    @Synchronized
    fun stopLockStatusMonitoring() {
        if (!isLockStatusReceiverRegistered) return

        lockStatusReceiver?.let { receiver ->
            runCatching { context.unregisterReceiver(receiver) }
                .onFailure { error ->
                    Log.w("CoverDisplayHelper", "Failed to unregister lock status receiver: ${error.message}")
                }
        }

        lockStatusReceiver = null
        isLockStatusReceiverRegistered = false
        stopLockStatusPolling()
    }

    /** Pauses fallback lock-status polling while the device screen is off to save wakeups. */
    @Synchronized
    fun setScreenInteractive(interactive: Boolean) {
        isScreenInteractive = interactive
        if (!isLockStatusReceiverRegistered) return
        if (interactive) {
            _isDeviceLocked.value = LockStatusReceiver.currentLockStatus(context)
            startLockStatusPolling()
        } else {
            stopLockStatusPolling()
        }
    }

    /** Returns the latest cached keyguard lock state from [isDeviceLocked]. */
    fun getDisplayLockStatus(): Boolean {
        return isDeviceLocked.value
    }

    /** Synchronously queries [LockStatusReceiver.currentLockStatus], updates [isDeviceLocked], and returns it. */
    fun refreshLockStatus(): Boolean {
        val current = LockStatusReceiver.currentLockStatus(context)
        _isDeviceLocked.value = current
        return current
    }

    /**
     * Evaluates whether this [Display] is a valid non-default panel in an acceptable power state.
     */
    private fun Display.isUsableCoverDisplay(): Boolean {
        // A cover display remains usable across the transient power states a foldable
        // reports while the main panel is changing (STATE_DOZE, STATE_ON_SUSPEND,
        // STATE_VR). Requiring strict STATE_ON caused getCoverDisplay() to briefly
        // return null on every `display_changed:0` tick even when the cover panel
        // was still valid, forcing the overlay into a needless held_hidden cycle.
        return displayId != Display.DEFAULT_DISPLAY && isValid && state in USABLE_COVER_STATES
    }

    /** Formats all displays currently reported by [DisplayManager] for diagnostic logging. */
    fun describeDisplays(): String {
        return displayManager.displays.joinToString(prefix = "[", postfix = "]") { display ->
            "id=${display.displayId},state=${display.state}(${stateName(display.state)}),valid=${display.isValid}"
        }
    }

    /** Formats the current state and validity of [displayId] for diagnostic logging. */
    fun describeDisplayState(displayId: Int?): String {
        val id = displayId ?: return "state=none"
        val display = runCatching { displayManager.getDisplay(id) }.getOrNull() ?: return "id=$id,missing"
        return "id=$id,state=${display.state}(${stateName(display.state)}),valid=${display.isValid}"
    }

    /** Maps [Display] power-state constants to readable names for diagnostic output. */
    private fun stateName(state: Int): String = when (state) {
        Display.STATE_OFF -> "OFF"
        Display.STATE_ON -> "ON"
        Display.STATE_DOZE -> "DOZE"
        Display.STATE_DOZE_SUSPEND -> "DOZE_SUSPEND"
        Display.STATE_VR -> "VR"
        Display.STATE_ON_SUSPEND -> "ON_SUSPEND"
        Display.STATE_UNKNOWN -> "UNKNOWN"
        else -> "UNMAPPED_$state"
    }


    /** Starts the periodic main-thread runnable that polls keyguard state every 10 seconds. */
    private fun startLockStatusPolling() {
        if (lockStatusPoller != null) return

        // Receiver updates remain primary; this low-frequency poll is a fallback for OEM edge cases.
        val poller = object : Runnable {
            override fun run() {
                _isDeviceLocked.value = LockStatusReceiver.currentLockStatus(context)
                mainHandler.postDelayed(this, LOCK_STATUS_POLL_INTERVAL_MS)
            }
        }

        lockStatusPoller = poller
        mainHandler.post(poller)
    }

    /** Cancels any pending lock-status polling callbacks on [mainHandler]. */
    private fun stopLockStatusPolling() {
        lockStatusPoller?.let { mainHandler.removeCallbacks(it) }
        lockStatusPoller = null
    }
}