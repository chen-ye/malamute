package com.malamute.ski.routing

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiPoi

enum class RiderType(val displayLabel: String) {
    SKIER("Ski"),
    SNOWBOARDER("Board")
}

enum class UnitSystem {
    METRIC,
    IMPERIAL
}

enum class QueueWaitPreset(val waitSeconds: Int, val shortLabel: String) {
    QUIET(120, "Quiet 2m"),
    NORMAL(300, "Normal 5m"),
    BUSY(720, "Busy 12m")
}

data class RiderProfile @JvmOverloads constructor(
    val riderType: RiderType = RiderType.SKIER,
    val maxDifficulty: DifficultyTier = DifficultyTier.BLACK,
    val avoidCatwalks: Boolean = false,
    val avoidSurfaceLifts: Boolean = false,
    val queueWaitPreset: QueueWaitPreset = QueueWaitPreset.NORMAL,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val avoidMoguls: Boolean = false,
    val avoidGlades: Boolean = false
) {
    fun applyPreset(type: RiderType): RiderProfile = when (type) {
        RiderType.SKIER -> copy(
            riderType = RiderType.SKIER,
            avoidCatwalks = false,
            avoidSurfaceLifts = false
        )
        RiderType.SNOWBOARDER -> copy(
            riderType = RiderType.SNOWBOARDER,
            avoidCatwalks = true,
            avoidSurfaceLifts = true
        )
    }

    fun matchesPreset(type: RiderType): Boolean = when (type) {
        RiderType.SKIER -> riderType == RiderType.SKIER && !avoidCatwalks && !avoidSurfaceLifts
        RiderType.SNOWBOARDER -> riderType == RiderType.SNOWBOARDER && avoidCatwalks && avoidSurfaceLifts
    }

    val hasActiveRoutingRules: Boolean
        get() = avoidCatwalks ||
            avoidSurfaceLifts ||
            avoidMoguls ||
            avoidGlades ||
            riderType == RiderType.SNOWBOARDER

    val activeRuleCount: Int
        get() = listOf(avoidCatwalks, avoidSurfaceLifts, avoidMoguls, avoidGlades).count { it }

    val isCustomisedFromPreset: Boolean
        get() = !matchesPreset(riderType) || avoidMoguls || avoidGlades

    fun resetToPreset(): RiderProfile =
        applyPreset(riderType).copy(avoidMoguls = false, avoidGlades = false)
}

enum class RouteTradeOff(val title: String, val snowboardTitle: String = title) {
    FASTEST("Fastest"),
    EASIER("Easier"),
    FEWEST_LIFTS("Fewest Lifts", snowboardTitle = "No Flats");

    fun labelFor(riderType: RiderType): String =
        if (riderType == RiderType.SNOWBOARDER) snowboardTitle else title
}

sealed interface RouteOrigin {
    data class SurfacePoint(
        val lat: Double,
        val lon: Double,
        val bearingDeg: Double? = null,
        val eleM: Double? = null,
        val isActiveDescent: Boolean = false
    ) : RouteOrigin

    data class MidLift(
        val liftEntityId: String,
        val rideEdgeId: Long? = null,
        val lat: Double? = null,
        val lon: Double? = null,
        val liftEntityIds: List<String> = emptyList()
    ) : RouteOrigin

    data class GraphNodeOrigin(val nodeId: Long) : RouteOrigin
}

sealed interface RouteDestination {
    data class SurfacePoint(
        val lat: Double,
        val lon: Double,
        val label: String = "Pinned Location"
    ) : RouteDestination

    data class PoiTarget(val poi: SkiPoi) : RouteDestination

    data class LogicalEntityTarget(
        val logicalEntityId: String,
        val label: String,
        val preferTop: Boolean = true
    ) : RouteDestination

    data class LiftLapTarget(
        val liftEntityId: String,
        val label: String
    ) : RouteDestination
}

enum class StepKind {
    RUN,
    BOWL,
    WALK,
    LIFT,
    ARRIVE
}

enum class SkiManeuverType {
    DEPART,
    TURN,
    FORK,
    CONTINUE,
    BOARD_LIFT,
    UNLOAD_LIFT,
    ARRIVE
}

enum class SkiManeuverModifier {
    STRAIGHT,
    SLIGHT_RIGHT,
    RIGHT,
    SHARP_RIGHT,
    U_TURN,
    SHARP_LEFT,
    LEFT,
    SLIGHT_LEFT
}

enum class BranchSide {
    LEFT,
    RIGHT,
    AHEAD
}

data class DivergingBranch(
    val name: String,
    val pisteRef: String = "",
    val difficulty: RawDifficulty,
    val isLift: Boolean,
    val side: BranchSide,
    val logicalEntityId: String = ""
)

data class SkiManeuver(
    val type: SkiManeuverType,
    val modifier: SkiManeuverModifier,
    val turnAngleDeg: Double,
    val bearingBeforeDeg: Double,
    val bearingAfterDeg: Double,
    val nextTitle: String?,
    val nextDifficulty: RawDifficulty?,
    val nextIsLift: Boolean,
    val divergingBranches: List<DivergingBranch> = emptyList(),
    val isSameRunContinuation: Boolean = false,
    val hasCompetingBranchWithin35Deg: Boolean = false
)

data class LookaheadTarget(
    val targetName: String,
    val targetDifficulty: RawDifficulty?,
    val targetIsLift: Boolean,
    val stepsAhead: Int,
    val distanceMeters: Double
)

data class SkiRouteStep(
    val stepId: String,
    val kind: StepKind,
    val logicalEntityIds: List<String>,
    val primaryEntityId: String,
    val name: String,
    val pisteRef: String,
    val difficulty: RawDifficulty,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val eleDeltaMeters: Double,
    val geometry: List<GeoPoint>,
    val annotationsPerVertex: List<String>,
    val maneuver: SkiManeuver,
    val lookahead: LookaheadTarget? = null,
    val liftWaitSeconds: Double = 0.0,
    val liftRideSeconds: Double = 0.0,
    val isSurfaceLift: Boolean = false,
    val upcomingCabinNodeIds: List<Long> = emptyList()
)

data class RouteLegRibbon(
    val logicalEntityId: String,
    val isLift: Boolean,
    val difficulty: RawDifficulty,
    val fraction: Float
)

data class SkiRoute(
    val tradeOff: RouteTradeOff,
    val destinationLabel: String,
    val steps: List<SkiRouteStep>,
    val geometry: List<GeoPoint>,
    val canonicalEntitySignature: List<String>,
    val totalDurationSeconds: Double,
    val totalDistanceMeters: Double,
    val verticalDropMeters: Double,
    val liftCount: Int,
    val maxDifficulty: DifficultyTier,
    val rawMaxDifficulty: RawDifficulty,
    val legRibbons: List<RouteLegRibbon>,
    val edgeIdsUsed: List<Long>,
    val semanticRouteSignature: List<String> = canonicalEntitySignature,
    val matchedTradeOffs: List<RouteTradeOff> = listOf(tradeOff)
)

data class RouteSearchResult(
    val routes: List<SkiRoute>,
    val failureReason: String? = null
)

sealed interface SearchDestination {
    val id: String
    val title: String
    val subtitle: String
    val lat: Double
    val lon: Double

    fun toRouteDestination(): RouteDestination

    data class Lift(
        override val id: String,
        val logicalEntityId: String,
        override val title: String,
        override val subtitle: String,
        override val lat: Double,
        override val lon: Double,
        val isSurfaceLift: Boolean,
        val baseGroundNodeId: Long
    ) : SearchDestination {
        override fun toRouteDestination(): RouteDestination =
            RouteDestination.LogicalEntityTarget(logicalEntityId, title, preferTop = false)
    }

    data class RunOrBowl(
        override val id: String,
        val logicalEntityId: String,
        override val title: String,
        override val subtitle: String,
        override val lat: Double,
        override val lon: Double,
        val difficulty: RawDifficulty,
        val pisteRef: String,
        val isBowl: Boolean,
        val lengthM: Double = 0.0
    ) : SearchDestination {
        override fun toRouteDestination(): RouteDestination =
            RouteDestination.LogicalEntityTarget(logicalEntityId, title, preferTop = true)
    }

    data class Poi(
        override val id: String,
        val poi: SkiPoi,
        override val title: String,
        override val subtitle: String,
        val capabilities: List<String> = emptyList(),
        val hostedVenueNames: List<String> = emptyList(),
        val parentPoiName: String? = null,
        val eleM: Double? = poi.eleM
    ) : SearchDestination {
        override val lat: Double get() = poi.lat
        override val lon: Double get() = poi.lon
        override fun toRouteDestination(): RouteDestination = RouteDestination.PoiTarget(poi)
    }

    data class Coordinates(
        override val id: String = "gps_coords",
        override val title: String,
        override val subtitle: String,
        override val lat: Double,
        override val lon: Double
    ) : SearchDestination {
        override fun toRouteDestination(): RouteDestination =
            RouteDestination.SurfacePoint(lat, lon, title)
    }
}
