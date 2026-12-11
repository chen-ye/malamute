package com.malamute.ski.ui.components

import android.icu.util.MeasureUnit
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.NavSessionMode
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.nav.SkiStepMeta
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion
import com.stadiamaps.ferrostar.composeui.theme.InstructionRowTheme
import com.stadiamaps.ferrostar.composeui.views.components.InstructionsView
import com.stadiamaps.ferrostar.ui.formatters.DistanceFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent

private const val HOLD_TO_END_DURATION_MS = 700L

private enum class NavBannerKind {
    ARRIVAL,
    CHAIRLIFT_QUIET,
    ACTIVE_TURN
}

private data class RetainedNavUndo(
    val trailName: String,
    val subtitle: String,
    val seconds: Int
)

/**
 * Custom Ferrostar [DistanceFormatter] adhering to Malamute Metric/Imperial preferences.
 */
class SkiDistanceFormatter(
    private val unitSystem: UnitSystem
) : DistanceFormatter {
    override fun recommendedUnit(distanceInMeters: Double): MeasureUnit = when (unitSystem) {
        UnitSystem.METRIC -> if (distanceInMeters >= 1000.0) MeasureUnit.KILOMETER else MeasureUnit.METER
        UnitSystem.IMPERIAL -> if (distanceInMeters * 3.28084 >= 1000.0) MeasureUnit.MILE else MeasureUnit.FOOT
    }

    override fun roundedDistanceForUnit(distanceInMeters: Double): Double = distanceInMeters

    override fun format(distanceInMeters: Double): String =
        UnitFormatter.formatDistance(distanceInMeters, unitSystem)
}

/**
 * Unified 3-mode Turn-by-Turn Navigation shell (`LIVE`, `STEP_PREVIEW`, `HIGH_FIDELITY_SIM`)
 * layered over [com.malamute.ski.map.SkiMapView].
 *
 * Includes:
 * - Unified single `20.dp` Turn Banner card hosting `ACTIVE_TURN` / `CHAIRLIFT_QUIET` / `ARRIVAL`
 *   content, optional `THEN` next-step sub-banner, flush transport footer (`Step Control Dock` or
 *   `Sim Transport Footer`), and expandable `RouteTimelineStepList` drawer
 * - Right-edge `Course-Up`/`North-Up`, `DAY`/`NIGHT`, and `CENTER` rail controls
 * - Corner glove pads (`REPEAT`, `MUTE`, `DETOUR`, `HOLD TO END` 700ms; or `START NAV` / `DETOUR` / `EXIT` in Step Preview)
 * - 5-second `AvoidUndoSnackbar` directly above the corner glove pads
 */
@Composable
fun NavigationScreen(
    snapshot: ActiveNavUiSnapshot,
    gradingSystem: GradingSystem,
    unitSystem: UnitSystem,
    cameraMode: MapCameraMode,
    lightingMode: MapLightingMode,
    isNight: Boolean,
    showRecenter: Boolean,
    pendingUndoTrailName: String?,
    pendingUndoSubtitle: String?,
    pendingUndoSeconds: Int,
    externalHintMessage: String?,
    onToggleCameraMode: () -> Unit,
    onToggleLightingMode: () -> Unit,
    onRecenter: () -> Unit,
    onRepeatCue: () -> Unit,
    onToggleMute: () -> Unit,
    onDetour: () -> Unit = {},
    onUndoClosure: () -> Unit,
    onEndNavigation: () -> Unit,
    modifier: Modifier = Modifier,
    isLockScreenMode: Boolean = false,
    navSessionMode: NavSessionMode = NavSessionMode.LIVE,
    isSimulationPaused: Boolean = false,
    simulationSpeedMultiplier: Double = 1.0,
    onCycleSimulationSpeed: () -> Unit = {},
    onToggleSimulationPause: () -> Unit = {},
    onSkipToNextStep: () -> Unit = {},
    stepPreviewStepIndex: Int = 0,
    stepPreviewTotalSteps: Int = 0,
    onStepPreviewPrev: () -> Unit = {},
    onStepPreviewNext: () -> Unit = {},
    onStepPreviewJumpToIndex: (Int) -> Unit = {},
    onStartNavFromStepPreview: () -> Unit = {},
    onExitStepPreview: () -> Unit = {},
    topChromeModifier: Modifier = Modifier,
    bottomChromeModifier: Modifier = Modifier,
    orientationDisplayMode: MapCameraMode = cameraMode,
    onTopOverlayHeightChanged: (Int) -> Unit = {},
    onBottomCenterHeightChanged: (Int) -> Unit = {},
    isAerialOffline: Boolean = false,
    onAvoidEntity: ((logicalEntityId: String, name: String) -> Unit)? = null,
    isOrientationTrackingActive: Boolean = cameraMode != MapCameraMode.FREE_PAN
) {
    val reduceMotion = MalamuteMotion.rememberReduceMotion()
    var localHoldHintVisible by remember { mutableStateOf(false) }
    var isStepsExpanded by remember(snapshot.routeUuid) { mutableStateOf(false) }
    val lastQuietLiftMetaHolder = remember { object { var value: SkiStepMeta? = null } }
    val lastUndoHolder = remember { object { var value: RetainedNavUndo? = null } }
    val lastHintTextHolder = remember { object { var value: String = "" } }

    if (snapshot.isChairliftQuietMode && snapshot.currentStepMeta != null) {
        lastQuietLiftMetaHolder.value = snapshot.currentStepMeta
    }
    if (pendingUndoTrailName != null) {
        lastUndoHolder.value = RetainedNavUndo(
            trailName = pendingUndoTrailName,
            subtitle = pendingUndoSubtitle ?: "Rerouting...",
            seconds = pendingUndoSeconds
        )
    }

    LaunchedEffect(localHoldHintVisible) {
        if (localHoldHintVisible) {
            delay(1800L)
            localHoldHintVisible = false
        }
    }

    val curMeta = snapshot.currentStepMeta
    val nextMeta = snapshot.nextStepMeta
    val activeRoute = snapshot.activeSkiRoute
    val canDetour = remember(snapshot) { canDetourFromSnapshot(snapshot) }
    val canExpandSteps = activeRoute != null && !isLockScreenMode
    val bannerKind = when {
        snapshot.isComplete -> NavBannerKind.ARRIVAL
        snapshot.isChairliftQuietMode && curMeta != null -> NavBannerKind.CHAIRLIFT_QUIET
        else -> NavBannerKind.ACTIVE_TURN
    }

    var outerTopHeightPx by remember { mutableIntStateOf(0) }
    var expandedStepsHeightPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(isLockScreenMode, navSessionMode, bannerKind) {
        if (isLockScreenMode || (navSessionMode != NavSessionMode.STEP_PREVIEW && bannerKind != NavBannerKind.ACTIVE_TURN)) {
            isStepsExpanded = false
        }
    }

    LaunchedEffect(isStepsExpanded, canExpandSteps, reduceMotion) {
        if (reduceMotion && !(isStepsExpanded && canExpandSteps)) {
            expandedStepsHeightPx = 0
        }
    }

    val alpenglowColor = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val surfaceColor = MaterialTheme.colorScheme.surface
    val subbarColor = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar
    val cardBorderColor = if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline
    val density = LocalDensity.current

    val activeHint = if (localHoldHintVisible) {
        if (snapshot.isLapMode) "Hold 0.7s to end lap" else "Hold 0.7s to end navigation"
    } else {
        externalHintMessage
    }
    if (!activeHint.isNullOrBlank()) {
        lastHintTextHolder.value = activeHint
    }

    val reportedTopHeightPx = (outerTopHeightPx - expandedStepsHeightPx).coerceAtLeast(0)
    LaunchedEffect(reportedTopHeightPx) {
        if (reportedTopHeightPx > 0) {
            onTopOverlayHeightChanged(reportedTopHeightPx)
        }
    }

    var bottomStackHeightPx by remember { mutableIntStateOf(0) }
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density) + with(density) { 12.dp.roundToPx() }
    val reportedBottomCenterHeightPx = if (!activeHint.isNullOrBlank() || pendingUndoTrailName != null) {
        bottomStackHeightPx
    } else {
        navBarBottomPx
    }
    LaunchedEffect(reportedBottomCenterHeightPx) {
        onBottomCenterHeightChanged(reportedBottomCenterHeightPx)
    }

    val latestOnStepPreviewPrev by rememberUpdatedState(onStepPreviewPrev)
    val latestOnStepPreviewNext by rememberUpdatedState(onStepPreviewNext)

    Box(modifier = modifier.fillMaxSize()) {
        // Top Navigation Banner (measured independently of right rail; excludes expanded drawer)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(topChromeModifier)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { outerTopHeightPx = it.height }
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                AnimatedVisibility(
                    visible = isLockScreenMode,
                    enter = MalamuteMotion.topChromeEnter(reduceMotion),
                    exit = MalamuteMotion.topChromeExit(reduceMotion),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Surface(
                        modifier = Modifier.padding(bottom = 8.dp),
                        shape = CircleShape,
                        color = MalamuteColors.SlateInk,
                        contentColor = Color.White,
                        border = if (isNight) BorderStroke(1.dp, MalamuteColors.NightOutline) else null,
                        shadowElevation = if (isNight) 0.dp else 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "LOCK SCREEN · MAP PAN LOCKED",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                val swipeThresholdPx = with(density) { 48.dp.toPx() }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .then(
                            if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                                Modifier.pointerInput(navSessionMode) {
                                    var totalDragX = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = { totalDragX = 0f },
                                        onHorizontalDrag = { _, dragAmount ->
                                            totalDragX += dragAmount
                                        },
                                        onDragEnd = {
                                            if (totalDragX <= -swipeThresholdPx) {
                                                latestOnStepPreviewNext()
                                            } else if (totalDragX >= swipeThresholdPx) {
                                                latestOnStepPreviewPrev()
                                            }
                                            totalDragX = 0f
                                        },
                                        onDragCancel = { totalDragX = 0f }
                                    )
                                }
                            } else {
                                Modifier
                            }
                        ),
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceColor,
                    border = BorderStroke(1.dp, cardBorderColor),
                    shadowElevation = if (isNight) 0.dp else 6.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AnimatedContent(
                            targetState = bannerKind,
                            transitionSpec = { MalamuteMotion.bannerSwapSpec(reduceMotion) },
                            label = "navBannerStateSwap"
                        ) { targetKind ->
                            when (targetKind) {
                                NavBannerKind.ARRIVAL -> {
                                    val arrivalName = snapshot.destinationLabel.ifBlank {
                                        curMeta?.let {
                                            RouteStepBuilder.formatEntityDisplayName(
                                                it.name,
                                                it.difficulty,
                                                it.kind == StepKind.LIFT,
                                                gradingSystem
                                            )
                                        } ?: "Destination"
                                    }
                                    ArrivalCompleteBanner(
                                        destinationLabel = arrivalName,
                                        alpenglowColor = alpenglowColor,
                                        showDoneButton = navSessionMode != NavSessionMode.STEP_PREVIEW,
                                        onDone = onEndNavigation
                                    )
                                }
                                NavBannerKind.CHAIRLIFT_QUIET -> {
                                    val liftMeta = curMeta ?: lastQuietLiftMetaHolder.value
                                    if (liftMeta != null) {
                                        val canExpandQuiet = canExpandSteps && navSessionMode == NavSessionMode.STEP_PREVIEW
                                        ChairliftQuietModeContent(
                                            liftMeta = liftMeta,
                                            nextMeta = nextMeta,
                                            activeSkiRoute = activeRoute,
                                            distanceToUnloadM = snapshot.distanceToNextManeuverM,
                                            durationRemainingS = snapshot.durationToNextManeuverS,
                                            destinationLabel = snapshot.destinationLabel,
                                            gradingSystem = gradingSystem,
                                            isNight = isNight,
                                            isLapMode = snapshot.isLapMode,
                                            lapLiftName = snapshot.lapLiftName,
                                            isOnLappedLiftChain = snapshot.isOnLappedLiftChain,
                                            modifier = if (canExpandQuiet) {
                                                Modifier.clickable(
                                                    onClickLabel = if (isStepsExpanded) "Collapse route steps" else "Expand route steps"
                                                ) {
                                                    isStepsExpanded = !isStepsExpanded
                                                }
                                            } else {
                                                Modifier
                                            }
                                        )
                                    }
                                }
                                NavBannerKind.ACTIVE_TURN -> {
                                    val activeVisual: VisualInstruction = snapshot.visualInstruction ?: buildFallbackVisualInstruction(
                                        curMeta = curMeta,
                                        nextMeta = nextMeta,
                                        destinationLabel = snapshot.destinationLabel,
                                        gradingSystem = gradingSystem,
                                        isOffRoute = snapshot.isOffRoute,
                                        isRecalculating = snapshot.isRecalculating
                                    )
                                    val (headerManType, headerManMod, _, _) = resolveRowSlotMetadata(
                                        visual = activeVisual,
                                        activeVisual = activeVisual,
                                        curMeta = curMeta,
                                        nextMeta = nextMeta,
                                        remainingFerrostarSteps = snapshot.remainingFerrostarSteps,
                                        activeSkiRoute = activeRoute
                                    )
                                    val isHeaderTier2Fork = curMeta?.maneuver?.isSameRunContinuation == true &&
                                        headerManType == SkiManeuverType.FORK
                                    val turnVerb = activeTurnVerb(
                                        maneuverType = headerManType,
                                        modifier = headerManMod,
                                        isSameRunContinuation = curMeta?.maneuver?.isSameRunContinuation == true,
                                        isOffRoute = snapshot.isOffRoute,
                                        isRecalculating = snapshot.isRecalculating
                                    )

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(
                                                enabled = canExpandSteps,
                                                onClickLabel = if (isStepsExpanded) "Collapse route steps" else "Expand route steps"
                                            ) {
                                                isStepsExpanded = !isStepsExpanded
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 16.dp, end = 14.dp, top = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = turnVerb,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    letterSpacing = 0.06.em
                                                ),
                                                color = if (isHeaderTier2Fork) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    alpenglowColor
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (snapshot.isLapMode) {
                                                LapModeBadge(
                                                    lapLiftName = snapshot.lapLiftName,
                                                    isNight = isNight
                                                )
                                            }
                                            if (canExpandSteps && navSessionMode != NavSessionMode.STEP_PREVIEW) {
                                                Icon(
                                                    imageVector = if (isStepsExpanded) {
                                                        Icons.Default.ExpandLess
                                                    } else {
                                                        Icons.Default.ExpandMore
                                                    },
                                                    contentDescription = if (isStepsExpanded) {
                                                        "Collapse route steps"
                                                    } else {
                                                        "Expand route steps"
                                                    },
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        val onSurfaceColor = MaterialTheme.colorScheme.onSurface
                                        val distanceFontSp = if (isLockScreenMode) 36.sp else 32.sp
                                        val distanceLineHeightSp = if (isLockScreenMode) 38.sp else 34.sp
                                        val rowTheme = remember(
                                            isNight,
                                            isLockScreenMode,
                                            surfaceColor,
                                            onSurfaceColor
                                        ) {
                                            object : InstructionRowTheme {
                                                override val distanceTextStyle: TextStyle
                                                    @Composable
                                                    get() = MaterialTheme.typography.displayLarge.copy(
                                                        fontSize = distanceFontSp,
                                                        lineHeight = distanceLineHeightSp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontFeatureSettings = "tnum",
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )

                                                override val instructionTextStyle: TextStyle
                                                    @Composable
                                                    get() = MaterialTheme.typography.titleMedium.copy(
                                                        fontSize = 19.sp,
                                                        lineHeight = 23.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )

                                                override val iconTintColor: Color
                                                    @Composable get() = Color.Transparent

                                                override val backgroundColor: Color
                                                    @Composable get() = Color.Transparent
                                            }
                                        }

                                        val distanceFormatter = remember(unitSystem) { SkiDistanceFormatter(unitSystem) }

                                        // Intercept taps on Initial pass before Ferrostar's internal Box.clickable
                                        // without consuming down/move so horizontal swipes in Step Preview still pass through.
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .pointerInput(canExpandSteps) {
                                                    awaitEachGesture {
                                                        val down = awaitFirstDown(
                                                            requireUnconsumed = false,
                                                            pass = PointerEventPass.Initial
                                                        )
                                                        val slop = viewConfiguration.touchSlop
                                                        var cancelled = false
                                                        while (true) {
                                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                            if (change == null) {
                                                                cancelled = true
                                                                break
                                                            }
                                                            if (!change.pressed) {
                                                                if (!cancelled &&
                                                                    canExpandSteps &&
                                                                    change.position.x in 0f..size.width.toFloat() &&
                                                                    change.position.y in 0f..size.height.toFloat()
                                                                ) {
                                                                    isStepsExpanded = !isStepsExpanded
                                                                    change.consume()
                                                                }
                                                                break
                                                            }
                                                            if ((change.position - down.position).getDistance() > slop) {
                                                                cancelled = true
                                                            }
                                                        }
                                                    }
                                                }
                                        ) {
                                            InstructionsView(
                                                instructions = activeVisual,
                                                distanceToNextManeuver = if (snapshot.isOffRoute) null else snapshot.distanceToNextManeuverM,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 260.dp),
                                                distanceFormatter = distanceFormatter,
                                                theme = rowTheme,
                                                remainingSteps = null,
                                                contentBuilder = { visual ->
                                                    val (rowManType, rowManMod, rowBadgeDiff, rowPisteRef) = resolveRowSlotMetadata(
                                                        visual = visual,
                                                        activeVisual = activeVisual,
                                                        curMeta = curMeta,
                                                        nextMeta = nextMeta,
                                                        remainingFerrostarSteps = snapshot.remainingFerrostarSteps,
                                                        activeSkiRoute = activeRoute
                                                    )
                                                    val isTier2DivergeWell = curMeta?.maneuver?.isSameRunContinuation == true &&
                                                        rowManType == SkiManeuverType.FORK

                                                    Box(
                                                        modifier = Modifier
                                                            .padding(end = 6.dp)
                                                            .size(width = 62.dp, height = 60.dp)
                                                    ) {
                                                        Surface(
                                                            modifier = Modifier
                                                                .size(56.dp)
                                                                .align(Alignment.TopStart),
                                                            shape = RoundedCornerShape(14.dp),
                                                            color = if (isTier2DivergeWell) {
                                                                MaterialTheme.colorScheme.primaryContainer
                                                            } else {
                                                                alpenglowColor
                                                            },
                                                            border = if (isTier2DivergeWell) {
                                                                BorderStroke(2.dp, alpenglowColor)
                                                            } else {
                                                                null
                                                            }
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                SkiManeuverArrow(
                                                                    maneuverType = rowManType,
                                                                    modifierKind = rowManMod,
                                                                    tint = if (isTier2DivergeWell) {
                                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                                    } else {
                                                                        Color.White
                                                                    },
                                                                    modifier = Modifier.size(28.dp)
                                                                )
                                                            }
                                                        }
                                                        if (rowBadgeDiff != null) {
                                                            DifficultyBadge(
                                                                difficulty = rowBadgeDiff,
                                                                gradingSystem = gradingSystem,
                                                                pisteRef = rowPisteRef,
                                                                size = 22.dp,
                                                                haloColor = surfaceColor,
                                                                isNight = isNight,
                                                                modifier = Modifier.align(Alignment.BottomEnd)
                                                            )
                                                        }
                                                    }
                                                }
                                            )
                                        }

                                        val secondaryText = activeVisual.secondaryContent?.text?.takeIf { it.isNotBlank() }
                                        if (secondaryText != null) {
                                            Text(
                                                text = secondaryText,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontSize = 13.sp,
                                                    lineHeight = 17.sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = if (density.fontScale >= 1.2f) 2 else 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(start = 80.dp, end = 16.dp, bottom = 10.dp)
                                            )
                                        } else if (snapshot.isLapMode &&
                                            snapshot.isQuietLineSwitchActive &&
                                            snapshot.lapLiftName.isNotBlank()
                                        ) {
                                            val alpenglowOnContainer = if (isNight) {
                                                MalamuteColors.AlpenglowOnContainerNight
                                            } else {
                                                MalamuteColors.AlpenglowOnContainer
                                            }
                                            Row(
                                                modifier = Modifier.padding(start = 80.dp, end = 16.dp, bottom = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Loop,
                                                    contentDescription = null,
                                                    tint = alpenglowOnContainer,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = "Line updated · back to ${snapshot.lapLiftName}",
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontSize = 12.5.sp,
                                                        lineHeight = 16.sp
                                                    ),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = if (density.fontScale >= 1.2f) 2 else 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // THEN strip (only for LIVE & HIGH_FIDELITY_SIM on ACTIVE_TURN)
                        if (navSessionMode != NavSessionMode.STEP_PREVIEW && bannerKind == NavBannerKind.ACTIVE_TURN) {
                            val activeVisualForThen: VisualInstruction = snapshot.visualInstruction ?: buildFallbackVisualInstruction(
                                curMeta = curMeta,
                                nextMeta = nextMeta,
                                destinationLabel = snapshot.destinationLabel,
                                gradingSystem = gradingSystem,
                                isOffRoute = snapshot.isOffRoute,
                                isRecalculating = snapshot.isRecalculating
                            )
                            val normalizedTopTargetName = activeVisualForThen.primaryContent.text
                                .removePrefix("Toward ")
                                .trim()
                            val thenMeta = if (curMeta?.kind == StepKind.ARRIVE || snapshot.isOffRoute) null else activeRoute?.let { route ->
                                val curIdx = curMeta?.let { cm -> route.steps.indexOfFirst { it.stepId == cm.stepId } } ?: -1
                                if (curIdx < 0) {
                                    null
                                } else {
                                    var candidate: Triple<SkiRouteStep, SkiRouteStep?, Int>? = null
                                    for (j in (curIdx + 1) until route.steps.size) {
                                        val ns = route.steps[j]
                                        if (ns.kind == StepKind.ARRIVE) break
                                        if (isShortSyntheticWalkStep(ns)) continue
                                        var afterIdx = j + 1
                                        while (afterIdx < route.steps.size && isShortSyntheticWalkStep(route.steps[afterIdx])) {
                                            afterIdx++
                                        }
                                        val afterS = route.steps.getOrNull(afterIdx)
                                        val nameCand = resolveThenTargetName(ns, afterS, snapshot.destinationLabel, gradingSystem)
                                        val normalizedCand = nameCand.removePrefix("Toward ").trim()
                                        if (!normalizedCand.equals(normalizedTopTargetName, ignoreCase = true)) {
                                            candidate = Triple(ns, afterS, afterIdx)
                                            break
                                        }
                                    }
                                    candidate
                                }
                            }
                            if (thenMeta != null) {
                                val (nextStep, afterStep, afterIndex) = thenMeta
                                val thenTargetName = resolveThenTargetName(
                                    nextStep,
                                    afterStep,
                                    snapshot.destinationLabel,
                                    gradingSystem
                                )
                                val routeSteps = activeRoute?.steps.orEmpty()
                                val (thenDiff, thenPisteRef) = resolveDownstreamBadgeStep(routeSteps, afterIndex)

                                HorizontalDivider(thickness = 1.dp, color = cardBorderColor)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(subbarColor)
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "THEN",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        ),
                                        color = alpenglowColor,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    SkiManeuverArrow(
                                        maneuverType = nextStep.maneuver.type,
                                        modifierKind = nextStep.maneuver.modifier,
                                        tint = alpenglowColor,
                                        strokeWidthDp = 2.4.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    if (thenDiff != null) {
                                        DifficultyBadge(
                                            difficulty = thenDiff,
                                            gradingSystem = gradingSystem,
                                            pisteRef = thenPisteRef,
                                            size = 16.dp,
                                            haloColor = subbarColor,
                                            isNight = isNight
                                        )
                                    }
                                    Text(
                                        text = thenTargetName,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = if (density.fontScale >= 1.2f) 2 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val thenEtaS = if (afterStep != null &&
                                        afterStep.kind != StepKind.ARRIVE &&
                                        afterStep.durationSeconds > 0.0
                                    ) {
                                        afterStep.durationSeconds
                                    } else {
                                        nextStep.durationSeconds
                                    }
                                    Text(
                                        text = UnitFormatter.formatEta(thenEtaS),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontSize = 12.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        // Flush Transport Footer (Step Control Dock or Sim Transport Footer)
                        when (navSessionMode) {
                            NavSessionMode.STEP_PREVIEW -> {
                                HorizontalDivider(thickness = 1.dp, color = cardBorderColor)
                                StepControlDock(
                                    stepIndex = stepPreviewStepIndex,
                                    totalSteps = stepPreviewTotalSteps,
                                    isStepsExpanded = isStepsExpanded,
                                    canExpandSteps = canExpandSteps,
                                    subbarColor = subbarColor,
                                    alpenglowColor = alpenglowColor,
                                    onPrev = onStepPreviewPrev,
                                    onNext = onStepPreviewNext,
                                    onToggleExpand = { isStepsExpanded = !isStepsExpanded }
                                )
                            }
                            NavSessionMode.HIGH_FIDELITY_SIM -> {
                                HorizontalDivider(thickness = 1.dp, color = cardBorderColor)
                                SimTransportFooter(
                                    isNight = isNight,
                                    isSimulationPaused = isSimulationPaused,
                                    simulationSpeedMultiplier = simulationSpeedMultiplier,
                                    canSkipToNextStep = snapshot.nextStepMeta != null,
                                    alpenglowColor = alpenglowColor,
                                    dividerColor = cardBorderColor,
                                    onCycleSimulationSpeed = onCycleSimulationSpeed,
                                    onToggleSimulationPause = onToggleSimulationPause,
                                    onSkipToNextStep = onSkipToNextStep
                                )
                            }
                            NavSessionMode.LIVE -> Unit
                        }

                        // Expandable RouteTimelineStepList drawer
                        AnimatedVisibility(
                            visible = isStepsExpanded && canExpandSteps,
                            modifier = Modifier.onSizeChanged { expandedStepsHeightPx = it.height },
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
                            if (activeRoute != null) {
                                val visibleSteps = remember(activeRoute, curMeta?.stepId, navSessionMode) {
                                    val steps = activeRoute.steps
                                    if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                                        steps
                                    } else {
                                        val rawIdx = curMeta?.let { cm ->
                                            steps.indexOfFirst { it.stepId == cm.stepId }
                                        } ?: -1
                                        if (rawIdx <= 0) {
                                            steps
                                        } else {
                                            val safeStart = if (isTier2DivergeStep(steps, rawIdx)) rawIdx - 1 else rawIdx
                                            steps.subList(safeStart, steps.size)
                                        }
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("expanded_timeline_drawer")
                                ) {
                                    HorizontalDivider(thickness = 1.dp, color = cardBorderColor)
                                    RouteTimelineStepList(
                                        steps = visibleSteps,
                                        unitSystem = unitSystem,
                                        gradingSystem = gradingSystem,
                                        isNight = isNight,
                                        onAvoidEntity = onAvoidEntity,
                                        onStepClick = if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                                            { step ->
                                                val idx = activeRoute.steps.indexOfFirst { it.stepId == step.stepId }
                                                if (idx >= 0) {
                                                    onStepPreviewJumpToIndex(idx)
                                                    isStepsExpanded = false
                                                }
                                            }
                                        } else {
                                            null
                                        },
                                        chipSurfaceColor = surfaceColor,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 280.dp)
                                            .background(surfaceColor)
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Right-Edge Control Rail
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {

                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .width(IntrinsicSize.Max),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MapOrientationRailButton(
                        displayMode = orientationDisplayMode,
                        isNight = isNight,
                        onClick = onToggleCameraMode,
                        modifier = Modifier.fillMaxWidth(),
                        isTrackingActive = isOrientationTrackingActive
                    )

                    if (!isLockScreenMode) {
                        MapLightingRailButton(
                            lightingMode = lightingMode,
                            isNight = isNight,
                            onClick = onToggleLightingMode,
                            modifier = Modifier.fillMaxWidth(),
                            isOffline = isAerialOffline
                        )

                        AnimatedVisibility(
                            visible = showRecenter,
                            enter = MalamuteMotion.fabEnter(reduceMotion),
                            exit = MalamuteMotion.fabExit(reduceMotion)
                        ) {
                            MapRecenterRailButton(
                                isNight = isNight,
                                onClick = onRecenter,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        // Bottom Stack: Early-release Hold Hint + 5s Closure Undo Snackbar + 4 Corner Glove Action Pads
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(bottomChromeModifier)
                .fillMaxWidth()
                .onSizeChanged { bottomStackHeightPx = it.height }
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(
                visible = !activeHint.isNullOrBlank(),
                enter = MalamuteMotion.snackbarEnter(reduceMotion),
                exit = MalamuteMotion.snackbarExit(reduceMotion),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MalamuteColors.SlateInk,
                    contentColor = Color.White,
                    border = if (isNight) BorderStroke(1.dp, MalamuteColors.NightOutline) else null,
                    shadowElevation = if (isNight) 0.dp else 6.dp
                ) {
                    Text(
                        text = activeHint ?: lastHintTextHolder.value,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = pendingUndoTrailName != null,
                enter = MalamuteMotion.snackbarEnter(reduceMotion),
                exit = MalamuteMotion.snackbarExit(reduceMotion)
            ) {
                val undo = lastUndoHolder.value
                if (undo != null) {
                    AvoidUndoSnackbar(
                        trailName = undo.trailName,
                        statusSubtitle = undo.subtitle,
                        secondsRemaining = undo.seconds,
                        isNight = isNight,
                        onUndo = onUndoClosure
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                    StartNavGlovePad(
                        alpenglowColor = alpenglowColor,
                        isNight = isNight,
                        isLapMode = snapshot.isLapMode,
                        reduceMotion = reduceMotion,
                        onClick = onStartNavFromStepPreview
                    )

                    // Clear center corridor (>= 96 dp) leaving rider puck & oncoming trail visible
                    Spacer(
                        modifier = Modifier
                            .widthIn(min = 96.dp)
                            .weight(1f)
                    )

                    // Bottom-Right Stack: DETOUR + EXIT
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .defaultMinSize(minWidth = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        GlovePadButton(
                            label = "DETOUR",
                            icon = Icons.AutoMirrored.Filled.AltRoute,
                            isNight = isNight,
                            highlighted = true,
                            reduceMotion = reduceMotion,
                            enabled = canDetour,
                            onClick = onDetour,
                            modifier = Modifier.fillMaxWidth()
                        )
                        ExitStepPreviewGlovePad(
                            isNight = isNight,
                            reduceMotion = reduceMotion,
                            onClick = onExitStepPreview,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    // Bottom-Left Stack: REPEAT + MUTE
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .defaultMinSize(minWidth = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        GlovePadButton(
                            label = "REPEAT",
                            icon = Icons.Default.Replay,
                            isNight = isNight,
                            highlighted = false,
                            reduceMotion = reduceMotion,
                            onClick = onRepeatCue,
                            modifier = Modifier.fillMaxWidth()
                        )
                        GlovePadButton(
                            label = if (snapshot.isMuted) "MUTED" else "MUTE",
                            icon = if (snapshot.isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            isNight = isNight,
                            highlighted = snapshot.isMuted,
                            reduceMotion = reduceMotion,
                            onClick = onToggleMute,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Clear center corridor (>= 96 dp) leaving rider puck & oncoming trail visible
                    Spacer(
                        modifier = Modifier
                            .widthIn(min = 96.dp)
                            .weight(1f)
                    )

                    // Bottom-Right Stack: DETOUR + HOLD TO END (700ms)
                    Column(
                        modifier = Modifier
                            .width(IntrinsicSize.Max)
                            .defaultMinSize(minWidth = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        GlovePadButton(
                            label = "DETOUR",
                            icon = Icons.AutoMirrored.Filled.AltRoute,
                            isNight = isNight,
                            highlighted = true,
                            reduceMotion = reduceMotion,
                            enabled = canDetour,
                            onClick = onDetour,
                            modifier = Modifier.fillMaxWidth()
                        )
                        HoldToEndGlovePad(
                            isNight = isNight,
                            isLapMode = snapshot.isLapMode,
                            reduceMotion = reduceMotion,
                            onShortTap = { localHoldHintVisible = true },
                            onConfirmedHold = onEndNavigation,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepControlDock(
    stepIndex: Int,
    totalSteps: Int,
    isStepsExpanded: Boolean,
    canExpandSteps: Boolean,
    subbarColor: Color,
    alpenglowColor: Color,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleExpand: () -> Unit
) {
    val prevEnabled = stepIndex > 0
    val nextEnabled = stepIndex < totalSteps - 1
    val disabledTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    val prevTint = if (prevEnabled) MaterialTheme.colorScheme.onSurface else disabledTint
    val nextTint = if (nextEnabled) alpenglowColor else disabledTint

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(subbarColor),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { role = Role.Button }
                .clickable(enabled = prevEnabled, onClick = onPrev)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = null,
                tint = prevTint,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "Prev",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = prevTint,
                maxLines = 1,
                softWrap = false
            )
        }

        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clickable(enabled = canExpandSteps, onClick = onToggleExpand)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Step ${stepIndex + 1} / ${totalSteps.coerceAtLeast(1)}",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false
            )
            Icon(
                imageVector = if (isStepsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (isStepsExpanded) "Collapse route steps" else "Expand route steps",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }

        Row(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { role = Role.Button }
                .clickable(enabled = nextEnabled, onClick = onNext)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "Next",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = nextTint,
                maxLines = 1,
                softWrap = false
            )
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = nextTint,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SimTransportFooter(
    isNight: Boolean,
    isSimulationPaused: Boolean,
    simulationSpeedMultiplier: Double,
    canSkipToNextStep: Boolean,
    alpenglowColor: Color,
    dividerColor: Color,
    onCycleSimulationSpeed: () -> Unit,
    onToggleSimulationPause: () -> Unit,
    onSkipToNextStep: () -> Unit
) {
    val footerBg = if (isNight) MalamuteColors.SimFooterNight else MalamuteColors.SimFooterDay
    val speedLabel = when {
        simulationSpeedMultiplier >= 4.5 -> "5x"
        simulationSpeedMultiplier >= 2.5 -> "3x"
        else -> "1x"
    }
    val disabledTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    val skipTint = if (canSkipToNextStep) MaterialTheme.colorScheme.onSurface else disabledTint

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .defaultMinSize(minHeight = 48.dp)
            .background(footerBg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics {
                    role = Role.Button
                    stateDescription = if (isSimulationPaused) {
                        "Simulation speed $speedLabel, paused"
                    } else {
                        "Simulation speed $speedLabel, playing"
                    }
                }
                .clickable(onClick = onCycleSimulationSpeed)
                .padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSimulationPaused) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            alpenglowColor
                        }
                    )
            )
            Text(
                text = "SIM $speedLabel",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(dividerColor)
            )

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .background(
                        if (isSimulationPaused) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            Color.Transparent
                        }
                    )
                    .semantics { role = Role.Button }
                    .clickable(onClick = onToggleSimulationPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isSimulationPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (isSimulationPaused) "Resume simulation" else "Pause simulation",
                    tint = if (isSimulationPaused) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(20.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(dividerColor)
            )

            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Skip to next step"
                    }
                    .clickable(enabled = canSkipToNextStep, onClick = onSkipToNextStep)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = null,
                    tint = skipTint,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Next",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = skipTint,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
internal fun LapModeBadge(
    lapLiftName: String,
    isNight: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (isNight) MalamuteColors.AlpenglowContainerNight else MalamuteColors.AlpenglowContainer
    val borderColor = if (isNight) {
        MalamuteColors.AlpenglowNight.copy(alpha = 0.55f)
    } else {
        MalamuteColors.AlpenglowPrimary.copy(alpha = 0.45f)
    }
    val ink = if (isNight) MalamuteColors.AlpenglowOnContainerNight else MalamuteColors.AlpenglowOnContainer
    val a11yDescription = if (lapLiftName.isNotBlank()) {
        "Lap mode active on $lapLiftName"
    } else {
        "Lap mode active"
    }
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = a11yDescription
        },
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Loop,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = "LAP",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.05.em
                ),
                color = ink,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ChairliftQuietModeContent(
    liftMeta: SkiStepMeta,
    nextMeta: SkiStepMeta?,
    activeSkiRoute: com.malamute.ski.routing.SkiRoute?,
    distanceToUnloadM: Double,
    durationRemainingS: Double,
    destinationLabel: String,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    modifier: Modifier = Modifier,
    isLapMode: Boolean = false,
    lapLiftName: String = "",
    isOnLappedLiftChain: Boolean = true
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val subbarColor = if (isNight) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar
    val trailBlue = if (isNight) MalamuteColors.TrailBlueNight else MalamuteColors.TrailBlue
    val quietBg = if (isNight) MalamuteColors.QuietPillBgNight else MalamuteColors.QuietPillBg
    val quietInk = if (isNight) MalamuteColors.QuietPillInkNight else MalamuteColors.QuietPillInk
    val density = LocalDensity.current

    val totalDist = liftMeta.distanceMeters.coerceAtLeast(1.0)
    val progressFrac = (1.0 - (distanceToUnloadM / totalDist)).toFloat().coerceIn(0.05f, 1f)
    val unloadDir = when (liftMeta.maneuver.modifier) {
        SkiManeuverModifier.LEFT, SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.SHARP_LEFT -> "UNLOAD LEFT"
        SkiManeuverModifier.RIGHT, SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "UNLOAD RIGHT"
        else -> "UNLOAD AHEAD"
    }
    val unloadDisplay = resolveChairliftQuietUnloadTarget(
        liftMeta = liftMeta,
        nextMeta = nextMeta,
        activeSkiRoute = activeSkiRoute,
        destinationLabel = destinationLabel,
        gradingSystem = gradingSystem,
        isLapMode = isLapMode,
        lapLiftName = lapLiftName
    )
    val unloadTarget = unloadDisplay.targetName
    val unloadDiff = unloadDisplay.difficulty
    val unloadPisteRef = unloadDisplay.pisteRef

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SkiLiftIcon(
                contentDescription = "Chairlift",
                tint = trailBlue,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = RouteStepBuilder.formatEntityDisplayName(
                    name = liftMeta.name,
                    difficulty = liftMeta.difficulty,
                    isLift = true,
                    gradingSystem = gradingSystem
                ),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (density.fontScale >= 1.2f) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isLapMode) {
                LapModeBadge(
                    lapLiftName = lapLiftName.ifBlank { liftMeta.name },
                    isNight = isNight
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = quietBg
                ) {
                    Text(
                        text = "QUIET MODE",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = quietInk,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        val quietCaption = when {
            !isLapMode -> "Unload alert ready"
            isOnLappedLiftChain || lapLiftName.isBlank() -> "Quiet mode · Unload alert ready"
            else -> "Quiet mode · Returning to $lapLiftName"
        }
        Text(
            text = quietCaption,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (density.fontScale >= 1.2f) 2 else 1,
            overflow = TextOverflow.Ellipsis
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(subbarColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFrac)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(trailBlue)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = unloadDir,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                ),
                color = trailBlue,
                maxLines = 1,
                softWrap = false
            )
            if (unloadDiff != null) {
                DifficultyBadge(
                    difficulty = unloadDiff,
                    gradingSystem = gradingSystem,
                    pisteRef = unloadPisteRef,
                    size = 16.dp,
                    haloColor = surfaceColor,
                    isNight = isNight
                )
            }
            Text(
                text = unloadTarget,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (density.fontScale >= 1.2f) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "~${UnitFormatter.formatEta(durationRemainingS)}",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun StartNavGlovePad(
    alpenglowColor: Color,
    isNight: Boolean,
    isLapMode: Boolean = false,
    reduceMotion: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) MalamuteMotion.PRESS_SCALE else 1.0f,
        animationSpec = tween(
            durationMillis = MalamuteMotion.durationMs(MalamuteMotion.PRESS_FEEDBACK_MS, reduceMotion)
        ),
        label = "startNavPadScale"
    )
    val haptic = LocalHapticFeedback.current
    val label = if (isLapMode) "START LAP" else "START NAV"
    val icon = if (isLapMode) Icons.Default.Loop else Icons.Default.Navigation

    Surface(
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minWidth = 108.dp, minHeight = 64.dp),
        shape = RoundedCornerShape(18.dp),
        color = alpenglowColor,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = if (isNight) 0.dp else 4.dp,
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interactionSource
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.03.em
                ),
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ExitStepPreviewGlovePad(
    isNight: Boolean,
    reduceMotion: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) MalamuteMotion.PRESS_SCALE else 1.0f,
        animationSpec = tween(
            durationMillis = MalamuteMotion.durationMs(MalamuteMotion.PRESS_FEEDBACK_MS, reduceMotion)
        ),
        label = "exitPreviewPadScale"
    )
    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = modifier
            .scale(scale)
            .fillMaxWidth()
            .defaultMinSize(minWidth = 108.dp, minHeight = 64.dp),
        shape = RoundedCornerShape(18.dp),
        color = if (isNight) MalamuteColors.HoldToEndNightBg else MalamuteColors.SlateInk,
        border = BorderStroke(
            width = if (isNight) 1.5.dp else 1.dp,
            color = if (isNight) MalamuteColors.HoldToEndNightBorder else MalamuteColors.HoldToEndDayBorder
        ),
        shadowElevation = if (isNight) 0.dp else 4.dp,
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interactionSource
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "EXIT",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.03.em
                ),
                color = Color.White,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun GlovePadButton(
    label: String,
    icon: ImageVector,
    isNight: Boolean,
    highlighted: Boolean,
    reduceMotion: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed && !reduceMotion) MalamuteMotion.PRESS_SCALE else 1.0f,
        animationSpec = tween(
            durationMillis = MalamuteMotion.durationMs(MalamuteMotion.PRESS_FEEDBACK_MS, reduceMotion)
        ),
        label = "glovePadScale"
    )
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(18.dp)

    val containerColor = when {
        !enabled && isNight -> MalamuteColors.NightGlovePad.copy(alpha = 0.50f)
        !enabled -> MalamuteColors.PorcelainSurface.copy(alpha = 0.60f)
        highlighted -> MaterialTheme.colorScheme.primaryContainer
        isNight -> MalamuteColors.NightGlovePad
        else -> MalamuteColors.PorcelainSurface.copy(alpha = 0.96f)
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = when {
        !enabled && isNight -> BorderStroke(1.dp, MalamuteColors.NightOutline.copy(alpha = 0.45f))
        !enabled -> BorderStroke(1.dp, MalamuteColors.DaylightHairline.copy(alpha = 0.50f))
        highlighted -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        isNight -> BorderStroke(1.dp, MalamuteColors.NightOutline)
        else -> BorderStroke(1.dp, MalamuteColors.DaylightHairline)
    }

    Surface(
        modifier = modifier
            .scale(scale)
            .fillMaxWidth()
            .defaultMinSize(minWidth = 108.dp, minHeight = 64.dp),
        shape = shape,
        color = containerColor,
        border = border,
        shadowElevation = if (isNight || highlighted || !enabled) 0.dp else 4.dp,
        enabled = enabled,
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interactionSource
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.03.em
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun HoldToEndGlovePad(
    isNight: Boolean,
    isLapMode: Boolean = false,
    reduceMotion: Boolean = false,
    onShortTap: () -> Unit,
    onConfirmedHold: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var isHolding by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (isHolding && !reduceMotion) MalamuteMotion.PRESS_SCALE else 1.0f,
        animationSpec = tween(
            durationMillis = MalamuteMotion.durationMs(MalamuteMotion.PRESS_FEEDBACK_MS, reduceMotion)
        ),
        label = "holdPadScale"
    )
    val shape = RoundedCornerShape(18.dp)

    Surface(
        modifier = modifier
            .scale(scale)
            .fillMaxWidth()
            .defaultMinSize(minWidth = 108.dp, minHeight = 64.dp)
            .clip(shape)
            .semantics {
                role = Role.Button
                contentDescription = if (isLapMode) "Hold to end lap" else "Hold to end navigation"
                onLongClick {
                    onConfirmedHold()
                    true
                }
            }
            .pointerInput(onConfirmedHold, onShortTap) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isHolding = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    var confirmed = false
                    val progressJob = scope.launch {
                        val startNanos = System.nanoTime()
                        val totalNanos = HOLD_TO_END_DURATION_MS * 1_000_000L
                        while (true) {
                            val elapsed = System.nanoTime() - startNanos
                            val p = (elapsed.toFloat() / totalNanos.toFloat()).coerceIn(0f, 1f)
                            holdProgress = p
                            if (p >= 1f) {
                                confirmed = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirmedHold()
                                break
                            }
                            withFrameNanos { }
                        }
                    }

                    waitForUpOrCancellation()
                    progressJob.cancel()
                    isHolding = false
                    if (!confirmed) {
                        holdProgress = 0f
                        onShortTap()
                    }
                }
            },
        shape = shape,
        color = if (isNight) MalamuteColors.HoldToEndNightBg else MalamuteColors.SlateInk,
        border = BorderStroke(
            width = if (isNight) 1.5.dp else 1.dp,
            color = if (isNight) MalamuteColors.HoldToEndNightBorder else MalamuteColors.HoldToEndDayBorder
        ),
        shadowElevation = if (isNight) 0.dp else 4.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 108.dp, minHeight = 64.dp)
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "HOLD TO END",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.03.em
                    ),
                    color = Color.White,
                    maxLines = 1,
                    softWrap = false
                )
            }

            // 5dp full-width bottom hold track filling linearly over 700 ms
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(5.dp)
                    .background(Color.White.copy(alpha = 0.20f))
            ) {
                if (holdProgress > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(holdProgress)
                            .fillMaxHeight()
                            .background(MalamuteColors.AlpenglowNight)
                    )
                }
            }
        }
    }
}

@Composable
private fun ArrivalCompleteBanner(
    destinationLabel: String,
    alpenglowColor: Color,
    showDoneButton: Boolean,
    onDone: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(14.dp),
            color = alpenglowColor,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Arrived",
                style = MaterialTheme.typography.labelMedium,
                color = alpenglowColor
            )
            Text(
                text = destinationLabel,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showDoneButton) {
            Button(
                onClick = onDone,
                modifier = Modifier.defaultMinSize(minWidth = 84.dp, minHeight = 48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = alpenglowColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "DONE",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold)
                )
            }
        }
    }
}

private fun activeTurnVerb(
    maneuverType: SkiManeuverType,
    modifier: SkiManeuverModifier,
    isSameRunContinuation: Boolean,
    isOffRoute: Boolean,
    isRecalculating: Boolean
): String = when {
    isRecalculating -> "RECALCULATING"
    isOffRoute -> "OFF ROUTE"
    maneuverType == SkiManeuverType.ARRIVE -> "ARRIVE"
    maneuverType == SkiManeuverType.BOARD_LIFT -> "BOARD LIFT"
    maneuverType == SkiManeuverType.UNLOAD_LIFT -> when (modifier) {
        SkiManeuverModifier.LEFT, SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.SHARP_LEFT -> "UNLOAD LEFT"
        SkiManeuverModifier.RIGHT, SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "UNLOAD RIGHT"
        else -> "UNLOAD LIFT"
    }
    maneuverType == SkiManeuverType.FORK || isSameRunContinuation -> when (modifier) {
        SkiManeuverModifier.RIGHT, SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "KEEP RIGHT"
        SkiManeuverModifier.LEFT, SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.SHARP_LEFT -> "KEEP LEFT"
        SkiManeuverModifier.U_TURN -> "U-TURN"
        SkiManeuverModifier.STRAIGHT -> "STAY STRAIGHT"
    }
    maneuverType == SkiManeuverType.DEPART -> "HEAD TOWARD"
    maneuverType == SkiManeuverType.CONTINUE -> "CONTINUE"
    else -> when (modifier) {
        SkiManeuverModifier.STRAIGHT -> "CONTINUE STRAIGHT"
        SkiManeuverModifier.SLIGHT_RIGHT -> "BEAR RIGHT"
        SkiManeuverModifier.RIGHT -> "TURN RIGHT"
        SkiManeuverModifier.SHARP_RIGHT -> "SHARP RIGHT"
        SkiManeuverModifier.U_TURN -> "U-TURN"
        SkiManeuverModifier.SHARP_LEFT -> "SHARP LEFT"
        SkiManeuverModifier.LEFT -> "TURN LEFT"
        SkiManeuverModifier.SLIGHT_LEFT -> "BEAR LEFT"
    }
}

private data class RowSlotMeta(
    val maneuverType: SkiManeuverType,
    val maneuverModifier: SkiManeuverModifier,
    val badgeDifficulty: RawDifficulty?,
    val pisteRef: String
)

/**
 * Resolves the target trail/lift difficulty badge starting at [startIndex], skipping any
 * intermediate [StepKind.WALK] / [RawDifficulty.WALK] connector steps so `THEN` and turn
 * banners display the downstream trail/lift emblem instead of a dark walk glyph.
 */
internal fun resolveDownstreamBadgeStep(
    steps: List<SkiRouteStep>,
    startIndex: Int
): Pair<RawDifficulty?, String> {
    if (startIndex < 0) return null to ""
    for (idx in startIndex until steps.size) {
        val step = steps[idx]
        if (step.kind == StepKind.ARRIVE) return null to ""
        if (step.kind == StepKind.WALK || step.difficulty == RawDifficulty.WALK) continue
        val diff = if (step.kind == StepKind.LIFT) RawDifficulty.LIFT else step.difficulty
        return diff to step.pisteRef
    }
    return null to ""
}

private fun resolveRowSlotMetadata(
    visual: VisualInstruction,
    activeVisual: VisualInstruction,
    curMeta: SkiStepMeta?,
    nextMeta: SkiStepMeta?,
    remainingFerrostarSteps: List<uniffi.ferrostar.RouteStep>,
    activeSkiRoute: com.malamute.ski.routing.SkiRoute?
): RowSlotMeta {
    val steps = activeSkiRoute?.steps
    if (curMeta != null && visual == activeVisual) {
        val (diff, pisteRef) = if (curMeta.kind == StepKind.ARRIVE) {
            null to ""
        } else {
            val curIdx = steps?.indexOfFirst { it.stepId == curMeta.stepId } ?: -1
            if (steps != null && curIdx >= 0) {
                resolveDownstreamBadgeStep(steps, curIdx + 1)
            } else {
                val target = nextMeta ?: curMeta
                when {
                    target.kind == StepKind.ARRIVE || target.kind == StepKind.WALK || target.difficulty == RawDifficulty.WALK -> null to ""
                    target.kind == StepKind.LIFT -> RawDifficulty.LIFT to target.pisteRef
                    else -> target.difficulty to target.pisteRef
                }
            }
        }
        return RowSlotMeta(
            maneuverType = curMeta.maneuver.type,
            maneuverModifier = curMeta.maneuver.modifier,
            badgeDifficulty = diff,
            pisteRef = pisteRef
        )
    }

    val matchedFs = remainingFerrostarSteps.firstOrNull { it.visualInstructions.firstOrNull() == visual }
    val matchedUuid = matchedFs?.let { SkiRouteAdapter.stepUuid(it) }
    if (matchedUuid != null && steps != null) {
        val idx = steps.indexOfFirst { it.stepId == matchedUuid }
        if (idx >= 0) {
            val rowStep = steps[idx]
            val (diff, pisteRef) = if (rowStep.kind == StepKind.ARRIVE) {
                null to ""
            } else {
                resolveDownstreamBadgeStep(steps, idx + 1)
            }
            return RowSlotMeta(
                maneuverType = rowStep.maneuver.type,
                maneuverModifier = rowStep.maneuver.modifier,
                badgeDifficulty = diff,
                pisteRef = pisteRef
            )
        }
    }

    val (fallbackType, fallbackMod) = ferrostarToSkiManeuver(
        visual.primaryContent.maneuverType,
        visual.primaryContent.maneuverModifier
    )
    return RowSlotMeta(fallbackType, fallbackMod, null, "")
}

private fun isShortSyntheticWalkStep(step: SkiRouteStep): Boolean =
    step.kind == StepKind.WALK &&
        step.distanceMeters < 50.0 &&
        (RouteStepBuilder.isUnnamedEntity(step.name) ||
            step.logicalEntityIds.all {
                it.startsWith("snap:") ||
                    it.startsWith("walk:") ||
                    it.startsWith("footway:") ||
                    it.startsWith("plaza:")
            })

private fun resolveThenTargetName(
    nextStep: com.malamute.ski.routing.SkiRouteStep,
    afterStep: com.malamute.ski.routing.SkiRouteStep?,
    destinationLabel: String,
    gradingSystem: GradingSystem
): String = when {
    afterStep == null || afterStep.kind == StepKind.ARRIVE ->
        destinationLabel.ifBlank { nextStep.maneuver.nextTitle ?: "Destination" }
    !RouteStepBuilder.isUnnamedEntity(afterStep.name) -> afterStep.name
    nextStep.lookahead != null -> "Toward ${nextStep.lookahead.targetName}"
    afterStep.kind == StepKind.LIFT -> "Ski Lift"
    afterStep.difficulty == RawDifficulty.WALK -> "Trail Connector"
    else -> "${afterStep.difficulty.toRiderTier(gradingSystem).displayLabel} Run"
}

private fun buildFallbackVisualInstruction(
    curMeta: SkiStepMeta?,
    nextMeta: SkiStepMeta?,
    destinationLabel: String,
    gradingSystem: GradingSystem,
    isOffRoute: Boolean,
    isRecalculating: Boolean
): VisualInstruction {
    val text = when {
        isOffRoute || isRecalculating -> "Recalculating ski route..."
        curMeta == null -> destinationLabel.ifBlank { "Ski Route" }
        curMeta.kind == StepKind.ARRIVE -> destinationLabel.ifBlank {
            RouteStepBuilder.formatEntityDisplayName(curMeta.name, curMeta.difficulty, false, gradingSystem)
        }
        else -> {
            val rawNext = curMeta.maneuver.nextTitle ?: nextMeta?.name
            when {
                !rawNext.isNullOrBlank() && !RouteStepBuilder.isUnnamedEntity(rawNext) -> rawNext
                curMeta.lookahead != null -> "Toward ${curMeta.lookahead.targetName}"
                else -> RouteStepBuilder.formatEntityDisplayName(
                    name = curMeta.name,
                    difficulty = curMeta.difficulty,
                    isLift = curMeta.kind == StepKind.LIFT,
                    gradingSystem = gradingSystem
                )
            }
        }
    }
    val type = curMeta?.maneuver?.type?.let { SkiRouteAdapter.mapManeuverType(it) }
        ?: uniffi.ferrostar.ManeuverType.CONTINUE
    val mod = curMeta?.maneuver?.modifier?.let { SkiRouteAdapter.mapManeuverModifier(it) }
        ?: uniffi.ferrostar.ManeuverModifier.STRAIGHT
    return VisualInstruction(
        primaryContent = VisualInstructionContent(
            text = text,
            maneuverType = type,
            maneuverModifier = mod,
            roundaboutExitDegrees = null,
            laneInfo = null,
            exitNumbers = emptyList()
        ),
        secondaryContent = null,
        subContent = null,
        triggerDistanceBeforeManeuver = 1000.0
    )
}

internal fun canDetourFromSnapshot(snapshot: ActiveNavUiSnapshot): Boolean {
    val curMeta = snapshot.currentStepMeta
    if (snapshot.isComplete || curMeta?.kind == StepKind.ARRIVE) return false
    val route = snapshot.activeSkiRoute
    if (route != null && route.steps.isNotEmpty()) {
        val curIdx = curMeta?.let { cm ->
            route.steps.indexOfFirst { it.stepId == cm.stepId }
        } ?: -1
        val remaining = if (curIdx >= 0) {
            route.steps.drop(if (curMeta?.kind == StepKind.LIFT) curIdx + 1 else curIdx)
        } else {
            route.steps
        }
        return remaining.any(::isClosableRouteStep)
    }
    return listOfNotNull(
        curMeta?.takeIf { it.kind != StepKind.LIFT },
        snapshot.nextStepMeta
    ).any(::isClosableStepMeta)
}

private fun isClosableRouteStep(step: SkiRouteStep): Boolean =
    step.kind != StepKind.ARRIVE &&
        step.kind != StepKind.WALK &&
        isAvoidableEntityId(step.primaryEntityId)

private fun isClosableStepMeta(meta: SkiStepMeta): Boolean =
    meta.kind != StepKind.ARRIVE &&
        meta.kind != StepKind.WALK &&
        isAvoidableEntityId(meta.primaryEntityId)

private fun isAvoidableEntityId(entityId: String): Boolean =
    entityId.isNotBlank() && !com.malamute.ski.graph.isSyntheticEntityId(entityId)

internal data class QuietUnloadTargetDisplay(
    val targetName: String,
    val difficulty: RawDifficulty?,
    val pisteRef: String
)

internal fun resolveChairliftQuietUnloadTarget(
    liftMeta: SkiStepMeta,
    nextMeta: SkiStepMeta?,
    activeSkiRoute: com.malamute.ski.routing.SkiRoute?,
    destinationLabel: String,
    gradingSystem: GradingSystem,
    isLapMode: Boolean,
    lapLiftName: String = ""
): QuietUnloadTargetDisplay {
    val steps = activeSkiRoute?.steps.orEmpty()
    val liftIdx = steps.indexOfFirst { it.stepId == liftMeta.stepId }
    val afterLiftSteps = if (liftIdx >= 0) steps.drop(liftIdx + 1) else emptyList()

    data class DownstreamCandidate(
        val kind: StepKind,
        val name: String,
        val difficulty: RawDifficulty,
        val pisteRef: String,
        val lookaheadName: String?
    )

    val downstream: DownstreamCandidate? = if (liftIdx >= 0) {
        afterLiftSteps
            .firstOrNull { it.kind == StepKind.ARRIVE || (it.kind != StepKind.WALK && it.difficulty != RawDifficulty.WALK) }
            ?.let { step ->
                DownstreamCandidate(
                    kind = step.kind,
                    name = step.name,
                    difficulty = step.difficulty,
                    pisteRef = step.pisteRef,
                    lookaheadName = step.lookahead?.targetName
                )
            }
    } else {
        nextMeta
            ?.takeIf { it.kind == StepKind.ARRIVE || (it.kind != StepKind.WALK && it.difficulty != RawDifficulty.WALK) }
            ?.let { meta ->
                DownstreamCandidate(
                    kind = meta.kind,
                    name = meta.name,
                    difficulty = meta.difficulty,
                    pisteRef = meta.pisteRef,
                    lookaheadName = meta.lookahead?.targetName
                )
            }
    }

    if (downstream?.kind == StepKind.ARRIVE) {
        val arriveTarget = destinationLabel.ifBlank {
            downstream.name.takeUnless { RouteStepBuilder.isUnnamedEntity(it) } ?: "Summit"
        }
        return QuietUnloadTargetDisplay(
            targetName = arriveTarget,
            difficulty = null,
            pisteRef = ""
        )
    }

    val unloadDiff: RawDifficulty? = when {
        downstream == null -> null
        downstream.kind == StepKind.LIFT -> RawDifficulty.LIFT
        else -> downstream.difficulty
    }
    val unloadPisteRef = downstream?.pisteRef.orEmpty()

    if (downstream != null && !RouteStepBuilder.isUnnamedEntity(downstream.name)) {
        return QuietUnloadTargetDisplay(
            targetName = RouteStepBuilder.formatEntityDisplayName(
                name = downstream.name,
                difficulty = downstream.difficulty,
                isLift = downstream.kind == StepKind.LIFT,
                gradingSystem = gradingSystem
            ),
            difficulty = unloadDiff,
            pisteRef = unloadPisteRef
        )
    }

    fun isValidLookaheadName(raw: String?): Boolean {
        val trimmed = raw?.trim() ?: return false
        if (trimmed.isEmpty() || RouteStepBuilder.isUnnamedEntity(trimmed)) return false
        if (isLapMode) {
            if (trimmed.equals(liftMeta.name.trim(), ignoreCase = true)) return false
            if (lapLiftName.isNotBlank() && trimmed.equals(lapLiftName.trim(), ignoreCase = true)) return false
        }
        return true
    }

    val lookaheadCandidates = buildList {
        add(liftMeta.lookahead?.targetName)
        if (liftIdx >= 0) {
            for (step in afterLiftSteps) {
                if (step.kind == StepKind.ARRIVE) break
                if (step.kind == StepKind.WALK || step.difficulty == RawDifficulty.WALK) {
                    add(step.lookahead?.targetName)
                } else {
                    add(step.lookahead?.targetName)
                    break
                }
            }
        } else {
            add(nextMeta?.lookahead?.targetName)
        }
        add(downstream?.lookaheadName)
    }
    val validLookahead = lookaheadCandidates
        .asSequence()
        .mapNotNull { it?.trim() }
        .firstOrNull(::isValidLookaheadName)

    if (validLookahead != null) {
        return QuietUnloadTargetDisplay(
            targetName = "Toward $validLookahead",
            difficulty = unloadDiff,
            pisteRef = unloadPisteRef
        )
    }

    val fallbackName = when {
        downstream?.kind == StepKind.LIFT -> "Next Lift"
        unloadDiff != null && unloadDiff != RawDifficulty.WALK && unloadDiff != RawDifficulty.LIFT ->
            "${unloadDiff.toRiderTier(gradingSystem).displayLabel} Run"
        else -> "Summit"
    }
    return QuietUnloadTargetDisplay(
        targetName = fallbackName,
        difficulty = unloadDiff,
        pisteRef = unloadPisteRef
    )
}
