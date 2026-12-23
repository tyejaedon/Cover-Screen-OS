package com.tyejaedon.coverscreenos.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tyejaedon.coverscreenos.ui.theme.oneui.OneUITheme
import kotlinx.coroutines.delay

/**
 * Computes bounded OLED pixel-shift offsets (in dp) cycling every minute to prevent burn-in.
 */
internal fun computeAodPixelShiftDp(stepIndex: Int): Pair<Int, Int> {
    val cycle = listOf(
        0 to 0,
        4 to 2,
        6 to -3,
        -4 to -4,
        -6 to 2,
        2 to 6,
    )
    return cycle[(stepIndex.coerceAtLeast(0)) % cycle.size]
}

/**
 * Low-power true-black OLED Cover Always-On Display layer with periodic pixel shifting.
 */
@Composable
fun CoverAmbientDisplayLayer(
    timeLabel: String,
    dateLabel: String,
    notificationCount: Int,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var shiftStep by remember { mutableIntStateOf(0) }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(60_000L)
                shiftStep = (shiftStep + 1) % 6
            }
        }
    }

    val (shiftX, shiftY) = computeAodPixelShiftDp(shiftStep)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .offset { IntOffset(shiftX.dp.roundToPx(), shiftY.dp.roundToPx()) }
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = timeLabel,
                style = OneUITheme.typography.displayLarge,
                color = Color.White.copy(alpha = 0.88f),
            )
            Text(
                text = dateLabel,
                style = OneUITheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.62f),
            )
            if (notificationCount > 0) {
                Text(
                    text = "$notificationCount notification${if (notificationCount == 1) "" else "s"}",
                    style = OneUITheme.typography.labelMedium,
                    color = OneUITheme.colors.accent,
                )
            }
        }
    }
}

/**
 * Brief rim-glow overlay triggered when a new non-redacted notification arrives.
 */
@Composable
fun CoverEdgeLightingOverlay(
    triggerKey: Any?,
    accentColor: Color,
    cornerRadiusDp: Int = 24,
    modifier: Modifier = Modifier,
) {
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(triggerKey) {
        if (triggerKey == null) return@LaunchedEffect
        alpha.snapTo(0f)
        alpha.animateTo(0.9f, animationSpec = tween(260))
        delay(1_100L)
        alpha.animateTo(0f, animationSpec = tween(540))
    }

    if (alpha.value > 0.01f) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .border(
                    BorderStroke(3.dp, accentColor.copy(alpha = alpha.value)),
                    shape = RoundedCornerShape(cornerRadiusDp.dp),
                ),
        )
    }
}
