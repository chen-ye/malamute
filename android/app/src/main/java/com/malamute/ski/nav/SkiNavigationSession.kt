package com.malamute.ski.nav

import android.location.Location
import android.os.SystemClock
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.http.HttpClientProvider
import com.stadiamaps.ferrostar.core.http.IResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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

private object OfflineOnlyHttpClientProvider : HttpClientProvider {
    override suspend fun call(request: RouteRequest): IResponse {
        throw UnsupportedOperationException("Malamute is 100% offline; HTTP route requests are disabled")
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
    private val garminNotificationManager: GarminNotificationManager? = null
) {
    val deviationDetector = SkiRouteDeviationDetector(
        stepMetaLookup = { stepId -> routeAdapter.metaForStepId(stepId) },
        bowlLookup = { entityId -> graphProvider()?.bowlsByLogicalEntityId?.get(entityId) },
        config = config
    )

    val deviationHandler = SkiRouteDeviationHandler(
        stepMetaLookup = { stepId -> routeAdapter.metaForStepId(stepId) },
        activeMetaFallback = {
            _uiState.value.currentStepMeta
                ?: currentSkiRoute?.steps?.firstOrNull()?.let { routeAdapter.metaForStepId(it.stepId) }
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
            acceptedAutoRerouteCount++
            deviationDetector.reset()
            val prevRoute = _uiState.value.activeSkiRoute
            val deltaMin = if (prevRoute != null) {
                ((newSkiRoute.totalDurationSeconds - prevRoute.totalDurationSeconds) / 60.0).toInt()
            } else {
                null
            }
            val firstNamed = newSkiRoute.steps.firstOrNull {
                it.kind != StepKind.ARRIVE && !RouteStepBuilder.isUnnamedEntity(it.name)
            }?.name ?: "alternate path"
            val newFirstStepId = newSkiRoute.steps.firstOrNull()?.stepId
            lastObservedStepId = newFirstStepId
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
            currentRouteUuid = newUuid
            currentSkiRoute = newSkiRoute
        }
    }

    private val _uiState = MutableStateFlow(ActiveNavUiSnapshot())
    val uiState: StateFlow<ActiveNavUiSnapshot> = _uiState.asStateFlow()

    @Volatile
    private var currentRouteUuid: String? = null

    @Volatile
    private var currentSkiRoute: SkiRoute? = null

    @Volatile
    private var lastObservedStepId: String? = null

    @Volatile
    private var lastSnappedLocation: GeoPoint? = null

    @Volatile
    private var lastSnappedBearingDeg: Double? = null

    private var coreObserverJob: Job? = null
    private var rawLocationTeeJob: Job? = null
    private var bowlTriggerJob: Job? = null
    private var cueSyncJob: Job? = null

    fun startNavigation(
        graph: SkiGraph,
        route: SkiRoute,
        destination: RouteDestination,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): String {
        stopNavigation()

        cueScheduler.resetSession()
        cueScheduler.configurePreferences(graph.manifest.grading_system, profile.unitSystem)
        deviationDetector.reset()
        liftDeviationIgnoredCount = 0
        downhillRerouteTriggerCount = 0
        bowlExitAdvanceCount = 0
        shortcutAdvanceCount = 0
        acceptedAutoRerouteCount = 0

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
        val origin = if (curMeta?.kind == StepKind.LIFT) {
            RouteOrigin.MidLift(
                liftEntityId = curMeta.primaryEntityId,
                lat = userPt.lat,
                lon = userPt.lon,
                liftEntityIds = curMeta.logicalEntityIds.filter { it.startsWith("lift:") }
            )
        } else {
            RouteOrigin.SurfacePoint(
                lat = userPt.lat,
                lon = userPt.lon,
                bearingDeg = bearingDeg,
                eleM = locationProvider.latestRawLocation.value?.takeIf { it.hasAltitude() }?.altitude,
                isActiveDescent = true
            )
        }
        val result = SkiRouter.route(graph, origin, destination, profile, overlay)
        return result.routes.firstOrNull { it.tradeOff == currentSkiRoute?.tradeOff }
            ?: result.routes.firstOrNull()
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
        return replaceWithSkiRoute(
            newRoute = newRoute,
            overlay = overlay,
            closedTrailName = closedTrailName,
            emitRerouteCue = emitRerouteCue,
            isLiveClosure = isLiveClosure
        )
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

    fun stopNavigation() {
        coreObserverJob?.cancel()
        coreObserverJob = null
        rawLocationTeeJob?.cancel()
        rawLocationTeeJob = null
        bowlTriggerJob?.cancel()
        bowlTriggerJob = null
        cueSyncJob?.cancel()
        cueSyncJob = null
        ferrostarCore.stopNavigation()
        deviationDetector.reset()
        lastObservedStepId = null
        lastSnappedLocation = null
        lastSnappedBearingDeg = null
        garminNotificationManager?.onNavigationStopped()
        currentRouteUuid = null
        currentSkiRoute = null
        _uiState.value = ActiveNavUiSnapshot()
    }

    private fun startCollectors() {
        // 1. Raw location tee -> SkiCueScheduler EMA speed + adapter altitude context
        rawLocationTeeJob = scope.launch {
            locationProvider.rawLocationUpdates.collect { loc ->
                val sample = loc.toSkiLocationSample()
                cueScheduler.onLocationSample(sample)
                routeAdapter.updateActiveContext(_uiState.value.currentStepMeta, sample.altitudeM)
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
        when (trip) {
            is TripState.Idle -> {
                _uiState.value = _uiState.value.copy(
                    isNavigating = false,
                    isComplete = false,
                    isMuted = cueScheduler.isMuted.value,
                    lastCue = cueScheduler.lastCue.value
                )
            }

            is TripState.Complete -> {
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
                    destinationLabel = skiRoute?.destinationLabel ?: ""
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
                    destinationLabel = skiRoute?.destinationLabel ?: curMeta?.destinationLabel ?: ""
                )
            }
        }
    }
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
