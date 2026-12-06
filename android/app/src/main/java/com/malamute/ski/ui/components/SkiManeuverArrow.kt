package com.malamute.ski.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType

/**
 * Authored vector directional arrow for Malamute's 56x56 dp Alpenglow maneuver well
 * and 14-16 dp `THEN` sub-banner icon slot.
 */
@Composable
fun SkiManeuverArrow(
    maneuverType: SkiManeuverType,
    modifierKind: SkiManeuverModifier,
    tint: Color,
    modifier: Modifier = Modifier,
    strokeWidthDp: Dp = 3.4.dp
) {
    Canvas(modifier = modifier.size(30.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(
            width = strokeWidthDp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )

        when {
            maneuverType == SkiManeuverType.ARRIVE -> {
                // Target ring + pin point
                val cx = w * 0.50f
                val cy = h * 0.42f
                val r = w * 0.24f
                drawCircle(color = tint, radius = r, center = Offset(cx, cy), style = stroke)
                drawCircle(color = tint, radius = w * 0.08f, center = Offset(cx, cy))
                drawLine(
                    color = tint,
                    start = Offset(cx, cy + r),
                    end = Offset(cx, h * 0.86f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round
                )
            }

            maneuverType == SkiManeuverType.BOARD_LIFT -> {
                // Uphill diagonal lift cable + upward chair glyph
                val p = Path().apply {
                    moveTo(w * 0.18f, h * 0.78f)
                    lineTo(w * 0.80f, h * 0.22f)
                    // Arrowhead at top-right
                    moveTo(w * 0.54f, h * 0.22f)
                    lineTo(w * 0.80f, h * 0.22f)
                    lineTo(w * 0.80f, h * 0.48f)
                    // Subtle carrier bar
                    moveTo(w * 0.42f, h * 0.56f)
                    lineTo(w * 0.42f, h * 0.74f)
                    lineTo(w * 0.60f, h * 0.74f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            maneuverType == SkiManeuverType.UNLOAD_LIFT -> {
                val isLeft = modifierKind == SkiManeuverModifier.LEFT ||
                    modifierKind == SkiManeuverModifier.SLIGHT_LEFT ||
                    modifierKind == SkiManeuverModifier.SHARP_LEFT
                val p = Path()
                if (isLeft) {
                    p.moveTo(w * 0.68f, h * 0.84f)
                    p.lineTo(w * 0.68f, h * 0.44f)
                    p.quadraticTo(w * 0.68f, h * 0.28f, w * 0.52f, h * 0.28f)
                    p.lineTo(w * 0.22f, h * 0.28f)
                    p.moveTo(w * 0.38f, h * 0.14f)
                    p.lineTo(w * 0.20f, h * 0.28f)
                    p.lineTo(w * 0.38f, h * 0.42f)
                } else {
                    p.moveTo(w * 0.32f, h * 0.84f)
                    p.lineTo(w * 0.32f, h * 0.44f)
                    p.quadraticTo(w * 0.32f, h * 0.28f, w * 0.48f, h * 0.28f)
                    p.lineTo(w * 0.78f, h * 0.28f)
                    p.moveTo(w * 0.62f, h * 0.14f)
                    p.lineTo(w * 0.80f, h * 0.28f)
                    p.lineTo(w * 0.62f, h * 0.42f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.STRAIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.84f)
                    lineTo(w * 0.50f, h * 0.18f)
                    moveTo(w * 0.28f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.16f)
                    lineTo(w * 0.72f, h * 0.38f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.30f, h * 0.84f)
                    lineTo(w * 0.30f, h * 0.44f)
                    quadraticTo(w * 0.30f, h * 0.30f, w * 0.44f, h * 0.30f)
                    lineTo(w * 0.78f, h * 0.30f)
                    moveTo(w * 0.60f, h * 0.14f)
                    lineTo(w * 0.80f, h * 0.30f)
                    lineTo(w * 0.60f, h * 0.46f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.70f, h * 0.84f)
                    lineTo(w * 0.70f, h * 0.44f)
                    quadraticTo(w * 0.70f, h * 0.30f, w * 0.56f, h * 0.30f)
                    lineTo(w * 0.22f, h * 0.30f)
                    moveTo(w * 0.40f, h * 0.14f)
                    lineTo(w * 0.20f, h * 0.30f)
                    lineTo(w * 0.40f, h * 0.46f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.SLIGHT_RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.36f, h * 0.84f)
                    lineTo(w * 0.36f, h * 0.54f)
                    lineTo(w * 0.74f, h * 0.20f)
                    moveTo(w * 0.50f, h * 0.20f)
                    lineTo(w * 0.75f, h * 0.19f)
                    lineTo(w * 0.74f, h * 0.44f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.SLIGHT_LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.64f, h * 0.84f)
                    lineTo(w * 0.64f, h * 0.54f)
                    lineTo(w * 0.26f, h * 0.20f)
                    moveTo(w * 0.50f, h * 0.20f)
                    lineTo(w * 0.25f, h * 0.19f)
                    lineTo(w * 0.26f, h * 0.44f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.SHARP_RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.28f, h * 0.84f)
                    lineTo(w * 0.28f, h * 0.34f)
                    quadraticTo(w * 0.28f, h * 0.18f, w * 0.44f, h * 0.24f)
                    lineTo(w * 0.78f, h * 0.58f)
                    moveTo(w * 0.78f, h * 0.34f)
                    lineTo(w * 0.78f, h * 0.59f)
                    lineTo(w * 0.53f, h * 0.59f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.SHARP_LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.72f, h * 0.84f)
                    lineTo(w * 0.72f, h * 0.34f)
                    quadraticTo(w * 0.72f, h * 0.18f, w * 0.56f, h * 0.24f)
                    lineTo(w * 0.22f, h * 0.58f)
                    moveTo(w * 0.22f, h * 0.34f)
                    lineTo(w * 0.22f, h * 0.59f)
                    lineTo(w * 0.47f, h * 0.59f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }

            modifierKind == SkiManeuverModifier.U_TURN -> {
                val p = Path().apply {
                    moveTo(w * 0.28f, h * 0.82f)
                    lineTo(w * 0.28f, h * 0.36f)
                    cubicTo(w * 0.28f, h * 0.14f, w * 0.72f, h * 0.14f, w * 0.72f, h * 0.36f)
                    lineTo(w * 0.72f, h * 0.74f)
                    moveTo(w * 0.54f, h * 0.58f)
                    lineTo(w * 0.72f, h * 0.76f)
                    lineTo(w * 0.90f, h * 0.58f)
                }
                drawPath(path = p, color = tint, style = stroke)
            }
        }
    }
}

fun ferrostarToSkiManeuver(
    type: ManeuverType?,
    modifier: ManeuverModifier?
): Pair<SkiManeuverType, SkiManeuverModifier> {
    val skiType = when (type) {
        ManeuverType.ARRIVE -> SkiManeuverType.ARRIVE
        ManeuverType.FORK -> SkiManeuverType.FORK
        ManeuverType.CONTINUE -> SkiManeuverType.CONTINUE
        ManeuverType.DEPART -> SkiManeuverType.DEPART
        ManeuverType.OFF_RAMP -> SkiManeuverType.UNLOAD_LIFT
        else -> SkiManeuverType.TURN
    }
    val skiMod = when (modifier) {
        ManeuverModifier.SLIGHT_RIGHT -> SkiManeuverModifier.SLIGHT_RIGHT
        ManeuverModifier.RIGHT -> SkiManeuverModifier.RIGHT
        ManeuverModifier.SHARP_RIGHT -> SkiManeuverModifier.SHARP_RIGHT
        ManeuverModifier.U_TURN -> SkiManeuverModifier.U_TURN
        ManeuverModifier.SHARP_LEFT -> SkiManeuverModifier.SHARP_LEFT
        ManeuverModifier.LEFT -> SkiManeuverModifier.LEFT
        ManeuverModifier.SLIGHT_LEFT -> SkiManeuverModifier.SLIGHT_LEFT
        else -> SkiManeuverModifier.STRAIGHT
    }
    return skiType to skiMod
}
