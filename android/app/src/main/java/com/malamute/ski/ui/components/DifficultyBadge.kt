package com.malamute.ski.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.malamute.ski.R
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.ui.theme.MalamuteColors

/**
 * Resolves the Dolomiti Alpenglow semantic trail color for a given [RawDifficulty],
 * [GradingSystem], and lighting mode.
 *
 * In [GradingSystem.NA], OSM intermediate (`RawDifficulty.RED`) renders as Trail Blue.
 */
fun difficultyFillColor(
    raw: RawDifficulty,
    gradingSystem: GradingSystem,
    isNight: Boolean = false
): Color = when (raw) {
    RawDifficulty.GREEN -> if (isNight) MalamuteColors.TrailGreenNight else MalamuteColors.TrailGreen
    RawDifficulty.BLUE -> if (isNight) MalamuteColors.TrailBlueNight else MalamuteColors.TrailBlue
    RawDifficulty.RED -> if (gradingSystem == GradingSystem.NA) {
        if (isNight) MalamuteColors.TrailBlueNight else MalamuteColors.TrailBlue
    } else {
        if (isNight) MalamuteColors.TrailRedEuNight else MalamuteColors.TrailRedEu
    }
    RawDifficulty.BLACK, RawDifficulty.DOUBLE_BLACK ->
        if (isNight) MalamuteColors.TrailBlackNight else MalamuteColors.TrailBlack
    RawDifficulty.SNOW_PARK -> MalamuteColors.TrailParkOrange
    RawDifficulty.LIFT -> if (isNight) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate
    RawDifficulty.WALK -> if (isNight) MalamuteColors.NightInkSecondary else MalamuteColors.SlateInkSecondary
}

fun difficultyTierToRaw(tier: DifficultyTier): RawDifficulty = when (tier) {
    DifficultyTier.GREEN -> RawDifficulty.GREEN
    DifficultyTier.BLUE -> RawDifficulty.BLUE
    DifficultyTier.RED -> RawDifficulty.RED
    DifficultyTier.BLACK -> RawDifficulty.BLACK
    DifficultyTier.DOUBLE_BLACK -> RawDifficulty.DOUBLE_BLACK
    DifficultyTier.SNOW_PARK -> RawDifficulty.SNOW_PARK
}

/**
 * Dual-continent ski difficulty vector emblem with a crisp 2dp keyline halo (Keyline Halo Rule).
 *
 * - NA: Green Circle, Blue Square (3dp rounded; also used when `raw == RawDifficulty.RED`),
 *   Black Diamond, side-by-side Double-Black Diamonds, Terrain Park Orange Oval.
 * - EU: Circular numbered piste disc with centered bold white tabular [pisteRef].
 */
@Composable
fun DifficultyBadge(
    difficulty: RawDifficulty,
    gradingSystem: GradingSystem,
    modifier: Modifier = Modifier,
    pisteRef: String = "",
    size: Dp = 22.dp,
    haloColor: Color = MalamuteColors.PorcelainSurface,
    isNight: Boolean = false
) {
    val fillColor = difficultyFillColor(difficulty, gradingSystem, isNight)
    val isNaDoubleBlack = gradingSystem == GradingSystem.NA && difficulty == RawDifficulty.DOUBLE_BLACK
    val badgeWidth = if (isNaDoubleBlack) size * 1.38f else size
    val a11yLabel = when (difficulty) {
        RawDifficulty.LIFT -> "Lift"
        RawDifficulty.WALK -> "Walk"
        else -> {
            val tier = difficulty.toRiderTier(gradingSystem)
            if (gradingSystem == GradingSystem.EU && pisteRef.isNotBlank()) {
                "${tier.displayLabel} piste $pisteRef"
            } else {
                "${tier.displayLabel} difficulty"
            }
        }
    }

    Box(
        modifier = modifier
            .size(width = badgeWidth, height = size)
            .semantics { contentDescription = a11yLabel },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = badgeWidth, height = size)) {
            val haloPx = 2.dp.toPx()
            val inset = haloPx / 2f

            when {
                gradingSystem == GradingSystem.EU &&
                    difficulty != RawDifficulty.LIFT &&
                    difficulty != RawDifficulty.WALK &&
                    difficulty != RawDifficulty.SNOW_PARK -> {
                    val radius = (minOf(this.size.width, this.size.height) - haloPx) / 2f
                    val center = Offset(this.size.width / 2f, this.size.height / 2f)
                    drawCircle(color = fillColor, radius = radius, center = center)
                    drawCircle(
                        color = haloColor,
                        radius = radius,
                        center = center,
                        style = Stroke(width = haloPx)
                    )
                }

                difficulty == RawDifficulty.GREEN -> {
                    val radius = (minOf(this.size.width, this.size.height) - haloPx) / 2f
                    val center = Offset(this.size.width / 2f, this.size.height / 2f)
                    drawCircle(color = fillColor, radius = radius, center = center)
                    drawCircle(
                        color = haloColor,
                        radius = radius,
                        center = center,
                        style = Stroke(width = haloPx)
                    )
                }

                difficulty == RawDifficulty.WALK -> {
                    // Distinct footpath connector pill with stepping dots (never uses Beginner Green's Circle)
                    val pillTop = inset + this.size.height * 0.20f
                    val pillHeight = (this.size.height - haloPx) * 0.60f
                    val pillSize = Size(this.size.width - haloPx, pillHeight)
                    val corner = CornerRadius(pillHeight / 2f, pillHeight / 2f)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(inset, pillTop),
                        size = pillSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = haloColor,
                        topLeft = Offset(inset, pillTop),
                        size = pillSize,
                        cornerRadius = corner,
                        style = Stroke(width = haloPx)
                    )
                    val cy = this.size.height / 2f
                    val dotR = (this.size.height * 0.085f).coerceAtLeast(1.2f)
                    val dotColor = if (isNight) MalamuteColors.NightCanvas else Color.White
                    for (fx in floatArrayOf(0.30f, 0.50f, 0.70f)) {
                        drawCircle(color = dotColor, radius = dotR, center = Offset(this.size.width * fx, cy))
                    }
                }

                difficulty == RawDifficulty.BLUE || difficulty == RawDifficulty.RED -> {
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    val rectSize = Size(this.size.width - haloPx, this.size.height - haloPx)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(inset, inset),
                        size = rectSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = haloColor,
                        topLeft = Offset(inset, inset),
                        size = rectSize,
                        cornerRadius = corner,
                        style = Stroke(width = haloPx)
                    )
                }

                difficulty == RawDifficulty.BLACK -> {
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    val r = (minOf(this.size.width, this.size.height) - haloPx * 1.4f) / 2f
                    val diamond = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    drawPath(path = diamond, color = fillColor)
                    drawPath(
                        path = diamond,
                        color = haloColor,
                        style = Stroke(width = haloPx, join = StrokeJoin.Round)
                    )
                }

                difficulty == RawDifficulty.DOUBLE_BLACK -> {
                    val cy = this.size.height / 2f
                    val ry = (this.size.height - haloPx * 1.4f) / 2f
                    val rx = (this.size.width - haloPx * 1.4f) * 0.28f
                    val leftCx = haloPx * 0.8f + rx
                    val rightCx = this.size.width - haloPx * 0.8f - rx

                    fun drawDiamondAt(cx: Float) {
                        val p = Path().apply {
                            moveTo(cx, cy - ry)
                            lineTo(cx + rx, cy)
                            lineTo(cx, cy + ry)
                            lineTo(cx - rx, cy)
                            close()
                        }
                        drawPath(path = p, color = fillColor)
                        drawPath(
                            path = p,
                            color = haloColor,
                            style = Stroke(width = haloPx, join = StrokeJoin.Round)
                        )
                    }
                    drawDiamondAt(leftCx)
                    drawDiamondAt(rightCx)
                }

                difficulty == RawDifficulty.SNOW_PARK -> {
                    val ovalTop = inset + this.size.height * 0.14f
                    val ovalHeight = (this.size.height - haloPx) * 0.72f
                    val ovalSize = Size(this.size.width - haloPx, ovalHeight)
                    val corner = CornerRadius(ovalHeight / 2f, ovalHeight / 2f)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(inset, ovalTop),
                        size = ovalSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = haloColor,
                        topLeft = Offset(inset, ovalTop),
                        size = ovalSize,
                        cornerRadius = corner,
                        style = Stroke(width = haloPx)
                    )
                }

                difficulty == RawDifficulty.LIFT -> {
                    val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    val rectSize = Size(this.size.width - haloPx, this.size.height - haloPx)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(inset, inset),
                        size = rectSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = haloColor,
                        topLeft = Offset(inset, inset),
                        size = rectSize,
                        cornerRadius = corner,
                        style = Stroke(width = haloPx)
                    )
                }
            }
        }

        if (difficulty == RawDifficulty.LIFT) {
            Icon(
                painter = painterResource(R.drawable.ms_gondola_lift),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.68f)
            )
        } else if (gradingSystem == GradingSystem.EU &&
            difficulty != RawDifficulty.WALK &&
            difficulty != RawDifficulty.SNOW_PARK
        ) {
            val discText = when {
                pisteRef.isNotBlank() -> pisteRef.trim().take(3)
                difficulty == RawDifficulty.DOUBLE_BLACK -> "2×"
                else -> "·"
            }
            val textColor = if (isNight && (difficulty == RawDifficulty.BLACK || difficulty == RawDifficulty.DOUBLE_BLACK)) {
                MalamuteColors.NightCanvas
            } else {
                Color.White
            }
            // Keep glyph strictly fitted inside the circular EU piste disc regardless of system fontScale
            val fittedSp = with(LocalDensity.current) {
                val factor = if (discText.length >= 3) 0.34f else if (discText.length == 2) 0.42f else 0.48f
                (size * factor).toSp()
            }
            Text(
                text = discText,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = fittedSp,
                    lineHeight = fittedSp,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}

@Composable
fun DifficultyBadge(
    tier: DifficultyTier,
    gradingSystem: GradingSystem,
    modifier: Modifier = Modifier,
    pisteRef: String = "",
    size: Dp = 22.dp,
    haloColor: Color = MalamuteColors.PorcelainSurface,
    isNight: Boolean = false
) {
    DifficultyBadge(
        difficulty = difficultyTierToRaw(tier),
        gradingSystem = gradingSystem,
        modifier = modifier,
        pisteRef = pisteRef,
        size = size,
        haloColor = haloColor,
        isNight = isNight
    )
}
