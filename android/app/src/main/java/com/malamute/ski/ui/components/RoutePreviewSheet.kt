package com.malamute.ski.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.RouteLegRibbon
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion
import kotlin.math.roundToInt

/**
 * Route Preview & Trade-Off Sheet layered directly over the interactive 2D map.
 *
 * Uses the active map Daylight / Night theme:
 * - Pure Top Floating Destination Pill (`56.dp` `CircleShape`: `[ ←  [DestIcon 20dp] Destination Name ]`)
 * - Docked bottom sheet (28dp top corners, navigationBarsPadding()) with:
 *   1. Drag handle (32x4dp)
 *   2. Optional Active Avoids banner (48dp touch, `16.dp`, `alpenglowOnContainer` `"Manage"`) when any runs or lifts are avoided
 *   3. 1-row `52.dp` `MaxDifficultySegmentedBar` + `8.dp` + `52×52.dp` `[Tune]` morphing toggle button + `20.dp` inline Routing Tray
 *   4. Up to 3 equal-width unified `RouteTradeOffCard`s (`columnCount = 1..3`) with H1 5dp leg-sequence ribbons (or actionable No-Route CTA)
 *   5. Demoted self-hiding `Assumed lift wait` footnote (0dp when 0 lifts) expanding compact `MalamuteSegmentedControl`
 *   6. Compact expandable step-list preview (`16.dp`, `1.dp` border) + matched-height `Preview`/`Sim` launch pill
 *   7. Full-width `60.dp` `CircleShape` (`16.dp` pressed) Alpenglow "Start Navigation" CTA (`onPrimary` text)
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
    onRiderProfileChange: (RiderProfile) -> Unit = {},
    onAvoidEntity: (logicalEntityId: String, name: String) -> Unit,
    onStartNavigation: (SkiRoute) -> Unit,
    destinationBadge: DestinationBadgeMeta = DestinationBadgeMeta.Pin,
    routePreviewMode: RoutePreviewMode = RoutePreviewMode.STEP_PREVIEW,
    onLaunchPreviewOrSim: (SkiRoute, startStepIndex: Int) -> Unit = { _, _ -> },
    avoidedRunCount: Int = 0,
    avoidedLiftCount: Int = 0,
    onManageAvoidsClick: () -> Unit = {},
    hasLiveLiftWaitData: Boolean = false,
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
    isOrientationTrackingActive: Boolean = orientationMode != MapCameraMode.FREE_PAN,
    isLapMode: Boolean = false,
    onLapModeChange: ((Boolean) -> Unit)? = null
) {
    val displayRoutes = routes.take(3)
    val safeIndex = if (displayRoutes.isNotEmpty()) selectedRouteIndex.coerceIn(0, displayRoutes.lastIndex) else 0
    val selectedRoute = displayRoutes.getOrNull(safeIndex)
    val routingTrayState = remember(destinationTitle) { MutableTransitionState(false) }
    val showAssumedLiftWait = !hasLiveLiftWaitData && displayRoutes.any { it.liftCount > 0 }
    val liftWaitState = remember(destinationTitle, showAssumedLiftWait) { MutableTransitionState(false) }
    val stepsDrawerState = remember(destinationTitle, selectedRoute != null) { MutableTransitionState(false) }
    val routingTrayExpanded = routingTrayState.targetState
    val liftWaitExpanded = liftWaitState.targetState
    val stepsExpanded = stepsDrawerState.targetState

    BackHandler(enabled = backHandlerEnabled) {
        when {
            routingTrayExpanded -> routingTrayState.targetState = false
            liftWaitExpanded -> liftWaitState.targetState = false
            stepsExpanded -> stepsDrawerState.targetState = false
            else -> onBack()
        }
    }

    val density = LocalDensity.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    var topPillHeightPx by remember { mutableIntStateOf(0) }
    var liftPillHeightPx by remember { mutableIntStateOf(0) }
    var topBarMeasuredHeightPx by remember { mutableIntStateOf(0) }
    var currentSheetHeightPx by remember { mutableIntStateOf(0) }
    var collapsedSheetHeightPx by remember { mutableIntStateOf(0) }
    val showLiftModeSwitch = destinationBadge == DestinationBadgeMeta.Lift && onLapModeChange != null
    val measuredTopOverlayPx = topPillHeightPx + if (showLiftModeSwitch && liftPillHeightPx > 0) {
        liftPillHeightPx + with(density) { 2.dp.roundToPx() }
    } else {
        0
    }
    LaunchedEffect(measuredTopOverlayPx) {
        if (measuredTopOverlayPx > 0) {
            topBarMeasuredHeightPx = measuredTopOverlayPx
            onTopBarHeightChanged(measuredTopOverlayPx)
        }
    }
    val reduceMotion = MalamuteMotion.rememberReduceMotion()
    val alpenglowColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val alpenglowOnContainer = if (isNight) MalamuteColors.AlpenglowOnContainerNight else MalamuteColors.AlpenglowOnContainer
    val anyDrawerExpanded =
        routingTrayState.currentState || routingTrayState.targetState ||
            (showAssumedLiftWait && (liftWaitState.currentState || liftWaitState.targetState)) ||
            (selectedRoute != null && (stepsDrawerState.currentState || stepsDrawerState.targetState))

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val viewportHeightPx = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val fallbackTopBarPx = statusBarTopPx + with(density) { (56.dp + 16.dp).roundToPx() }
        val effectiveTopBarPx = if (topBarMeasuredHeightPx > 0) topBarMeasuredHeightPx else fallbackTopBarPx
        val clearancePx = with(density) { 8.dp.roundToPx() }
        val maxBottomSlotHeightDp = if (constraints.hasBoundedHeight) {
            with(density) {
                (constraints.maxHeight - effectiveTopBarPx - clearancePx)
                    .coerceAtLeast(0)
                    .toDp()
            }
        } else {
            Dp.Unspecified
        }

        LaunchedEffect(anyDrawerExpanded, currentSheetHeightPx, collapsedSheetHeightPx, viewportHeightPx) {
            if (currentSheetHeightPx <= 0) return@LaunchedEffect
            val maxExpandedPx = if (viewportHeightPx > 0) (viewportHeightPx * 0.54f).roundToInt() else currentSheetHeightPx
            val reported = if (anyDrawerExpanded) {
                val base = if (collapsedSheetHeightPx > 0) collapsedSheetHeightPx else currentSheetHeightPx
                minOf(base, maxExpandedPx)
            } else {
                currentSheetHeightPx
            }
            onSheetHeightChanged(reported)
        }

        // Pure Top Floating Destination Pill (measured separately) + Top Row 2 (LiftModeSegmentedPill + right rail)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(topBarModifier)
                .fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { topPillHeightPx = it.height }
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .testTag("route_preview_top_pill"),
                    shape = CircleShape,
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
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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

                        DestinationHeaderIcon(
                            badge = destinationBadge,
                            gradingSystem = gradingSystem,
                            isNight = isNight,
                            isLapMode = isLapMode
                        )

                        Text(
                            text = destinationTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (showLiftModeSwitch || onToggleOrientationMode != null || onToggleLightingMode != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, start = 12.dp, end = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    if (showLiftModeSwitch) {
                        LiftModeSegmentedPill(
                            isLapMode = isLapMode,
                            isNight = isNight,
                            onSelectLapMode = { wantLap -> onLapModeChange(wantLap) },
                            modifier = Modifier
                                .weight(1f)
                                .onSizeChanged { liftPillHeightPx = it.height }
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    if (onToggleOrientationMode != null || onToggleLightingMode != null) {
                        Column(
                            modifier = Modifier.width(IntrinsicSize.Max),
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
            }
        }

        // Docked Material 3 bottom sheet (with optional Closure Undo Snackbar directly above)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(bottomSheetModifier)
                .fillMaxWidth()
                .then(
                    if (maxBottomSlotHeightDp != Dp.Unspecified) {
                        Modifier.heightIn(max = maxBottomSlotHeightDp)
                    } else {
                        Modifier
                    }
                )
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
                    .weight(1f, fill = false)
                    .onGloballyPositioned { coords ->
                        val h = coords.size.height
                        currentSheetHeightPx = h
                        if (!anyDrawerExpanded) {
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

                    // Scrollable middle sheet body (drag handle stays at top, Start Navigation stays pinned at bottom)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {

                    // M1: Slim Active Avoids banner directly above MAX + [Tune]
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
                            withStyle(SpanStyle(color = alpenglowOnContainer, fontWeight = FontWeight.Bold)) {
                                append("Manage")
                            }
                        }
                        Surface(
                            onClick = onManageAvoidsClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                            color = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar,
                            border = BorderStroke(
                                1.dp,
                                if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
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

                    // 1-Row MaxDifficultySegmentedBar + [Tune] Button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MaxDifficultySegmentedBar(
                            selected = riderProfile.maxDifficulty,
                            gradingSystem = gradingSystem,
                            onSelect = { tier ->
                                onRiderProfileChange(riderProfile.copy(maxDifficulty = tier))
                            },
                            isNight = isNight,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        RoutingTuneButton(
                            expanded = routingTrayExpanded,
                            hasActiveRules = riderProfile.hasActiveRoutingRules,
                            isNight = isNight,
                            reduceMotion = reduceMotion,
                            onClick = {
                                val next = !routingTrayExpanded
                                routingTrayState.targetState = next
                                if (next) {
                                    stepsDrawerState.targetState = false
                                    liftWaitState.targetState = false
                                }
                            },
                            modifier = Modifier.fillMaxHeight()
                        )
                    }

                    // Inline Expandable Routing Tray (mutually exclusive with steps & lift wait)
                    AnimatedVisibility(
                        visibleState = routingTrayState,
                        enter = if (reduceMotion) {
                            EnterTransition.None
                        } else {
                            expandVertically(
                                tween(MalamuteMotion.STATE_SWAP_ENTER_MS, easing = MalamuteMotion.StandardEasing)
                            ) + fadeIn(
                                tween(MalamuteMotion.STATE_SWAP_ENTER_MS, easing = MalamuteMotion.StandardEasing)
                            )
                        },
                        exit = if (reduceMotion) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(
                                tween(MalamuteMotion.STATE_SWAP_EXIT_MS, easing = MalamuteMotion.ExitEasing)
                            ) + fadeOut(
                                tween(MalamuteMotion.STATE_SWAP_EXIT_MS, easing = MalamuteMotion.ExitEasing)
                            )
                        }
                    ) {
                        RoutingRulesTray(
                            riderProfile = riderProfile,
                            isNight = isNight,
                            reduceMotion = reduceMotion,
                            onRiderProfileChange = onRiderProfileChange
                        )
                    }

                    // Unified Trade-Off Route Cards (1, 2, or 3 columns) OR actionable failure card
                    if (displayRoutes.isNotEmpty()) {
                        val columnCount = displayRoutes.size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max)
                                .then(if (columnCount > 1) Modifier.selectableGroup() else Modifier),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            displayRoutes.forEachIndexed { index, route ->
                                RouteTradeOffCard(
                                    route = route,
                                    riderProfile = riderProfile,
                                    gradingSystem = gradingSystem,
                                    selected = index == safeIndex,
                                    columnCount = columnCount,
                                    isNight = isNight,
                                    onClick = { onSelectRoute(index) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }
                    } else {
                            val selectableTiers = DifficultyTier.selectableFor(gradingSystem)
                            val highestTier = selectableTiers.last()
                            val hasAvoids = avoidedRunCount + avoidedLiftCount > 0
                            val blockedByAvoids = hasAvoids &&
                                (failureReason == null || failureReason.contains("avoided", ignoreCase = true))
                            val canRaiseCap = riderProfile.maxDifficulty.rank < highestTier.rank &&
                                (failureReason == null || failureReason.contains("difficulty cap", ignoreCase = true))

                            val recoveryAction: Pair<String, () -> Unit>? = when {
                                blockedByAvoids -> "Manage avoids" to onManageAvoidsClick
                                canRaiseCap -> "Raise cap to ${highestTier.displayLabel}" to {
                                    onRiderProfileChange(riderProfile.copy(maxDifficulty = highestTier))
                                }
                                hasAvoids -> "Manage avoids" to onManageAvoidsClick
                                riderProfile.hasActiveRoutingRules -> "Adjust routing rules" to {
                                    routingTrayState.targetState = true
                                    stepsDrawerState.targetState = false
                                    liftWaitState.targetState = false
                                }
                                else -> null
                            }

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 128.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "No route available",
                                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = failureReason
                                                ?: "Try raising your max difficulty or adjusting avoids and routing rules.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (recoveryAction != null) {
                                        OutlinedButton(
                                            onClick = recoveryAction.second,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.5.dp, alpenglowColor),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = alpenglowOnContainer
                                            ),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                                        ) {
                                            Text(
                                                text = recoveryAction.first,
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                    }

                    // Demoted self-hiding Assumed lift wait footnote (0.dp when no route uses lifts)
                    if (showAssumedLiftWait) {
                        val waitSummary = when (riderProfile.queueWaitPreset) {
                            QueueWaitPreset.QUIET -> "Quiet (2m)"
                            QueueWaitPreset.NORMAL -> "Normal (5m)"
                            QueueWaitPreset.BUSY -> "Busy (12m)"
                        }
                        val footnoteText = buildAnnotatedString {
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                                append("Assumed lift wait: ")
                            }
                            withStyle(
                                SpanStyle(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold
                                )
                            ) {
                                append(waitSummary)
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = if (liftWaitExpanded) "Collapse lift wait" else "Change assumed lift wait"
                                    ) {
                                        val next = !liftWaitExpanded
                                        liftWaitState.targetState = next
                                        if (next) {
                                            routingTrayState.targetState = false
                                            stepsDrawerState.targetState = false
                                        }
                                    }
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = footnoteText,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 12.5.sp,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = if (liftWaitExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (liftWaitExpanded) "Hide lift wait presets" else "Show lift wait presets",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            AnimatedVisibility(
                                visibleState = liftWaitState,
                                enter = if (reduceMotion) {
                                    EnterTransition.None
                                } else {
                                    expandVertically(
                                        tween(MalamuteMotion.STATE_SWAP_ENTER_MS, easing = MalamuteMotion.StandardEasing)
                                    ) + fadeIn(
                                        tween(MalamuteMotion.STATE_SWAP_ENTER_MS, easing = MalamuteMotion.StandardEasing)
                                    )
                                },
                                exit = if (reduceMotion) {
                                    ExitTransition.None
                                } else {
                                    shrinkVertically(
                                        tween(MalamuteMotion.STATE_SWAP_EXIT_MS, easing = MalamuteMotion.ExitEasing)
                                    ) + fadeOut(
                                        tween(MalamuteMotion.STATE_SWAP_EXIT_MS, easing = MalamuteMotion.ExitEasing)
                                    )
                                }
                            ) {
                                MalamuteSegmentedControl(
                                    options = QueueWaitPreset.entries.map { SegmentedOption(it, it.shortLabel) },
                                    selected = riderProfile.queueWaitPreset,
                                    onSelect = onQueueWaitChange,
                                    compact = true,
                                    isDark = isNight
                                )
                            }
                        }
                    }

                    // Compact expandable 2-tier step-list preview + quiet tonal Preview/Sim launch pill
                    val fontScale = LocalDensity.current.fontScale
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = {
                                    val next = !stepsExpanded
                                    stepsDrawerState.targetState = next
                                    if (next) {
                                        routingTrayState.targetState = false
                                        liftWaitState.targetState = false
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .defaultMinSize(minHeight = 48.dp),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .defaultMinSize(minHeight = 48.dp),
                                shape = MaterialTheme.shapes.medium,
                                color = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar,
                                border = BorderStroke(
                                    1.dp,
                                    if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                            visibleState = stepsDrawerState,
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
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                    } // end scrollable middle Column

                    // Primary Start Navigation CTA (pinned at bottom)
                    val startEnabled = selectedRoute != null
                    Button(
                        onClick = { selectedRoute?.let(onStartNavigation) },
                        shapes = ButtonDefaults.shapes(
                            shape = CircleShape,
                            pressedShape = if (reduceMotion) CircleShape else MaterialTheme.shapes.medium
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 60.dp),
                        enabled = startEnabled,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                            disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.55f)
                        ),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = if (isNight) 0.dp else 6.dp
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Icon(
                            imageVector = if (isLapMode) Icons.Default.Loop else Icons.Default.Navigation,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                isLapMode && selectedRoute != null ->
                                    "Start Lap · ${UnitFormatter.formatEta(selectedRoute.totalDurationSeconds)}"
                                isLapMode -> "Start Lap"
                                selectedRoute != null ->
                                    "Start Navigation · ${UnitFormatter.formatEta(selectedRoute.totalDurationSeconds)}"
                                else -> "Start Navigation"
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
private fun LiftModeSegmentedPill(
    isLapMode: Boolean,
    isNight: Boolean,
    onSelectLapMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val trackBg = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar
    val trackBorder = if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val routeThumbBg = if (isNight) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSurface
    val routeThumbBorder = if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val routeSelectedInk = if (isNight) MalamuteColors.NightInk else MalamuteColors.SlateInk
    val lapThumbBg = if (isNight) MalamuteColors.AlpenglowContainerNight else MalamuteColors.AlpenglowContainer
    val lapThumbBorder = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val lapSelectedInk = if (isNight) MalamuteColors.AlpenglowOnContainerNight else MalamuteColors.AlpenglowOnContainer
    val unselectedInk = if (isNight) MalamuteColors.NightInkSecondary else MalamuteColors.SlateInkSecondary
    val fontScale = LocalDensity.current.fontScale

    Surface(
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        shape = MaterialTheme.shapes.medium,
        color = trackBg,
        border = BorderStroke(1.dp, trackBorder),
        shadowElevation = if (isNight) 0.dp else 4.dp
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useCompactWeights = fontScale >= 1.2f && maxWidth < 290.dp
            val routeWeight = if (useCompactWeights) 1.18f else 1f
            val lapWeight = if (useCompactWeights) 0.82f else 1f

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max)
                    .padding(horizontal = 4.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(routeWeight)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = !isLapMode,
                            onClick = { onSelectLapMode(false) },
                            role = Role.RadioButton
                        )
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val selected = !isLapMode
                    val ink = if (selected) routeSelectedInk else unselectedInk
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .defaultMinSize(minHeight = 40.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) routeThumbBg else Color.Transparent,
                        border = if (selected) BorderStroke(1.dp, routeThumbBorder) else null
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Route,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Route to Lift",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(lapWeight)
                        .fillMaxHeight()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = isLapMode,
                            onClick = { onSelectLapMode(true) },
                            role = Role.RadioButton
                        )
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val selected = isLapMode
                    val ink = if (selected) lapSelectedInk else unselectedInk
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .defaultMinSize(minHeight = 40.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) lapThumbBg else Color.Transparent,
                        border = if (selected) BorderStroke(1.5.dp, lapThumbBorder) else null
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Loop,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Lap Lift",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold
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
    }
}

@Composable
private fun RoutingTuneButton(
    expanded: Boolean,
    hasActiveRules: Boolean,
    isNight: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val targetCorner = when {
        pressed && !reduceMotion -> 12.dp
        expanded -> 26.dp
        else -> 16.dp
    }
    val cornerRadius by animateDpAsState(
        targetValue = targetCorner,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            MaterialTheme.motionScheme.fastSpatialSpec()
        },
        label = "tuneCornerRadius"
    )

    val alpenglowColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val bgColor = when {
        expanded && isNight -> MalamuteColors.AlpenglowContainerNight
        expanded -> MalamuteColors.AlpenglowContainer
        isNight -> MalamuteColors.NightSubbar
        else -> MalamuteColors.PorcelainSubbar
    }
    val borderColor = when {
        expanded -> alpenglowColor
        isNight -> MalamuteColors.NightOutline
        else -> MalamuteColors.SlateOutline
    }
    val iconTint = when {
        expanded && isNight -> MalamuteColors.AlpenglowOnContainerNight
        expanded -> MalamuteColors.AlpenglowOnContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val desc = if (hasActiveRules) "Routing rules, active" else "Routing rules"

    Surface(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minWidth = 52.dp, minHeight = 52.dp)
            .semantics {
                contentDescription = desc
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            },
        shape = RoundedCornerShape(cornerRadius.coerceAtLeast(0.dp)),
        color = bgColor,
        border = BorderStroke(if (expanded) 1.5.dp else 1.dp, borderColor),
        interactionSource = interactionSource
    ) {
        Box(modifier = Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 52.dp)) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(22.dp)
                    .align(Alignment.Center)
            )
            if (hasActiveRules && !expanded) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(bgColor)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(alpenglowColor)
                )
            }
        }
    }
}

@Composable
private fun RoutingRulesTray(
    riderProfile: RiderProfile,
    isNight: Boolean,
    reduceMotion: Boolean,
    onRiderProfileChange: (RiderProfile) -> Unit
) {
    val trayBg = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.CardUnselectedDay
    val trayBorder = if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
    val resetInk = if (isNight) MalamuteColors.AlpenglowOnContainerNight else MalamuteColors.AlpenglowOnContainer
    val isCustomised = riderProfile.isCustomisedFromPreset
    val caption = riderRoutingHelperCaption(riderProfile)
    val resetAlpha by animateFloatAsState(
        targetValue = if (isCustomised) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else tween(120),
        label = "trayResetAlpha"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = trayBg,
        border = BorderStroke(1.dp, trayBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 0.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MalamuteSegmentedControl(
                    options = listOf(
                        SegmentedOption(RiderType.SKIER, "Skier"),
                        SegmentedOption(RiderType.SNOWBOARDER, "Snowboarder")
                    ),
                    selected = riderProfile.riderType,
                    onSelect = { type -> onRiderProfileChange(riderProfile.applyPreset(type)) },
                    compact = true,
                    isDark = isNight
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RoutingRuleToggleChip(
                        label = "Avoid Flats",
                        checked = riderProfile.avoidCatwalks,
                        isNight = isNight,
                        reduceMotion = reduceMotion,
                        onToggle = {
                            onRiderProfileChange(riderProfile.copy(avoidCatwalks = !riderProfile.avoidCatwalks))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    RoutingRuleToggleChip(
                        label = "Avoid T-Bars",
                        checked = riderProfile.avoidSurfaceLifts,
                        isNight = isNight,
                        reduceMotion = reduceMotion,
                        onToggle = {
                            onRiderProfileChange(riderProfile.copy(avoidSurfaceLifts = !riderProfile.avoidSurfaceLifts))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RoutingRuleToggleChip(
                        label = "Avoid Moguls",
                        checked = riderProfile.avoidMoguls,
                        isNight = isNight,
                        reduceMotion = reduceMotion,
                        onToggle = {
                            onRiderProfileChange(riderProfile.copy(avoidMoguls = !riderProfile.avoidMoguls))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    RoutingRuleToggleChip(
                        label = "Avoid Glades",
                        checked = riderProfile.avoidGlades,
                        isNight = isNight,
                        reduceMotion = reduceMotion,
                        onToggle = {
                            onRiderProfileChange(riderProfile.copy(avoidGlades = !riderProfile.avoidGlades))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(start = 6.dp, end = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .alpha(resetAlpha)
                        .clip(RoundedCornerShape(10.dp))
                        .then(if (isCustomised) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() })
                        .clickable(enabled = isCustomised, role = Role.Button) {
                            onRiderProfileChange(riderProfile.resetToPreset())
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = resetInk,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun RoutingRuleToggleChip(
    label: String,
    checked: Boolean,
    isNight: Boolean,
    reduceMotion: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cornerRadius by animateDpAsState(
        targetValue = if (checked) 24.dp else 12.dp,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            MaterialTheme.motionScheme.fastSpatialSpec()
        },
        label = "ruleChipCornerRadius"
    )

    val alpenglowColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val bgColor = when {
        checked && isNight -> MalamuteColors.AlpenglowContainerNight
        checked -> MalamuteColors.AlpenglowContainer
        isNight -> MalamuteColors.NightSurface
        else -> MalamuteColors.PorcelainSurface
    }
    val borderColor = when {
        checked -> alpenglowColor
        isNight -> MalamuteColors.NightOutline
        else -> MalamuteColors.SlateOutline
    }
    val inkColor = when {
        checked && isNight -> MalamuteColors.AlpenglowOnContainerNight
        checked -> MalamuteColors.AlpenglowOnContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        checked = checked,
        onCheckedChange = { onToggle() },
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        shape = RoundedCornerShape(cornerRadius.coerceAtLeast(0.dp)),
        color = bgColor,
        border = BorderStroke(if (checked) 1.5.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = inkColor,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .padding(1.5.dp)
                        .border(
                            width = 1.5.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                alpha = if (isNight) 0.45f else 0.58f
                            ),
                            shape = RoundedCornerShape(4.dp)
                        )
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = inkColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun riderRoutingHelperCaption(profile: RiderProfile): String = when {
    profile.isCustomisedFromPreset -> {
        val n = profile.activeRuleCount
        when {
            n <= 0 -> "Customised"
            n == 1 -> "Customised · 1 rule"
            else -> "Customised · $n rules"
        }
    }
    profile.riderType == RiderType.SNOWBOARDER -> "Snowboarder defaults"
    else -> "Skier defaults"
}

internal fun formatRouteCardTitle(
    route: SkiRoute,
    riderType: RiderType
): String {
    val canonical = RouteTradeOff.entries.filter { it in route.matchedTradeOffs }
    return when {
        canonical.size <= 1 -> route.tradeOff.labelFor(riderType)
        canonical.size == 2 -> canonical.joinToString("\u00A0• ") {
            it.labelFor(riderType).replace(' ', '\u00A0')
        }
        else -> "Best overall"
    }
}

@Composable
private fun RouteTradeOffCard(
    route: SkiRoute,
    riderProfile: RiderProfile,
    gradingSystem: GradingSystem,
    selected: Boolean,
    columnCount: Int,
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
    val borderWidth = if (selected) 2.dp else 1.dp
    val cardShape = MaterialTheme.shapes.medium
    val horizontalPad = when {
        columnCount == 1 -> 12.dp
        columnCount == 3 -> 9.dp
        else -> 10.dp
    }
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val liftLabel = when (route.liftCount) {
        0 -> "0 lifts"
        1 -> "1 lift"
        else -> "${route.liftCount} lifts"
    }
    val metaFontSize = if (columnCount == 3) 11.sp else 11.5.sp
    val metaLineHeight = if (columnCount == 3) 14.sp else 14.5.sp
    val metaStyle = MaterialTheme.typography.bodyMedium.copy(
        fontSize = metaFontSize,
        lineHeight = metaLineHeight,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )
    val titleBoxMinHeight = if (columnCount >= 2 && fontScale >= 1.2f) {
        with(density) { (13.5.sp * 2).toDp() }
    } else {
        18.dp
    }

    val cardContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPad, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = titleBoxMinHeight),
                        contentAlignment = Alignment.TopStart
                    ) {
                        Box(
                            modifier = Modifier.defaultMinSize(minHeight = 18.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = formatRouteCardTitle(route, riderProfile.riderType),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.SansSerif,
                                    fontSize = 12.sp,
                                    lineHeight = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.em
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    DifficultyBadge(
                        difficulty = route.rawMaxDifficulty,
                        gradingSystem = gradingSystem,
                        size = 18.dp,
                        haloColor = bgColor,
                        isNight = isNight
                    )
                }

                val etaFontSize = if (fontScale >= 1.2f) 20.sp else 22.sp
                val etaLineHeight = if (fontScale >= 1.2f) 23.sp else 25.sp
                Text(
                    text = UnitFormatter.formatEtaMinutesShort(route.totalDurationSeconds),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = etaFontSize,
                        lineHeight = etaLineHeight,
                        fontWeight = FontWeight.ExtraBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (columnCount == 1) {
                    Text(
                        text = "$liftLabel · ${UnitFormatter.formatDistance(route.totalDistanceMeters, riderProfile.unitSystem)} · ${UnitFormatter.formatVerticalDrop(route.verticalDropMeters, riderProfile.unitSystem)} vert",
                        style = metaStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (fontScale >= 1.2f) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "$liftLabel · ${UnitFormatter.formatDistance(route.totalDistanceMeters, riderProfile.unitSystem)}",
                        style = metaStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (fontScale >= 1.2f) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = "${UnitFormatter.formatVerticalDrop(route.verticalDropMeters, riderProfile.unitSystem)} vert",
                        style = metaStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (fontScale >= 1.2f) 2 else 1,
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

    val cardModifier = modifier.defaultMinSize(minHeight = 128.dp)
    if (columnCount == 1) {
        Surface(
            modifier = cardModifier,
            shape = cardShape,
            color = bgColor,
            border = BorderStroke(borderWidth, borderColor),
            content = cardContent
        )
    } else {
        Surface(
            selected = selected,
            onClick = onClick,
            modifier = cardModifier.semantics { role = Role.RadioButton },
            shape = cardShape,
            color = bgColor,
            border = BorderStroke(borderWidth, borderColor),
            content = cardContent
        )
    }
}

@Composable
internal fun RouteLegRibbonBar(
    ribbons: List<RouteLegRibbon>,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    modifier: Modifier = Modifier
) {
    val gapDp = if (ribbons.size >= 5) 2.5.dp else 3.dp
    val a11yDescription = if (ribbons.isEmpty()) {
        "Route leg"
    } else {
        "Route legs: " + ribbons.joinToString(", ") { seg ->
            when {
                seg.isLift -> "Lift"
                seg.difficulty == RawDifficulty.WALK -> "Walk"
                else -> seg.difficulty.toRiderTier(gradingSystem).displayLabel
            }
        }
    }

    Row(
        modifier = modifier
            .height(5.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = a11yDescription
            },
        horizontalArrangement = Arrangement.spacedBy(gapDp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (ribbons.isEmpty()) {
            val fallbackColor = MaterialTheme.colorScheme.primary
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                val radiusPx = 2.5.dp.toPx()
                drawRoundRect(
                    color = fallbackColor,
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            }
        } else {
            val liftStrokeColor = if (isNight) MalamuteColors.LiftHollowNight else MalamuteColors.LiftSlate
            val walkColor = if (isNight) MalamuteColors.RibbonWalkNight else MalamuteColors.RibbonWalkDay
            val doubleBlackDashColor = if (isNight) MalamuteColors.NightCanvas else MalamuteColors.PorcelainSurface

            for (seg in ribbons) {
                val isWalk = !seg.isLift && seg.difficulty == RawDifficulty.WALK
                val runColor = if (!seg.isLift && !isWalk) {
                    difficultyFillColor(seg.difficulty, gradingSystem, isNight)
                } else {
                    Color.Transparent
                }
                Canvas(
                    modifier = Modifier
                        .weight(seg.fraction.coerceAtLeast(0.08f))
                        .fillMaxHeight()
                ) {
                    val outerRadius = 2.5.dp.toPx()
                    when {
                        seg.isLift -> {
                            // H1: Plain hollow capsule with 1.25.dp inset stroke & transparent interior
                            val strokePx = 1.25.dp.toPx()
                            val halfStroke = strokePx / 2f
                            val insetRadius = (outerRadius - halfStroke).coerceAtLeast(0.5f)
                            val rectW = (size.width - strokePx).coerceAtLeast(1f)
                            val rectH = (size.height - strokePx).coerceAtLeast(1f)
                            drawRoundRect(
                                color = liftStrokeColor,
                                topLeft = Offset(halfStroke, halfStroke),
                                size = Size(rectW, rectH),
                                cornerRadius = CornerRadius(insetRadius, insetRadius),
                                style = Stroke(width = strokePx)
                            )
                        }
                        isWalk -> {
                            // Centered 2.dp bar for walking connectors
                            val walkH = 2.dp.toPx().coerceAtMost(size.height)
                            val walkTop = (size.height - walkH) / 2f
                            val walkRadius = walkH / 2f
                            drawRoundRect(
                                color = walkColor,
                                topLeft = Offset(0f, walkTop),
                                size = Size(size.width, walkH),
                                cornerRadius = CornerRadius(walkRadius, walkRadius)
                            )
                        }
                        else -> {
                            drawRoundRect(
                                color = runColor,
                                cornerRadius = CornerRadius(outerRadius, outerRadius)
                            )
                            if (seg.difficulty == RawDifficulty.DOUBLE_BLACK && size.width > 4.dp.toPx()) {
                                val capsulePath = Path().apply {
                                    addRoundRect(
                                        RoundRect(
                                            left = 0f,
                                            top = 0f,
                                            right = size.width,
                                            bottom = size.height,
                                            cornerRadius = CornerRadius(outerRadius, outerRadius)
                                        )
                                    )
                                }
                                clipPath(capsulePath) {
                                    val dashPx = 3.dp.toPx()
                                    val insetX = 1.5.dp.toPx()
                                    val endX = (size.width - insetX).coerceAtLeast(insetX)
                                    val cy = size.height / 2f
                                    drawLine(
                                        color = doubleBlackDashColor,
                                        start = Offset(insetX, cy),
                                        end = Offset(endX, cy),
                                        strokeWidth = 1.5.dp.toPx(),
                                        cap = StrokeCap.Butt,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, dashPx), 0f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
