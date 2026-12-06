package com.malamute.ski.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.malamute.ski.ui.theme.MalamuteColors

data class SegmentedOption<T>(
    val value: T,
    val label: String
)

/**
 * Shared Material 3 Expressive segmented control:
 * - Standard (`compact = false`): `52.dp` minHeight, `16.dp` outer / `12.dp` thumb (`44.dp` thumb inside `4.dp` vertical inset)
 * - Compact (`compact = true`): `48.dp` minHeight, `12.dp` outer / `8.dp` thumb (`40.dp` thumb inside `4.dp` vertical inset)
 * - Full-opacity `1.dp` track outline (`SlateOutline`/`NightOutline`), tabular numbers, and clean Light/Dark contrast tokens.
 */
@Composable
fun <T> MalamuteSegmentedControl(
    options: List<SegmentedOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    isDark: Boolean = isSystemInDarkTheme(),
    role: Role = Role.RadioButton
) {
    val trackShape = if (compact) RoundedCornerShape(12.dp) else MaterialTheme.shapes.medium
    val thumbShape = if (compact) MaterialTheme.shapes.small else RoundedCornerShape(12.dp)

    val trackBg = if (isDark) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar
    val trackBorder = if (isDark) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val selectedThumbColor = if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSurface
    val selectedThumbBorder = if (isDark) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val selectedTextColor = if (isDark) MalamuteColors.NightInk else MalamuteColors.SlateInk
    val unselectedTextColor = if (isDark) MalamuteColors.NightInkSecondary else MalamuteColors.SlateInkSecondary

    val cellMinHeight = if (compact) 48.dp else 52.dp
    val thumbMinHeight = if (compact) 40.dp else 44.dp
    val labelFontSize = if (compact) 12.sp else 13.sp
    val labelLineHeight = if (compact) 15.sp else 16.sp

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = cellMinHeight),
        shape = trackShape,
        color = trackBg,
        border = BorderStroke(1.dp, trackBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .padding(horizontal = 4.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (option in options) {
                val isSelected = option.value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = cellMinHeight)
                        .clip(thumbShape)
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(option.value) },
                            role = role
                        )
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .defaultMinSize(minHeight = thumbMinHeight),
                        shape = thumbShape,
                        color = if (isSelected) selectedThumbColor else Color.Transparent,
                        border = if (isSelected) BorderStroke(1.dp, selectedThumbBorder) else null
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = if (compact) 4.dp else 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = labelFontSize,
                                    lineHeight = labelLineHeight,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (isSelected) selectedTextColor else unselectedTextColor,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
