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
 * Shared Material 3 segmented control adhering to Malamute's Neon Settings spec:
 * `12.dp` outer track, `9.dp` active thumb, minimum `48.dp` touch envelope, tabular numbers,
 * and clean Light/Dark contrast tokens.
 */
@Composable
fun <T> MalamuteSegmentedControl(
    options: List<SegmentedOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    role: Role = Role.RadioButton
) {
    val isDark = isSystemInDarkTheme()
    val trackShape = RoundedCornerShape(12.dp)
    val thumbShape = RoundedCornerShape(9.dp)

    val selectedThumbColor = if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSurface
    val selectedThumbBorder = if (isDark) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val selectedTextColor = if (isDark) MalamuteColors.NightInk else MalamuteColors.SlateInk
    val unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant

    val visualMinHeight = if (compact) 44.dp else 48.dp
    val trackVerticalPad = if (compact) 1.dp else 3.dp
    val thumbWrapperVerticalPad = if (compact) 2.dp else 0.dp
    val labelFontSize = if (compact) 12.sp else 13.sp
    val labelLineHeight = if (compact) 15.sp else 16.sp

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = trackShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .padding(horizontal = 3.dp, vertical = trackVerticalPad)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (option in options) {
                val isSelected = option.value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(thumbShape)
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(option.value) },
                            role = role
                        )
                        .padding(vertical = thumbWrapperVerticalPad),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .defaultMinSize(minHeight = visualMinHeight),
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
