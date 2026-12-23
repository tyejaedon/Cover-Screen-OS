package com.tyejaedon.coverscreenos.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.samsung.OneUiHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

// Default touch target height of the bottom gesture strip; kept >= swipe-up threshold for reliable grabs.
internal val BOTTOM_BAR_HEIGHT = 32.dp
// Distance dragged upward inside the bottom strip before Home or Recents hold detection activates.
private val BOTTOM_BAR_SWIPE_UP_THRESHOLD = 24.dp
// Minimum upward distance when accompanied by a fast upward flick velocity.
private val BOTTOM_BAR_MIN_FLICK_UP_DISTANCE = 14.dp
// Upward fling velocity (dp/s) that promotes a short 14..24dp upward flick into a Home gesture.
private val BOTTOM_BAR_FLING_UP_VELOCITY_DPS = 420.dp
// Maximum instantaneous pointer speed (dp/s) allowed when promoting a 260ms hold into Recents.
private val BOTTOM_BAR_MAX_HOLD_DRIFT_SPEED_DPS = 180.dp
// Hysteresis ratio below which a held upward drag cancels its pending Recents/Home state.
private const val HOLD_CANCEL_HYSTERESIS_RATIO = 0.5f
// Distance dragged horizontally along the bottom strip to trigger left/right quick actions.
private val BOTTOM_BAR_HORIZONTAL_THRESHOLD = 36.dp
// Fallback commit distance when the pointer stream is pilfered (ACTION_CANCEL) by a system SPY gesture monitor (~16-18dp).
private val BOTTOM_BAR_CANCEL_COMMIT_THRESHOLD = 8.dp
// Hold duration after swiping up before promoting the gesture from Home flick to Recents overview.
internal const val HOLD_FOR_RECENTS_DELAY_MS = 260L
internal const val HOLD_STATIONARY_POLL_DELAY_MS = 55L

/** Resolved navigation gesture emitted by [BottomBarGestureRecognizer]. */
internal enum class BottomBarGestureResult {
    NONE,
    HOME,
    RECENTS_HOLD,
    SWIPE_LEFT,
    SWIPE_RIGHT
}

/**
 * Pure, deterministic single-pointer gesture state machine for the cover bottom navigation bar.
 *
 * Edge cases handled:
 * 1. **Multi-touch isolation**: Locks onto [primaryPointerId] from the initial down event so a
 *    second finger or palm brush never doubles drag deltas or hijacks release timing.
 * 2. **System SPY pilfer recovery**: Commits an in-progress directional swipe via
 *    [cancelCommitThresholdPx] when Samsung SystemUI's edge monitor pilfers the pointer stream
 *    (`wasPilferedBySystem = true`), while aborting cleanly on non-pilfer window cancellations.
 * 3. **Velocity-aware flick vs stationary hold**: Distinguishes fast short upward flicks (`HOME`)
 *    from stationary upward holds (`RECENTS_HOLD`), and defers Recents promotion while the finger
 *    is still actively moving fast.
 * 4. **Drag-back-down cancellation**: Returning below `swipeUpThresholdPx * 0.5f` cancels both
 *    pending Recents and Home so users can abort a gesture cleanly.
 */
internal class BottomBarGestureRecognizer(
    private val swipeUpThresholdPx: Float,
    private val horizontalThresholdPx: Float,
    private val cancelCommitThresholdPx: Float,
    private val minFlickUpDistancePx: Float,
    private val flingUpVelocityThresholdPxPerSec: Float,
    private val maxHoldDriftSpeedPxPerSec: Float
) {
    var primaryPointerId: PointerId? = null
        private set
    var totalDx: Float = 0f
        private set
    var totalDy: Float = 0f
        private set
    var lockedVerticalUp: Boolean = false
        private set
    var gestureHandled: Boolean = false
        private set
    private var lastSpeedPxPerSec: Float = 0f

    fun onDown(pointerId: PointerId) {
        primaryPointerId = pointerId
        totalDx = 0f
        totalDy = 0f
        lockedVerticalUp = false
        gestureHandled = false
        lastSpeedPxPerSec = 0f
    }

    /**
     * Feeds a delta from [pointerId]. Returns a non-[BottomBarGestureResult.NONE] result only when
     * an immediate horizontal swipe threshold is crossed.
     */
    fun onPointerMove(
        pointerId: PointerId,
        dx: Float,
        dy: Float,
        instantaneousSpeedPxPerSec: Float = 0f
    ): BottomBarGestureResult {
        if (gestureHandled || pointerId != primaryPointerId) return BottomBarGestureResult.NONE
        if (!dx.isFinite() || !dy.isFinite()) return BottomBarGestureResult.NONE

        totalDx += dx
        totalDy += dy
        lastSpeedPxPerSec = instantaneousSpeedPxPerSec.coerceAtLeast(0f)
        lastMoveElapsedMs = android.os.SystemClock.elapsedRealtime()

        if (!lockedVerticalUp && -totalDy >= swipeUpThresholdPx && abs(totalDy) >= abs(totalDx)) {
            lockedVerticalUp = true
        } else if (lockedVerticalUp && -totalDy < swipeUpThresholdPx * HOLD_CANCEL_HYSTERESIS_RATIO) {
            lockedVerticalUp = false
        }

        if (!lockedVerticalUp &&
            abs(totalDx) >= horizontalThresholdPx &&
            abs(totalDx) > abs(totalDy) * 1.25f
        ) {
            gestureHandled = true
            return if (totalDx > 0f) BottomBarGestureResult.SWIPE_RIGHT else BottomBarGestureResult.SWIPE_LEFT
        }

        return BottomBarGestureResult.NONE
    }

    private var lastMoveElapsedMs: Long = 0L

    /**
     * Evaluates whether a held upward gesture should promote to [BottomBarGestureResult.RECENTS_HOLD].
     * Returns `null` if the finger is still actively moving fast (caller should poll briefly),
     * [BottomBarGestureResult.RECENTS_HOLD] when stationary, or [BottomBarGestureResult.NONE]
     * if no longer eligible.
     */
    fun evaluateHoldTimeout(nowElapsedMs: Long = android.os.SystemClock.elapsedRealtime()): BottomBarGestureResult? {
        if (gestureHandled || !lockedVerticalUp) return BottomBarGestureResult.NONE
        val stationaryForMs = (nowElapsedMs - lastMoveElapsedMs).coerceAtLeast(0L)
        if (lastSpeedPxPerSec > maxHoldDriftSpeedPxPerSec && stationaryForMs < 120L) {
            // Finger is still actively sweeping upward; wait briefly for dwell before firing Recents.
            return null
        }
        gestureHandled = true
        return BottomBarGestureResult.RECENTS_HOLD
    }

    /** Finalizes the gesture when [primaryPointerId] lifts cleanly (`velocityY` in px/s, negative = up). */
    fun onPrimaryUp(velocityY: Float): BottomBarGestureResult {
        if (gestureHandled) return BottomBarGestureResult.NONE

        val passesDistance = lockedVerticalUp ||
            (-totalDy >= swipeUpThresholdPx && abs(totalDy) >= abs(totalDx))
        val passesFastFlick = -totalDy >= minFlickUpDistancePx &&
            abs(totalDy) > abs(totalDx) * 1.15f &&
            velocityY <= -flingUpVelocityThresholdPxPerSec

        if (passesDistance || passesFastFlick) {
            gestureHandled = true
            return BottomBarGestureResult.HOME
        }
        return BottomBarGestureResult.NONE
    }

    /**
     * Handles pointer cancellation. When [wasPilferedBySystem] is `true` (e.g., Samsung SystemUI's
     * edge gesture spy pilfered the stream after ~16dp), commits clear directional swipes that
     * passed [cancelCommitThresholdPx]; otherwise aborts without side effects.
     */
    fun onCancel(wasPilferedBySystem: Boolean): BottomBarGestureResult {
        if (gestureHandled || !wasPilferedBySystem) {
            gestureHandled = true
            return BottomBarGestureResult.NONE
        }
        gestureHandled = true
        if (-totalDy >= cancelCommitThresholdPx && abs(totalDy) >= abs(totalDx) * 1.35f) {
            return BottomBarGestureResult.HOME
        }
        val horizontalCancelThreshold = cancelCommitThresholdPx * 1.75f
        if (abs(totalDx) >= horizontalCancelThreshold && abs(totalDx) > abs(totalDy) * 1.4f) {
            return if (totalDx > 0f) BottomBarGestureResult.SWIPE_RIGHT else BottomBarGestureResult.SWIPE_LEFT
        }
        return BottomBarGestureResult.NONE
    }
}

/**
 * Slim bottom-edge navigation pill strip for the cover screen.
 *
 * Hosts touch navigation in two contexts:
 * - Mounted as a narrow `TYPE_ACCESSIBILITY_OVERLAY` bottom strip while a user app is in the foreground.
 * - Embedded along the bottom of the unlocked launcher overlay.
 *
 * Supported gestures:
 * - **Swipe up + release quickly (or fast upward flick)**: [onHomeGesture].
 * - **Swipe up + stationary hold (>= 260 ms)**: [onRecentsGesture].
 * - **Swipe right**: [onSwipeRight] (defaults to [onRecentsGesture]).
 * - **Swipe left**: [onSwipeLeft] (defaults to [onBackGesture]).
 */
@Composable
fun CoverBottomGestureBar(
    onHomeGesture: () -> Unit,
    onRecentsGesture: () -> Unit,
    onBackGesture: () -> Unit,
    modifier: Modifier = Modifier,
    barHeight: Dp = BOTTOM_BAR_HEIGHT,
    pillVisible: Boolean = true,
    hapticsEnabled: Boolean = true,
    onSwipeLeft: (() -> Unit)? = null,
    onSwipeRight: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val swipeUpThresholdPx = with(density) { BOTTOM_BAR_SWIPE_UP_THRESHOLD.toPx() }
    val horizontalThresholdPx = with(density) { BOTTOM_BAR_HORIZONTAL_THRESHOLD.toPx() }
    val cancelCommitThresholdPx = with(density) { BOTTOM_BAR_CANCEL_COMMIT_THRESHOLD.toPx() }
    val minFlickUpDistancePx = with(density) { BOTTOM_BAR_MIN_FLICK_UP_DISTANCE.toPx() }
    val flingUpVelocityPx = with(density) { BOTTOM_BAR_FLING_UP_VELOCITY_DPS.toPx() }
    val maxHoldDriftSpeedPx = with(density) { BOTTOM_BAR_MAX_HOLD_DRIFT_SPEED_DPS.toPx() }

    val latestOnHome by rememberUpdatedState(onHomeGesture)
    val latestOnRecents by rememberUpdatedState(onRecentsGesture)
    val latestOnSwipeLeft by rememberUpdatedState(onSwipeLeft ?: onBackGesture)
    val latestOnSwipeRight by rememberUpdatedState(onSwipeRight ?: onRecentsGesture)
    val latestHapticsEnabled by rememberUpdatedState(hapticsEnabled)

    fun dispatchOutcome(outcome: BottomBarGestureResult) {
        when (outcome) {
            BottomBarGestureResult.NONE -> Unit
            BottomBarGestureResult.HOME -> {
                if (latestHapticsEnabled) {
                    OneUiHaptics.perform(context, OneUiHaptics.Event.CRISP_CLICK, enabled = true)
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                latestOnHome()
            }
            BottomBarGestureResult.RECENTS_HOLD -> {
                if (latestHapticsEnabled) {
                    OneUiHaptics.perform(context, OneUiHaptics.Event.GESTURE_PROMOTE, enabled = true)
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                }
                latestOnRecents()
            }
            BottomBarGestureResult.SWIPE_LEFT -> {
                if (latestHapticsEnabled) {
                    OneUiHaptics.perform(context, OneUiHaptics.Event.CRISP_CLICK, enabled = true)
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                latestOnSwipeLeft()
            }
            BottomBarGestureResult.SWIPE_RIGHT -> {
                if (latestHapticsEnabled) {
                    OneUiHaptics.perform(context, OneUiHaptics.Event.CRISP_CLICK, enabled = true)
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                latestOnSwipeRight()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .semantics { contentDescription = "Cover navigation gesture bar" }
            .pointerInput(
                swipeUpThresholdPx,
                horizontalThresholdPx,
                cancelCommitThresholdPx
            ) {
                val touchSlopPx = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val recognizer = BottomBarGestureRecognizer(
                        swipeUpThresholdPx = swipeUpThresholdPx,
                        horizontalThresholdPx = horizontalThresholdPx,
                        cancelCommitThresholdPx = cancelCommitThresholdPx,
                        minFlickUpDistancePx = minFlickUpDistancePx,
                        flingUpVelocityThresholdPxPerSec = flingUpVelocityPx,
                        maxHoldDriftSpeedPxPerSec = maxHoldDriftSpeedPx
                    )
                    recognizer.onDown(down.id)
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var lastSampleUptimeMs = down.uptimeMillis
                    var holdRecentsJob: Job? = null

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val primaryChange = event.changes.firstOrNull { it.id == down.id }

                            if (primaryChange == null) {
                                holdRecentsJob?.cancel()
                                holdRecentsJob = null
                                dispatchOutcome(recognizer.onCancel(wasPilferedBySystem = false))
                                break
                            }

                            val pilferedExternally = primaryChange.isConsumed && !primaryChange.pressed
                            if (pilferedExternally) {
                                holdRecentsJob?.cancel()
                                holdRecentsJob = null
                                dispatchOutcome(recognizer.onCancel(wasPilferedBySystem = true))
                                break
                            }

                            val delta = primaryChange.positionChange()
                            val dtMs = (primaryChange.uptimeMillis - lastSampleUptimeMs).coerceAtLeast(1L)
                            lastSampleUptimeMs = primaryChange.uptimeMillis
                            val instantSpeedPxPerSec = hypot(delta.x, delta.y) * 1000f / dtMs.toFloat()
                            velocityTracker.addPosition(primaryChange.uptimeMillis, primaryChange.position)

                            val moveResult = recognizer.onPointerMove(
                                pointerId = primaryChange.id,
                                dx = delta.x,
                                dy = delta.y,
                                instantaneousSpeedPxPerSec = instantSpeedPxPerSec
                            )
                            if (abs(recognizer.totalDx) > touchSlopPx || abs(recognizer.totalDy) > touchSlopPx) {
                                primaryChange.consume()
                            }

                            if (moveResult != BottomBarGestureResult.NONE) {
                                holdRecentsJob?.cancel()
                                holdRecentsJob = null
                                dispatchOutcome(moveResult)
                            } else if (!recognizer.gestureHandled) {
                                if (recognizer.lockedVerticalUp) {
                                    if (holdRecentsJob == null) {
                                        holdRecentsJob = coroutineScope.launch {
                                            delay(HOLD_FOR_RECENTS_DELAY_MS)
                                            while (recognizer.lockedVerticalUp && !recognizer.gestureHandled) {
                                                val holdOutcome = recognizer.evaluateHoldTimeout()
                                                if (holdOutcome == null) {
                                                    delay(HOLD_STATIONARY_POLL_DELAY_MS)
                                                } else {
                                                    dispatchOutcome(holdOutcome)
                                                    break
                                                }
                                            }
                                        }
                                    }
                                } else if (holdRecentsJob != null) {
                                    holdRecentsJob.cancel()
                                    holdRecentsJob = null
                                }
                            }

                            if (!primaryChange.pressed) {
                                holdRecentsJob?.cancel()
                                holdRecentsJob = null
                                val velocity = velocityTracker.calculateVelocity()
                                dispatchOutcome(recognizer.onPrimaryUp(velocity.y))
                                break
                            }
                        }
                    } finally {
                        holdRecentsJob?.cancel()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (pillVisible) {
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(4.dp)
                    .background(
                        color = Color.White.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(50)
                    )
                    .border(
                        width = 0.75.dp,
                        color = Color.Black.copy(alpha = 0.32f),
                        shape = RoundedCornerShape(50)
                    )
            )
        }
    }
}
