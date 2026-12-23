package com.tyejaedon.coverscreenos.ui.theme.oneui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverOverlayPanelBorder
import com.tyejaedon.coverscreenos.ui.theme.LocalCoverPanelCornerRadius
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * Continuous Samsung One UI superellipse ("squircle") [Shape].
 *
 * Unlike circular [RoundedCornerShape] arcs (which have a discontinuous curvature jump where each
 * straight edge meets a 90° circle arc), One UI icons and badges extend the curve tangent smoothly
 * along each edge (`shoulder = r * (1 + smoothness * 0.52f)`) with cubic Bézier control handles,
 * producing authentic Galaxy squircle silhouettes at any [cornerRadius].
 */
@Immutable
class OneUiSquircleShape(
    val cornerRadius: Dp = 14.dp,
    val smoothness: Float = 0.62f
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = size.width
        val h = size.height
        val minHalf = minOf(w, h) * 0.5f
        if (minHalf <= 0f) return Outline.Generic(Path())

        val r = with(density) { cornerRadius.toPx() }.coerceIn(0f, minHalf)
        if (r <= 0.5f) {
            return Outline.Generic(
                Path().apply {
                    moveTo(0f, 0f)
                    lineTo(w, 0f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
            )
        }

        val clampedSmooth = smoothness.coerceIn(0f, 1f)
        // Extend tangent shoulder smoothly along straight edges while capping at midpoint for pure squircles.
        val shoulder = (r * (1f + clampedSmooth * 0.52f)).coerceAtMost(minHalf)
        // Control-point pull matching G2 superellipse curvature (~0.552 circular -> ~0.72 superellipse).
        val handleInset = shoulder * (1f - (0.55228f + clampedSmooth * 0.165f)).coerceIn(0.08f, 0.48f)

        val path = Path().apply {
            moveTo(shoulder, 0f)
            lineTo(w - shoulder, 0f)
            // Top-right superellipse corner
            cubicTo(
                w - handleInset, 0f,
                w, handleInset,
                w, shoulder
            )
            lineTo(w, h - shoulder)
            // Bottom-right superellipse corner
            cubicTo(
                w, h - handleInset,
                w - handleInset, h,
                w - shoulder, h
            )
            lineTo(shoulder, h)
            // Bottom-left superellipse corner
            cubicTo(
                handleInset, h,
                0f, h - handleInset,
                0f, h - shoulder
            )
            lineTo(0f, shoulder)
            // Top-left superellipse corner
            cubicTo(
                0f, handleInset,
                handleInset, 0f,
                shoulder, 0f
            )
            close()
        }
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OneUiSquircleShape) return false
        return cornerRadius == other.cornerRadius && smoothness == other.smoothness
    }

    override fun hashCode(): Int = 31 * cornerRadius.hashCode() + smoothness.hashCode()
}

/**
 * Tier-1 frosted panel: the default surface for dock, notification tiles, compact media
 * cards, and search. Respects the user's custom panel-corner-radius preference by default
 * ([LocalCoverPanelCornerRadius]) rather than forcing the canonical [CoverOneUITokens.radiusPanel]
 * on every caller, and defers to [LocalCoverOverlayPanelBorder] when the user has picked a
 * custom accent so their chosen hue keeps showing up as a panel border.
 */
@Composable
fun Modifier.oneUiPanel(
    shape: Shape = RoundedCornerShape(LocalCoverPanelCornerRadius.current),
    signal: Color? = null,
    hazeState: HazeState? = null,
    blurRadius: Dp = 24.dp
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val borderColor = signal?.copy(alpha = 0.9f)
        ?: LocalCoverOverlayPanelBorder.current
        ?: scheme.outline.copy(alpha = CoverOneUITokens.tier1BorderAlpha)

    val isDark = OneUITheme.colors.isDark
    val hazeTintColor = if (isDark) {
        Color.Black.copy(alpha = 0.40f)
    } else {
        Color.White.copy(alpha = 0.68f)
    }
    val memoizedHazeStyle = remember(blurRadius, isDark) {
        HazeStyle(
            tints = listOf(HazeTint(hazeTintColor)),
            blurRadius = blurRadius,
            noiseFactor = 0.04f
        )
    }

    val fillModifier = if (hazeState != null) {
        Modifier
            .clip(shape)
            .hazeEffect(
                state = hazeState,
                style = memoizedHazeStyle
            )
    } else {
        Modifier
            .clip(shape)
            .background(scheme.surface.copy(alpha = CoverOneUITokens.tier1FillAlpha))
    }

    return this
        .then(fillModifier)
        .border(1.dp, borderColor, shape)
}

/**
 * Solid One UI card surface used when glassmorphism (Haze blur) is disabled.
 */
@Composable
fun Modifier.oneUiSolidPanel(
    shape: Shape = RoundedCornerShape(LocalCoverPanelCornerRadius.current),
    signal: Color? = null,
    surfaceAlpha: Float = 0.95f
): Modifier {
    val colors = OneUITheme.colors
    val borderColor = signal?.copy(alpha = 0.9f)
        ?: LocalCoverOverlayPanelBorder.current
        ?: colors.hairlineBorder

    return this
        .clip(shape)
        .background(colors.cardSurface.copy(alpha = surfaceAlpha))
        .border(1.dp, borderColor, shape)
}

/**
 * Tier-2 elevated, actionable surface: expanded media player, dialogs, bottom-sheet choosers.
 */
@Composable
fun Modifier.oneUiElevatedPanel(
    shape: Shape = RoundedCornerShape(CoverOneUITokens.radiusHero),
    signal: Color? = null
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val borderColor = signal?.copy(alpha = 0.95f)
        ?: LocalCoverOverlayPanelBorder.current
        ?: scheme.outline.copy(alpha = CoverOneUITokens.tier2BorderAlpha)

    return this
        .clip(shape)
        .background(scheme.surface.copy(alpha = CoverOneUITokens.tier2FillAlpha))
        .border(1.dp, borderColor, shape)
}

/**
 * One UI chip/pill: status indicators, mode toggles, suggestion strips.
 */
@Composable
fun Modifier.oneUiChip(
    selected: Boolean = false,
    shape: Shape = RoundedCornerShape(CoverOneUITokens.radiusChip)
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val accent = oneUiEffectiveAccent()

    val fillColor = if (selected) accent.copy(alpha = 0.9f) else scheme.surface.copy(alpha = CoverOneUITokens.tier1FillAlpha)
    val borderColor = if (selected) accent else scheme.outline.copy(alpha = CoverOneUITokens.tier1BorderAlpha)

    return this
        .clip(shape)
        .background(fillColor)
        .border(1.dp, borderColor, shape)
}

/**
 * One UI continuous superellipse ("squircle") icon mask.
 * Scales smoothly with icon size (e.g., 12dp for 40dp notification icons, 14dp–16dp for dock & grid icons).
 */
fun Modifier.oneUiIconSquircle(cornerRadius: Dp = 12.dp, smoothness: Float = 0.62f): Modifier =
    this.clip(OneUiSquircleShape(cornerRadius = cornerRadius, smoothness = smoothness))
