package com.malamute.ski.nav

import android.location.Location
import android.os.SystemClock
import com.malamute.ski.diag.NavDiagnosticsLogger
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.VirtualEdgeSplitter
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.http.HttpClientProvider
import com.stadiamaps.ferrostar.core.http.IResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.RouteRequest
import uniffi.ferrostar.TripState
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.stepAdvanceDistanceEntryAndSnappedExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep
import java.util.concurrent.atomic.AtomicBoolean

private object OfflineOnlyHttpClientProvider : HttpClientProvider {
    override suspend fun call(request: RouteRequest): IResponse {
        throw UnsupportedOperationException("Malamute is 100% offline; HTTP route requests are disabled")
    }
}

/**
 * Pure-JVM state coordinator for Guided Lift Loop Lap Mode, Quiet Line Switch,
 * and diagnostics/notification updates shared by [SkiNavigationSession] and JVM unit tests.
 */
internal class GuidedLapCoordinator(
    private val routeAdapter: SkiRouteAdapter,
    private val cueScheduler: SkiCueScheduler,
    private val graphProvider: () -> SkiGraph?,
    private val garminNotificationManager: GarminNotificationManager? = null,
    private val diagnosticsLogger: NavDiagnosticsLogger? = null,
    private val latestRawLocationProvider: () -> Location? = { null },
    private val clockMillisProvider: () -> Long = System::currentTimeMillis,
    private val onRouteReplaced: (newUuid: String, newRoute: SkiRoute, ferrostarRoute: Route) -> Unit
) {
    @Volatile
    var activeDestination: RouteDestination? = null
        private set

    @Volatile
    var currentRouteUuid: String? = null

    @Volatile
    var currentSkiRoute: SkiRoute? = null

    @Volatile
    var lastObservedStepId: String? = null

    @Volatile
    var lappedChainEntityIds: Set<String> = emptySet()
        private set

    @Volatile
    var lappedBaseNodeId: Long? = null
        private set

    @Volatile
    var lappedBasePoint: GeoPoint? = null
        private set

    @Volatile
    var acceptedAutoRerouteCount: Int = 0
        private set

    @Volatile
    var quietLineSwitchCount: Int = 0
        private set

    @Volatile
    var lapRolloverCount: Int = 0
        private set

    @Volatile
    var currentLapNumber: Int = 1
        private set

    @Volatile
    var lastQuietLineSwitchMs: Long = 0L
        private set

    val isLiftLapMode: Boolean
        get() = activeDestination is RouteDestination.LiftLapTarget

    fun isQuietLineSwitchActive(nowMs: Long = clockMillisProvider()): Boolean =
        isLiftLapMode &&
            lastQuietLineSwitchMs > 0L &&
            (nowMs - lastQuietLineSwitchMs) in 0L until QUIET_LINE_SWITCH_WINDOW_MS

    fun isStepOnLappedChain(stepMeta: SkiStepMeta?): Boolean {
        if (!isLiftLapMode || stepMeta == null) return false
        return stepMeta.primaryEntityId in lappedChainEntityIds ||
            stepMeta.logicalEntityIds.any { it in lappedChainEntityIds }
    }

    fun configureSession(
        graph: SkiGraph,
        route: SkiRoute,
        destination: RouteDestination,
        routeUuid: String
    ) {
        activeDestination = destination
        currentRouteUuid = routeUuid
        currentSkiRoute = route
        acceptedAutoRerouteCount = 0
        quietLineSwitchCount = 0
        lapRolloverCount = 0
        currentLapNumber = 1
        lastQuietLineSwitchMs = 0L
        cueScheduler.configureLapMode(suppressArrival = destination is RouteDestination.LiftLapTarget)

        if (destination is RouteDestination.LiftLapTarget) {
            val endpoints = VirtualEdgeSplitter.resolveLiftLapEndpoints(graph, destination.liftEntityId)
            lappedChainEntityIds = endpoints?.chainEntityIds ?: setOf(destination.liftEntityId)
            lappedBaseNodeId = endpoints?.baseNodeIndex?.let { graph.nodes[it].nodeId }
            lappedBasePoint = endpoints?.baseNodeIndex?.let { GeoPoint(graph.nodes[it].lat, graph.nodes[it].lon) }
            val hasLappedLiftStep = route.steps.any { step ->
                step.kind == StepKind.LIFT &&
                    (step.primaryEntityId in lappedChainEntityIds || step.logicalEntityIds.any { it in lappedChainEntityIds })
            }
            routeAdapter.isOnLapDownhillLeg = !hasLappedLiftStep
        } else {
            lappedChainEntityIds = emptySet()
            lappedBaseNodeId = null
            lappedBasePoint = null
            routeAdapter.isOnLapDownhillLeg = false
        }
    }

    fun reset() {
        activeDestination = null
        currentRouteUuid = null
        currentSkiRoute = null
        lastObservedStepId = null
        lappedChainEntityIds = emptySet()
        lappedBaseNodeId = null
        lappedBasePoint = null
        lastQuietLineSwitchMs = 0L
        routeAdapter.isOnLapDownhillLeg = false
    }

    fun onAcceptedAutoReroute(newUuid: String, newSkiRoute: SkiRoute) {
        acceptedAutoRerouteCount++
        val isQuietSwitch = routeAdapter.isQuietLineSwitch(newUuid)
        diagnosticsLogger?.logAutoRerouteOk(
            resortId = graphProvider()?.manifest?.resort_id,
            routeUuid = newUuid,
            route = newSkiRoute,
            quietSwitch = isQuietSwitch
        )
        val newFirstStepId = newSkiRoute.steps.firstOrNull()?.stepId
        lastObservedStepId = newFirstStepId
        if (isQuietSwitch) {
            quietLineSwitchCount++
            lastQuietLineSwitchMs = clockMillisProvider()
            garminNotificationManager?.onStepChanged(newFirstStepId)
        } else {
            lastQuietLineSwitchMs = 0L
            val prevRoute = currentSkiRoute
            val deltaMin = if (prevRoute != null) {
                ((newSkiRoute.totalDurationSeconds - prevRoute.totalDurationSeconds) / 60.0).toInt()
            } else {
                null
            }
            val firstNamed = newSkiRoute.steps.firstOrNull {
                it.kind != StepKind.ARRIVE && !RouteStepBuilder.isUnnamedEntity(it.name)
            }?.name ?: "alternate path"
            val evt = cueScheduler.onRerouted(
                routeUuid = newUuid,
                closedTrailName = null,
                bypassTrailName = firstNamed,
                deltaMinutes = deltaMin,
                timestampMs = System.currentTimeMillis()
            )
            garminNotificationManager?.onCueEvent(
                event = evt,
                currentActiveStepId = newFirstStepId,
                gradingSystem = graphProvider()?.manifest?.grading_system ?: com.malamute.ski.pack.GradingSystem.NA
            )
        }
        currentRouteUuid = newUuid
        currentSkiRoute = newSkiRoute
    }

    fun updateDownhillLegProgress(
        curMeta: SkiStepMeta?,
        remMetas: List<SkiStepMeta>,
        userGeoPoint: GeoPoint
    ): Boolean {
        if (activeDestination !is RouteDestination.LiftLapTarget) return false
        if (curMeta != null) {
            val onLappedLiftStep = curMeta.kind == StepKind.LIFT && (
                curMeta.primaryEntityId in lappedChainEntityIds ||
                    curMeta.logicalEntityIds.any { it in lappedChainEntityIds }
                )
            if (onLappedLiftStep) {
                routeAdapter.isOnLapDownhillLeg = false
            } else if (!routeAdapter.isOnLapDownhillLeg) {
                val lappedStillAhead = remMetas.any { s ->
                    s.kind == StepKind.LIFT && (
                        s.primaryEntityId in lappedChainEntityIds ||
                            s.logicalEntityIds.any { it in lappedChainEntityIds }
                        )
                }
                if (!lappedStillAhead) {
                    routeAdapter.isOnLapDownhillLeg = true
                }
            }
        }
        if (routeAdapter.isOnLapDownhillLeg) {
            val basePt = lappedBasePoint
            if (basePt != null &&
                GeoMath.haversineMeters(userGeoPoint.lat, userGeoPoint.lon, basePt.lat, basePt.lon) <=
                SkiNavigationSession.LAP_BASE_ARRIVAL_RADIUS_M
            ) {
                return true
            }
        }
        return false
    }

    fun buildMotionReboardOrigin(motionSnap: MotionSnapshot): RouteOrigin.MidLift? {
        if (activeDestination !is RouteDestination.LiftLapTarget || !routeAdapter.isOnLapDownhillLeg) return null
        val matched = motionSnap.matchedLift ?: return null
        val ridingLappedLift = matched.liftEntityId in lappedChainEntityIds ||
            matched.linkedLiftEntityIds.any { it in lappedChainEntityIds }
        if (!ridingLappedLift) return null
        return RouteOrigin.MidLift(
            liftEntityId = matched.liftEntityId,
            rideEdgeId = matched.rideEdgeId,
            lat = motionSnap.latestLat,
            lon = motionSnap.latestLon,
            liftEntityIds = matched.linkedLiftEntityIds
        )
    }

    fun performLapRollover(triggerOrigin: RouteOrigin? = null): Boolean {
        val lapTarget = activeDestination as? RouteDestination.LiftLapTarget ?: return false
        val g = graphProvider() ?: return false
        val currentOverlay = routeAdapter.currentOverlay()
        val profile = routeAdapter.currentProfile()
        val preferredTradeOff = currentSkiRoute?.tradeOff ?: RouteTradeOff.FASTEST
        val origin = triggerOrigin
            ?: lappedBaseNodeId?.let { RouteOrigin.GraphNodeOrigin(it) }
            ?: latestRawLocationProvider()?.let {
                RouteOrigin.SurfacePoint(it.latitude, it.longitude)
            }
            ?: return false

        var result = SkiRouter.route(g, origin, lapTarget, profile, currentOverlay)
        if (result.routes.isEmpty() && origin is RouteOrigin.GraphNodeOrigin) {
            val rawLoc = latestRawLocationProvider()
            if (rawLoc != null) {
                result = SkiRouter.route(
                    g,
                    RouteOrigin.SurfacePoint(rawLoc.latitude, rawLoc.longitude),
                    lapTarget,
                    profile,
                    currentOverlay
                )
            }
        }
        val nextRoute = result.routes.firstOrNull { it.tradeOff == preferredTradeOff }
            ?: result.routes.firstOrNull()
            ?: return false

        routeAdapter.isOnLapDownhillLeg = false
        lapRolloverCount++
        currentLapNumber++
        lastQuietLineSwitchMs = 0L

        val adapted = routeAdapter.toFerrostarRoute(
            skiRoute = nextRoute,
            gradingSystem = g.manifest.grading_system
        )
        currentRouteUuid = adapted.routeUuid
        currentSkiRoute = adapted.skiRoute
        onRouteReplaced(adapted.routeUuid, adapted.skiRoute, adapted.ferrostarRoute)
        return true
    }

    companion object {
        const val QUIET_LINE_SWITCH_WINDOW_MS = 6_000L
    }
}

/**
 * Coordinates [FerrostarCore], [SkiRouteAdapter], [SkiLocationProvider], [SkiRouteDeviationDetector],
 * [SkiRouteDeviationHandler], and host-owned [SkiCueScheduler].
 */
class SkiNavigationSession(
    val locationProvider: SkiLocationProvider,
    val routeAdapter: SkiRouteAdapter = SkiRouteAdapter(),
    val cueScheduler: SkiCueScheduler = SkiCueScheduler(),
    val config: SkiNavigationConfig = SkiNavigationConfig(),
    private val graphProvider: () -> SkiGraph?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val garminNotificationManager: GarminNotificationManager? = null,
    val motionTracker: RiderMotionTracker = RiderMotionTracker(),
    private val diagnosticsLogger: NavDiagnosticsLogger? = null
) {
    init {
        routeAdapter.attachSessionCollaborators(motionTracker, diagnosticsLogger)
    }

    val deviationDetector = SkiRouteDeviationDetector(
        stepMetaLookup = { stepId -> routeAdapter.metaForStepId(stepId) },
        bowlLookup = { entityId -> graphProvider()?.bowlsByLogicalEntityId?.get(entityId) },
        config = config,
        motionSnapshotProvider = { motionTracker.snapshot(graphProvider()) }
    )

    val deviationHandler = SkiRouteDeviationHandler(
        stepMetaLookup = { stepId -> routeAdapter.metaForStepId(stepId) },
        activeMetaFallback = {
            _uiState.value.currentStepMeta
                ?: currentSkiRoute?.steps?.firstOrNull()?.let { routeAdapter.metaForStepId(it.stepId) }
        },
        isLiftLockAllowed = { meta ->
            val snap = motionTracker.snapshot(graphProvider())
            val liftGeom = currentSkiRoute?.steps?.firstOrNull { it.stepId == meta.stepId }?.geometry
                ?: (ferrostarCore.state.value.tripState as? TripState.Navigating)
                    ?.remainingSteps
                    ?.firstOrNull { SkiRouteAdapter.stepUuid(it) == meta.stepId }
                    ?.geometry
                    ?.map { GeoPoint(it.lat, it.lng) }
            isLiftLockAllowedForMotion(
                meta = meta,
                motionSnapshot = snap,
                activeLiftGeometry = liftGeom
            )
        },
        onLiftDeviationIgnored = { _liftEntityId -> liftDeviationIgnoredCount++ },
        onDownhillRerouteRequested = { _ -> downhillRerouteTriggerCount++ }
    )

    @Volatile
    var liftDeviationIgnoredCount: Int = 0
        private set

    @Volatile
    var downhillRerouteTriggerCount: Int = 0
        private set

    @Volatile
    var bowlExitAdvanceCount: Int = 0
        private set

    @Volatile
    var shortcutAdvanceCount: Int = 0
        private set

    @Volatile
    var acceptedAutoRerouteCount: Int = 0
        private set

    @Volatile
    var quietLineSwitchCount: Int = 0
        private set

    @Volatile
    var lapRolloverCount: Int = 0
        private set

    @Volatile
    var currentLapNumber: Int = 1
        private set

    internal val lapCoordinator = GuidedLapCoordinator(
        routeAdapter = routeAdapter,
        cueScheduler = cueScheduler,
        graphProvider = graphProvider,
        garminNotificationManager = garminNotificationManager,
        diagnosticsLogger = diagnosticsLogger,
        latestRawLocationProvider = { locationProvider.latestRawLocation.value },
        onRouteReplaced = { newUuid, newSkiRoute, ferrostarRoute ->
            currentRouteUuid = newUuid
            currentSkiRoute = newSkiRoute
            deviationDetector.reset()
            ferrostarCore.replaceRoute(ferrostarRoute, controllerConfig)
            refreshSnapshot(ferrostarCore.state.value)
        }
    )

    private val controllerConfig = NavigationControllerConfig(
        waypointAdvance = WaypointAdvanceMode.WaypointWithinRange(35.0),
        stepAdvanceCondition = stepAdvanceDistanceEntryAndSnappedExit(35u, 8u, 50u),
        arrivalStepAdvanceCondition = stepAdvanceDistanceToEndOfStep(20u, 50u),
        routeDeviationTracking = RouteDeviationTracking.Custom(detector = deviationDetector),
        snappedLocationCourseFiltering = CourseFiltering.SNAP_TO_ROUTE
    )

    val ferrostarCore: FerrostarCore = FerrostarCore(
        customRouteProvider = routeAdapter,
        httpClient = OfflineOnlyHttpClientProvider,
        locationProvider = locationProvider,
        navigationControllerConfig = controllerConfig,
        foregroundServiceManager = null
    ).apply {
        // Host owns spoken cues via SkiCueScheduler; leave Ferrostar observer null
        spokenInstructionObserver = null
        minimumTimeBeforeRecalculation = config.minimumTimeBeforeRecalculation
        minimumMovementBeforeRecalculation = config.minimumMovementBeforeRecalculationM
        deviationHandler = this@SkiNavigationSession.deviationHandler
        alternativeRouteProcessor = SkiAlternativeRouteProcessor(routeAdapter) { newUuid, newSkiRoute, _ ->
            deviationDetector.reset()
            lapCoordinator.onAcceptedAutoReroute(newUuid, newSkiRoute)
            acceptedAutoRerouteCount = lapCoordinator.acceptedAutoRerouteCount
            quietLineSwitchCount = lapCoordinator.quietLineSwitchCount
            lastObservedStepId = lapCoordinator.lastObservedStepId
            currentRouteUuid = newUuid
            currentSkiRoute = newSkiRoute
            if (routeAdapter.isQuietLineSwitch(newUuid)) {
                quietSwitchExpiryJob?.cancel()
                quietSwitchExpiryJob = scope.launch {
                    delay(GuidedLapCoordinator.QUIET_LINE_SWITCH_WINDOW_MS)
                    refreshSnapshot(ferrostarCore.state.value)
                }
            } else {
                quietSwitchExpiryJob?.cancel()
                quietSwitchExpiryJob = null
            }
        }
    }

    private val _uiState = MutableStateFlow(ActiveNavUiSnapshot())
    val uiState: StateFlow<ActiveNavUiSnapshot> = _uiState.asStateFlow()

    @Volatile
    private var currentRouteUuid: String? = null

    @Volatile
    private var currentSkiRoute: SkiRoute? = null

    @Volatile
    private var activeDestination: RouteDestination? = null

    @Volatile
    private var navStartTimeMs: Long = 0L

    private val rolloverInFlight = AtomicBoolean(false)

    @Volatile
    private var lastObservedStepId: String? = null

    @Volatile
    private var lastSnappedLocation: GeoPoint? = null

    @Volatile
    private var lastSnappedBearingDeg: Double? = null

    @Volatile
    private var sessionOwnsJumpListener: Boolean = false

    private var coreObserverJob: Job? = null
    private var rawLocationTeeJob: Job? = null
    private var bowlTriggerJob: Job? = null
    private var cueSyncJob: Job? = null
    private var quietSwitchExpiryJob: Job? = null

    fun startNavigation(
        graph: SkiGraph,
        route: SkiRoute,
        destination: RouteDestination,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): String {
        stopNavigation(reason = "RESTART")

        cueScheduler.resetSession()
        cueScheduler.configurePreferences(graph.manifest.grading_system, profile.unitSystem)
        deviationDetector.reset()
        motionTracker.reset()
        liftDeviationIgnoredCount = 0
        downhillRerouteTriggerCount = 0
        bowlExitAdvanceCount = 0
        shortcutAdvanceCount = 0
        acceptedAutoRerouteCount = 0
        quietLineSwitchCount = 0
        lapRolloverCount = 0
        currentLapNumber = 1
        rolloverInFlight.set(false)
        navStartTimeMs = System.currentTimeMillis()
        activeDestination = destination

        if (!locationProvider.jumpGuard.hasOnJumpRejectedListener()) {
            locationProvider.jumpGuard.setOnJumpRejectedListener { jumpEvent ->
                diagnosticsLogger?.logGpsJumpRejected(graphProvider()?.manifest?.resort_id, jumpEvent)
            }
            sessionOwnsJumpListener = true
        } else {
            sessionOwnsJumpListener = false
        }

        routeAdapter.updateRoutingContext(
            graph = graph,
            destination = destination,
            profile = profile,
            overlay = overlay,
            preferredTradeOff = route.tradeOff
        )

        val adapted = routeAdapter.toFerrostarRoute(
            skiRoute = route,
            gradingSystem = graph.manifest.grading_system
        )
        currentRouteUuid = adapted.routeUuid
        currentSkiRoute = adapted.skiRoute
        lapCoordinator.configureSession(
            graph = graph,
            route = adapted.skiRoute,
            destination = destination,
            routeUuid = adapted.routeUuid
        )

        diagnosticsLogger?.logNavStart(
            resortId = graph.manifest.resort_id,
            routeUuid = adapted.routeUuid,
            route = adapted.skiRoute,
            detail = if (destination is RouteDestination.LiftLapTarget) "lap=1" else null
        )

        startCollectors()
        ferrostarCore.startNavigation(adapted.ferrostarRoute, controllerConfig)
        refreshSnapshot(ferrostarCore.state.value)
        return adapted.routeUuid
    }

    /**
     * Replaces the active route immediately (e.g. after 1-tap `Mark Closed` or `Undo`),
     * preserving the running Ferrostar location pipeline.
     */
    fun replaceWithSkiRoute(
        newRoute: SkiRoute,
        overlay: GraphOverlay,
        closedTrailName: String? = null,
        emitRerouteCue: Boolean = true,
        isLiveClosure: Boolean = false
    ): String {
        val g = graphProvider()
        routeAdapter.updateOverlay(overlay)
        val prevRoute = currentSkiRoute
        val adapted = routeAdapter.toFerrostarRoute(
            skiRoute = newRoute,
            gradingSystem = g?.manifest?.grading_system ?: com.malamute.ski.pack.GradingSystem.NA
        )
        currentRouteUuid = adapted.routeUuid
        currentSkiRoute = adapted.skiRoute
        lapCoordinator.currentRouteUuid = adapted.routeUuid
        lapCoordinator.currentSkiRoute = adapted.skiRoute
        deviationDetector.reset()

        if (emitRerouteCue) {
            val deltaMin = if (prevRoute != null) {
                ((newRoute.totalDurationSeconds - prevRoute.totalDurationSeconds) / 60.0).toInt()
            } else {
                null
            }
            val bypassName = newRoute.steps.firstOrNull {
                it.kind != StepKind.ARRIVE &&
                    !RouteStepBuilder.isUnnamedEntity(it.name) &&
                    it.name != closedTrailName
            }?.name ?: "alternate path"
            val newFirstStepId = newRoute.steps.firstOrNull()?.stepId
            lastObservedStepId = newFirstStepId
            val evt = cueScheduler.onRerouted(
                routeUuid = adapted.routeUuid,
                closedTrailName = closedTrailName,
                bypassTrailName = bypassName,
                deltaMinutes = deltaMin,
                timestampMs = System.currentTimeMillis(),
                isLiveClosure = isLiveClosure
            )
            garminNotificationManager?.onCueEvent(
                event = evt,
                currentActiveStepId = newFirstStepId,
                gradingSystem = g?.manifest?.grading_system ?: com.malamute.ski.pack.GradingSystem.NA
            )
        }

        ferrostarCore.replaceRoute(adapted.ferrostarRoute, controllerConfig)
        refreshSnapshot(ferrostarCore.state.value)
        return adapted.routeUuid
    }

    /**
     * Computes a bypass route from the current rider state (using `MidLift` when riding a lift
     * or downhill-penalized `SurfacePoint` from Ferrostar's snapped location when on-route)
     * without mutating active session or adapter state.
     */
    fun computeRouteForOverlayChange(
        graph: SkiGraph,
        destination: RouteDestination,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): SkiRoute? {
        val snap = _uiState.value
        val curMeta = snap.currentStepMeta
        val userPt = if (!snap.isOffRoute) {
            lastSnappedLocation ?: snap.userGeoPoint ?: currentSkiRoute?.geometry?.firstOrNull()
        } else {
            snap.userGeoPoint ?: currentSkiRoute?.geometry?.firstOrNull()
        } ?: return null
        val bearingDeg = if (!snap.isOffRoute) {
            lastSnappedBearingDeg ?: snap.userBearingDeg
        } else {
            snap.userBearingDeg
        }
        val motionSnap = motionTracker.snapshot(graph)
        val matchedLift = motionSnap.matchedLift
        val origin = when {
            matchedLift != null -> RouteOrigin.MidLift(
                liftEntityId = matchedLift.liftEntityId,
                rideEdgeId = matchedLift.rideEdgeId,
                lat = userPt.lat,
                lon = userPt.lon,
                liftEntityIds = matchedLift.linkedLiftEntityIds
            )
            curMeta?.kind == StepKind.LIFT && !motionSnap.isActiveDescent -> RouteOrigin.MidLift(
                liftEntityId = curMeta.primaryEntityId,
                lat = userPt.lat,
                lon = userPt.lon,
                liftEntityIds = curMeta.logicalEntityIds.filter { it.startsWith("lift:") }
            )
            else -> RouteOrigin.SurfacePoint(
                lat = userPt.lat,
                lon = userPt.lon,
                bearingDeg = motionSnap.bearingDeg ?: bearingDeg,
                eleM = motionSnap.latestEleM
                    ?: locationProvider.latestRawLocation.value?.takeIf { it.hasAltitude() }?.altitude,
                isActiveDescent = true
            )
        }
        val effectiveDest = if (destination is RouteDestination.LiftLapTarget &&
            routeAdapter.isOnLapDownhillLeg &&
            origin !is RouteOrigin.MidLift
        ) {
            RouteDestination.LogicalEntityTarget(destination.liftEntityId, destination.label, preferTop = false)
        } else {
            destination
        }
        val result = SkiRouter.route(graph, origin, effectiveDest, profile, overlay)
        val chosen = result.routes.firstOrNull { it.tradeOff == currentSkiRoute?.tradeOff }
            ?: result.routes.firstOrNull()
        if (chosen == null) {
            diagnosticsLogger?.logManualDetourFailed(
                resortId = graph.manifest.resort_id,
                routeUuid = currentRouteUuid,
                destinationLabel = currentSkiRoute?.destinationLabel,
                reason = result.failureReason ?: "No alternate open route"
            )
        }
        return chosen
    }

    /**
     * Applies a pre-computed overlay reroute onto the running Ferrostar navigation session.
     */
    fun applyOverlayReroute(
        graph: SkiGraph,
        destination: RouteDestination,
        profile: RiderProfile,
        overlay: GraphOverlay,
        newRoute: SkiRoute,
        closedTrailName: String? = null,
        emitRerouteCue: Boolean = true,
        isLiveClosure: Boolean = false
    ): String {
        routeAdapter.updateRoutingContext(
            graph = graph,
            destination = destination,
            profile = profile,
            overlay = overlay,
            preferredTradeOff = currentSkiRoute?.tradeOff ?: com.malamute.ski.routing.RouteTradeOff.FASTEST
        )
        val uuid = replaceWithSkiRoute(
            newRoute = newRoute,
            overlay = overlay,
            closedTrailName = closedTrailName,
            emitRerouteCue = emitRerouteCue,
            isLiveClosure = isLiveClosure
        )
        diagnosticsLogger?.logManualDetourOk(
            resortId = graph.manifest.resort_id,
            routeUuid = uuid,
            route = newRoute,
            avoidedName = closedTrailName
        )
        return uuid
    }

    /**
     * Computes a bypass route from the current rider state (using `MidLift` when riding a lift
     * or downhill-penalized `SurfacePoint` when descending) and replaces the active route.
     */
    fun rerouteForOverlayChange(
        graph: SkiGraph,
        destination: RouteDestination,
        profile: RiderProfile,
        overlay: GraphOverlay,
        closedTrailName: String? = null,
        emitRerouteCue: Boolean = true,
        isLiveClosure: Boolean = false
    ): SkiRoute? {
        val chosen = computeRouteForOverlayChange(
            graph = graph,
            destination = destination,
            profile = profile,
            overlay = overlay
        ) ?: return null
        applyOverlayReroute(
            graph = graph,
            destination = destination,
            profile = profile,
            overlay = overlay,
            newRoute = chosen,
            closedTrailName = closedTrailName,
            emitRerouteCue = emitRerouteCue,
            isLiveClosure = isLiveClosure
        )
        return chosen
    }

    fun advanceStepsFromStart(count: Int) {
        if (count <= 0) return
        repeat(count) {
            val trip = ferrostarCore.state.value.tripState as? TripState.Navigating ?: return@repeat
            if (trip.remainingSteps.size <= 1) return@repeat
            ferrostarCore.advanceToNextStep()
        }
        refreshSnapshot(ferrostarCore.state.value)
    }

    fun skipToNextStep(routeSimulator: SkiRouteSimulationController? = null): Boolean {
        val trip = ferrostarCore.state.value.tripState as? TripState.Navigating ?: return false
        val route = currentSkiRoute ?: return false
        if (trip.remainingSteps.size <= 1) return false
        val currentStepId = SkiRouteAdapter.stepUuid(trip.remainingSteps.firstOrNull())
        val curIdx = if (currentStepId != null) {
            route.steps.indexOfFirst { it.stepId == currentStepId }
        } else {
            -1
        }
        if (curIdx < 0 || curIdx + 1 >= route.steps.size) return false

        val nextStep = route.steps[curIdx + 1]
        if (nextStep.kind == StepKind.ARRIVE) {
            routeSimulator?.skipToEnd()
        } else {
            routeSimulator?.skipToStep(nextStep.stepId)
        }
        deviationDetector.reset()

        val anchorPt = nextStep.geometry.firstOrNull() ?: route.geometry.lastOrNull()
        if (anchorPt != null) {
            val nextBearingPt = nextStep.geometry.firstOrNull {
                GeoMath.haversineMeters(anchorPt.lat, anchorPt.lon, it.lat, it.lon) > 1.0
            }
            val anchorBearing = if (nextBearingPt != null) {
                normalizeBearing(
                    GeoMath.bearingDegrees(anchorPt.lat, anchorPt.lon, nextBearingPt.lat, nextBearingPt.lon).toFloat()
                )
            } else {
                normalizeBearing(nextStep.maneuver.bearingBeforeDeg.toFloat())
            }
            val nextTimeMs = maxOf(
                System.currentTimeMillis(),
                (locationProvider.latestRawLocation.value?.time ?: 0L) + 1L
            )
            val anchorLoc = Location("malamute-step-skip").apply {
                latitude = anchorPt.lat
                longitude = anchorPt.lon
                time = nextTimeMs
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                accuracy = 5.0f
                bearing = anchorBearing
                speed = SkiRouteSimulator.speedForStepKind(nextStep.kind)
                withSynthesizedSpeedAccuracy(0.5f)
            }
            locationProvider.emitLocation(anchorLoc)
        }

        ferrostarCore.advanceToNextStep()
        refreshSnapshot(ferrostarCore.state.value)
        return true
    }

    fun updateProfilePreferences(graph: SkiGraph, profile: RiderProfile) {
        routeAdapter.updateProfile(profile)
        cueScheduler.configurePreferences(graph.manifest.grading_system, profile.unitSystem)
    }

    fun repeatCue(): CueEvent? =
        cueScheduler.repeatCurrentOrLastCue().also {
            refreshSnapshot(ferrostarCore.state.value)
        }

    fun toggleMute(playEarcon: Boolean = false): Boolean {
        val muted = cueScheduler.toggleMute(playEarcon = playEarcon)
        refreshSnapshot(ferrostarCore.state.value)
        return muted
    }

    fun stopNavigation(reason: String = "STOPPED") {
        val endedUuid = currentRouteUuid
        val endedLabel = currentSkiRoute?.destinationLabel
        val elapsedS = if (navStartTimeMs > 0L) ((System.currentTimeMillis() - navStartTimeMs) / 1000.0).coerceAtLeast(0.0) else null
        if (endedUuid != null) {
            val endDetail = buildString {
                if (reason.isNotBlank()) append("reason=").append(reason)
                if (activeDestination is RouteDestination.LiftLapTarget) {
                    if (isNotEmpty()) append(" ")
                    append("laps=").append(currentLapNumber)
                }
            }.ifBlank { null }
            diagnosticsLogger?.logNavEnd(
                resortId = graphProvider()?.manifest?.resort_id,
                routeUuid = endedUuid,
                destinationLabel = endedLabel,
                elapsedSeconds = elapsedS,
                rerouteCount = acceptedAutoRerouteCount,
                detail = endDetail
            )
        }
        coreObserverJob?.cancel()
        coreObserverJob = null
        rawLocationTeeJob?.cancel()
        rawLocationTeeJob = null
        bowlTriggerJob?.cancel()
        bowlTriggerJob = null
        cueSyncJob?.cancel()
        cueSyncJob = null
        quietSwitchExpiryJob?.cancel()
        quietSwitchExpiryJob = null
        ferrostarCore.stopNavigation()
        deviationDetector.reset()
        motionTracker.reset()
        if (sessionOwnsJumpListener) {
            locationProvider.jumpGuard.setOnJumpRejectedListener(null)
            sessionOwnsJumpListener = false
        }
        lastObservedStepId = null
        lastSnappedLocation = null
        lastSnappedBearingDeg = null
        garminNotificationManager?.onNavigationStopped()
        currentRouteUuid = null
        currentSkiRoute = null
        activeDestination = null
        lapCoordinator.reset()
        rolloverInFlight.set(false)
        navStartTimeMs = 0L
        _uiState.value = ActiveNavUiSnapshot()
    }

    fun performLapRollover(triggerOrigin: RouteOrigin? = null): Boolean {
        val rolled = lapCoordinator.performLapRollover(triggerOrigin)
        if (rolled) {
            lapRolloverCount = lapCoordinator.lapRolloverCount
            currentLapNumber = lapCoordinator.currentLapNumber
        }
        return rolled
    }

    private fun triggerLapRolloverAsync(triggerOrigin: RouteOrigin? = null) {
        if (!rolloverInFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                performLapRollover(triggerOrigin)
            } finally {
                rolloverInFlight.set(false)
            }
        }
    }

    private fun checkMotionTriggeredLapRollover(motionSnap: MotionSnapshot) {
        val reboardOrigin = lapCoordinator.buildMotionReboardOrigin(motionSnap) ?: return
        triggerLapRolloverAsync(reboardOrigin)
    }

    private fun startCollectors() {
        // 1. Raw location tee -> SkiCueScheduler EMA speed + RiderMotionTracker + adapter altitude context
        rawLocationTeeJob = scope.launch {
            locationProvider.rawLocationUpdates.collect { loc ->
                val sample = loc.toSkiLocationSample()
                cueScheduler.onLocationSample(sample)
                val motionSnap = motionTracker.onLocation(loc, graphProvider())
                routeAdapter.updateActiveContext(_uiState.value.currentStepMeta, sample.altitudeM)
                checkMotionTriggeredLapRollover(motionSnap)
            }
        }

        // 2. Async coroutine collector for pure Bowl exit & shortcut triggers -> safe FerrostarCore.advanceToNextStep()
        bowlTriggerJob = scope.launch {
            deviationDetector.stepAdvanceTriggers.collect { trigger ->
                var stepsAdvanced = 0
                while (stepsAdvanced < trigger.stepsToAdvance) {
                    val trip = ferrostarCore.state.value.tripState as? TripState.Navigating ?: break
                    val activeStepUuid = SkiRouteAdapter.stepUuid(trip.remainingSteps.firstOrNull()) ?: break
                    if (activeStepUuid == trigger.targetStepId) break
                    if (stepsAdvanced == 0 && activeStepUuid != trigger.fromStepId) break
                    val activeMeta = routeAdapter.metaForStepId(activeStepUuid)
                    ferrostarCore.advanceToNextStep()
                    if (stepsAdvanced == 0) {
                        if (activeMeta?.kind == StepKind.BOWL) {
                            bowlExitAdvanceCount++
                        } else {
                            shortcutAdvanceCount++
                        }
                    }
                    stepsAdvanced++
                }
            }
        }

        // 3. FerrostarCore NavigationState collector -> SkiCueScheduler + UI snapshot
        coreObserverJob = scope.launch {
            ferrostarCore.state.collect { navState ->
                refreshSnapshot(navState)
            }
        }

        // 4. Mute / last-cue updates -> UI snapshot
        cueSyncJob = scope.launch {
            cueScheduler.lastCue.collect {
                refreshSnapshot(ferrostarCore.state.value)
            }
        }
    }

    private fun refreshSnapshot(navState: NavigationState) {
        val trip = navState.tripState
        val lapTarget = activeDestination as? RouteDestination.LiftLapTarget
        val isLap = lapTarget != null
        val lapName = lapTarget?.label ?: currentSkiRoute?.destinationLabel ?: ""
        when (trip) {
            is TripState.Idle -> {
                _uiState.value = _uiState.value.copy(
                    isNavigating = false,
                    isComplete = false,
                    isMuted = cueScheduler.isMuted.value,
                    lastCue = cueScheduler.lastCue.value,
                    isLapMode = isLap,
                    lapLiftName = lapName,
                    isOnLappedLiftChain = false,
                    isQuietLineSwitchActive = false
                )
            }

            is TripState.Complete -> {
                if (activeDestination is RouteDestination.LiftLapTarget) {
                    triggerLapRolloverAsync(triggerOrigin = null)
                    return
                }
                lastObservedStepId = null
                lastSnappedLocation = null
                lastSnappedBearingDeg = null
                garminNotificationManager?.onNavigationStopped()
                val rUuid = currentRouteUuid
                val skiRoute = currentSkiRoute
                val arriveMeta = skiRoute?.steps?.lastOrNull()?.let { routeAdapter.metaForStepId(it.stepId) }
                if (rUuid != null && arriveMeta != null) {
                    cueScheduler.onNavigationTick(
                        routeUuid = rUuid,
                        remainingSteps = listOf(arriveMeta),
                        distanceToNextManeuverM = 0.0,
                        isOffRoute = false,
                        timestampMs = trip.userLocation.timestamp.toEpochMilli()
                    )
                }
                _uiState.value = _uiState.value.copy(
                    isNavigating = false,
                    isComplete = true,
                    routeUuid = rUuid,
                    activeSkiRoute = skiRoute,
                    currentStepMeta = arriveMeta,
                    nextStepMeta = null,
                    visualInstruction = null,
                    remainingFerrostarSteps = emptyList(),
                    distanceToNextManeuverM = 0.0,
                    durationToNextManeuverS = 0.0,
                    distanceRemainingM = 0.0,
                    durationRemainingS = 0.0,
                    isChairliftQuietMode = false,
                    isOffRoute = false,
                    isRecalculating = false,
                    isMuted = cueScheduler.isMuted.value,
                    userGeoPoint = GeoPoint(trip.userLocation.coordinates.lat, trip.userLocation.coordinates.lng),
                    userBearingDeg = trip.userLocation.courseOverGround?.degrees?.toDouble(),
                    lastCue = cueScheduler.lastCue.value,
                    destinationLabel = skiRoute?.destinationLabel ?: "",
                    isLapMode = isLap,
                    lapLiftName = lapName.ifBlank { skiRoute?.destinationLabel ?: "" },
                    isOnLappedLiftChain = false,
                    isQuietLineSwitchActive = false
                )
            }

            is TripState.Navigating -> {
                val remMetas = trip.remainingSteps.mapNotNull { routeAdapter.metaForStep(it) }
                val curMeta = remMetas.firstOrNull()
                val nextMeta = remMetas.getOrNull(1)
                val rUuid = curMeta?.routeUuid ?: currentRouteUuid ?: ""
                val skiRoute = routeAdapter.skiRouteForUuid(rUuid) ?: currentSkiRoute
                if (rUuid.isNotBlank()) currentRouteUuid = rUuid
                if (skiRoute != null) currentSkiRoute = skiRoute

                routeAdapter.updateActiveContext(
                    stepMeta = curMeta,
                    altitudeM = locationProvider.latestRawLocation.value?.takeIf { it.hasAltitude() }?.altitude
                )

                val rawAndroidLoc = locationProvider.latestRawLocation.value
                lastSnappedLocation = GeoPoint(
                    trip.snappedUserLocation.coordinates.lat,
                    trip.snappedUserLocation.coordinates.lng
                )
                lastSnappedBearingDeg = trip.snappedUserLocation.courseOverGround?.degrees?.toDouble()
                val (rawUserGeoPoint, rawUserBearingDeg) = resolveVisualUserLocationAndBearing(
                    rawTripLocation = trip.userLocation,
                    snappedTripLocation = trip.snappedUserLocation,
                    latestRawAndroidLocation = rawAndroidLoc
                )

                if (lapCoordinator.updateDownhillLegProgress(curMeta, remMetas, rawUserGeoPoint)) {
                    triggerLapRolloverAsync(triggerOrigin = null)
                }

                val isOffRoute = trip.deviation is RouteDeviation.Deviation &&
                    (trip.deviation as RouteDeviation.Deviation).kind is uniffi.ferrostar.DeviationKind.CompletelyOffRoute

                val curStepId = curMeta?.stepId
                if (lastObservedStepId != null && curStepId != lastObservedStepId) {
                    garminNotificationManager?.onStepChanged(curStepId)
                }
                lastObservedStepId = curStepId

                if (rUuid.isNotBlank() && remMetas.isNotEmpty()) {
                    val emitted = cueScheduler.onNavigationTick(
                        routeUuid = rUuid,
                        remainingSteps = remMetas,
                        distanceToNextManeuverM = trip.progress.distanceToNextManeuver,
                        isOffRoute = isOffRoute,
                        timestampMs = trip.userLocation.timestamp.toEpochMilli(),
                        durationToNextManeuverS = trip.progress.durationToNextManeuver
                    )
                    if (emitted != null) {
                        garminNotificationManager?.onCueEvent(
                            event = emitted,
                            currentActiveStepId = curStepId,
                            gradingSystem = graphProvider()?.manifest?.grading_system
                                ?: com.malamute.ski.pack.GradingSystem.NA
                        )
                    }
                }

                val isLift = curMeta?.kind == StepKind.LIFT

                _uiState.value = ActiveNavUiSnapshot(
                    isNavigating = true,
                    isComplete = false,
                    routeUuid = rUuid,
                    activeSkiRoute = skiRoute,
                    currentStepMeta = curMeta,
                    nextStepMeta = nextMeta,
                    visualInstruction = trip.visualInstruction,
                    remainingFerrostarSteps = trip.remainingSteps,
                    distanceToNextManeuverM = trip.progress.distanceToNextManeuver,
                    durationToNextManeuverS = trip.progress.durationToNextManeuver,
                    distanceRemainingM = trip.progress.distanceRemaining,
                    durationRemainingS = trip.progress.durationRemaining,
                    isChairliftQuietMode = isLift,
                    isOffRoute = isOffRoute,
                    isRecalculating = navState.isCalculatingNewRoute,
                    isMuted = cueScheduler.isMuted.value,
                    userGeoPoint = rawUserGeoPoint,
                    userBearingDeg = rawUserBearingDeg,
                    lastCue = cueScheduler.lastCue.value,
                    destinationLabel = skiRoute?.destinationLabel ?: curMeta?.destinationLabel ?: "",
                    isLapMode = isLap,
                    lapLiftName = lapName.ifBlank { skiRoute?.destinationLabel ?: curMeta?.destinationLabel ?: "" },
                    isOnLappedLiftChain = isLap && lapCoordinator.isStepOnLappedChain(curMeta),
                    isQuietLineSwitchActive = isLap && lapCoordinator.isQuietLineSwitchActive(),
                    lapRolloverCount = lapCoordinator.lapRolloverCount
                )
            }
        }
    }

    companion object {
        const val LAP_BASE_ARRIVAL_RADIUS_M = 30.0
    }
}

internal fun isLiftLockAllowedForMotion(
    meta: SkiStepMeta,
    motionSnapshot: MotionSnapshot,
    activeLiftGeometry: List<GeoPoint>?
): Boolean {
    val matched = motionSnapshot.matchedLift
    if (matched != null) {
        val ridingSameLift = (
            matched.liftEntityId == meta.primaryEntityId ||
                matched.liftEntityId in meta.logicalEntityIds ||
                matched.linkedLiftEntityIds.any {
                    it == meta.primaryEntityId || it in meta.logicalEntityIds
                }
            ) && ((meta.eleDeltaMeters < -5.0) == matched.isDownload)
        return ridingSameLift
    }
    if (motionSnapshot.isActiveDescent) {
        return false
    }
    val lat = motionSnapshot.latestLat
    val lon = motionSnapshot.latestLon
    if (lat != null && lon != null && !activeLiftGeometry.isNullOrEmpty()) {
        val crossTrackM = GeoMath.projectPointOntoPolyline(lat, lon, activeLiftGeometry).distanceM
        return crossTrackM <= RiderMotionTracker.MAX_STICKY_CROSS_TRACK_M
    }
    return motionSnapshot.directionState == MotionDirectionState.INDETERMINATE
}

internal fun resolveVisualUserLocationAndBearing(
    rawTripLocation: uniffi.ferrostar.UserLocation?,
    snappedTripLocation: uniffi.ferrostar.UserLocation,
    latestRawAndroidLocation: Location?
): Pair<GeoPoint, Double?> {
    val rawGeoPoint = rawTripLocation?.let {
        GeoPoint(it.coordinates.lat, it.coordinates.lng)
    } ?: latestRawAndroidLocation?.let {
        GeoPoint(it.latitude, it.longitude)
    } ?: GeoPoint(snappedTripLocation.coordinates.lat, snappedTripLocation.coordinates.lng)

    val rawBearingDeg = rawTripLocation?.courseOverGround?.degrees?.toDouble()
        ?: latestRawAndroidLocation?.takeIf { it.hasBearing() }?.bearing?.toDouble()
        ?: snappedTripLocation.courseOverGround?.degrees?.toDouble()

    return rawGeoPoint to rawBearingDeg
}
