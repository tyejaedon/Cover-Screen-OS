package com.tyejaedon.coverscreenos.helpers

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.tyejaedon.coverscreenos.samsung.SamsungCoverHalBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * Physical fold posture of a clamshell foldable device.
 */
enum class CoverFoldPosture {
    /**
     * Clamshell is completely closed. The outer cover display is active.
     */
    CLOSED,

    /**
     * Clamshell hinge is partially opened (Flex Mode, ~28° to 155°).
     * The cover screen must suppress itself to prevent phantom touches and save power.
     */
    HALF_FOLDED,

    /**
     * Device is fully unfolded (~155°..180° flat). The inner primary display is active.
     */
    FLAT
}

/**
 * Tracks physical folding postures across three complementary hardware/framework layers:
 *
 * 1. **Hardware Hinge Angle HAL (`Sensor.TYPE_HINGE_ANGLE`)**: Works directly inside non-visual
 *    services (`ForegroundService`) without requiring `SYSTEM_ALERT_WINDOW` or an Activity UI
 *    context, delivering real-time hinge degrees (`0f..180f`) with directional hysteresis.
 * 2. **Jetpack WindowManager (`WindowInfoTracker` / `FoldingFeature`)**: Attached when a UI
 *    context or explicit test [windowInfoTracker] is supplied.
 * 3. **Samsung `SemWindowManager.isFolded()` HAL probe**: Used as an initial seed on One UI
 *    firmware before the first sensor or window callback fires.
 */
class FoldPostureTracker(
    private val context: Context,
    private val windowInfoTracker: WindowInfoTracker? = null,
    private val sensorManagerOverride: SensorManager? = null
) {

    private val _posture = MutableStateFlow(CoverFoldPosture.CLOSED)
    /** Reactive stream of the device's current [CoverFoldPosture]. */
    val posture: StateFlow<CoverFoldPosture> = _posture.asStateFlow()

    private val _hingeAngleDegrees = MutableStateFlow<Float?>(null)
    /** Latest raw hardware hinge angle in degrees (`0f` closed .. `180f` flat), or `null` if unavailable. */
    val hingeAngleDegrees: StateFlow<Float?> = _hingeAngleDegrees.asStateFlow()

    private var trackingJob: Job? = null
    private var activeSensorListener: SensorEventListener? = null

    /**
     * Starts listening for hardware hinge sensor events and (when supported by [context] or
     * [windowInfoTracker]) Jetpack WindowManager [WindowLayoutInfo] emissions inside [scope].
     */
    fun startMonitoring(scope: CoroutineScope) {
        if (trackingJob?.isActive == true) return
        stopMonitoring()

        // Seed initial state from Samsung SemWindowManager if running on One UI hardware.
        SamsungCoverHalBridge.querySemFoldedState()?.let { isFolded ->
            _posture.value = if (isFolded) CoverFoldPosture.CLOSED else CoverFoldPosture.FLAT
        }

        val sensorListenerRegistered = registerHingeAngleSensorIfAvailable()

        trackingJob = scope.launch {
            try {
                // WindowInfoTracker requires either an injected test tracker or a visual UI context.
                if (windowInfoTracker != null || context.isUiContext) {
                    val tracker = windowInfoTracker ?: WindowInfoTracker.getOrCreate(context)
                    tracker.windowLayoutInfo(context)
                        .catch { e ->
                            Log.w(TAG, "WindowLayoutInfo flow error; relying on hinge sensor / CLOSED fallback", e)
                            if (!sensorListenerRegistered) {
                                _posture.value = CoverFoldPosture.CLOSED
                            }
                        }
                        .collect { layoutInfo ->
                            // Only let WindowInfoTracker override posture when no live hardware hinge angle is driving it,
                            // or when an explicit WindowInfoTracker was injected (unit tests / UI hosts).
                            if (windowInfoTracker != null || _hingeAngleDegrees.value == null) {
                                updatePosture(computePosture(layoutInfo), source = "window_info")
                            }
                        }
                } else if (sensorListenerRegistered) {
                    // Non-UI context (ForegroundService): keep coroutine suspended so finally does not
                    // immediately unregister Sensor.TYPE_HINGE_ANGLE.
                    kotlinx.coroutines.awaitCancellation()
                } else {
                    Log.d(TAG, "Non-UI context without TYPE_HINGE_ANGLE sensor; using display/Sem fold signals")
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "Could not attach WindowInfoTracker; relying on hardware hinge sensor", t)
                if (sensorListenerRegistered) {
                    kotlinx.coroutines.awaitCancellation()
                }
            } finally {
                unregisterHingeAngleSensor()
            }
        }
    }

    /**
     * Stops monitoring and releases sensor and coroutine resources.
     */
    fun stopMonitoring() {
        unregisterHingeAngleSensor()
        trackingJob?.cancel()
        trackingJob = null
    }

    private fun registerHingeAngleSensorIfAvailable(): Boolean {
        return runCatching {
            val sensorManager = sensorManagerOverride
                ?: context.getSystemService(SensorManager::class.java)
                ?: return false
            val hingeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) ?: return false
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent?) {
                    val angle = event?.values?.firstOrNull() ?: return
                    if (!angle.isFinite()) return
                    onHingeAngleSample(angle)
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            val registered = sensorManager.registerListener(
                listener,
                hingeSensor,
                SensorManager.SENSOR_DELAY_NORMAL
            )
            if (registered) {
                activeSensorListener = listener
            }
            registered
        }.getOrDefault(false)
    }

    private fun unregisterHingeAngleSensor() {
        val listener = activeSensorListener ?: return
        activeSensorListener = null
        runCatching {
            val sensorManager = sensorManagerOverride ?: context.getSystemService(SensorManager::class.java)
            sensorManager?.unregisterListener(listener)
        }
    }

    /** Processes a hardware hinge angle sample (`0f..180f`) with hysteresis against micro-wobble. */
    internal fun onHingeAngleSample(angleDegrees: Float) {
        if (!angleDegrees.isFinite()) return
        val clamped = angleDegrees.coerceIn(0f, 180f)
        _hingeAngleDegrees.value = clamped
        val next = computePostureFromHingeAngle(clamped, current = _posture.value)
        updatePosture(next, source = "hinge_hal(${clamped.toInt()}deg)")
    }

    private fun updatePosture(newPosture: CoverFoldPosture, source: String) {
        if (_posture.value != newPosture) {
            Log.d(TAG, "Fold posture changed ($source): ${_posture.value} -> $newPosture")
            _posture.value = newPosture
        }
    }

    /**
     * Maps a raw hardware hinge angle in degrees (`0f` = shut, `180f` = flat) to [CoverFoldPosture]
     * using hysteresis bands so hinge vibration around `28°` or `155°` never chatters.
     */
    fun computePostureFromHingeAngle(
        angleDegrees: Float,
        current: CoverFoldPosture = _posture.value
    ): CoverFoldPosture {
        val angle = angleDegrees.coerceIn(0f, 180f)
        return when (current) {
            CoverFoldPosture.CLOSED -> when {
                angle >= FLAT_OPEN_THRESHOLD_DEG -> CoverFoldPosture.FLAT
                angle >= HALF_OPEN_THRESHOLD_DEG -> CoverFoldPosture.HALF_FOLDED
                else -> CoverFoldPosture.CLOSED
            }
            CoverFoldPosture.HALF_FOLDED -> when {
                angle <= CLOSED_HYSTERESIS_DEG -> CoverFoldPosture.CLOSED
                angle >= FLAT_OPEN_THRESHOLD_DEG -> CoverFoldPosture.FLAT
                else -> CoverFoldPosture.HALF_FOLDED
            }
            CoverFoldPosture.FLAT -> when {
                angle <= CLOSED_HYSTERESIS_DEG -> CoverFoldPosture.CLOSED
                angle <= FLAT_CLOSE_HYSTERESIS_DEG -> CoverFoldPosture.HALF_FOLDED
                else -> CoverFoldPosture.FLAT
            }
        }
    }

    /**
     * Evaluates [WindowLayoutInfo] to deduce posture from the first [FoldingFeature] in
     * `displayFeatures`.
     */
    fun computePosture(layoutInfo: WindowLayoutInfo): CoverFoldPosture {
        val foldingFeature = layoutInfo.displayFeatures
            .filterIsInstance<FoldingFeature>()
            .firstOrNull()

        return when {
            foldingFeature == null -> CoverFoldPosture.CLOSED
            foldingFeature.state == FoldingFeature.State.HALF_OPENED -> CoverFoldPosture.HALF_FOLDED
            foldingFeature.state == FoldingFeature.State.FLAT -> CoverFoldPosture.FLAT
            else -> CoverFoldPosture.CLOSED
        }
    }

    /**
     * Sets posture manually for unit testing.
     */
    internal fun setPostureForTest(newPosture: CoverFoldPosture) {
        _posture.value = newPosture
    }

    companion object {
        private const val TAG = "FoldPostureTracker"
        internal const val HALF_OPEN_THRESHOLD_DEG = 28f
        internal const val CLOSED_HYSTERESIS_DEG = 24f
        internal const val FLAT_OPEN_THRESHOLD_DEG = 155f
        internal const val FLAT_CLOSE_HYSTERESIS_DEG = 148f
    }
}
