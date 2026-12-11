package com.malamute.ski.graph

import com.malamute.ski.pack.PackManifest
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.SearchDestination
import com.malamute.ski.ui.components.formatPoiCategoryLabel
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val LODGE_BASE_REGEX = Regex("""\b(lodge|chalet|daylodge|roundhouse|rendezvous)\b""", RegexOption.IGNORE_CASE)

private val ATTACHABLE_50M_CATEGORIES = setOf(
    "toilets",
    "restaurant",
    "cafe",
    "bar",
    "information",
    "ticket",
    "rental",
    "ski_school"
)

fun canonicalPoiCategory(category: String): String = when (val cat = category.trim().lowercase()) {
    "alpine_hut", "chalet" -> "lodge"
    "fast_food", "food_court" -> "restaurant"
    "pub" -> "bar"
    "bus_stop", "bus_station" -> "shuttle"
    "mountain_rescue" -> "patrol"
    "clinic", "ambulance_station" -> "first_aid"
    "ranger_station", "info" -> "information"
    "restroom", "restrooms", "wc" -> "toilets"
    "ticket_office" -> "ticket"
    "ski_rental" -> "rental"
    else -> cat
}

private fun effectiveBaseCategory(poi: SkiPoi): String {
    val cat = canonicalPoiCategory(poi.category)
    if (cat == "lodge") return "lodge"
    if (cat in setOf("building", "station", "hotel", "restaurant", "cafe", "bar") &&
        LODGE_BASE_REGEX.containsMatchIn(poi.name)
    ) {
        return "lodge"
    }
    return cat
}

private data class LandmarkAnchor(
    val name: String,
    val lat: Double,
    val lon: Double,
    val poiId: Long,
    val isPoi: Boolean
)

class SkiGraph(
    val manifest: PackManifest,
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
    val bowls: List<BowlPolygon>,
    pois: List<SkiPoi>,
    val hasPrecomputedPoiConsolidation: Boolean = false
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

    val pois: List<SkiPoi>
    val poisById: Map<Long, SkiPoi>
    val childPoisByParentId: Map<Long, List<SkiPoi>>
    private val landmarkAnchors: List<LandmarkAnchor>
    private val precomputedNearestLandmarkByPoiId: Map<Long, String>

    val outgoingEdgeIndices: Array<IntArray>
    val incomingEdgeIndices: Array<IntArray>
    val edgesByLogicalEntityId: Map<String, IntArray>
    val bowlsByLogicalEntityId: Map<String, BowlPolygon>
    val surfaceEdgeIndices: IntArray
    val liftRideEdgeIndices: IntArray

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
        val liftRideList = ArrayList<Int>(edges.size / 10 + 8)
        var observedMaxSpeed = 12.0

        for (ei in edges.indices) {
            val e = edges[ei]
            if (e.fromIndex in 0 until nodes.size) outCounts[e.fromIndex]++
            if (e.toIndex in 0 until nodes.size) inCounts[e.toIndex]++
            logicalBuckets.getOrPut(e.logicalEntityId) { ArrayList() }.add(ei)

            if (e.edgeKind.isSurface && !e.isPoiWalk) {
                surfaceList.add(ei)
            }
            if (e.edgeKind == EdgeKind.LIFT_RIDE) {
                liftRideList.add(ei)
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
        liftRideEdgeIndices = liftRideList.toIntArray()
        maxEdgeSpeedMps = max(12.0, observedMaxSpeed * 1.005)

        this.pois = consolidatePoisIfNeeded(pois)
        this.poisById = this.pois.associateBy { it.poiId }
        this.childPoisByParentId = this.pois
            .filter { it.parentPoiId != null }
            .groupBy { it.parentPoiId!! }

        val anchors = ArrayList<LandmarkAnchor>()
        for (other in this.pois) {
            if (!other.isNamed) continue
            if (other.poiTier !in 1..2 && canonicalPoiCategory(other.category) != "lodge") continue
            val norm = other.name.trim().lowercase()
            if (norm in GENERIC_POI_NAMES) continue
            anchors += LandmarkAnchor(
                name = other.name.trim(),
                lat = other.lat,
                lon = other.lon,
                poiId = other.poiId,
                isPoi = true
            )
        }
        val seenLiftPoints = HashSet<String>()
        for (e in edges) {
            if (!isNamedLift(e.logicalEntityId, e.edgeKind, e.name)) continue
            val liftName = e.name.trim()
            val endpoints = listOfNotNull(e.coords.firstOrNull(), e.coords.lastOrNull())
            for (pt in endpoints) {
                val key = "$liftName:${pt.lat}:${pt.lon}"
                if (seenLiftPoints.add(key)) {
                    anchors += LandmarkAnchor(
                        name = liftName,
                        lat = pt.lat,
                        lon = pt.lon,
                        poiId = -1L,
                        isPoi = false
                    )
                }
            }
        }
        this.landmarkAnchors = anchors
        val precomputedMap = HashMap<Long, String>()
        for (p in this.pois) {
            if (!p.isNamed && p.parentPoiId == null) {
                computeNearestLandmark(p.lat, p.lon, excludePoiId = p.poiId, maxMeters = 250.0)?.let {
                    precomputedMap[p.poiId] = it
                }
            }
        }
        this.precomputedNearestLandmarkByPoiId = precomputedMap

        val (catalog, base) = buildSearchCatalog()
        searchableDestinations = catalog
        baseDestination = base

        val (relief, bearing) = computeBaseDownOrientation()
        hasVerticalRelief = relief
        baseDownBearingDeg = bearing
    }

    private fun poiElevationMeters(poi: SkiPoi): Double =
        poi.eleM ?: nodeById(poi.anchorNodeId)?.eleM ?: 0.0

    private fun consolidatePoisIfNeeded(rawPois: List<SkiPoi>): List<SkiPoi> {
        if (rawPois.isEmpty()) return emptyList()
        val withEle = rawPois.map { p ->
            if (p.eleM != null) {
                p
            } else {
                val anchor = nodeById(p.anchorNodeId)
                if (anchor != null && anchor.kind == NodeKind.POI) p.copy(eleM = anchor.eleM) else p
            }
        }
        if (hasPrecomputedPoiConsolidation || withEle.any { it.parentPoiId != null || it.serviceFlags != 0 }) {
            return withEle
        }

        // Legacy .skipack / in-memory fallback: mirror compiler colocation onto qualifying named lodges & dining/shelters
        val mutable = withEle.toMutableList()
        val lodgeIndices = mutable.indices.filter { idx ->
            val p = mutable[idx]
            effectiveBaseCategory(p) == "lodge" && p.isNamed
        }

        val serviceFlagsByIdx = IntArray(mutable.size) { mutable[it].serviceFlags }
        val hasToiletsByIdx = BooleanArray(mutable.size) { mutable[it].hasToilets }
        val parentIdByIdx = arrayOfNulls<Long>(mutable.size)

        if (lodgeIndices.isNotEmpty()) {
            for (i in mutable.indices) {
                val p = mutable[i]
                val cat = canonicalPoiCategory(p.category)
                if (effectiveBaseCategory(p) == "lodge") continue
                val flag = PoiServiceFlags.forCategory(cat)
                if (flag == 0) continue

                val maxRadiusM = when {
                    cat in ATTACHABLE_50M_CATEGORIES -> 50.0
                    cat in setOf("patrol", "first_aid") && !p.isNamed -> 50.0
                    cat == "shelter" && !p.isNamed -> 35.0
                    cat in setOf("parking", "shuttle") && !p.isNamed -> 65.0
                    else -> continue
                }

                val pEle = poiElevationMeters(p)
                var bestLodgeIdx = -1
                var bestDist = Double.POSITIVE_INFINITY
                var bestId = Long.MAX_VALUE
                for (li in lodgeIndices) {
                    val lodge = mutable[li]
                    if (abs(pEle - poiElevationMeters(lodge)) > 12.0) continue
                    val d = GeoMath.haversineMeters(p.lat, p.lon, lodge.lat, lodge.lon)
                    if (d <= maxRadiusM && (d < bestDist || (d == bestDist && lodge.poiId < bestId))) {
                        bestDist = d
                        bestLodgeIdx = li
                        bestId = lodge.poiId
                    }
                }
                if (bestLodgeIdx >= 0) {
                    val parent = mutable[bestLodgeIdx]
                    parentIdByIdx[i] = parent.poiId
                    serviceFlagsByIdx[bestLodgeIdx] = serviceFlagsByIdx[bestLodgeIdx] or flag
                    if (cat == "toilets" && !p.isNamed) {
                        hasToiletsByIdx[bestLodgeIdx] = true
                    }
                }
            }
        }

        // Consolidate remaining unnamed toilets (<=25m, |dEle|<=12m) onto standalone named dining/shelter POIs
        val diningShelterIndices = mutable.indices.filter { idx ->
            val p = mutable[idx]
            parentIdByIdx[idx] == null &&
                p.isNamed &&
                effectiveBaseCategory(p) != "lodge" &&
                canonicalPoiCategory(p.category) in setOf("restaurant", "cafe", "bar", "shelter")
        }
        for (i in mutable.indices) {
            val p = mutable[i]
            if (canonicalPoiCategory(p.category) != "toilets" || p.isNamed || parentIdByIdx[i] != null) continue
            val tEle = poiElevationMeters(p)
            var bestDiningIdx = -1
            var bestDist = Double.POSITIVE_INFINITY
            var bestId = Long.MAX_VALUE
            for (di in diningShelterIndices) {
                val dining = mutable[di]
                if (abs(tEle - poiElevationMeters(dining)) > 12.0) continue
                val d = GeoMath.haversineMeters(p.lat, p.lon, dining.lat, dining.lon)
                if (d <= 25.0 && (d < bestDist || (d == bestDist && dining.poiId < bestId))) {
                    bestDist = d
                    bestDiningIdx = di
                    bestId = dining.poiId
                }
            }
            if (bestDiningIdx >= 0) {
                parentIdByIdx[i] = mutable[bestDiningIdx].poiId
                hasToiletsByIdx[bestDiningIdx] = true
                serviceFlagsByIdx[bestDiningIdx] = serviceFlagsByIdx[bestDiningIdx] or PoiServiceFlags.TOILETS
            }
        }

        // Propagate unnamed toilets within <=50m to lodges & <=25m to standalone dining/shelters
        for (i in mutable.indices) {
            val p = mutable[i]
            if (canonicalPoiCategory(p.category) != "toilets" || p.isNamed) continue
            val tEle = poiElevationMeters(p)
            for (li in lodgeIndices) {
                val lodge = mutable[li]
                if (abs(tEle - poiElevationMeters(lodge)) <= 12.0 &&
                    GeoMath.haversineMeters(p.lat, p.lon, lodge.lat, lodge.lon) <= 50.0
                ) {
                    hasToiletsByIdx[li] = true
                    serviceFlagsByIdx[li] = serviceFlagsByIdx[li] or PoiServiceFlags.TOILETS
                }
            }
            for (di in diningShelterIndices) {
                val dining = mutable[di]
                if (abs(tEle - poiElevationMeters(dining)) <= 12.0 &&
                    GeoMath.haversineMeters(p.lat, p.lon, dining.lat, dining.lon) <= 25.0
                ) {
                    hasToiletsByIdx[di] = true
                    serviceFlagsByIdx[di] = serviceFlagsByIdx[di] or PoiServiceFlags.TOILETS
                }
            }
        }

        for (i in mutable.indices) {
            val orig = mutable[i]
            val finalFlags = if (hasToiletsByIdx[i] && canonicalPoiCategory(orig.category) != "toilets") {
                serviceFlagsByIdx[i] or PoiServiceFlags.TOILETS
            } else {
                serviceFlagsByIdx[i]
            }
            mutable[i] = orig.copy(
                hasToilets = hasToiletsByIdx[i],
                parentPoiId = parentIdByIdx[i],
                serviceFlags = finalFlags
            )
        }
        return mutable
    }

    fun childPoisFor(parentPoiId: Long): List<SkiPoi> =
        childPoisByParentId[parentPoiId].orEmpty()

    fun poiCapabilities(poi: SkiPoi): List<String> =
        poi.capabilityLabels(childPoisFor(poi.poiId))

    private fun computeNearestLandmark(
        lat: Double,
        lon: Double,
        excludePoiId: Long = -1L,
        maxMeters: Double = 250.0
    ): String? {
        var bestName: String? = null
        var bestDist = maxMeters
        for (anchor in landmarkAnchors) {
            if (anchor.isPoi && anchor.poiId == excludePoiId) continue
            val d = GeoMath.haversineMeters(lat, lon, anchor.lat, anchor.lon)
            if (anchor.isPoi) {
                if (d <= bestDist) {
                    bestDist = d
                    bestName = anchor.name
                }
            } else {
                if (d < bestDist) {
                    bestDist = d
                    bestName = anchor.name
                }
            }
        }
        return bestName
    }

    fun nearestLandmarkName(
        lat: Double,
        lon: Double,
        excludePoiId: Long = -1L,
        maxMeters: Double = 250.0
    ): String? {
        if (maxMeters == 250.0 && excludePoiId > 0L) {
            val poi = poisById[excludePoiId]
            if (poi != null && poi.lat == lat && poi.lon == lon && !poi.isNamed && poi.parentPoiId == null) {
                return precomputedNearestLandmarkByPoiId[excludePoiId]
            }
        }
        return computeNearestLandmark(lat, lon, excludePoiId = excludePoiId, maxMeters = maxMeters)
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

        val hint = manifest.viewport_hint?.takeIf { it.isValid }
        if (hint != null && verticalSpanM >= 20.0) {
            val normalized = ((hint.bearing_deg % 360.0) + 360.0) % 360.0
            return true to normalized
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
            when {
                isNamedLift(e.logicalEntityId, e.edgeKind, e.name) -> {
                    liftEdgesByEntity.getOrPut(e.logicalEntityId) { ArrayList() }.add(e)
                }
                isNamedSkierRun(e.logicalEntityId, e.edgeKind, e.name) -> {
                    runEdgesByEntity.getOrPut(e.logicalEntityId) { ArrayList() }.add(e)
                }
            }
        }

        for ((lid, list) in liftEdgesByEntity) {
            val ride = list.firstOrNull { it.edgeKind == EdgeKind.LIFT_RIDE } ?: list.first()
            if (isUnnamedSkiEntity(ride.name)) continue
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
                isBowl = false,
                lengthM = totalLenM
            )
        }

        for (bowl in bowls) {
            if (isSyntheticEntityId(bowl.logicalEntityId) || isUnnamedSkiEntity(bowl.name)) continue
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
            val catLabel = formatPoiCategoryLabel(poi.category)
            val parentName = poi.parentPoiId?.let { pid -> poisById[pid]?.name?.takeIf { it.isNotBlank() } }
            val children = childPoisFor(poi.poiId)
            val capabilities = poi.capabilityLabels(children)
            val hostedNames = children.filter { it.isNamed }.map { it.name }.distinct()
            val ele = poi.eleM ?: nodeById(poi.anchorNodeId)?.eleM
            val isStandaloneUnnamed = !poi.isNamed && poi.parentPoiId == null
            val displayTitle = if (isStandaloneUnnamed) {
                val near = nearestLandmarkName(poi.lat, poi.lon, excludePoiId = poi.poiId, maxMeters = 250.0)
                if (near != null) "$catLabel · near $near" else catLabel
            } else {
                poi.name.ifBlank { catLabel }
            }
            val subtitle = when {
                parentName != null -> "$catLabel · inside $parentName"
                isStandaloneUnnamed -> "Standalone"
                else -> catLabel
            }
            items += SearchDestination.Poi(
                id = "poi:${poi.poiId}",
                poi = poi,
                title = displayTitle,
                subtitle = subtitle,
                capabilities = capabilities,
                hostedVenueNames = hostedNames,
                parentPoiName = parentName,
                eleM = ele
            )
        }

        val sorted = items.sortedWith(
            compareBy<SearchDestination> {
                when (it) {
                    is SearchDestination.Lift -> 0
                    is SearchDestination.Poi -> 1
                    is SearchDestination.RunOrBowl -> 2
                    is SearchDestination.Coordinates -> 3
                }
            }.thenBy {
                if (it is SearchDestination.Poi) it.poi.poiTier else 0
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
                subtitle = formatPoiCategoryLabel(effectiveBaseCategory(basePoi)),
                capabilities = poiCapabilities(basePoi),
                hostedVenueNames = childPoisFor(basePoi.poiId).filter { it.isNamed }.map { it.name }.distinct(),
                eleM = basePoi.eleM ?: nodeById(basePoi.anchorNodeId)?.eleM
            )
        } else {
            items.filterIsInstance<SearchDestination.Lift>().minByOrNull {
                nodeById(it.baseGroundNodeId)?.eleM ?: Double.MAX_VALUE
            }
        }

        return sorted to baseDest
    }

    private fun formatMetersShort(m: Double): String =
        if (m >= 1000.0) String.format(java.util.Locale.US, "%.1f km", m / 1000.0) else "${m.toInt()} m"
}
