package com.malamute.ski.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.ui.theme.MalamuteColors

fun isTier2DivergeStep(steps: List<SkiRouteStep>, index: Int): Boolean {
    if (index !in 1 until steps.size) return false
    val prev = steps[index - 1]
    val cur = steps[index]
    return prev.maneuver.isSameRunContinuation &&
        (prev.kind == StepKind.RUN || prev.kind == StepKind.BOWL) &&
        cur.kind != StepKind.ARRIVE &&
        cur.kind != StepKind.LIFT &&
        cur.kind != StepKind.WALK
}

fun routeTimelineStepCounts(steps: List<SkiRouteStep>): Pair<Int, Int> {
    val tier1TurnCount = steps.indices.count { i ->
        !isTier2DivergeStep(steps, i) && steps[i].kind != StepKind.ARRIVE
    }
    val tier2ForkCount = steps.indices.count { i -> isTier2DivergeStep(steps, i) }
    return tier1TurnCount to tier2ForkCount
}

fun tier2DivergeVerb(modifier: SkiManeuverModifier): String = when (modifier) {
    SkiManeuverModifier.RIGHT,
    SkiManeuverModifier.SLIGHT_RIGHT,
    SkiManeuverModifier.SHARP_RIGHT -> "Keep right"
    SkiManeuverModifier.LEFT,
    SkiManeuverModifier.SLIGHT_LEFT,
    SkiManeuverModifier.SHARP_LEFT -> "Keep left"
    else -> "Stay straight"
}

/**
 * 2-tier optical timeline for ski route steps used by both Route Preview and Active Navigation.
 *
 * - Tier 1 (Primary): run/bowl transitions, lifts, walks, departure, and arrival with `28x28 dp`
 *   spine chips, `16 dp` difficulty badge, `14 sp Bold` title, tabular metrics + intersection
 *   subtext, and a deduplicated `48x48 dp` `Avoid` quick action.
 * - Tier 2 (Subordinate Diverge): same-run continuation Y-forks rendered compactly (`36 dp`) with
 *   an `8 dp` hollow node on the spine, muted directional arrow, `12 sp SemiBold` verb + lowercase
 *   intersection note, and right-aligned tabular distance.
 */
@Composable
fun RouteTimelineStepList(
    steps: List<SkiRouteStep>,
    unitSystem: UnitSystem,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    onAvoidEntity: ((logicalEntityId: String, name: String) -> Unit)? = null,
    onStepClick: ((SkiRouteStep) -> Unit)? = null,
    modifier: Modifier = Modifier,
    chipSurfaceColor: Color = MaterialTheme.colorScheme.surfaceVariant
) {
    val fontScale = LocalDensity.current.fontScale
    val spineColor = MaterialTheme.colorScheme.outline
    val alpenglowColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val liftColor = if (isNight) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate
    val scrollState = rememberScrollState()

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
        ) {
            val seenAvoidableEntityIds = HashSet<String>()
            steps.forEachIndexed { index, step ->
                val prevStep = steps.getOrNull(index - 1)
                val isTier2 = isTier2DivergeStep(steps, index)
                val isFirst = index == 0
                val isLast = index == steps.lastIndex
                val hasSpine = steps.size > 1

                val spineModifier = if (hasSpine) {
                    Modifier.drawBehind {
                        val spineX = 18.dp.toPx()
                        val centerY = size.height / 2f
                        val strokePx = 2.dp.toPx()
                        when {
                            isFirst -> drawLine(
                                color = spineColor,
                                start = Offset(spineX, centerY),
                                end = Offset(spineX, size.height),
                                strokeWidth = strokePx
                            )
                            isLast -> drawLine(
                                color = spineColor,
                                start = Offset(spineX, 0f),
                                end = Offset(spineX, centerY),
                                strokeWidth = strokePx
                            )
                            else -> drawLine(
                                color = spineColor,
                                start = Offset(spineX, 0f),
                                end = Offset(spineX, size.height),
                                strokeWidth = strokePx
                            )
                        }
                    }
                } else {
                    Modifier
                }

                if (isTier2 && prevStep != null) {
                    val prevManeuver = prevStep.maneuver
                    val divergeText = prevManeuver.divergingBranches
                        .takeIf { it.isNotEmpty() }
                        ?.let { RouteStepBuilder.formatDivergingIntersectionText(it) }
                    val verb = tier2DivergeVerb(prevManeuver.modifier)
                    val inlineDescription = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            append(verb)
                        }
                        if (!divergeText.isNullOrBlank()) {
                            withStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                append(" · ")
                                append(divergeText.replaceFirstChar { it.lowercase() })
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 36.dp)
                            .then(
                                if (onStepClick != null) {
                                    Modifier.clickable { onStepClick(step) }
                                } else {
                                    Modifier
                                }
                            )
                            .then(spineModifier),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.width(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(chipSurfaceColor)
                                    .border(width = 2.dp, color = spineColor, shape = CircleShape)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SkiManeuverArrow(
                                maneuverType = prevManeuver.type,
                                modifierKind = prevManeuver.modifier,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                strokeWidthDp = 2.0.dp,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = inlineDescription,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                ),
                                maxLines = if (fontScale >= 1.2f) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = UnitFormatter.formatDistance(step.distanceMeters, unitSystem),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                } else {
                    val stepDisplayName = RouteStepBuilder.formatStepDisplayName(
                        step = step,
                        gradingSystem = gradingSystem,
                        includeLookahead = false
                    )
                    val nextTier1DisplayName = ((index + 1)..steps.lastIndex)
                        .firstOrNull { !isTier2DivergeStep(steps, it) }
                        ?.let { nextIdx ->
                            RouteStepBuilder.formatStepDisplayName(
                                step = steps[nextIdx],
                                gradingSystem = gradingSystem,
                                includeLookahead = false
                            )
                        }
                    val isAvoidable = step.kind != StepKind.ARRIVE &&
                        step.kind != StepKind.WALK &&
                        step.primaryEntityId.isNotBlank() &&
                        !step.primaryEntityId.startsWith("snap:") &&
                        !step.primaryEntityId.startsWith("walk:") &&
                        !step.primaryEntityId.startsWith("plaza:")
                    val showAvoid = onAvoidEntity != null &&
                        isAvoidable &&
                        seenAvoidableEntityIds.add(step.primaryEntityId)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .then(
                                if (onStepClick != null) {
                                    Modifier.clickable { onStepClick(step) }
                                } else {
                                    Modifier
                                }
                            )
                            .then(spineModifier),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.width(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val isArrive = step.kind == StepKind.ARRIVE
                            Surface(
                                modifier = Modifier.size(28.dp),
                                shape = if (isArrive) CircleShape else RoundedCornerShape(9.dp),
                                color = if (isArrive) alpenglowColor else MaterialTheme.colorScheme.surface,
                                border = if (isArrive) null else BorderStroke(1.dp, spineColor)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    when (step.kind) {
                                        StepKind.LIFT -> {
                                            Icon(
                                                imageVector = Icons.Default.Terrain,
                                                contentDescription = "Lift",
                                                tint = liftColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        StepKind.ARRIVE -> {
                                            SkiManeuverArrow(
                                                maneuverType = SkiManeuverType.ARRIVE,
                                                modifierKind = SkiManeuverModifier.STRAIGHT,
                                                tint = Color.White,
                                                strokeWidthDp = 2.2.dp,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        else -> {
                                            val entryManeuver = prevStep?.maneuver
                                            SkiManeuverArrow(
                                                maneuverType = entryManeuver?.type ?: SkiManeuverType.DEPART,
                                                modifierKind = entryManeuver?.modifier ?: SkiManeuverModifier.STRAIGHT,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                strokeWidthDp = 2.2.dp,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(
                                    start = 6.dp,
                                    end = if (showAvoid) 2.dp else 10.dp,
                                    top = 6.dp,
                                    bottom = 6.dp
                                ),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                when (step.kind) {
                                    StepKind.ARRIVE -> Unit
                                    StepKind.LIFT -> {
                                        DifficultyBadge(
                                            difficulty = RawDifficulty.LIFT,
                                            gradingSystem = gradingSystem,
                                            size = 16.dp,
                                            haloColor = chipSurfaceColor,
                                            isNight = isNight
                                        )
                                    }
                                    else -> {
                                        DifficultyBadge(
                                            difficulty = step.difficulty,
                                            gradingSystem = gradingSystem,
                                            pisteRef = step.pisteRef,
                                            size = 16.dp,
                                            haloColor = chipSurfaceColor,
                                            isNight = isNight
                                        )
                                    }
                                }

                                Text(
                                    text = stepDisplayName,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 14.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = if (fontScale >= 1.2f) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            val metaText = if (step.kind == StepKind.ARRIVE) {
                                "Destination"
                            } else {
                                val divergeText = prevStep?.maneuver?.divergingBranches
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let { RouteStepBuilder.formatDivergingIntersectionText(it) }
                                buildString {
                                    append(UnitFormatter.formatDistance(step.distanceMeters, unitSystem))
                                    append(" · ")
                                    append(UnitFormatter.formatEtaMinutesShort(step.durationSeconds))
                                    if (!divergeText.isNullOrBlank()) {
                                        append(" · ")
                                        append(divergeText)
                                    } else {
                                        step.lookahead?.let { la ->
                                            val laDisplay = RouteStepBuilder.formatEntityDisplayName(
                                                name = la.targetName,
                                                difficulty = la.targetDifficulty ?: step.difficulty,
                                                isLift = la.targetIsLift,
                                                gradingSystem = gradingSystem
                                            )
                                            if (!laDisplay.equals(nextTier1DisplayName, ignoreCase = true) &&
                                                !laDisplay.equals(stepDisplayName, ignoreCase = true)
                                            ) {
                                                append(" · Then: ")
                                                append(laDisplay)
                                            }
                                        }
                                    }
                                }
                            }

                            Text(
                                text = metaText,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (fontScale >= 1.2f) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (showAvoid) {
                            val pillBg = if (isNight) {
                                MalamuteColors.NightSurface
                            } else {
                                MalamuteColors.PorcelainSurface
                            }
                            val pillBorder = if (isNight) {
                                MalamuteColors.NightOutline
                            } else {
                                MalamuteColors.SlateOutline
                            }
                            val pillTint = MaterialTheme.colorScheme.onSurface
                            Box(
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable {
                                        onAvoidEntity.invoke(step.primaryEntityId, stepDisplayName)
                                    }
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Avoid $stepDisplayName"
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    modifier = Modifier.defaultMinSize(minHeight = 34.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    color = pillBg,
                                    border = BorderStroke(1.dp, pillBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.AltRoute,
                                            contentDescription = null,
                                            tint = pillTint,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Avoid",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = pillTint,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (scrollState.canScrollForward) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(16.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, chipSurfaceColor)
                        )
                    )
            )
        }
    }
}
