package com.malamute.ski.graph

import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.GeoMath

enum class NodeKind {
    PISTE,
    GROUND_STATION,
    CABIN_STATION,
    BOWL_PORTAL,
    BOWL_INTERIOR,
    POI,
    HUB_PLAZA;

    companion object {
        fun parse(raw: String): NodeKind = entries.firstOrNull { it.name == raw } ?: PISTE
    }
}

enum class EdgeKind {
    RUN,
    LIFT_BOARD,
    LIFT_RIDE,
    LIFT_ALIGHT,
    LIFT_STAY_ON,
    WALK_CONNECTOR,
    BOWL_EDGE;

    val isSurface: Boolean
        get() = this == RUN || this == WALK_CONNECTOR || this == BOWL_EDGE

    val isLiftFamily: Boolean
        get() = this == LIFT_BOARD || this == LIFT_RIDE || this == LIFT_ALIGHT || this == LIFT_STAY_ON

    companion object {
        fun parse(raw: String): EdgeKind = entries.firstOrNull { it.name == raw } ?: RUN
    }
}

enum class DifficultyTier(val rank: Int, val displayLabel: String) {
    GREEN(1, "Green"),
    BLUE(2, "Blue"),
    RED(3, "Red"),
    BLACK(4, "Black"),
    DOUBLE_BLACK(5, "2x Black"),
    SNOW_PARK(2, "Park");

    companion object {
        fun selectableFor(gradingSystem: GradingSystem): List<DifficultyTier> =
            when (gradingSystem) {
                GradingSystem.NA -> listOf(GREEN, BLUE, BLACK, DOUBLE_BLACK)
                GradingSystem.EU -> listOf(GREEN, BLUE, RED, BLACK, DOUBLE_BLACK)
            }
    }
}

enum class RawDifficulty(val wireName: String, val severityRank: Int) {
    GREEN("green", 1),
    BLUE("blue", 2),
    RED("red", 3),
    BLACK("black", 4),
    DOUBLE_BLACK("double_black", 5),
    SNOW_PARK("snow_park", 2),
    WALK("walk", 0),
    LIFT("lift", 0);

    /**
     * Maps OSM/SQLite difficulty to regional signage tier.
     * OSM `piste:difficulty=intermediate` is stored as `"red"` in `graph.sqlite`;
     * in North America (`GradingSystem.NA`) that corresponds to Blue Square, whereas in
     * Europe (`GradingSystem.EU`) it corresponds to EU Red Piste.
     */
    fun toRiderTier(gradingSystem: GradingSystem): DifficultyTier = when (this) {
        GREEN -> DifficultyTier.GREEN
        BLUE -> DifficultyTier.BLUE
        RED -> if (gradingSystem == GradingSystem.NA) DifficultyTier.BLUE else DifficultyTier.RED
        BLACK -> DifficultyTier.BLACK
        DOUBLE_BLACK -> DifficultyTier.DOUBLE_BLACK
        SNOW_PARK -> DifficultyTier.SNOW_PARK
        WALK, LIFT -> DifficultyTier.GREEN
    }

    companion object {
        fun parse(raw: String?): RawDifficulty =
            entries.firstOrNull { it.wireName.equals(raw, ignoreCase = true) } ?: BLUE
    }
}

data class GeoPoint(
    val lat: Double,
    val lon: Double
)

data class GraphNode(
    val nodeId: Long,
    val lat: Double,
    val lon: Double,
    val eleM: Double,
    val kind: NodeKind
)

val SYNTHETIC_ENTITY_PREFIXES: List<String> = listOf(
    "snap:",
    "walk:",
    "footway:",
    "plaza:",
    "poi_walk:"
)

val GENERIC_CONNECTOR_NAMES: Set<String> = setOf(
    "Connector",
    "Lift Plaza",
    "Plaza",
    "Footway",
    "Mid-Station"
)

private val UNNAMED_RUN_ENTITY_REGEX = Regex("""^Run \d+$""")
private val UNNAMED_LIFT_ENTITY_REGEX = Regex("""^Lift \d+$""")

fun isSyntheticEntityId(logicalEntityId: String?): Boolean {
    val lid = logicalEntityId?.trim() ?: return false
    return SYNTHETIC_ENTITY_PREFIXES.any { lid.startsWith(it) }
}

fun isUnnamedSkiEntity(name: String?): Boolean {
    val trimmed = name?.trim() ?: return true
    if (trimmed.isEmpty()) return true
    if (UNNAMED_RUN_ENTITY_REGEX.matches(trimmed)) return true
    if (UNNAMED_LIFT_ENTITY_REGEX.matches(trimmed)) return true
    return trimmed in GENERIC_CONNECTOR_NAMES
}

fun isNamedSkierRun(logicalEntityId: String?, edgeKind: EdgeKind, name: String?): Boolean =
    edgeKind == EdgeKind.RUN &&
        !isSyntheticEntityId(logicalEntityId) &&
        !isUnnamedSkiEntity(name)

fun isNamedLift(logicalEntityId: String?, edgeKind: EdgeKind, name: String?): Boolean {
    val lid = logicalEntityId?.trim() ?: return false
    return (edgeKind == EdgeKind.LIFT_RIDE || edgeKind == EdgeKind.LIFT_BOARD) &&
        lid.startsWith("lift:") &&
        !isUnnamedSkiEntity(name)
}

data class GraphEdge(
    val edgeId: Long,
    val fromNode: Long,
    val toNode: Long,
    val fromIndex: Int,
    val toIndex: Int,
    val logicalEntityId: String,
    val edgeKind: EdgeKind,
    val name: String,
    val pisteRef: String,
    val difficulty: RawDifficulty,
    val baseDurationS: Double,
    val lengthM: Double,
    val eleDeltaM: Double,
    val avgGrade: Double,
    val isCatwalk: Boolean,
    val isSurfaceLift: Boolean,
    val allowDownload: Boolean,
    val coords: List<GeoPoint>,
    val isMogul: Boolean = false,
    val isGladed: Boolean = false
) {
    val isPoiWalk: Boolean
        get() = logicalEntityId.startsWith("poi_walk:")

    val isSyntheticConnector: Boolean
        get() = edgeKind == EdgeKind.WALK_CONNECTOR || isSyntheticEntityId(logicalEntityId)

    val isFlatOrCatwalk: Boolean
        get() = isCatwalk
}

data class PolygonWithHoles(
    val exterior: List<GeoPoint>,
    val holes: List<List<GeoPoint>>
) {
    fun contains(lat: Double, lon: Double): Boolean {
        if (!GeoMath.pointInRing(lat, lon, exterior)) return false
        for (hole in holes) {
            if (GeoMath.pointInRing(lat, lon, hole)) return false
        }
        return true
    }

    fun segmentCrossesBoundaryOrHole(a: GeoPoint, b: GeoPoint): Boolean {
        if (GeoMath.segmentStrictlyCrossesRing(a, b, exterior)) return true
        for (hole in holes) {
            if (GeoMath.segmentCrossesRingInterior(a, b, hole)) return true
        }
        for (t in doubleArrayOf(0.15, 0.30, 0.50, 0.70, 0.85)) {
            val sampleLat = a.lat + t * (b.lat - a.lat)
            val sampleLon = a.lon + t * (b.lon - a.lon)
            if (!contains(sampleLat, sampleLon)) return true
        }
        return false
    }
}

data class BowlPolygon(
    val bowlId: Long,
    val logicalEntityId: String,
    val name: String,
    val difficulty: RawDifficulty,
    val polygons: List<PolygonWithHoles>,
    val isMogul: Boolean = false,
    val isGladed: Boolean = false
) {
    fun contains(lat: Double, lon: Double): Boolean =
        polygons.any { it.contains(lat, lon) }

    fun canConnectDirectly(a: GeoPoint, b: GeoPoint): Boolean {
        val poly = polygons.firstOrNull { it.contains(a.lat, a.lon) && it.contains(b.lat, b.lon) }
            ?: return false
        return !poly.segmentCrossesBoundaryOrHole(a, b)
    }

    fun centroid(): GeoPoint {
        val ring = polygons.firstOrNull()?.exterior ?: return GeoPoint(0.0, 0.0)
        if (ring.isEmpty()) return GeoPoint(0.0, 0.0)
        var sumLat = 0.0
        var sumLon = 0.0
        for (pt in ring) {
            sumLat += pt.lat
            sumLon += pt.lon
        }
        return GeoPoint(sumLat / ring.size, sumLon / ring.size)
    }
}

data class SkiPoi(
    val poiId: Long,
    val name: String,
    val category: String,
    val lat: Double,
    val lon: Double,
    val anchorNodeId: Long
)
