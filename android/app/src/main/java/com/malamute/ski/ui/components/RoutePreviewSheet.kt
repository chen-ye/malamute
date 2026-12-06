package com.malamute.ski.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.RouteLegRibbon
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion
import kotlin.math.roundToInt

/**
 * Route Preview & Trade-Off Sheet layered directly over the interactive 2D map.
 *
 * Uses the active map Daylight / Night theme:
 * - Top floating Porcelain Origin/Destination pill (52dp+, 18dp radius)
 * - Docked bottom sheet (28dp top corners, navigationBarsPadding()) with:
 *   1. Drag handle (32x4dp)
 *   2. Optional slim Active Avoids banner (36dp) when any runs or lifts are avoided
 *   3. QUEUE WAIT segmented pills (Quiet 2m | Normal 5m | Busy 12m, 48dp touch envelope)
 *   4. 3 equal-width Trade-Off Route Cards with DifficultyBadge, 22sp tnum ETA, lift/dist/vert, and 4dp leg ribbon
 *   5. Compact expandable step-list preview + quiet tonal Preview/Sim launch pill
 *   6. Full-width 60dp Alpenglow "Start Navigation" CTA
 */
@Composable
fun RoutePreviewSheet(
    destinationTitle: String,
    routes: List<SkiRoute>,
    selectedRouteIndex: Int,
    riderProfile: RiderProfile,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    failureReason: String? = null,
    onSelectRoute: (Int) -> Unit,
    onQueueWaitChange: (QueueWaitPreset) -> Unit,
    onRiderProfileClick: () -> Unit,
    onAvoidEntity: (logicalEntityId: String, name: String) -> Unit,
    onStartNavigation: (SkiRoute) -> Unit,
    routePreviewMode: RoutePreviewMode = RoutePreviewMode.STEP_PREVIEW,
    onLaunchPreviewOrSim: (SkiRoute, startStepIndex: Int) -> Unit = { _, _ -> },
    avoidedRunCount: Int = 0,
    avoidedLiftCount: Int = 0,
    onManageAvoidsClick: () -> Unit = {},
    onBack: () -> Unit,
    onSheetHeightChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    topBarModifier: Modifier = Modifier,
    bottomSheetModifier: Modifier = Modifier,
    orientationMode: MapCameraMode = MapCameraMode.FOLLOW_BASE_DOWN,
    lightingMode: MapLightingMode = MapLightingMode.DAYLIGHT,
    onToggleOrientationMode: (() -> Unit)? = null,
    onToggleLightingMode: (() -> Unit)? = null,
    backHandlerEnabled: Boolean = true,
    undoSnackbarContent: (@Composable () -> Unit)? = null,
    onTopBarHeightChanged: (Int) -> Unit = {},
    isAerialOffline: Boolean = false,
    isOrientationTrackingActive: Boolean = orientationMode != MapCameraMode.FREE_PAN
) {
    BackHandler(enabled = backHandlerEnabled, onBack = onBack)

    val safeIndex = if (routes.isNotEmpty()) selectedRouteIndex.coerceIn(0, routes.lastIndex) else 0
    val selectedRoute = routes.getOrNull(safeIndex)
    var stepsExpanded by remember(destinationTitle) { mutableStateOf(false) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var currentSheetHeightPx by remember { mutableIntStateOf(0) }
    var collapsedSheetHeightPx by remember { mutableIntStateOf(0) }
    val reduceMotion = MalamuteMotion.rememberReduceMotion()
    val alpenglowColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary

    LaunchedEffect(stepsExpanded, currentSheetHeightPx, collapsedSheetHeightPx, viewportHeightPx) {
        if (currentSheetHeightPx <= 0) return@LaunchedEffect
        val maxExpandedPx = if (viewportHeightPx > 0) (viewportHeightPx * 0.54f).roundToInt() else currentSheetHeightPx
        val reported = if (stepsExpanded) {
            val base = if (collapsedSheetHeightPx > 0) collapsedSheetHeightPx else currentSheetHeightPx
            minOf(base, maxExpandedPx)
        } else {
            currentSheetHeightPx
        }
        onSheetHeightChanged(reported)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewportHeightPx = it.height }
    ) {
        // Top floating Origin/Destination bar (measured separately) + 2-button right rail
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(topBarModifier)
                .fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { onTopBarHeightChanged(it.height) }
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline
                    ),
                    shadowElevation = if (isNight) 0.dp else 6.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to explore",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Text(
                            text = destinationTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )

                        // Active rider mode pill (48dp touch envelope)
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable(onClick = onRiderProfileClick),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    DifficultyBadge(
                                        tier = riderProfile.maxDifficulty,
                                        gradingSystem = gradingSystem,
                                        size = 16.dp,
                                        haloColor = MaterialTheme.colorScheme.surfaceVariant,
                                        isNight = isNight
                                    )
                                    Text(
                                        text = riderProfile.riderType.displayLabel,
                                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (onToggleOrientationMode != null || onToggleLightingMode != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 2.dp, end = 12.dp)
                        .width(IntrinsicSize.Max),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (onToggleOrientationMode != null) {
                        MapOrientationRailButton(
                            displayMode = orientationMode,
                            isNight = isNight,
                            onClick = onToggleOrientationMode,
                            modifier = Modifier.fillMaxWidth(),
                            isTrackingActive = isOrientationTrackingActive
                        )
                    }
                    if (onToggleLightingMode != null) {
                        MapLightingRailButton(
                            lightingMode = lightingMode,
                            isNight = isNight,
                            onClick = onToggleLightingMode,
                            modifier = Modifier.fillMaxWidth(),
                            isOffline = isAerialOffline
                        )
                    }
                }
            }
        }

        // Docked Material 3 bottom sheet (with optional Closure Undo Snackbar directly above)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(bottomSheetModifier)
                .fillMaxWidth()
        ) {
            if (undoSnackbarContent != null) {
                Layout(
                    content = undoSnackbarContent,
                    modifier = Modifier.fillMaxWidth()
                ) { measurables, constraints ->
                    val horizPadPx = 12.dp.roundToPx()
                    val vertPadPx = 8.dp.roundToPx()
                    val childConstraints = constraints.copy(
                        minWidth = 0,
                        minHeight = 0,
                        maxWidth = (constraints.maxWidth - horizPadPx * 2).coerceAtLeast(0)
                    )
                    val placeables = measurables.map { it.measure(childConstraints) }
                    val contentHeight = placeables.maxOfOrNull { it.height } ?: 0
                    if (contentHeight == 0) {
                        layout(constraints.maxWidth, 0) {}
                    } else {
                        layout(constraints.maxWidth, contentHeight + vertPadPx * 2) {
                            placeables.forEach { it.placeRelative(horizPadPx, vertPadPx) }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        val h = coords.size.height
                        currentSheetHeightPx = h
                        if (!stepsExpanded) {
                            collapsedSheetHeightPx = h
                        }
                    },
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface,
                border = if (isNight) BorderStroke(1.dp, MalamuteColors.NightOutline) else null,
                shadowElevation = if (isNight) 0.dp else 8.dp
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Drag handle (32 x 4dp)
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 32.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outline)
                    )
                }

                // M1: Slim Active Avoids banner directly above QUEUE WAIT row
                if (avoidedRunCount + avoidedLiftCount > 0) {
                    val prefixText = when {
                        avoidedRunCount > 0 && avoidedLiftCount == 0 ->
                            "Avoiding $avoidedRunCount ${if (avoidedRunCount == 1) "run" else "runs"} · "
                        avoidedLiftCount > 0 && avoidedRunCount == 0 ->
                            "Avoiding $avoidedLiftCount ${if (avoidedLiftCount == 1) "lift" else "lifts"} · "
                        else ->
                            "Avoiding ${avoidedRunCount + avoidedLiftCount} runs & lifts · "
                    }
                    val bannerText = buildAnnotatedString {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) {
                            append(prefixText)
                        }
                        withStyle(SpanStyle(color = alpenglowColor, fontWeight = FontWeight.Bold)) {
                            append("Manage")
                        }
                    }
                    Surface(
                        onClick = onManageAvoidsClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 36.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar,
                        border = BorderStroke(
                            1.dp,
                            if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.AltRoute,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 12.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Queue Wait preset selector row (stacks cleanly at >= 1.2x font scale)
                val fontScale = LocalDensity.current.fontScale
                if (fontScale >= 1.2f) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "QUEUE WAIT",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (preset in QueueWaitPreset.entries) {
                                QueueWaitPill(
                                    label = preset.shortLabel,
                                    selected = riderProfile.queueWaitPreset == preset,
                                    isNight = isNight,
                                    onClick = { onQueueWaitChange(preset) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "QUEUE WAIT",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (preset in QueueWaitPreset.entries) {
                                QueueWaitPill(
                                    label = preset.shortLabel,
                                    selected = riderProfile.queueWaitPreset == preset,
                                    isNight = isNight,
                                    onClick = { onQueueWaitChange(preset) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Trade-Off Route Cards (compact horizontal card when routes.size == 1) OR failure state
                when {
                    routes.size == 1 -> {
                        CompactSingleRouteCard(
                            route = routes.first(),
                            riderProfile = riderProfile,
                            gradingSystem = gradingSystem,
                            isNight = isNight,
                            onClick = { onSelectRoute(0) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    routes.isNotEmpty() -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            routes.take(3).forEachIndexed { index, route ->
                                RouteTradeOffCard(
                                    route = route,
                                    riderProfile = riderProfile,
                                    gradingSystem = gradingSystem,
                                    selected = index == safeIndex,
                                    isNight = isNight,
                                    onClick = { onSelectRoute(index) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                    }
                    else -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "No route available",
                                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = failureReason
                                        ?: "Try raising your max difficulty or reopening closed lifts and trails.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Compact expandable 2-tier step-list preview + quiet tonal Preview/Sim launch pill
                if (selectedRoute != null) {
                    val (tier1Count, tier2Count) = remember(selectedRoute.steps) {
                        routeTimelineStepCounts(selectedRoute.steps)
                    }
                    val stepsToggleText = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            append("Route steps · $tier1Count ${if (tier1Count == 1) "turn" else "turns"}")
                        }
                        if (tier2Count > 0) {
                            withStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                append(" · $tier2Count ${if (tier2Count == 1) "fork" else "forks"}")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = { stepsExpanded = !stepsExpanded },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stepsToggleText,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 12.5.sp,
                                        letterSpacing = (-0.01).em,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = if (stepsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (stepsExpanded) "Hide steps" else "Show steps",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Surface(
                            onClick = { onLaunchPreviewOrSim(selectedRoute, 0) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar,
                            border = BorderStroke(
                                1.dp,
                                if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                when (routePreviewMode) {
                                    RoutePreviewMode.STEP_PREVIEW -> {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Preview",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    RoutePreviewMode.HIGH_FIDELITY_SIM -> {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(alpenglowColor)
                                        )
                                        Text(
                                            text = "Sim",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = stepsExpanded,
                        enter = if (reduceMotion) {
                            EnterTransition.None
                        } else {
                            expandVertically(tween(MalamuteMotion.STATE_SWAP_ENTER_MS, easing = MalamuteMotion.StandardEasing)) +
                                fadeIn(tween(MalamuteMotion.STATE_SWAP_ENTER_MS, easing = MalamuteMotion.StandardEasing))
                        },
                        exit = if (reduceMotion) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(tween(MalamuteMotion.STATE_SWAP_EXIT_MS, easing = MalamuteMotion.ExitEasing)) +
                                fadeOut(tween(MalamuteMotion.STATE_SWAP_EXIT_MS, easing = MalamuteMotion.ExitEasing))
                        }
                    ) {
                        RouteTimelineStepList(
                            steps = selectedRoute.steps,
                            unitSystem = riderProfile.unitSystem,
                            gradingSystem = gradingSystem,
                            isNight = isNight,
                            onAvoidEntity = onAvoidEntity,
                            onStepClick = { step ->
                                val idx = selectedRoute.steps.indexOfFirst { it.stepId == step.stepId }.coerceAtLeast(0)
                                onLaunchPreviewOrSim(selectedRoute, idx)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = if (fontScale >= 1.2f) 140.dp else 168.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }

                // Primary Start Navigation CTA
                val startEnabled = selectedRoute != null
                Button(
                    onClick = { selectedRoute?.let(onStartNavigation) },
                    enabled = startEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 60.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                        disabledContentColor = Color.White.copy(alpha = 0.55f)
                    ),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = if (isNight) 0.dp else 6.dp
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Navigation,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (selectedRoute != null) {
                            "Start Navigation · ${UnitFormatter.formatEta(selectedRoute.totalDurationSeconds)}"
                        } else {
                            "Start Navigation"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun QueueWaitPill(
    label: String,
    selected: Boolean,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillBg = when {
        selected && isNight -> MalamuteColors.AlpenglowNight
        selected -> MalamuteColors.SlateInk
        isNight -> MalamuteColors.PillBgNight
        else -> MalamuteColors.PillBgDay
    }
    val pillText = when {
        selected -> Color.White
        isNight -> MalamuteColors.NightInk
        else -> MalamuteColors.SlateInk
    }

    // 48dp touch envelope wrapping 36dp visual capsule
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 36.dp),
            shape = CircleShape,
            color = pillBg
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = pillText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun formatRouteAgreementBadge(
    route: SkiRoute,
    riderType: RiderType
): String? {
    val extras = route.matchedTradeOffs.filter { it != route.tradeOff }
    if (extras.isEmpty()) return null
    return if (route.matchedTradeOffs.size >= 3) {
        "Best overall"
    } else {
        "Also ${extras.first().labelFor(riderType).lowercase()}"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactSingleRouteCard(
    route: SkiRoute,
    riderProfile: RiderProfile,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = if (isNight) MalamuteColors.AlpenglowContainerNight else MalamuteColors.AlpenglowContainer
    val borderColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val agreementPillBg = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSurface.copy(alpha = 0.85f)
    val agreementPillText = if (isNight) MalamuteColors.AlpenglowOnContainerNight else MalamuteColors.AlpenglowOnContainer
    val agreementLabel = formatRouteAgreementBadge(route, riderProfile.riderType)
    val fontScale = LocalDensity.current.fontScale
    val liftLabel = when (route.liftCount) {
        0 -> "0 lifts"
        1 -> "1 lift"
        else -> "${route.liftCount} lifts"
    }

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(2.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        DifficultyBadge(
                            difficulty = route.rawMaxDifficulty,
                            gradingSystem = gradingSystem,
                            size = 18.dp,
                            haloColor = bgColor,
                            isNight = isNight
                        )
                        Text(
                            text = route.tradeOff.labelFor(riderProfile.riderType),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (agreementLabel != null) {
                            Surface(
                                shape = CircleShape,
                                color = agreementPillBg,
                                border = BorderStroke(1.dp, borderColor.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = agreementLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = agreementPillText,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = "$liftLabel · ${UnitFormatter.formatDistance(route.totalDistanceMeters, riderProfile.unitSystem)} · ${UnitFormatter.formatVerticalDrop(route.verticalDropMeters, riderProfile.unitSystem)} vert",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (fontScale >= 1.2f) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = UnitFormatter.formatEtaMinutesShort(route.totalDurationSeconds),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 24.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
            }

            RouteLegRibbonBar(
                ribbons = route.legRibbons,
                gradingSystem = gradingSystem,
                isNight = isNight,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun RouteTradeOffCard(
    route: SkiRoute,
    riderProfile: RiderProfile,
    gradingSystem: GradingSystem,
    selected: Boolean,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = when {
        selected && isNight -> MalamuteColors.AlpenglowContainerNight
        selected -> MalamuteColors.AlpenglowContainer
        isNight -> MalamuteColors.NightSubbar
        else -> MalamuteColors.CardUnselectedDay
    }
    val borderColor = when {
        selected && isNight -> MalamuteColors.AlpenglowNight
        selected -> MalamuteColors.AlpenglowPrimary
        isNight -> MalamuteColors.NightOutline
        else -> MalamuteColors.SlateOutline
    }
    val borderWidth = if (selected) 2.dp else if (isNight) 1.dp else 1.5.dp
    val agreementLabel = formatRouteAgreementBadge(route, riderProfile.riderType)
    val liftLabel = when (route.liftCount) {
        0 -> "0 lifts"
        1 -> "1 lift"
        else -> "${route.liftCount} lifts"
    }

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(borderWidth, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 9.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = route.tradeOff.labelFor(riderProfile.riderType),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    DifficultyBadge(
                        difficulty = route.rawMaxDifficulty,
                        gradingSystem = gradingSystem,
                        size = 18.dp,
                        haloColor = bgColor,
                        isNight = isNight
                    )
                }

                Text(
                    text = UnitFormatter.formatEtaMinutesShort(route.totalDurationSeconds),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 22.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )

                Text(
                    text = "$liftLabel · ${UnitFormatter.formatDistance(route.totalDistanceMeters, riderProfile.unitSystem)}",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "${UnitFormatter.formatVerticalDrop(route.verticalDropMeters, riderProfile.unitSystem)} vert",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (agreementLabel != null) {
                    Text(
                        text = agreementLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (selected) {
                            if (isNight) MalamuteColors.AlpenglowOnContainerNight else MalamuteColors.AlpenglowOnContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            RouteLegRibbonBar(
                ribbons = route.legRibbons,
                gradingSystem = gradingSystem,
                isNight = isNight,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun RouteLegRibbonBar(
    ribbons: List<RouteLegRibbon>,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.height(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (ribbons.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
        } else {
            for (seg in ribbons) {
                val isWalk = !seg.isLift && seg.difficulty == RawDifficulty.WALK
                val color = when {
                    seg.isLift -> if (isNight) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate
                    isWalk -> if (isNight) MalamuteColors.NightOutline else MalamuteColors.ContourInk
                    else -> difficultyFillColor(seg.difficulty, gradingSystem, isNight)
                }
                Box(
                    modifier = Modifier
                        .weight(seg.fraction.coerceAtLeast(0.08f))
                        .then(
                            if (isWalk) {
                                Modifier
                                    .height(2.dp)
                                    .align(Alignment.CenterVertically)
                            } else {
                                Modifier.fillMaxHeight()
                            }
                        )
                        .clip(RoundedCornerShape(if (isWalk) 1.dp else 2.dp))
                        .background(color)
                )
            }
        }
    }
}
