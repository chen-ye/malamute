package com.malamute.ski.graph

import com.malamute.ski.pack.PackManifest
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.SearchDestination
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val GENERIC_POI_NAMES = setOf(
    "information",
    "info",
    "station",
    "lift station",
    "shelter",
    "parking",
    "toilets",
    "restroom",
    "restrooms",
    "restaurant",
    "cafe",
    "bar",
    "lodge",
    "tickets",
    "ticket office",
    "first aid",
    "ski school"
)

private val LODGE_BASE_REGEX = Regex("""\b(lodge|chalet|daylodge)\b""", RegexOption.IGNORE_CASE)

private fun effectiveBaseCategory(poi: SkiPoi): String {
    val cat = poi.category.trim().lowercase()
    if (cat == "lodge" || cat == "alpine_hut" || cat == "chalet") return "lodge"
    if ((cat == "building" || cat == "hotel" || cat == "restaurant" || cat == "cafe") &&
        LODGE_BASE_REGEX.containsMatchIn(poi.name)
    ) {
        return "lodge"
    }
    return cat
}

class SkiGraph(
    val manifest: PackManifest,
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
    val bowls: List<BowlPolygon>,
    val pois: List<SkiPoi>
) {
    val nodeCount: Int = nodes.size
    val edgeCount: Int = edges.size

    val nodeIndexById: HashMap<Long, Int> = HashMap<Long, Int>(nodes.size * 2).apply {
        for (i in nodes.indices) {
            put(nodes[i].nodeId, i)
        }
    }

    val edgeIndexById: HashMap<Long, Int> = HashMap<Long, Int>(edges.size * 2).apply {
        for (i in edges.indices) {
            put(edges[i].edgeId, i)
        }
    }

    val outgoingEdgeIndices: Array<IntArray>
    val incomingEdgeIndices: Array<IntArray>
    val edgesByLogicalEntityId: Map<String, IntArray>
    val bowlsByLogicalEntityId: Map<String, BowlPolygon>
    val surfaceEdgeIndices: IntArray

    // Tight bbox arrays per edge for O(1) spatial pre-rejection during snapping
    val edgeMinLat = DoubleArray(edges.size)
    val edgeMaxLat = DoubleArray(edges.size)
    val edgeMinLon = DoubleArray(edges.size)
    val edgeMaxLon = DoubleArray(edges.size)

    val maxEdgeSpeedMps: Double
    val searchableDestinations: List<SearchDestination>
    val baseDestination: SearchDestination?
    val hasVerticalRelief: Boolean
    val baseDownBearingDeg: Double

    init {
        val outCounts = IntArray(nodes.size)
        val inCounts = IntArray(nodes.size)
        val logicalBuckets = HashMap<String, MutableList<Int>>()
        val surfaceList = ArrayList<Int>(edges.size)
        var observedMaxSpeed = 12.0

        for (ei in edges.indices) {
            val e = edges[ei]
            if (e.fromIndex in 0 until nodes.size) outCounts[e.fromIndex]++
            if (e.toIndex in 0 until nodes.size) inCounts[e.toIndex]++
            logicalBuckets.getOrPut(e.logicalEntityId) { ArrayList() }.add(ei)

            if (e.edgeKind.isSurface && !e.isPoiWalk) {
                surfaceList.add(ei)
            }

            if (e.baseDurationS > 0.0 && e.lengthM > 0.0) {
                val spd = e.lengthM / e.baseDurationS
                if (spd > observedMaxSpeed) observedMaxSpeed = spd
            }

            var minLa = Double.POSITIVE_INFINITY
            var maxLa = Double.NEGATIVE_INFINITY
            var minLo = Double.POSITIVE_INFINITY
            var maxLo = Double.NEGATIVE_INFINITY
            for (pt in e.coords) {
                minLa = min(minLa, pt.lat)
                maxLa = max(maxLa, pt.lat)
                minLo = min(minLo, pt.lon)
                maxLo = max(maxLo, pt.lon)
            }
            edgeMinLat[ei] = minLa
            edgeMaxLat[ei] = maxLa
            edgeMinLon[ei] = minLo
            edgeMaxLon[ei] = maxLo
        }

        val outArrays = Array(nodes.size) { IntArray(outCounts[it]) }
        val inArrays = Array(nodes.size) { IntArray(inCounts[it]) }
        val outPos = IntArray(nodes.size)
        val inPos = IntArray(nodes.size)
        for (ei in edges.indices) {
            val e = edges[ei]
            if (e.fromIndex in 0 until nodes.size) {
                outArrays[e.fromIndex][outPos[e.fromIndex]++] = ei
            }
            if (e.toIndex in 0 until nodes.size) {
                inArrays[e.toIndex][inPos[e.toIndex]++] = ei
            }
        }
        outgoingEdgeIndices = outArrays
        incomingEdgeIndices = inArrays
        edgesByLogicalEntityId = logicalBuckets.mapValues { (_, list) -> list.toIntArray() }
        bowlsByLogicalEntityId = bowls.associateBy { it.logicalEntityId }
        surfaceEdgeIndices = surfaceList.toIntArray()
        maxEdgeSpeedMps = max(12.0, observedMaxSpeed * 1.005)

        val (catalog, base) = buildSearchCatalog()
        searchableDestinations = catalog
        baseDestination = base

        val (relief, bearing) = computeBaseDownOrientation()
        hasVerticalRelief = relief
        baseDownBearingDeg = bearing
    }

    private fun computeBaseDownOrientation(): Pair<Boolean, Double> {
        val manifestBearing = manifest.base_down_bearing_deg?.takeIf { it.isFinite() }
        val routableNodes = nodes.filter { it.kind != NodeKind.POI }.ifEmpty { nodes }
        val verticalSpanM = if (routableNodes.isEmpty()) {
            0.0
        } else {
            var minEle = Double.POSITIVE_INFINITY
            var maxEle = Double.NEGATIVE_INFINITY
            for (n in routableNodes) {
                if (n.eleM < minEle) minEle = n.eleM
                if (n.eleM > maxEle) maxEle = n.eleM
            }
            (maxEle - minEle).coerceAtLeast(0.0)
        }

        if (manifestBearing != null) {
            val normalized = ((manifestBearing % 360.0) + 360.0) % 360.0
            return (verticalSpanM >= 20.0 || normalized != 0.0) to normalized
        }

        if (verticalSpanM < 20.0) {
            return false to 0.0
        }

        var sumEast = 0.0
        var sumNorth = 0.0
        for (e in edges) {
            if (e.edgeKind != EdgeKind.LIFT_RIDE) continue
            val from = nodes.getOrNull(e.fromIndex) ?: nodeById(e.fromNode) ?: continue
            val to = nodes.getOrNull(e.toIndex) ?: nodeById(e.toNode) ?: continue
            val dEle = to.eleM - from.eleM
            if (dEle <= 15.0) continue
            if (GeoMath.haversineMeters(from.lat, from.lon, to.lat, to.lon) < 1.0) continue
            val bRad = Math.toRadians(GeoMath.bearingDegrees(from.lat, from.lon, to.lat, to.lon))
            sumEast += dEle * sin(bRad)
            sumNorth += dEle * cos(bRad)
        }

        if (hypot(sumEast, sumNorth) > 1e-6) {
            val deg = ((Math.toDegrees(atan2(sumEast, sumNorth)) % 360.0) + 360.0) % 360.0
            return true to deg
        }

        // Fallback: lowest-15% -> highest-15% node centroid uphill vector
        val sorted = routableNodes.sortedBy { it.eleM }
        val k = max(1, (sorted.size * 0.15).toInt())
        var lowLat = 0.0
        var lowLon = 0.0
        for (i in 0 until k) {
            lowLat += sorted[i].lat
            lowLon += sorted[i].lon
        }
        lowLat /= k
        lowLon /= k

        var highLat = 0.0
        var highLon = 0.0
        for (i in (sorted.size - k) until sorted.size) {
            highLat += sorted[i].lat
            highLon += sorted[i].lon
        }
        highLat /= k
        highLon /= k

        if (GeoMath.haversineMeters(lowLat, lowLon, highLat, highLon) < 1.0) {
            return true to 0.0
        }
        return true to GeoMath.bearingDegrees(lowLat, lowLon, highLat, highLon)
    }

    fun nodeById(nodeId: Long): GraphNode? =
        nodeIndexById[nodeId]?.let { nodes[it] }

    fun edgeById(edgeId: Long): GraphEdge? =
        edgeIndexById[edgeId]?.let { edges[it] }

    fun findReverseSurfaceEdge(edge: GraphEdge): GraphEdge? {
        if (!edge.edgeKind.isSurface || edge.toIndex !in outgoingEdgeIndices.indices) return null
        val out = outgoingEdgeIndices[edge.toIndex]
        for (ei in out) {
            val cand = edges[ei]
            if (cand.toIndex == edge.fromIndex &&
                cand.edgeKind == edge.edgeKind &&
                !cand.isPoiWalk
            ) {
                return cand
            }
        }
        return null
    }

    private fun buildSearchCatalog(): Pair<List<SearchDestination>, SearchDestination?> {
        val items = ArrayList<SearchDestination>()

        // Lifts (group by logical_entity_id, anchor at lowest GROUND_STATION)
        val liftEdgesByEntity = HashMap<String, MutableList<GraphEdge>>()
        val runEdgesByEntity = HashMap<String, MutableList<GraphEdge>>()
        for (e in edges) {
            when (e.edgeKind) {
                EdgeKind.LIFT_RIDE, EdgeKind.LIFT_BOARD -> {
                    if (e.logicalEntityId.startsWith("lift:")) {
                        liftEdgesByEntity.getOrPut(e.logicalEntityId) { ArrayList() }.add(e)
                    }
                }
                EdgeKind.RUN -> {
                    if (!e.name.startsWith("Run ") && e.name.isNotBlank()) {
                        runEdgesByEntity.getOrPut(e.logicalEntityId) { ArrayList() }.add(e)
                    }
                }
                else -> Unit
            }
        }

        for ((lid, list) in liftEdgesByEntity) {
            val ride = list.firstOrNull { it.edgeKind == EdgeKind.LIFT_RIDE } ?: list.first()
            if (ride.name.startsWith("Lift ") || ride.name.isBlank()) continue
            val boardGround = list
                .filter { it.edgeKind == EdgeKind.LIFT_BOARD }
                .mapNotNull { nodeById(it.fromNode) }
                .minByOrNull { it.eleM }
                ?: nodeById(ride.fromNode)
                ?: continue
            items += SearchDestination.Lift(
                id = lid,
                logicalEntityId = lid,
                title = ride.name,
                subtitle = if (ride.isSurfaceLift) "Surface Lift" else "Chairlift / Gondola",
                lat = boardGround.lat,
                lon = boardGround.lon,
                isSurfaceLift = ride.isSurfaceLift,
                baseGroundNodeId = boardGround.nodeId
            )
        }

        val bowlIds = bowls.map { it.logicalEntityId }.toSet()
        for ((lid, list) in runEdgesByEntity) {
            if (lid in bowlIds) continue
            val rep = list.maxByOrNull { nodeById(it.fromNode)?.eleM ?: 0.0 } ?: list.first()
            val topNode = nodeById(rep.fromNode) ?: continue
            val totalLenM = list.sumOf { it.lengthM }
            val tier = rep.difficulty.toRiderTier(manifest.grading_system)
            items += SearchDestination.RunOrBowl(
                id = lid,
                logicalEntityId = lid,
                title = rep.name,
                subtitle = buildString {
                    append(tier.displayLabel)
                    if (rep.pisteRef.isNotBlank()) append(" · #${rep.pisteRef}")
                    append(" · ${formatMetersShort(totalLenM)}")
                },
                lat = topNode.lat,
                lon = topNode.lon,
                difficulty = rep.difficulty,
                pisteRef = rep.pisteRef,
                isBowl = false
            )
        }

        for (bowl in bowls) {
            if (bowl.name.startsWith("Run ") || bowl.name.isBlank()) continue
            val portalAnchor = edgesByLogicalEntityId[bowl.logicalEntityId]
                ?.map { edges[it] }
                ?.mapNotNull { e -> nodeById(e.fromNode) }
                ?.maxByOrNull { it.eleM }
            val anchorPt = portalAnchor?.let { GeoPoint(it.lat, it.lon) } ?: bowl.centroid()
            val tier = bowl.difficulty.toRiderTier(manifest.grading_system)
            items += SearchDestination.RunOrBowl(
                id = bowl.logicalEntityId,
                logicalEntityId = bowl.logicalEntityId,
                title = bowl.name,
                subtitle = "${tier.displayLabel} · Bowl / Area",
                lat = anchorPt.lat,
                lon = anchorPt.lon,
                difficulty = bowl.difficulty,
                pisteRef = "",
                isBowl = true
            )
        }

        for (poi in pois) {
            val isGenericStation = poi.category == "station" &&
                (poi.name.equals("Station", ignoreCase = true) || poi.name.isBlank())
            if (isGenericStation) continue
            val catLabel = poi.category.replace('_', ' ').replaceFirstChar { it.uppercase() }
            items += SearchDestination.Poi(
                id = "poi:${poi.poiId}",
                poi = poi,
                title = poi.name,
                subtitle = catLabel
            )
        }

        val sorted = items.sortedWith(
            compareBy<SearchDestination> {
                when (it) {
                    is SearchDestination.Poi -> 0
                    is SearchDestination.Lift -> 1
                    is SearchDestination.RunOrBowl -> 2
                    is SearchDestination.Coordinates -> 3
                }
            }.thenBy { it.title.lowercase() }
        )

        // Pick best Base / Car destination: prefer primary chalets/lodges directly on ski plazas, then dining, base parking, and info
        val basePoi = pois
            .filter {
                val effCat = effectiveBaseCategory(it)
                effCat == "lodge" ||
                    effCat == "restaurant" ||
                    effCat == "cafe" ||
                    effCat == "parking" ||
                    effCat == "information"
            }
            .minByOrNull { poi ->
                val effCat = effectiveBaseCategory(poi)
                val catScore = when (effCat) {
                    "lodge" -> 0.0
                    "restaurant", "cafe" -> 300.0
                    "parking" -> 600.0
                    "information" -> 1200.0
                    else -> 5000.0
                }
                val normalizedName = poi.name.trim().lowercase()
                val genericNamePenalty = if (normalizedName.isBlank() || normalizedName in GENERIC_POI_NAMES) {
                    6000.0
                } else {
                    0.0
                }
                val edgeWalkDistM = edgesByLogicalEntityId["poi_walk:${poi.anchorNodeId}"]
                    ?.firstOrNull()
                    ?.let { edges[it].lengthM }
                val anchorNode = nodeById(poi.anchorNodeId)
                val crowDistM = if (anchorNode != null) {
                    GeoMath.haversineMeters(poi.lat, poi.lon, anchorNode.lat, anchorNode.lon)
                } else {
                    0.0
                }
                val walkDistM = edgeWalkDistM ?: crowDistM
                val offMountainPenalty = if (walkDistM > 250.0) 10_000.0 else 0.0
                val ele = anchorNode?.eleM ?: 2500.0
                offMountainPenalty + genericNamePenalty + walkDistM * 5.0 + catScore + ele
            }

        val baseDest: SearchDestination? = if (basePoi != null) {
            SearchDestination.Poi(
                id = "base_poi:${basePoi.poiId}",
                poi = basePoi,
                title = basePoi.name,
                subtitle = effectiveBaseCategory(basePoi).replace('_', ' ').replaceFirstChar { it.uppercase() }
            )
        } else {
            items.filterIsInstance<SearchDestination.Lift>().minByOrNull {
                nodeById(it.baseGroundNodeId)?.eleM ?: Double.MAX_VALUE
            }
        }

        return sorted to baseDest
    }

    private fun formatMetersShort(m: Double): String =
        if (m >= 1000.0) "${"%.1f".format(m / 1000.0)} km" else "${m.toInt()} m"
}
