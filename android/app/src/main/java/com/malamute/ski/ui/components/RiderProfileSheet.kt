package com.malamute.ski.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.ui.theme.MalamuteTheme
import com.malamute.ski.ui.theme.malamuteSwitchColors

/**
 * OS-themed Material 3 modal bottom sheet for configuring rider discipline, max difficulty,
 * terrain avoidance toggles, Metric/Imperial units, and default lift queue wait preset.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RiderProfileSheet(
    profile: RiderProfile,
    gradingSystem: GradingSystem,
    onProfileChange: (RiderProfile) -> Unit,
    onDismiss: () -> Unit,
    isLightStatusBar: Boolean = !isSystemInDarkTheme()
) {
    MalamuteTheme(followSystemTheme = true) {
        val isDark = isSystemInDarkTheme()
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val selectableTiers = DifficultyTier.selectableFor(gradingSystem)

        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            properties = ModalBottomSheetProperties(
                isAppearanceLightStatusBars = isLightStatusBar,
                isAppearanceLightNavigationBars = !isDark
            ),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Rider Profile",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Done",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                // 1. Skier | Snowboarder
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Discipline",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    MalamuteSegmentedControl(
                        options = listOf(
                            SegmentedOption(RiderType.SKIER, "Skier"),
                            SegmentedOption(RiderType.SNOWBOARDER, "Snowboarder")
                        ),
                        selected = profile.riderType,
                        onSelect = { onProfileChange(profile.copy(riderType = it)) }
                    )
                }

                // 2. Max Difficulty (NA shapes vs EU numbered discs)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Max Difficulty",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (gradingSystem == GradingSystem.EU) "EU Piste Scale" else "NA Trail Scale",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (tier in selectableTiers) {
                            val selected = profile.maxDifficulty == tier
                            val container = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.background
                            }
                            val borderColor = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                            val ink = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                            Surface(
                                selected = selected,
                                onClick = { onProfileChange(profile.copy(maxDifficulty = tier)) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = container,
                                border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    DifficultyBadge(
                                        tier = tier,
                                        gradingSystem = gradingSystem,
                                        size = 20.dp,
                                        haloColor = container,
                                        isNight = isDark
                                    )
                                    Text(
                                        text = tier.displayLabel,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                // 3. Terrain avoidance switches
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProfileSwitchRow(
                        title = "Avoid Catwalks",
                        subtitle = "Penalize flat traverses and narrow run-outs",
                        checked = profile.avoidCatwalks,
                        onCheckedChange = { onProfileChange(profile.copy(avoidCatwalks = it)) }
                    )
                    ProfileSwitchRow(
                        title = "Avoid Surface Lifts",
                        subtitle = "Skip T-bars, platters, and rope tows when possible",
                        checked = profile.avoidSurfaceLifts,
                        onCheckedChange = { onProfileChange(profile.copy(avoidSurfaceLifts = it)) }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                // 4. Metric | Imperial
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Units",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    MalamuteSegmentedControl(
                        options = listOf(
                            SegmentedOption(UnitSystem.METRIC, "Metric (m, km)"),
                            SegmentedOption(UnitSystem.IMPERIAL, "Imperial (ft, mi)")
                        ),
                        selected = profile.unitSystem,
                        onSelect = { onProfileChange(profile.copy(unitSystem = it)) }
                    )
                }

                // 5. Default Queue Wait Preset
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Default Lift Queue Wait",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    MalamuteSegmentedControl(
                        options = QueueWaitPreset.entries.map { SegmentedOption(it, it.shortLabel) },
                        selected = profile.queueWaitPreset,
                        onSelect = { onProfileChange(profile.copy(queueWaitPreset = it)) }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ProfileSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                onValueChange = onCheckedChange,
                role = Role.Switch
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = malamuteSwitchColors()
        )
    }
}
