package com.malamute.ski.nav

import com.malamute.ski.diag.NavDiagnosticsLogger
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.VirtualEdgeSplitter
import com.stadiamaps.ferrostar.core.AlternativeRouteProcessor
import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.stadiamaps.ferrostar.core.FerrostarCore
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

data class AdaptedSkiRoute(
    val routeUuid: String,
    val skiRoute: SkiRoute,
    val ferrostarRoute: Route
)

/**
 * Adapts [SkiRoute] / [SkiRouteStep] models into Ferrostar 0.60.0 [Route] instances,
 * serves offline reroutes via [CustomRouteProvider], and maintains a thread-safe
 * Kotlin side-table keyed by step UUID surviving reroutes.
 */
class SkiRouteAdapter(
    @Volatile private var motionTracker: RiderMotionTracker? = null,
    @Volatile private var diagnosticsLogger: NavDiagnosticsLogger? = null
) : CustomRouteProvider {
    private val stepMetaByUuid = ConcurrentHashMap<String, SkiStepMeta>()
    private val routeByUuid = ConcurrentHashMap<String, SkiRoute>()
    private val routeUuidByFirstStepUuid = ConcurrentHashMap<String, String>()
    private val quietLineSwitchByRouteUuid = ConcurrentHashMap<String, Boolean>()

    @Volatile
    private var graph: SkiGraph? = null

    @Volatile
    private var destination: RouteDestination? = null

    @Volatile
    private var profile: RiderProfile = RiderProfile()

    @Volatile
    private var overlay: GraphOverlay = GraphOverlay()

    @Volatile
    private var preferredTradeOff: RouteTradeOff = RouteTradeOff.FASTEST

    @Volatile
    private var activeStepMeta: SkiStepMeta? = null

    @Volatile
    private var latestAltitudeM: Double? = null

    @Volatile
    var isOnLapDownhillLeg: Boolean = false

    fun attachSessionCollaborators(
        tracker: RiderMotionTracker?,
        logger: NavDiagnosticsLogger?
    ) {
        if (tracker != null) this.motionTracker = tracker
        if (logger != null) this.diagnosticsLogger = logger
    }

    fun currentOverlay(): GraphOverlay = overlay

    fun currentDestination(): RouteDestination? = destination

    fun currentProfile(): RiderProfile = profile

    fun isQuietLineSwitch(routeUuid: String?): Boolean =
        if (routeUuid.isNullOrBlank()) false else quietLineSwitchByRouteUuid[routeUuid] == true

    fun updateRoutingContext(
        graph: SkiGraph,
        destination: RouteDestination,
        profile: RiderProfile,
        overlay: GraphOverlay,
        preferredTradeOff: RouteTradeOff = this.preferredTradeOff
    ) {
        this.graph = graph
        this.destination = destination
        this.profile = profile
        this.overlay = overlay
        this.preferredTradeOff = preferredTradeOff
    }

    fun updateOverlay(overlay: GraphOverlay) {
        this.overlay = overlay
    }

    fun updateProfile(profile: RiderProfile) {
        this.profile = profile
    }

    fun updateActiveContext(stepMeta: SkiStepMeta?, altitudeM: Double?) {
        this.activeStepMeta = stepMeta
        if (altitudeM != null && altitudeM.isFinite()) {
            this.latestAltitudeM = altitudeM
        }
    }

    fun metaForStep(step: RouteStep?): SkiStepMeta? {
        val uuid = stepUuid(step) ?: return null
        return stepMetaByUuid[uuid]
    }

    fun metaForStepId(stepId: String?): SkiStepMeta? =
        if (stepId.isNullOrBlank()) null else stepMetaByUuid[stepId]

    fun skiRouteForFerrostarRoute(route: Route?): Pair<String, SkiRoute>? {
        val firstId = stepUuid(route?.steps?.firstOrNull()) ?: return null
        val routeUuid = routeUuidByFirstStepUuid[firstId] ?: return null
        val skiRoute = routeByUuid[routeUuid] ?: return null
        return routeUuid to skiRoute
    }

    fun skiRouteForUuid(routeUuid: String?): SkiRoute? =
        if (routeUuid.isNullOrBlank()) null else routeByUuid[routeUuid]

    /**
     * Converts a [SkiRoute] to a Ferrostar [Route], registering all step UUIDs in the
     * Kotlin metadata side-table before returning.
     */
    fun toFerrostarRoute(
        skiRoute: SkiRoute,
        routeUuid: String = UUID.randomUUID().toString(),
        gradingSystem: GradingSystem = graph?.manifest?.grading_system ?: GradingSystem.NA
    ): AdaptedSkiRoute {
        val steps = if (skiRoute.steps.isNotEmpty()) skiRoute.steps else emptyList()
        val ferrostarSteps = ArrayList<RouteStep>(steps.size)

        for (i in steps.indices) {
            val s = steps[i]
            val nextStep = steps.getOrNull(i + 1)
            val geom = if (s.geometry.isNotEmpty()) {
                s.geometry.map { GeographicCoordinate(lat = it.lat, lng = it.lon) }
            } else {
                val fallback = skiRoute.geometry.lastOrNull()
                if (fallback != null) {
                    listOf(GeographicCoordinate(lat = fallback.lat, lng = fallback.lon))
                } else {
                    emptyList()
                }
            }

            // Guarantee annotations match geometry.size, repeating the step UUID token
            val annotations = List(geom.size) { s.stepId }

            val displayTargetName = resolveDisplayTargetName(s, nextStep, skiRoute.destinationLabel, gradingSystem)
            val divergeText = if (s.kind != StepKind.ARRIVE && s.maneuver.divergingBranches.isNotEmpty()) {
                RouteStepBuilder.formatDivergingIntersectionText(s.maneuver.divergingBranches)
                    ?.takeUnless { it.equals(displayTargetName, ignoreCase = true) }
            } else {
                null
            }

            val visualType = mapManeuverType(s.maneuver.type)
            val visualMod = mapManeuverModifier(s.maneuver.modifier)
            val primaryContent = VisualInstructionContent(
                text = displayTargetName,
                maneuverType = visualType,
                maneuverModifier = visualMod,
                roundaboutExitDegrees = null,
                laneInfo = null,
                exitNumbers = emptyList()
            )
            val secondaryContent = if (!divergeText.isNullOrBlank()) {
                VisualInstructionContent(
                    text = divergeText,
                    maneuverType = null,
                    maneuverModifier = null,
                    roundaboutExitDegrees = null,
                    laneInfo = null,
                    exitNumbers = emptyList()
                )
            } else {
                null
            }

            // Ensure visual instruction is active from the very start of the step regardless of length
            val triggerDist = max(s.distanceMeters + 250.0, 1000.0)
            val visualInstruction = VisualInstruction(
                primaryContent = primaryContent,
                secondaryContent = secondaryContent,
                subContent = null,
                triggerDistanceBeforeManeuver = triggerDist
            )

            val meta = SkiStepMeta(
                stepId = s.stepId,
                routeUuid = routeUuid,
                kind = s.kind,
                primaryEntityId = s.primaryEntityId,
                logicalEntityIds = s.logicalEntityIds,
                name = s.name,
                pisteRef = s.pisteRef,
                difficulty = s.difficulty,
                distanceMeters = s.distanceMeters,
                durationSeconds = s.durationSeconds,
                eleDeltaMeters = s.eleDeltaMeters,
                maneuver = s.maneuver,
                lookahead = s.lookahead,
                liftWaitSeconds = s.liftWaitSeconds,
                liftRideSeconds = s.liftRideSeconds,
                isSurfaceLift = s.isSurfaceLift,
                upcomingCabinNodeIds = s.upcomingCabinNodeIds,
                destinationLabel = skiRoute.destinationLabel
            )
            stepMetaByUuid[s.stepId] = meta

            ferrostarSteps.add(
                RouteStep(
                    geometry = geom,
                    distance = s.distanceMeters,
                    duration = s.durationSeconds,
                    roadName = s.name.ifBlank { null },
                    exits = emptyList(),
                    instruction = buildStepInstructionText(s, displayTargetName),
                    visualInstructions = listOf(visualInstruction),
                    spokenInstructions = emptyList(), // Host-owned SkiCueScheduler speaks instructions
                    annotations = annotations,
                    incidents = emptyList(),
                    drivingSide = DrivingSide.RIGHT,
                    roundaboutExitNumber = null
                )
            )
        }

        val fullGeom = if (skiRoute.geometry.size >= 2) {
            skiRoute.geometry.map { GeographicCoordinate(lat = it.lat, lng = it.lon) }
        } else {
            val pt = skiRoute.geometry.firstOrNull() ?: com.malamute.ski.graph.GeoPoint(0.0, 0.0)
            listOf(
                GeographicCoordinate(lat = pt.lat, lng = pt.lon),
                GeographicCoordinate(lat = pt.lat, lng = pt.lon)
            )
        }

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (c in fullGeom) {
            if (c.lat < minLat) minLat = c.lat
            if (c.lat > maxLat) maxLat = c.lat
            if (c.lng < minLon) minLon = c.lng
            if (c.lng > maxLon) maxLon = c.lng
        }
        val bbox = BoundingBox(
            sw = GeographicCoordinate(lat = minLat, lng = minLon),
            ne = GeographicCoordinate(lat = maxLat, lng = maxLon)
        )

        val waypoints = listOf(
            Waypoint(coordinate = fullGeom.first(), kind = WaypointKind.BREAK, properties = null),
            Waypoint(coordinate = fullGeom.last(), kind = WaypointKind.BREAK, properties = null)
        )

        val ferrostarRoute = Route(
            geometry = fullGeom,
            bbox = bbox,
            distance = skiRoute.totalDistanceMeters,
            waypoints = waypoints,
            steps = ferrostarSteps
        )

        routeByUuid[routeUuid] = skiRoute
        steps.firstOrNull()?.stepId?.let { firstId ->
            routeUuidByFirstStepUuid[firstId] = routeUuid
        }

        return AdaptedSkiRoute(
            routeUuid = routeUuid,
            skiRoute = skiRoute,
            ferrostarRoute = ferrostarRoute
        )
    }

    override suspend fun getRoutes(
        userLocation: UserLocation,
        waypoints: List<Waypoint>
    ): List<Route> {
        val g = graph ?: return emptyList()
        val dest = destination ?: waypoints.lastOrNull()?.let { wp ->
            RouteDestination.SurfacePoint(wp.coordinate.lat, wp.coordinate.lng)
        } ?: return emptyList()

        val activeMeta = activeStepMeta
        val motionSnap = motionTracker?.snapshot(g)
        val matchedLift = motionSnap?.matchedLift
        val origin: RouteOrigin = when {
            matchedLift != null -> RouteOrigin.MidLift(
                liftEntityId = matchedLift.liftEntityId,
                rideEdgeId = matchedLift.rideEdgeId,
                lat = userLocation.coordinates.lat,
                lon = userLocation.coordinates.lng,
                liftEntityIds = matchedLift.linkedLiftEntityIds
            )
            activeMeta?.kind == StepKind.LIFT && motionSnap?.isActiveDescent != true -> RouteOrigin.MidLift(
                liftEntityId = activeMeta.primaryEntityId,
                lat = userLocation.coordinates.lat,
                lon = userLocation.coordinates.lng,
                liftEntityIds = activeMeta.logicalEntityIds.filter { it.startsWith("lift:") }
            )
            else -> RouteOrigin.SurfacePoint(
                lat = userLocation.coordinates.lat,
                lon = userLocation.coordinates.lng,
                bearingDeg = motionSnap?.bearingDeg ?: userLocation.courseOverGround?.degrees?.toDouble(),
                eleM = motionSnap?.latestEleM ?: latestAltitudeM,
                isActiveDescent = true
            )
        }

        val lapEndpoints = if (dest is RouteDestination.LiftLapTarget) {
            VirtualEdgeSplitter.resolveLiftLapEndpoints(g, dest.liftEntityId)
        } else {
            null
        }
        val lappedChainIds = lapEndpoints?.chainEntityIds
            ?: (dest as? RouteDestination.LiftLapTarget)?.let { setOf(it.liftEntityId) }
            ?: emptySet()

        val effectiveDest: RouteDestination = if (dest is RouteDestination.LiftLapTarget) {
            val ridingLappedLift = origin is RouteOrigin.MidLift && (
                origin.liftEntityId in lappedChainIds ||
                    origin.liftEntityIds.any { it in lappedChainIds }
                )
            if (isOnLapDownhillLeg && !ridingLappedLift) {
                RouteDestination.LogicalEntityTarget(dest.liftEntityId, dest.label, preferTop = false)
            } else {
                dest
            }
        } else {
            dest
        }

        val result = SkiRouter.route(g, origin, effectiveDest, profile, overlay)
        if (result.routes.isEmpty()) {
            diagnosticsLogger?.logAutoRerouteFailed(
                resortId = g.manifest.resort_id,
                routeUuid = activeMeta?.routeUuid,
                destinationLabel = activeMeta?.destinationLabel ?: when (dest) {
                    is RouteDestination.LiftLapTarget -> dest.label
                    is RouteDestination.LogicalEntityTarget -> dest.label
                    is RouteDestination.PoiTarget -> dest.poi.name
                    is RouteDestination.SurfacePoint -> dest.label
                },
                reason = result.failureReason ?: "No alternate open route",
                lat = userLocation.coordinates.lat,
                lon = userLocation.coordinates.lng
            )
            return emptyList()
        }

        val ordered = result.routes.sortedBy { if (it.tradeOff == preferredTradeOff) 0 else 1 }
        return ordered.map { skiRoute ->
            val adapted = toFerrostarRoute(skiRoute, gradingSystem = g.manifest.grading_system)
            if (dest is RouteDestination.LiftLapTarget) {
                val ridingLappedLift = origin is RouteOrigin.MidLift && (
                    origin.liftEntityId in lappedChainIds ||
                        origin.liftEntityIds.any { it in lappedChainIds }
                    )
                val additionalLifts = if (isOnLapDownhillLeg && !ridingLappedLift) {
                    skiRoute.liftCount
                } else {
                    countAdditionalLiftsBeyond(skiRoute, lappedChainIds)
                }
                quietLineSwitchByRouteUuid[adapted.routeUuid] = additionalLifts == 0
            } else {
                quietLineSwitchByRouteUuid.remove(adapted.routeUuid)
            }
            adapted.ferrostarRoute
        }
    }

    companion object {
        fun countAdditionalLiftsBeyond(
            skiRoute: SkiRoute,
            allowedLiftEntityIds: Set<String>
        ): Int = skiRoute.steps.count { step ->
            step.kind == StepKind.LIFT &&
                step.primaryEntityId !in allowedLiftEntityIds &&
                step.logicalEntityIds.none { it in allowedLiftEntityIds }
        }
        fun stepUuid(step: RouteStep?): String? =
            step?.annotations?.firstOrNull()?.takeIf { it.isNotBlank() }

        fun mapManeuverType(type: SkiManeuverType): ManeuverType = when (type) {
            SkiManeuverType.DEPART -> ManeuverType.DEPART
            SkiManeuverType.TURN -> ManeuverType.TURN
            SkiManeuverType.FORK -> ManeuverType.FORK
            SkiManeuverType.CONTINUE -> ManeuverType.CONTINUE
            SkiManeuverType.BOARD_LIFT -> ManeuverType.TURN
            SkiManeuverType.UNLOAD_LIFT -> ManeuverType.OFF_RAMP
            SkiManeuverType.ARRIVE -> ManeuverType.ARRIVE
        }

        fun mapManeuverModifier(modifier: SkiManeuverModifier): ManeuverModifier = when (modifier) {
            SkiManeuverModifier.STRAIGHT -> ManeuverModifier.STRAIGHT
            SkiManeuverModifier.SLIGHT_RIGHT -> ManeuverModifier.SLIGHT_RIGHT
            SkiManeuverModifier.RIGHT -> ManeuverModifier.RIGHT
            SkiManeuverModifier.SHARP_RIGHT -> ManeuverModifier.SHARP_RIGHT
            SkiManeuverModifier.U_TURN -> ManeuverModifier.U_TURN
            SkiManeuverModifier.SHARP_LEFT -> ManeuverModifier.SHARP_LEFT
            SkiManeuverModifier.LEFT -> ManeuverModifier.LEFT
            SkiManeuverModifier.SLIGHT_LEFT -> ManeuverModifier.SLIGHT_LEFT
        }

        fun resolveDisplayTargetName(
            step: SkiRouteStep,
            nextStep: SkiRouteStep?,
            destinationLabel: String,
            gradingSystem: GradingSystem
        ): String {
            if (step.kind == StepKind.ARRIVE || step.maneuver.type == SkiManeuverType.ARRIVE) {
                return destinationLabel.ifBlank { step.name }
            }
            val rawNext = step.maneuver.nextTitle ?: nextStep?.name
            if (!rawNext.isNullOrBlank() && !RouteStepBuilder.isUnnamedEntity(rawNext)) {
                return rawNext
            }
            val lookahead = step.lookahead
            if (lookahead != null && lookahead.targetName.isNotBlank()) {
                return "Toward ${lookahead.targetName}"
            }
            val diff = nextStep?.difficulty ?: step.maneuver.nextDifficulty ?: step.difficulty
            return when {
                nextStep?.kind == StepKind.LIFT || step.maneuver.nextIsLift -> "Next Lift"
                diff == RawDifficulty.WALK -> "Trail Connector"
                else -> "${diff.toRiderTier(gradingSystem).displayLabel} Run"
            }
        }

        private fun buildStepInstructionText(step: SkiRouteStep, targetName: String): String {
            return when (step.maneuver.type) {
                SkiManeuverType.ARRIVE -> "Arrive at $targetName"
                SkiManeuverType.BOARD_LIFT -> "Board $targetName"
                SkiManeuverType.UNLOAD_LIFT -> "Unload toward $targetName"
                SkiManeuverType.FORK -> "${modifierVerb(step.maneuver.modifier)} onto $targetName"
                SkiManeuverType.CONTINUE -> "Continue onto $targetName"
                SkiManeuverType.DEPART -> "Head toward $targetName"
                SkiManeuverType.TURN -> "${modifierVerb(step.maneuver.modifier)} onto $targetName"
            }
        }

        private fun modifierVerb(modifier: SkiManeuverModifier): String = when (modifier) {
            SkiManeuverModifier.STRAIGHT -> "Continue straight"
            SkiManeuverModifier.SLIGHT_RIGHT -> "Bear right"
            SkiManeuverModifier.RIGHT -> "Turn right"
            SkiManeuverModifier.SHARP_RIGHT -> "Sharp right"
            SkiManeuverModifier.U_TURN -> "Turn around"
            SkiManeuverModifier.SHARP_LEFT -> "Sharp left"
            SkiManeuverModifier.LEFT -> "Turn left"
            SkiManeuverModifier.SLIGHT_LEFT -> "Bear left"
        }
    }
}

/**
 * Coordinates rerouted [Route] acceptance in [FerrostarCore], keeping [SkiRouteAdapter]'s
 * active ski-route state and [SkiCueScheduler] synchronized across off-route reroutes.
 */
class SkiAlternativeRouteProcessor(
    private val routeAdapter: SkiRouteAdapter,
    private val onAcceptedReroute: (routeUuid: String, skiRoute: SkiRoute, ferrostarRoute: Route) -> Unit
) : AlternativeRouteProcessor {
    override fun loadedAlternativeRoutes(core: FerrostarCore, routes: List<Route>) {
        val chosen = routes.firstOrNull() ?: return
        val mapped = routeAdapter.skiRouteForFerrostarRoute(chosen)
        if (mapped != null) {
            onAcceptedReroute(mapped.first, mapped.second, chosen)
        }
        core.replaceRoute(chosen)
    }
}
