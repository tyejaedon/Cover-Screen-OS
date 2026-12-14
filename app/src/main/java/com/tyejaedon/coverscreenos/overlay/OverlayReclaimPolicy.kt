package com.tyejaedon.coverscreenos.overlay

/**
 * Policy governing incoming-call, alarm-alert, and volume-control passthrough and reclaim suppression.
 *
 * Ensures the cover launcher overlay stays suppressed while a dialer/alarm window or
 * active notification is present—plus a short post-signal grace period
 * to absorb transient window transitions—while enforcing hard upper bounds against stuck states.
 */
internal class OverlayReclaimPolicy(
    // Hard upper time limit on call suppression so a missed end-call signal never hides the launcher forever.
    private val incomingCallSuppressionMaxMs: Long,
    // Short grace period after the last call signal so brief screen transitions don't prematurely reclaim.
    private val incomingCallReclaimBlockGraceMs: Long,
    // Hard upper time limit on alarm-alert suppression so a dismissed alarm never hides the launcher forever.
    private val alarmSuppressionMaxMs: Long = 1_800_000L,
    // Short grace period after the last alarm signal before reclaiming.
    private val alarmReclaimBlockGraceMs: Long = 3_000L,
    // Hold duration after the last volume key/window event before restoring the overlay.
    private val volumeControlHoldMs: Long = 3_200L,
    // Hard upper bound on volume-panel suppression even if a system volume dialog sticks.
    private val volumeControlMaxMs: Long = 15_000L,
    // Grace delay after an observed SystemUI volume window closes.
    private val volumeControlWindowExitGraceMs: Long = 350L
) {
    /**
     * Starts or refreshes incoming-call passthrough tracking in [state] for [packageName]
     * at monotonic timestamp [nowElapsedMs].
     */
    fun trackIncomingCallPassthrough(state: OverlaySuppressionState, packageName: String, nowElapsedMs: Long) {
        if (state.incomingCallPassthroughPackage == null) {
            state.incomingCallPassthroughStartedElapsedMs = nowElapsedMs
        }
        state.incomingCallPassthroughPackage = packageName
        state.incomingCallLastSignalElapsedMs = nowElapsedMs
    }

    /**
     * Clears both window-based and notification-based incoming-call passthrough fields
     * on [state], invoking [onDebugLog] if a passthrough session was active.
     */
    fun clearIncomingCallPassthrough(
        state: OverlaySuppressionState,
        reason: String,
        onDebugLog: ((String) -> Unit)? = null
    ) {
        val activePackage = state.incomingCallPassthroughPackage
        if (activePackage != null) {
            onDebugLog?.invoke("incoming_call_passthrough_cleared reason=$reason package=$activePackage")
        }
        state.incomingCallPassthroughPackage = null
        state.incomingCallPassthroughStartedElapsedMs = 0L
        state.incomingCallLastSignalElapsedMs = 0L
        state.callNotificationActive = false
        state.callNotificationPackage = null
        state.callNotificationLastSignalElapsedMs = 0L
    }

    /** Starts or refreshes alarm-alert passthrough tracking in [state] for [packageName]. */
    fun trackAlarmPassthrough(state: OverlaySuppressionState, packageName: String, nowElapsedMs: Long) {
        if (state.alarmPassthroughPackage == null) {
            state.alarmPassthroughStartedElapsedMs = nowElapsedMs
        }
        state.alarmPassthroughPackage = packageName
        state.alarmLastSignalElapsedMs = nowElapsedMs
    }

    /** Clears both window-based and notification-based alarm passthrough fields on [state]. */
    fun clearAlarmPassthrough(
        state: OverlaySuppressionState,
        reason: String,
        onDebugLog: ((String) -> Unit)? = null
    ) {
        val activePackage = state.alarmPassthroughPackage
        if (activePackage != null) {
            onDebugLog?.invoke("alarm_passthrough_cleared reason=$reason package=$activePackage")
        }
        state.alarmPassthroughPackage = null
        state.alarmPassthroughStartedElapsedMs = 0L
        state.alarmLastSignalElapsedMs = 0L
        state.alarmNotificationActive = false
        state.alarmNotificationPackage = null
        state.alarmNotificationLastSignalElapsedMs = 0L
    }

    /** Starts or refreshes volume-control passthrough tracking in [state]. */
    fun trackVolumeControlPassthrough(
        state: OverlaySuppressionState,
        nowElapsedMs: Long,
        fromWindowObservation: Boolean = false
    ) {
        if (state.volumeControlStartedElapsedMs <= 0L) {
            state.volumeControlStartedElapsedMs = nowElapsedMs
        }
        state.volumeControlLastSignalElapsedMs = nowElapsedMs
        if (fromWindowObservation) {
            state.volumeControlWindowObserved = true
            state.volumeControlLastWindowSeenElapsedMs = nowElapsedMs
        }
    }

    /** Clears volume-control passthrough fields on [state]. */
    fun clearVolumeControlPassthrough(state: OverlaySuppressionState) {
        state.volumeControlStartedElapsedMs = 0L
        state.volumeControlLastSignalElapsedMs = 0L
        state.volumeControlWindowObserved = false
        state.volumeControlLastWindowSeenElapsedMs = 0L
    }

    /**
     * Evaluates during resume polling whether overlay suppression must continue for an
     * incoming or ongoing call.
     */
    fun shouldKeepOverlaySuppressedForIncomingCall(
        state: OverlaySuppressionState,
        nowElapsedMs: Long,
        resolveRawForegroundPackage: () -> String?,
        isIncomingCallPackage: (String) -> Boolean,
        onClearPassthrough: (String) -> Unit
    ): Boolean = shouldKeepSignalPassthroughSuppressed(
        passthroughPackage = state.incomingCallPassthroughPackage,
        startedElapsedMs = state.incomingCallPassthroughStartedElapsedMs,
        lastSignalElapsedMs = state.incomingCallLastSignalElapsedMs,
        notificationActive = state.callNotificationActive,
        notificationPackage = state.callNotificationPackage,
        notificationLastSignalElapsedMs = state.callNotificationLastSignalElapsedMs,
        maxSuppressionMs = incomingCallSuppressionMaxMs,
        reclaimBlockGraceMs = incomingCallReclaimBlockGraceMs,
        exitReason = "foreground_exited_call_surface",
        nowElapsedMs = nowElapsedMs,
        resolveRawForegroundPackage = resolveRawForegroundPackage,
        matchesPackage = isIncomingCallPackage,
        updatePackage = { state.incomingCallPassthroughPackage = it },
        updateLastSignal = { state.incomingCallLastSignalElapsedMs = it },
        updateNotificationLastSignal = { state.callNotificationLastSignalElapsedMs = it },
        onClearPassthrough = onClearPassthrough
    )

    /**
     * Synchronous guard checked when an accessibility reclaim signal arrives, returning `true`
     * if an active call surface, call notification, or recent grace window should block reclaim.
     */
    fun shouldBlockReclaimForIncomingCall(
        state: OverlaySuppressionState,
        nowElapsedMs: Long,
        resolveRawForegroundPackage: () -> String?,
        isIncomingCallPackage: (String) -> Boolean
    ): Boolean = shouldBlockSignalReclaim(
        passthroughPackage = state.incomingCallPassthroughPackage,
        lastSignalElapsedMs = state.incomingCallLastSignalElapsedMs,
        notificationActive = state.callNotificationActive,
        notificationLastSignalElapsedMs = state.callNotificationLastSignalElapsedMs,
        reclaimBlockGraceMs = incomingCallReclaimBlockGraceMs,
        nowElapsedMs = nowElapsedMs,
        resolveRawForegroundPackage = resolveRawForegroundPackage,
        matchesPackage = isIncomingCallPackage,
        updatePackage = { state.incomingCallPassthroughPackage = it },
        updateLastSignal = { state.incomingCallLastSignalElapsedMs = it }
    )

    /**
     * Evaluates during resume polling whether overlay suppression must continue for an
     * active firing/ringing alarm or timer alert.
     */
    fun shouldKeepOverlaySuppressedForAlarm(
        state: OverlaySuppressionState,
        nowElapsedMs: Long,
        resolveRawForegroundPackage: () -> String?,
        isAlarmAlertPackage: (String) -> Boolean,
        onClearPassthrough: (String) -> Unit
    ): Boolean = shouldKeepSignalPassthroughSuppressed(
        passthroughPackage = state.alarmPassthroughPackage,
        startedElapsedMs = state.alarmPassthroughStartedElapsedMs,
        lastSignalElapsedMs = state.alarmLastSignalElapsedMs,
        notificationActive = state.alarmNotificationActive,
        notificationPackage = state.alarmNotificationPackage,
        notificationLastSignalElapsedMs = state.alarmNotificationLastSignalElapsedMs,
        maxSuppressionMs = alarmSuppressionMaxMs,
        reclaimBlockGraceMs = alarmReclaimBlockGraceMs,
        exitReason = "foreground_exited_alarm_surface",
        nowElapsedMs = nowElapsedMs,
        resolveRawForegroundPackage = resolveRawForegroundPackage,
        matchesPackage = isAlarmAlertPackage,
        updatePackage = { state.alarmPassthroughPackage = it },
        updateLastSignal = { state.alarmLastSignalElapsedMs = it },
        updateNotificationLastSignal = { state.alarmNotificationLastSignalElapsedMs = it },
        onClearPassthrough = onClearPassthrough
    )

    /**
     * Synchronous guard checked when an accessibility reclaim signal arrives while an alarm alert is active.
     */
    fun shouldBlockReclaimForAlarm(
        state: OverlaySuppressionState,
        nowElapsedMs: Long,
        resolveRawForegroundPackage: () -> String?,
        isAlarmAlertPackage: (String) -> Boolean
    ): Boolean = shouldBlockSignalReclaim(
        passthroughPackage = state.alarmPassthroughPackage,
        lastSignalElapsedMs = state.alarmLastSignalElapsedMs,
        notificationActive = state.alarmNotificationActive,
        notificationLastSignalElapsedMs = state.alarmNotificationLastSignalElapsedMs,
        reclaimBlockGraceMs = alarmReclaimBlockGraceMs,
        nowElapsedMs = nowElapsedMs,
        resolveRawForegroundPackage = resolveRawForegroundPackage,
        matchesPackage = isAlarmAlertPackage,
        updatePackage = { state.alarmPassthroughPackage = it },
        updateLastSignal = { state.alarmLastSignalElapsedMs = it }
    )

    /**
     * Evaluates whether the overlay should stay yielded for an active SystemUI volume slider/panel.
     *
     * If a live volume window is detected on the cover display, suppression extends as long as the
     * window stays open (up to [volumeControlMaxMs]) and releases [volumeControlWindowExitGraceMs]
     * after it disappears; otherwise it holds for [volumeControlHoldMs] from the latest volume signal.
     */
    fun shouldKeepOverlaySuppressedForVolume(
        state: OverlaySuppressionState,
        nowElapsedMs: Long,
        hasActiveVolumeWindow: Boolean
    ): Boolean {
        if (state.volumeControlStartedElapsedMs <= 0L) return false
        if ((nowElapsedMs - state.volumeControlStartedElapsedMs) > volumeControlMaxMs) {
            clearVolumeControlPassthrough(state)
            return false
        }
        if (hasActiveVolumeWindow) {
            state.volumeControlWindowObserved = true
            state.volumeControlLastWindowSeenElapsedMs = nowElapsedMs
            state.volumeControlLastSignalElapsedMs = nowElapsedMs
            return true
        }
        val sinceLastSignalMs = (nowElapsedMs - state.volumeControlLastSignalElapsedMs).coerceAtLeast(0L)
        if (state.volumeControlWindowObserved) {
            val sinceWindowSeenMs = (nowElapsedMs - state.volumeControlLastWindowSeenElapsedMs).coerceAtLeast(0L)
            if (sinceWindowSeenMs <= volumeControlWindowExitGraceMs) {
                return true
            }
            // Also honor a brief hold if a volume key was just pressed before the dialog appeared.
            if (sinceLastSignalMs <= volumeControlWindowExitGraceMs) {
                return true
            }
            clearVolumeControlPassthrough(state)
            return false
        }
        if (sinceLastSignalMs <= volumeControlHoldMs) {
            return true
        }
        clearVolumeControlPassthrough(state)
        return false
    }

    private inline fun shouldKeepSignalPassthroughSuppressed(
        passthroughPackage: String?,
        startedElapsedMs: Long,
        lastSignalElapsedMs: Long,
        notificationActive: Boolean,
        notificationPackage: String?,
        notificationLastSignalElapsedMs: Long,
        maxSuppressionMs: Long,
        reclaimBlockGraceMs: Long,
        exitReason: String,
        nowElapsedMs: Long,
        resolveRawForegroundPackage: () -> String?,
        matchesPackage: (String) -> Boolean,
        updatePackage: (String) -> Unit,
        updateLastSignal: (Long) -> Unit,
        updateNotificationLastSignal: (Long) -> Unit,
        onClearPassthrough: (String) -> Unit
    ): Boolean {
        if (passthroughPackage == null) return false

        if (startedElapsedMs > 0L && (nowElapsedMs - startedElapsedMs) > maxSuppressionMs) {
            onClearPassthrough("max_suppression_elapsed")
            return false
        }

        val foregroundPackage = resolveRawForegroundPackage()
        if (foregroundPackage != null && matchesPackage(foregroundPackage)) {
            updatePackage(foregroundPackage)
            updateLastSignal(nowElapsedMs)
            return true
        }

        if (notificationActive) {
            updateNotificationLastSignal(nowElapsedMs)
            notificationPackage?.let(updatePackage)
            return true
        }

        if ((nowElapsedMs - lastSignalElapsedMs) <= reclaimBlockGraceMs) {
            return true
        }

        if ((nowElapsedMs - notificationLastSignalElapsedMs) <= reclaimBlockGraceMs) {
            return true
        }

        onClearPassthrough(exitReason)
        return false
    }

    private inline fun shouldBlockSignalReclaim(
        passthroughPackage: String?,
        lastSignalElapsedMs: Long,
        notificationActive: Boolean,
        notificationLastSignalElapsedMs: Long,
        reclaimBlockGraceMs: Long,
        nowElapsedMs: Long,
        resolveRawForegroundPackage: () -> String?,
        matchesPackage: (String) -> Boolean,
        updatePackage: (String) -> Unit,
        updateLastSignal: (Long) -> Unit
    ): Boolean {
        if (passthroughPackage == null) return false

        val foregroundPackage = resolveRawForegroundPackage()
        if (foregroundPackage != null && matchesPackage(foregroundPackage)) {
            updatePackage(foregroundPackage)
            updateLastSignal(nowElapsedMs)
            return true
        }

        if (notificationActive) return true

        return (nowElapsedMs - lastSignalElapsedMs) <= reclaimBlockGraceMs ||
            (nowElapsedMs - notificationLastSignalElapsedMs) <= reclaimBlockGraceMs
    }
}

