package com.malamute.ski.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.ui.theme.MalamuteColors

/**
 * Shared 1-row max-difficulty ceiling segmented selector for both RoutePreviewSheet
 * (`MAX + [Tune]`) and Settings (`Rider & Routing`).
 *
 * - Renders a continuous subtle allowed-range backplate across `0..selectedIndex` (`12.dp` radius
 *   concentric inside the `16.dp` outer track via `4.dp` insets).
 * - Draws an elevated active ceiling thumb (`PorcelainSurface` + `1.5.dp` `SegmentedThumbBorderDay`
 *   + `1.5.dp` shadow in Day / `PillBgNight` + `1.5.dp` `SegmentedThumbBorderNight` + `0.dp` in Night)
 *   holding the `18.dp` [DifficultyBadge] and `MAX` (`11.sp` ExtraBold) directly beneath it.
 * - Dims excluded tiers (`selectedIndex + 1..last`) to `0.30f` alpha.
 * - Guarantees `>= 52.dp` height and `>= 48.dp` touch width per segment for both NA (4 tiers) and
 *   EU (5 tiers) on `360.dp` phones at `1.0x` and `1.3x` font scale.
 */
@Composable
fun MaxDifficultySegmentedBar(
    selected: DifficultyTier,
    gradingSystem: GradingSystem,
    onSelect: (DifficultyTier) -> Unit,
    isNight: Boolean,
    modifier: Modifier = Modifier
) {
    val selectableTiers = DifficultyTier.selectableFor(gradingSystem)
    val effectiveSelected = if (selected == DifficultyTier.RED && gradingSystem == GradingSystem.NA) {
        DifficultyTier.BLUE
    } else {
        selected
    }
    val selectedIndex = selectableTiers.indexOf(effectiveSelected)
        .let { idx -> if (idx >= 0) idx else selectableTiers.lastIndex.coerceAtLeast(0) }

    val trackBg = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar
    val trackBorder = if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val allowedBackplateBg = if (isNight) {
        MalamuteColors.PillBgNight.copy(alpha = 0.55f)
    } else {
        MalamuteColors.PorcelainSurface.copy(alpha = 0.62f)
    }
    val allowedHaloColor = if (isNight) MalamuteColors.NightSurface else MalamuteColors.PorcelainSurface
    val thumbBg = if (isNight) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSurface
    val thumbBorder = if (isNight) MalamuteColors.SegmentedThumbBorderNight else MalamuteColors.SegmentedThumbBorderDay
    val thumbTextInk = if (isNight) MalamuteColors.NightInk else MalamuteColors.SlateInk

    val trackShape = MaterialTheme.shapes.medium
    val thumbShape = RoundedCornerShape(12.dp)

    Surface(
        modifier = modifier.defaultMinSize(minHeight = 52.dp),
        shape = trackShape,
        color = trackBg,
        border = BorderStroke(1.dp, trackBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .padding(horizontal = 4.dp)
                .drawBehind {
                    if (selectableTiers.isNotEmpty()) {
                        val segW = size.width / selectableTiers.size.toFloat()
                        val insetY = 4.dp.toPx()
                        val backplateH = (size.height - insetY * 2f).coerceAtLeast(0f)
                        val backplateW = (segW * (selectedIndex + 1)).coerceIn(0f, size.width)
                        val r = 12.dp.toPx()
                        drawRoundRect(
                            color = allowedBackplateBg,
                            topLeft = Offset(0f, insetY),
                            size = Size(backplateW, backplateH),
                            cornerRadius = CornerRadius(r, r)
                        )
                    }
                }
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            selectableTiers.forEachIndexed { idx, tier ->
                val isSelected = idx == selectedIndex
                val isExcluded = idx > selectedIndex
                val cellDesc = "Max difficulty ${tier.displayLabel}"

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(tier) },
                            role = Role.RadioButton
                        )
                        .semantics { contentDescription = cellDesc }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight()
                                .defaultMinSize(minHeight = 44.dp),
                            shape = thumbShape,
                            color = thumbBg,
                            border = BorderStroke(1.5.dp, thumbBorder),
                            shadowElevation = if (isNight) 0.dp else 1.5.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp, vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                            ) {
                                DifficultyBadge(
                                    tier = tier,
                                    gradingSystem = gradingSystem,
                                    size = 18.dp,
                                    haloColor = thumbBg,
                                    isNight = isNight
                                )
                                Text(
                                    text = "MAX",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 11.sp,
                                        lineHeight = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.03.em
                                    ),
                                    color = thumbTextInk,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .alpha(if (isExcluded) 0.30f else 1f)
                                .padding(horizontal = 2.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            DifficultyBadge(
                                tier = tier,
                                gradingSystem = gradingSystem,
                                size = 18.dp,
                                haloColor = if (isExcluded) trackBg else allowedHaloColor,
                                isNight = isNight
                            )
                        }
                    }
                }
            }
        }
    }
}
