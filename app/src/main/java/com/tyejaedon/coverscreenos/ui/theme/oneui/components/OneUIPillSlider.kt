package com.tyejaedon.coverscreenos.ui.theme.oneui.components

import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RoundedCorner
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import kotlin.math.roundToInt

/**
 * Signature Samsung One UI 8 Pill Slider.
 *
 * Thick 24dp stadium-shaped track ([CircleShape]) with an embedded leading icon inside the active
 * accent track, spring-scaled thumb feedback, and separate [onValueChange] (live preview) vs
 * [onValueChangeFinished] (DataStore/system commit) callbacks to avoid per-pixel I/O churn.
 */
@Composable
fun OneUIPillSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true
) {
    val rangeSpan = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val normalizedFraction = ((value - valueRange.start) / rangeSpan).coerceIn(0f, 1f)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    var isDragging by remember { mutableStateOf(false) }
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    val animatedThumbScale by animateFloatAsState(
        targetValue = if (isDragging) 1.14f else 1f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 400f),
        label = "pillSliderThumbScale"
    )

    val colors = OneUITheme.colors
    val sliderHeight = OneUITheme.dimensions.sliderHeight

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .progressSemantics(value = value, valueRange = valueRange, steps = 0)
            .semantics {
                if (!enabled) disabled()
                setProgress { targetValue ->
                    if (!enabled) return@setProgress false
                    val clamped = targetValue.coerceIn(valueRange.start, valueRange.endInclusive)
                    if (clamped == value) return@setProgress false
                    latestOnValueChange(clamped)
                    latestOnValueChangeFinished?.invoke()
                    true
                }
            }
            .pointerInput(enabled, valueRange, isRtl) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val rawFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val fraction = if (isRtl) 1f - rawFraction else rawFraction
                    val newValue = valueRange.start + fraction * rangeSpan
                    latestOnValueChange(newValue)
                    latestOnValueChangeFinished?.invoke()
                }
            }
            .pointerInput(enabled, valueRange, isRtl) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = {
                        isDragging = false
                        latestOnValueChangeFinished?.invoke()
                    },
                    onDragCancel = {
                        isDragging = false
                        latestOnValueChangeFinished?.invoke()
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val rawFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val fraction = if (isRtl) 1f - rawFraction else rawFraction
                        val newValue = valueRange.start + fraction * rangeSpan
                        latestOnValueChange(newValue)
                    }
                )
            }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(sliderHeight)
                .clip(CircleShape)
                .background(colors.cardSurfaceVariant)
        ) {
            val totalWidth = maxWidth
            val thumbSize = sliderHeight
            // Keep active track at least wide enough to hug the circular thumb cleanly.
            val thumbOffset = ((totalWidth - thumbSize).coerceAtLeast(0.dp) * normalizedFraction)
            val activeWidth = (thumbOffset + thumbSize).coerceAtMost(totalWidth)

            // Active Track (Accent)
            Box(
                modifier = Modifier
                    .width(activeWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (enabled) colors.accent else colors.textSecondary.copy(alpha = 0.4f))
            )

            // Embedded Leading Icon (adaptive contrast when thumb overlaps or track is near 0% in Light Mode)
            if (leadingIcon != null) {
                val iconOverActive = activeWidth >= 26.dp
                val iconTint = if (iconOverActive) {
                    colors.onAccent
                } else if (colors.isDark) {
                    Color.White
                } else {
                    colors.textPrimary.copy(alpha = 0.72f)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 6.dp)
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // Tactile Thumb Indicator (Flush pill handle, strictly bounded within 0..totalWidth-thumbSize)
            Box(
                modifier = Modifier
                    .offset { IntOffset(x = (thumbOffset.value * density).roundToInt(), y = 0) }
                    .size(thumbSize)
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        scaleX = animatedThumbScale
                        scaleY = animatedThumbScale
                    }
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Preview(name = "Light Mode", uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Preview(name = "OLED Dark Mode", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
fun OneUIPillSliderPreview() {
    var sliderVal by remember { mutableFloatStateOf(0.65f) }
    OneUITheme {
        Box(modifier = Modifier.padding(24.dp)) {
            OneUIPillSlider(
                value = sliderVal,
                onValueChange = { sliderVal = it },
                leadingIcon = Icons.Filled.RoundedCorner
            )
        }
    }
}
