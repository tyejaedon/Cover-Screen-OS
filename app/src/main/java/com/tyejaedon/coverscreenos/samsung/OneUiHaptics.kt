package com.tyejaedon.coverscreenos.samsung

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Samsung One UI 8 crisp linear-actuator haptic feedback helper.
 *
 * Uses Android 14+ (`minSdk = 34`) [VibratorManager] and [VibrationEffect.Composition] hardware
 * primitives (`PRIMITIVE_LOW_TICK`, `PRIMITIVE_TICK`, `PRIMITIVE_CLICK`, `PRIMITIVE_QUICK_RISE`)
 * when supported by the device's haptic HAL, falling back to predefined [VibrationEffect] waveforms.
 */
object OneUiHaptics {

    enum class Event {
        /** Subtle detent tick when scrubbing sliders, page indicators, or crossing a swipe threshold. */
        DETENT_TICK,
        /** Crisp button/tile click for Quick Settings toggles, navigation actions, and chip taps. */
        CRISP_CLICK,
        /** Distinct spring promotion pulse when swipe-up hold promotes to Recents or long-press activates. */
        GESTURE_PROMOTE,
        /** Clean dismissal snap when swiping away a notification or recent task card. */
        DISMISS_COMMIT
    }

    /** Performs a tactile One UI haptic pulse when [enabled] is `true`. Safe no-op on emulators/missing HAL. */
    fun perform(context: Context, event: Event, enabled: Boolean = true) {
        if (!enabled) return
        runCatching {
            val vibrator = resolveVibrator(context) ?: return
            if (!vibrator.hasVibrator()) return

            val effect = buildEffect(vibrator, event)
            val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
            vibrator.vibrate(effect, attrs)
        }
    }

    private fun resolveVibrator(context: Context): Vibrator? {
        val manager = context.getSystemService(VibratorManager::class.java)
        return manager?.defaultVibrator ?: context.getSystemService(Vibrator::class.java)
    }

    internal fun buildEffect(vibrator: Vibrator, event: Event): VibrationEffect {
        return when (event) {
            Event.DETENT_TICK -> {
                if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)) {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.55f)
                        .compose()
                } else if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.45f)
                        .compose()
                } else {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                }
            }
            Event.CRISP_CLICK -> {
                if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)) {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f)
                        .compose()
                } else {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                }
            }
            Event.GESTURE_PROMOTE -> {
                if (vibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                        VibrationEffect.Composition.PRIMITIVE_CLICK
                    )
                ) {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.55f)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f, 18)
                        .compose()
                } else {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                }
            }
            Event.DISMISS_COMMIT -> {
                if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.78f)
                        .compose()
                } else {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                }
            }
        }
    }
}
