package com.malamute.ski.routing

import com.malamute.ski.graph.BowlPolygon
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphNode
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.nav.RiderMotionTracker
import kotlin.math.max
import kotlin.math.min

data class SnapCandidate(
    val edge: GraphEdge,
    val fractionT: Double,
    val projectedPoint: GeoPoint,
    val projectedEleM: Double,
    val perpDistanceM: Double,
    val segmentBearingDeg: Double,
    val reversalAngleDeg: Double?,
    val reversalPenaltyM: Double,
    val uphillPenaltyM: Double,
    val scoreM: Double,
    val snapPenaltyCostS: Double
)

data class OutgoingVirtualEdge(
    val toNodeIndex: Int,
    val baseEdge: GraphEdge,
    val isBowlInteriorShortcut: Boolean,
    val tStart: Double,
    val tEnd: Double,
    val geometry: List<GeoPoint>,
    val lengthM: Double,
    val durationS: Double,
    val eleDeltaM: Double,
    val snapPenaltyCostS: Double,
    val isMidLiftRoot: Boolean = false
)

data class IncomingVirtualEdge(
    val fromNodeIndex: Int,
    val baseEdge: GraphEdge,
    val isBowlInteriorShortcut: Boolean,
    val tStart: Double,
    val tEnd: Double,
    val geometry: List<GeoPoint>,
    val lengthM: Double,
    val durationS: Double,
    val eleDeltaM: Double
)

data class DirectVirtualEdge(
    val baseEdge: GraphEdge,
    val isBowlInteriorDirect: Boolean,
    val tStart: Double,
    val tEnd: Double,
    val geometry: List<GeoPoint>,
    val lengthM: Double,
    val durationS: Double,
    val eleDeltaM: Double,
    val snapPenaltyCostS: Double
)

data class SplitGraphQuery(
    val originPoint: GeoPoint,
    val destPoint: GeoPoint,
    val originLabel: String,
    val destLabel: String,
    val originNodeIndexExact: Int? = null,
    val destNodeIndexExact: Int? = null,
    val destNodeIndicesExact: Set<Int> = emptySet(),
    val destGoalRadiusM: Double = 0.0,
    val outgoingFromOrigin: List<OutgoingVirtualEdge> = emptyList(),
    val incomingToDest: List<IncomingVirtualEdge> = emptyList(),
    val directEdges: List<DirectVirtualEdge> = emptyList(),
    val originSnaps: List<SnapCandidate> = emptyList(),
    val destSnaps: List<SnapCandidate> = emptyList(),
    val forcedMidLiftCabinNodeIdx: Int? = null,
    val forcedMidLiftEntityIds: Set<String> = emptySet(),
    val failureReason: String? = null
) {
    fun isExactDestNode(nodeIdx: Int): Boolean =
        destNodeIndexExact == nodeIdx || nodeIdx in destNodeIndicesExact
}

object VirtualEdgeSplitter {
    const val PISTE_MAX_SNAP_M = 50.0
    const val WALK_MAX_SNAP_M = 200.0
    private const val BOWL_UPHILL_MAX_M = 2.0
    private const val BOWL_UPHILL_PENALTY = 8.0
    private const val REVERSAL_ANGLE_THRESHOLD_DEG = 100.0
    private const val REVERSAL_PENALTY_M = 150.0
    private const val UPHILL_ELE_TOLERANCE_M = 1.5
    private const val UPHILL_BASE_PENALTY_M = 120.0
    private const val MAX_BOWL_CONNECTIONS = 12
    private const val MAX_SURFACE_SNAPS = 12

    fun snapSurfaceCandidates(
        graph: SkiGraph,
        lat: Double,
        lon: Double,
        overlay: GraphOverlay,
        bearingDeg: Double? = null,
        eleM: Double? = null,
        isActiveDescent: Boolean = false
    ): List<SnapCandidate> {
        val degLatPad = 0.0023 // ~255 m
        val degLonPad = 0.0040 // ~255 m even at 55 deg latitude
        val rawCandidates = ArrayList<SnapCandidate>()

        for (ei in graph.surfaceEdgeIndices) {
            if (lat < graph.edgeMinLat[ei] - degLatPad ||
                lat > graph.edgeMaxLat[ei] + degLatPad ||
                lon < graph.edgeMinLon[ei] - degLonPad ||
                lon > graph.edgeMaxLon[ei] + degLonPad
            ) {
                continue
            }
            val e = graph.edges[ei]
            // Hard invariant: surface edges ONLY, never lift gadget edges, never poi_walk:
            if (!e.edgeKind.isSurface || e.isPoiWalk) continue
            if (overlay.isBlocked(e.logicalEntityId)) continue

            val proj = GeoMath.projectPointOntoPolyline(lat, lon, e.coords)
            val maxDist = if (
                e.edgeKind == EdgeKind.WALK_CONNECTOR &&
                (e.logicalEntityId.startsWith("footway:") || e.logicalEntityId.startsWith("plaza:"))
            ) {
                WALK_MAX_SNAP_M
            } else {
                PISTE_MAX_SNAP_M
            }
            if (proj.distanceM > maxDist) continue

            val fromEle = graph.nodes.getOrNull(e.fromIndex)?.eleM ?: 0.0
            val toEle = graph.nodes.getOrNull(e.toIndex)?.eleM ?: 0.0
            val projEle = fromEle + proj.fractionT * (toEle - fromEle)

            var reversalAngle: Double? = null
            var reversalPenaltyM = 0.0
            var uphillPenaltyM = 0.0
            if (isActiveDescent) {
                if (bearingDeg != null) {
                    val diff = GeoMath.absAngleDiffDegrees(bearingDeg, proj.segmentBearingDeg)
                    reversalAngle = diff
                    if (diff > REVERSAL_ANGLE_THRESHOLD_DEG) {
                        reversalPenaltyM = REVERSAL_PENALTY_M
                    }
                }
                if (eleM != null && projEle > eleM + UPHILL_ELE_TOLERANCE_M) {
                    uphillPenaltyM = UPHILL_BASE_PENALTY_M + (projEle - eleM) * 30.0
                } else if (e.eleDeltaM > UPHILL_ELE_TOLERANCE_M) {
                    uphillPenaltyM = UPHILL_BASE_PENALTY_M
                }
            }

            val walkFallbackPenalty = if (e.edgeKind == EdgeKind.WALK_CONNECTOR && proj.distanceM > PISTE_MAX_SNAP_M) {
                55.0
            } else {
                0.0
            }

            val scoreM = proj.distanceM + reversalPenaltyM + uphillPenaltyM + walkFallbackPenalty
            val penaltyCostS = (reversalPenaltyM + uphillPenaltyM) / 5.0

            rawCandidates.add(
                SnapCandidate(
                    edge = e,
                    fractionT = proj.fractionT,
                    projectedPoint = proj.projectedPoint,
                    projectedEleM = projEle,
                    perpDistanceM = proj.distanceM,
                    segmentBearingDeg = proj.segmentBearingDeg,
                    reversalAngleDeg = reversalAngle,
                    reversalPenaltyM = reversalPenaltyM,
                    uphillPenaltyM = uphillPenaltyM,
                    scoreM = scoreM,
                    snapPenaltyCostS = penaltyCostS
                )
            )
        }

        if (rawCandidates.isEmpty()) return emptyList()
        rawCandidates.sortBy { it.scoreM }
        val minScore = rawCandidates.first().scoreM
        val threshold = minScore + 25.0

        val selected = ArrayList<SnapCandidate>()
        val seenEdgeIds = HashSet<Long>()
        val bucketCounts = HashMap<Int, Int>()

        // Pass 1: Keep top candidates within minScore + 25m
        for (cand in rawCandidates) {
            if (cand.scoreM <= threshold && selected.size < MAX_SURFACE_SNAPS) {
                if (seenEdgeIds.add(cand.edge.edgeId)) {
                    selected.add(cand)
                    val rank = cand.edge.difficulty.severityRank
                    bucketCounts[rank] = (bucketCounts[rank] ?: 0) + 1
                }
            }
        }

        // Pass 2: Also retain the best candidate(s) per difficulty severity bucket within snap limits
        // so an adjacent Black edge never prunes an easier Green/Blue/Walk edge 26-50m away.
        for (cand in rawCandidates) {
            val rank = cand.edge.difficulty.severityRank
            val countInBucket = bucketCounts[rank] ?: 0
            if (countInBucket < 2 && seenEdgeIds.add(cand.edge.edgeId)) {
                selected.add(cand)
                bucketCounts[rank] = countInBucket + 1
            }
        }

        // Ensure bidirectional walk/bowl twins are included when not active-descent penalized
        if (!isActiveDescent) {
            val twins = ArrayList<SnapCandidate>()
            for (cand in selected) {
                val rev = graph.findReverseSurfaceEdge(cand.edge) ?: continue
                if (!overlay.isBlocked(rev.logicalEntityId) && seenEdgeIds.add(rev.edgeId)) {
                    val revProj = GeoMath.projectPointOntoPolyline(lat, lon, rev.coords)
                    val fromEle = graph.nodes.getOrNull(rev.fromIndex)?.eleM ?: 0.0
                    val toEle = graph.nodes.getOrNull(rev.toIndex)?.eleM ?: 0.0
                    twins.add(
                        SnapCandidate(
                            edge = rev,
                            fractionT = revProj.fractionT,
                            projectedPoint = revProj.projectedPoint,
                            projectedEleM = fromEle + revProj.fractionT * (toEle - fromEle),
                            perpDistanceM = revProj.distanceM,
                            segmentBearingDeg = revProj.segmentBearingDeg,
                            reversalAngleDeg = null,
                            reversalPenaltyM = 0.0,
                            uphillPenaltyM = 0.0,
                            scoreM = cand.scoreM,
                            snapPenaltyCostS = cand.snapPenaltyCostS
                        )
                    )
                }
            }
            selected.addAll(twins)
        }

        return selected
    }

    fun prepareSplitQuery(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination,
        overlay: GraphOverlay
    ): SplitGraphQuery = prepareSplitQueryInternal(
        graph = graph,
        origin = origin,
        destination = destination,
        explicitDestNodeIndex = null,
        explicitDestLabel = null,
        overlay = overlay
    )

    internal fun prepareSplitQueryToNodeIndex(
        graph: SkiGraph,
        origin: RouteOrigin,
        destNodeIndex: Int,
        destLabel: String,
        overlay: GraphOverlay
    ): SplitGraphQuery = prepareSplitQueryInternal(
        graph = graph,
        origin = origin,
        destination = RouteDestination.SurfacePoint(0.0, 0.0, destLabel),
        explicitDestNodeIndex = destNodeIndex,
        explicitDestLabel = destLabel,
        overlay = overlay
    )

    private fun prepareSplitQueryInternal(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination,
        explicitDestNodeIndex: Int?,
        explicitDestLabel: String?,
        overlay: GraphOverlay
    ): SplitGraphQuery {
        // 1. Resolve Origin
        var originPt = GeoPoint(graph.manifest.centerLat, graph.manifest.centerLon)
        var originLabel = "Origin"
        var originNodeExact: Int? = null
        var originSnaps: List<SnapCandidate> = emptyList()
        val outgoingFromOrigin = ArrayList<OutgoingVirtualEdge>()
        var forcedMidLiftCabinIdx: Int? = null
        var forcedMidLiftEntityIds: Set<String> = emptySet()
        var originBowlMatches: List<Pair<BowlPolygon, Double>> = emptyList()

        when (origin) {
            is RouteOrigin.GraphNodeOrigin -> {
                val idx = graph.nodeIndexById[origin.nodeId]
                    ?: return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = "",
                        failureReason = "Origin node ${origin.nodeId} not found in graph"
                    )
                val node = graph.nodes[idx]
                originPt = GeoPoint(node.lat, node.lon)
                originNodeExact = idx
            }

            is RouteOrigin.MidLift -> {
                val rideEdge = resolveMidLiftEdge(graph, origin)
                    ?: return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = "",
                        failureReason = "Active lift ${origin.liftEntityId} not found in graph"
                    )
                val t0 = if (origin.lat != null && origin.lon != null) {
                    GeoMath.projectPointOntoPolyline(origin.lat, origin.lon, rideEdge.coords).fractionT
                } else {
                    0.2
                }
                val rem = (1.0 - t0).coerceIn(0.02, 1.0)
                val sliced = GeoMath.slicePolyline(rideEdge.coords, t0, 1.0)
                originPt = sliced.firstOrNull() ?: GeoPoint(
                    graph.nodes[rideEdge.fromIndex].lat,
                    graph.nodes[rideEdge.fromIndex].lon
                )
                originLabel = rideEdge.name
                forcedMidLiftCabinIdx = rideEdge.toIndex
                forcedMidLiftEntityIds = (listOf(origin.liftEntityId, rideEdge.logicalEntityId) + origin.liftEntityIds).toSet()
                outgoingFromOrigin.add(
                    OutgoingVirtualEdge(
                        toNodeIndex = rideEdge.toIndex,
                        baseEdge = rideEdge,
                        isBowlInteriorShortcut = false,
                        tStart = t0,
                        tEnd = 1.0,
                        geometry = sliced,
                        lengthM = rem * rideEdge.lengthM,
                        durationS = max(1.0, rem * rideEdge.baseDurationS),
                        eleDeltaM = rem * rideEdge.eleDeltaM,
                        snapPenaltyCostS = 0.0,
                        isMidLiftRoot = true
                    )
                )
            }

            is RouteOrigin.SurfacePoint -> {
                originPt = GeoPoint(origin.lat, origin.lon)
                originSnaps = snapSurfaceCandidates(
                    graph = graph,
                    lat = origin.lat,
                    lon = origin.lon,
                    overlay = overlay,
                    bearingDeg = origin.bearingDeg,
                    eleM = origin.eleM,
                    isActiveDescent = origin.isActiveDescent
                )
                for (snap in originSnaps) {
                    val e = snap.edge
                    if (e.toIndex < 0) continue
                    val rem = (1.0 - snap.fractionT).coerceIn(0.0, 1.0)
                    val geom = GeoMath.slicePolyline(e.coords, snap.fractionT, 1.0)
                    outgoingFromOrigin.add(
                        OutgoingVirtualEdge(
                            toNodeIndex = e.toIndex,
                            baseEdge = e,
                            isBowlInteriorShortcut = false,
                            tStart = snap.fractionT,
                            tEnd = 1.0,
                            geometry = geom,
                            lengthM = rem * e.lengthM,
                            durationS = max(0.5, rem * e.baseDurationS),
                            eleDeltaM = rem * e.eleDeltaM,
                            snapPenaltyCostS = snap.snapPenaltyCostS
                        )
                    )
                }

                // Bowl interior containment check (holes strictly excluded)
                val (bowlEdges, bowlMatches) = buildBowlVirtualConnectionsForOrigin(graph, originPt, overlay)
                outgoingFromOrigin.addAll(bowlEdges)
                originBowlMatches = bowlMatches

                if (outgoingFromOrigin.isEmpty()) {
                    return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = "",
                        failureReason = "Origin is outside open runs, bowls, or resort walk connectors"
                    )
                }
            }
        }

        // 2. Resolve Destination
        var destPt = originPt
        var destLabel = "Destination"
        var destNodeExact: Int? = null
        var destNodeIndicesExact: Set<Int> = emptySet()
        var destGoalRadiusM = 0.0
        var destSnaps: List<SnapCandidate> = emptyList()
        val incomingToDest = ArrayList<IncomingVirtualEdge>()
        var destBowlMatches: List<Pair<BowlPolygon, Double>> = emptyList()

        val effectiveDestination = if (
            destination is RouteDestination.PoiTarget &&
            destination.poi.anchorNodeId < 0L
        ) {
            RouteDestination.SurfacePoint(
                lat = destination.poi.lat,
                lon = destination.poi.lon,
                label = destination.poi.name.ifBlank { "Destination" }
            )
        } else {
            destination
        }

        if (explicitDestNodeIndex != null) {
            val targetNode = graph.nodes.getOrNull(explicitDestNodeIndex)
                ?: return SplitGraphQuery(
                    originPoint = originPt,
                    destPoint = originPt,
                    originLabel = originLabel,
                    destLabel = explicitDestLabel ?: destLabel,
                    failureReason = "Destination node index $explicitDestNodeIndex not found"
                )
            destPt = GeoPoint(targetNode.lat, targetNode.lon)
            destLabel = explicitDestLabel ?: destLabel
            destNodeExact = explicitDestNodeIndex
            destNodeIndicesExact = setOf(explicitDestNodeIndex)
            destGoalRadiusM = 0.0
        } else when (effectiveDestination) {
            is RouteDestination.PoiTarget -> {
                val poi = effectiveDestination.poi
                destLabel = poi.name
                val anchorIdx = graph.nodeIndexById[poi.anchorNodeId]
                    ?: return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = GeoPoint(poi.lat, poi.lon),
                        originLabel = originLabel,
                        destLabel = destLabel,
                        failureReason = "POI anchor node ${poi.anchorNodeId} not found"
                    )
                val anchorNode = graph.nodes[anchorIdx]
                destPt = GeoPoint(anchorNode.lat, anchorNode.lon)
                destNodeExact = anchorIdx
            }

            is RouteDestination.LogicalEntityTarget -> {
                destLabel = effectiveDestination.label
                if (overlay.isBlocked(effectiveDestination.logicalEntityId)) {
                    val reason = if (overlay.isLiveClosed(effectiveDestination.logicalEntityId)) {
                        "${effectiveDestination.label} is closed by resort"
                    } else {
                        "${effectiveDestination.label} is currently avoided"
                    }
                    return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = destLabel,
                        failureReason = reason
                    )
                }
                val resolvedTarget = resolveEntityTargetNodes(graph, effectiveDestination)
                    ?: return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = destLabel,
                        failureReason = "Destination ${effectiveDestination.label} has no routable graph node"
                    )
                val targetNode = graph.nodes[resolvedTarget.primaryNodeIndex]
                destPt = GeoPoint(targetNode.lat, targetNode.lon)
                destNodeExact = resolvedTarget.primaryNodeIndex
                destNodeIndicesExact = resolvedTarget.acceptedNodeIndices
                destGoalRadiusM = resolvedTarget.goalRadiusM
            }

            is RouteDestination.LiftLapTarget -> {
                destLabel = effectiveDestination.label
                val endpoints = resolveLiftLapEndpoints(graph, effectiveDestination.liftEntityId)
                    ?: return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = destLabel,
                        failureReason = "Destination ${effectiveDestination.label} has no routable graph node"
                    )
                val blockedId = endpoints.chainEntityIds.firstOrNull { overlay.isBlocked(it) }
                if (blockedId != null) {
                    val reason = if (overlay.isLiveClosed(blockedId)) {
                        "${effectiveDestination.label} is closed by resort"
                    } else {
                        "${effectiveDestination.label} is currently avoided"
                    }
                    return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = originPt,
                        originLabel = originLabel,
                        destLabel = destLabel,
                        failureReason = reason
                    )
                }
                val targetNode = graph.nodes[endpoints.baseNodeIndex]
                destPt = GeoPoint(targetNode.lat, targetNode.lon)
                destNodeExact = endpoints.baseNodeIndex
                destNodeIndicesExact = setOf(endpoints.baseNodeIndex)
                destGoalRadiusM = 0.0
            }

            is RouteDestination.SurfacePoint -> {
                destPt = GeoPoint(effectiveDestination.lat, effectiveDestination.lon)
                destLabel = effectiveDestination.label
                destSnaps = snapSurfaceCandidates(
                    graph = graph,
                    lat = effectiveDestination.lat,
                    lon = effectiveDestination.lon,
                    overlay = overlay
                )
                for (snap in destSnaps) {
                    val e = snap.edge
                    if (e.fromIndex < 0) continue
                    val prefixFrac = snap.fractionT.coerceIn(0.0, 1.0)
                    val geom = GeoMath.slicePolyline(e.coords, 0.0, snap.fractionT)
                    incomingToDest.add(
                        IncomingVirtualEdge(
                            fromNodeIndex = e.fromIndex,
                            baseEdge = e,
                            isBowlInteriorShortcut = false,
                            tStart = 0.0,
                            tEnd = snap.fractionT,
                            geometry = geom,
                            lengthM = prefixFrac * e.lengthM,
                            durationS = max(0.5, prefixFrac * e.baseDurationS),
                            eleDeltaM = prefixFrac * e.eleDeltaM
                        )
                    )
                }

                val (bowlInEdges, bowlMatches) = buildBowlVirtualConnectionsForDest(graph, destPt, overlay)
                incomingToDest.addAll(bowlInEdges)
                destBowlMatches = bowlMatches

                if (incomingToDest.isEmpty()) {
                    return SplitGraphQuery(
                        originPoint = originPt,
                        destPoint = destPt,
                        originLabel = originLabel,
                        destLabel = destLabel,
                        failureReason = "Destination is outside open runs, bowls, or resort walk connectors"
                    )
                }
            }
        }

        // 3. Direct same-edge (t_o <= t_d) & same-bowl edges
        val directEdges = ArrayList<DirectVirtualEdge>()
        if (originSnaps.isNotEmpty() && destSnaps.isNotEmpty()) {
            for (os in originSnaps) {
                for (ds in destSnaps) {
                    if (os.edge.edgeId == ds.edge.edgeId && os.fractionT <= ds.fractionT + 1e-6) {
                        val tStart = os.fractionT.coerceIn(0.0, 1.0)
                        val tEnd = ds.fractionT.coerceIn(tStart, 1.0)
                        val frac = tEnd - tStart
                        val geom = GeoMath.slicePolyline(os.edge.coords, tStart, tEnd)
                        directEdges.add(
                            DirectVirtualEdge(
                                baseEdge = os.edge,
                                isBowlInteriorDirect = false,
                                tStart = tStart,
                                tEnd = tEnd,
                                geometry = geom,
                                lengthM = frac * os.edge.lengthM,
                                durationS = max(0.5, frac * os.edge.baseDurationS),
                                eleDeltaM = frac * os.edge.eleDeltaM,
                                snapPenaltyCostS = os.snapPenaltyCostS
                            )
                        )
                    }
                }
            }
        }

        if (originBowlMatches.isNotEmpty() && destBowlMatches.isNotEmpty()) {
            for ((oBowl, oEle) in originBowlMatches) {
                val matchDest = destBowlMatches.firstOrNull { it.first.logicalEntityId == oBowl.logicalEntityId }
                    ?: continue
                val dEle = matchDest.second
                if (oBowl.canConnectDirectly(originPt, destPt)) {
                    val deltaEle = dEle - oEle
                    if (deltaEle <= BOWL_UPHILL_MAX_M) {
                        val dist = max(0.5, GeoMath.haversineMeters(originPt.lat, originPt.lon, destPt.lat, destPt.lon))
                        val spd = pisteSpeedMps(oBowl.difficulty)
                        val baseTime = dist / spd
                        val dur = if (deltaEle > 0.0) baseTime * BOWL_UPHILL_PENALTY else baseTime
                        directEdges.add(
                            DirectVirtualEdge(
                                baseEdge = syntheticBowlEdge(graph, oBowl, -1, -2, listOf(originPt, destPt), dist, dur, deltaEle),
                                isBowlInteriorDirect = true,
                                tStart = 0.0,
                                tEnd = 1.0,
                                geometry = listOf(originPt, destPt),
                                lengthM = dist,
                                durationS = dur,
                                eleDeltaM = deltaEle,
                                snapPenaltyCostS = 0.0
                            )
                        )
                    }
                }
            }
        }

        return SplitGraphQuery(
            originPoint = originPt,
            destPoint = destPt,
            originLabel = originLabel,
            destLabel = destLabel,
            originNodeIndexExact = originNodeExact,
            destNodeIndexExact = destNodeExact,
            destNodeIndicesExact = destNodeIndicesExact,
            destGoalRadiusM = destGoalRadiusM,
            outgoingFromOrigin = outgoingFromOrigin,
            incomingToDest = incomingToDest,
            directEdges = directEdges,
            originSnaps = originSnaps,
            destSnaps = destSnaps,
            forcedMidLiftCabinNodeIdx = forcedMidLiftCabinIdx,
            forcedMidLiftEntityIds = forcedMidLiftEntityIds
        )
    }

    private fun resolveMidLiftEdge(graph: SkiGraph, origin: RouteOrigin.MidLift): GraphEdge? {
        val entityIds = (listOf(origin.liftEntityId) + origin.liftEntityIds).distinct()
        val rideEdges = entityIds.flatMap { eid ->
            graph.edgesByLogicalEntityId[eid]?.map { graph.edges[it] }.orEmpty()
        }.filter { it.edgeKind == EdgeKind.LIFT_RIDE }
        if (rideEdges.isEmpty()) return null
        if (origin.rideEdgeId != null) {
            rideEdges.firstOrNull { it.edgeId == origin.rideEdgeId }?.let { return it }
        }
        if (origin.lat != null && origin.lon != null) {
            return rideEdges.minByOrNull { e ->
                val dist = GeoMath.projectPointOntoPolyline(origin.lat, origin.lon, e.coords).distanceM
                val downloadTieBreak = if (e.eleDeltaM < -5.0) 5.0 else 0.0
                dist + downloadTieBreak
            }
        }
        return rideEdges.minByOrNull { graph.nodes[it.fromIndex].eleM }
    }

    data class LiftLapEndpoints(
        val baseNodeIndex: Int,
        val summitNodeIndex: Int,
        val chainEntityIds: Set<String>
    )

    fun resolveRouteOrigin(
        graph: SkiGraph,
        motionTracker: RiderMotionTracker,
        fallbackLat: Double = graph.manifest.centerLat,
        fallbackLon: Double = graph.manifest.centerLon,
        fallbackBearingDeg: Double? = null,
        fallbackEleM: Double? = null
    ): RouteOrigin = motionTracker.resolveRouteOrigin(
        graph = graph,
        fallbackLat = fallbackLat,
        fallbackLon = fallbackLon,
        fallbackBearingDeg = fallbackBearingDeg,
        fallbackEleM = fallbackEleM
    )

    fun resolveLiftLapEndpoints(
        graph: SkiGraph,
        liftEntityId: String
    ): LiftLapEndpoints? {
        val initialIndices = graph.edgesByLogicalEntityId[liftEntityId] ?: return null
        if (initialIndices.isEmpty()) return null

        val chainEntityIds = LinkedHashSet<String>()
        chainEntityIds.add(liftEntityId)
        val visitedNodes = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        for (ei in initialIndices) {
            val e = graph.edges[ei]
            if (e.edgeKind == EdgeKind.LIFT_RIDE || e.edgeKind == EdgeKind.LIFT_STAY_ON) {
                if (e.fromIndex >= 0 && visitedNodes.add(e.fromIndex)) queue.addLast(e.fromIndex)
                if (e.toIndex >= 0 && visitedNodes.add(e.toIndex)) queue.addLast(e.toIndex)
            }
        }
        var hops = 0
        while (queue.isNotEmpty() && hops < 24) {
            hops++
            val nIdx = queue.removeFirst()
            if (nIdx in graph.outgoingEdgeIndices.indices) {
                for (ei in graph.outgoingEdgeIndices[nIdx]) {
                    val e = graph.edges[ei]
                    if (e.edgeKind == EdgeKind.LIFT_RIDE || e.edgeKind == EdgeKind.LIFT_STAY_ON) {
                        if (e.edgeKind == EdgeKind.LIFT_RIDE && e.logicalEntityId.startsWith("lift:")) {
                            chainEntityIds.add(e.logicalEntityId)
                        }
                        if (e.toIndex >= 0 && visitedNodes.add(e.toIndex)) queue.addLast(e.toIndex)
                    }
                }
            }
            if (nIdx in graph.incomingEdgeIndices.indices) {
                for (ei in graph.incomingEdgeIndices[nIdx]) {
                    val e = graph.edges[ei]
                    if (e.edgeKind == EdgeKind.LIFT_RIDE || e.edgeKind == EdgeKind.LIFT_STAY_ON) {
                        if (e.edgeKind == EdgeKind.LIFT_RIDE && e.logicalEntityId.startsWith("lift:")) {
                            chainEntityIds.add(e.logicalEntityId)
                        }
                        if (e.fromIndex >= 0 && visitedNodes.add(e.fromIndex)) queue.addLast(e.fromIndex)
                    }
                }
            }
        }

        val allLiftEdges = chainEntityIds.flatMap { eid ->
            graph.edgesByLogicalEntityId[eid]?.map { graph.edges[it] }.orEmpty()
        }
        if (allLiftEdges.isEmpty()) return null

        val baseIdx = allLiftEdges
            .filter { it.edgeKind == EdgeKind.LIFT_BOARD && it.fromIndex >= 0 }
            .map { it.fromIndex }
            .minByOrNull { graph.nodes[it].eleM }
            ?: allLiftEdges
                .filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM >= 0.0 && it.fromIndex >= 0 }
                .map { it.fromIndex }
                .minByOrNull { graph.nodes[it].eleM }
            ?: allLiftEdges.firstOrNull { it.fromIndex >= 0 }?.fromIndex
            ?: return null

        val summitIdx = allLiftEdges
            .filter { it.edgeKind == EdgeKind.LIFT_ALIGHT && it.toIndex >= 0 }
            .map { it.toIndex }
            .maxByOrNull { graph.nodes[it].eleM }
            ?: allLiftEdges
                .filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM >= 0.0 && it.toIndex >= 0 }
                .map { it.toIndex }
                .maxByOrNull { graph.nodes[it].eleM }
            ?: allLiftEdges
                .map { it.toIndex }
                .filter { it >= 0 }
                .maxByOrNull { graph.nodes[it].eleM }
            ?: return null

        return LiftLapEndpoints(
            baseNodeIndex = baseIdx,
            summitNodeIndex = summitIdx,
            chainEntityIds = chainEntityIds
        )
    }

    private data class ResolvedEntityTarget(
        val primaryNodeIndex: Int,
        val acceptedNodeIndices: Set<Int>,
        val goalRadiusM: Double
    )

    private fun resolveEntityTargetNodes(
        graph: SkiGraph,
        target: RouteDestination.LogicalEntityTarget
    ): ResolvedEntityTarget? {
        val edgeIndices = graph.edgesByLogicalEntityId[target.logicalEntityId] ?: return null
        val edges = edgeIndices.map { graph.edges[it] }
        if (edges.isEmpty()) return null

        if (target.logicalEntityId.startsWith("lift:")) {
            val idx = if (target.preferTop) {
                edges.filter { it.edgeKind == EdgeKind.LIFT_ALIGHT && it.toIndex >= 0 }
                    .map { it.toIndex }
                    .maxByOrNull { graph.nodes[it].eleM }
                    ?: edges.filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM >= 0.0 && it.toIndex >= 0 }
                        .map { it.toIndex }
                        .maxByOrNull { graph.nodes[it].eleM }
                    ?: edges.filter { it.edgeKind == EdgeKind.LIFT_BOARD && it.fromIndex >= 0 }
                        .map { it.fromIndex }
                        .maxByOrNull { graph.nodes[it].eleM }
                    ?: edges.map { it.toIndex }.filter { it >= 0 }.maxByOrNull { graph.nodes[it].eleM }
            } else {
                val groundIndices = edges
                    .filter { it.edgeKind == EdgeKind.LIFT_BOARD && it.fromIndex >= 0 }
                    .map { it.fromIndex }
                if (groundIndices.isNotEmpty()) {
                    groundIndices.minByOrNull { graph.nodes[it].eleM }
                } else {
                    edges.firstOrNull { it.fromIndex >= 0 }?.fromIndex
                }
            } ?: return null
            return ResolvedEntityTarget(idx, setOf(idx), 0.0)
        }

        // For runs or bowls: highest entry node (preferTop) or lowest exit node;
        // preferTop runs accept any node in the top 15% of the run's vertical span.
        val surfaceEdges = edges.filter { it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE }
        val pool = if (surfaceEdges.isNotEmpty()) surfaceEdges else edges
        if (!target.preferTop) {
            val botIdx = pool.map { it.toIndex }.filter { it >= 0 }.minByOrNull { graph.nodes[it].eleM }
                ?: return null
            return ResolvedEntityTarget(botIdx, setOf(botIdx), 0.0)
        }
        val topIdx = pool.map { it.fromIndex }.filter { it >= 0 }.maxByOrNull { graph.nodes[it].eleM }
            ?: return null
        val allPoolNodes = LinkedHashSet<Int>()
        for (e in pool) {
            if (e.fromIndex >= 0) allPoolNodes.add(e.fromIndex)
            if (e.toIndex >= 0) allPoolNodes.add(e.toIndex)
        }
        val minEle = allPoolNodes.minOf { graph.nodes[it].eleM }
        val maxEle = allPoolNodes.maxOf { graph.nodes[it].eleM }
        val span = (maxEle - minEle).coerceAtLeast(0.0)
        val cutoffEle = maxEle - 0.15 * span
        val top15Set = allPoolNodes.filter { graph.nodes[it].eleM >= cutoffEle - 1e-6 }.toSet()
        val topNode = graph.nodes[topIdx]
        val radiusM = top15Set.maxOfOrNull { idx ->
            val n = graph.nodes[idx]
            GeoMath.haversineMeters(topNode.lat, topNode.lon, n.lat, n.lon)
        } ?: 0.0
        return ResolvedEntityTarget(topIdx, top15Set, radiusM)
    }

    private fun buildBowlVirtualConnectionsForOrigin(
        graph: SkiGraph,
        pt: GeoPoint,
        overlay: GraphOverlay
    ): Pair<List<OutgoingVirtualEdge>, List<Pair<BowlPolygon, Double>>> {
        val virtualEdges = ArrayList<OutgoingVirtualEdge>()
        val matchedBowls = ArrayList<Pair<BowlPolygon, Double>>()

        for (bowl in graph.bowls) {
            if (overlay.isBlocked(bowl.logicalEntityId)) continue
            if (!bowl.contains(pt.lat, pt.lon)) continue

            val bowlNodes = collectBowlNodeIndices(graph, bowl.logicalEntityId)
            if (bowlNodes.isEmpty()) continue

            val rankedNodes = bowlNodes
                .map { idx ->
                    val n = graph.nodes[idx]
                    idx to GeoMath.haversineMeters(pt.lat, pt.lon, n.lat, n.lon)
                }
                .sortedBy { it.second }

            val virtualEle = interpolateEle(graph, rankedNodes)
            matchedBowls.add(bowl to virtualEle)
            val spd = pisteSpeedMps(bowl.difficulty)

            var emitted = 0
            for ((nodeIdx, distRaw) in rankedNodes) {
                if (emitted >= MAX_BOWL_CONNECTIONS) break
                val node = graph.nodes[nodeIdx]
                val nodePt = GeoPoint(node.lat, node.lon)
                if (!bowl.canConnectDirectly(pt, nodePt)) continue

                val deltaEle = node.eleM - virtualEle
                if (deltaEle > BOWL_UPHILL_MAX_M) continue

                val dist = max(0.5, distRaw)
                val baseTime = dist / spd
                val dur = if (deltaEle > 0.0) baseTime * BOWL_UPHILL_PENALTY else baseTime
                val geom = listOf(pt, nodePt)
                val synth = syntheticBowlEdge(graph, bowl, -1, nodeIdx, geom, dist, dur, deltaEle)
                virtualEdges.add(
                    OutgoingVirtualEdge(
                        toNodeIndex = nodeIdx,
                        baseEdge = synth,
                        isBowlInteriorShortcut = true,
                        tStart = 0.0,
                        tEnd = 1.0,
                        geometry = geom,
                        lengthM = dist,
                        durationS = dur,
                        eleDeltaM = deltaEle,
                        snapPenaltyCostS = 0.0
                    )
                )
                emitted++
            }
        }
        return virtualEdges to matchedBowls
    }

    private fun buildBowlVirtualConnectionsForDest(
        graph: SkiGraph,
        pt: GeoPoint,
        overlay: GraphOverlay
    ): Pair<List<IncomingVirtualEdge>, List<Pair<BowlPolygon, Double>>> {
        val virtualEdges = ArrayList<IncomingVirtualEdge>()
        val matchedBowls = ArrayList<Pair<BowlPolygon, Double>>()

        for (bowl in graph.bowls) {
            if (overlay.isBlocked(bowl.logicalEntityId)) continue
            if (!bowl.contains(pt.lat, pt.lon)) continue

            val bowlNodes = collectBowlNodeIndices(graph, bowl.logicalEntityId)
            if (bowlNodes.isEmpty()) continue

            val rankedNodes = bowlNodes
                .map { idx ->
                    val n = graph.nodes[idx]
                    idx to GeoMath.haversineMeters(pt.lat, pt.lon, n.lat, n.lon)
                }
                .sortedBy { it.second }

            val virtualEle = interpolateEle(graph, rankedNodes)
            matchedBowls.add(bowl to virtualEle)
            val spd = pisteSpeedMps(bowl.difficulty)

            var emitted = 0
            for ((nodeIdx, distRaw) in rankedNodes) {
                if (emitted >= MAX_BOWL_CONNECTIONS) break
                val node = graph.nodes[nodeIdx]
                val nodePt = GeoPoint(node.lat, node.lon)
                if (!bowl.canConnectDirectly(nodePt, pt)) continue

                val deltaEle = virtualEle - node.eleM
                if (deltaEle > BOWL_UPHILL_MAX_M) continue

                val dist = max(0.5, distRaw)
                val baseTime = dist / spd
                val dur = if (deltaEle > 0.0) baseTime * BOWL_UPHILL_PENALTY else baseTime
                val geom = listOf(nodePt, pt)
                val synth = syntheticBowlEdge(graph, bowl, nodeIdx, -2, geom, dist, dur, deltaEle)
                virtualEdges.add(
                    IncomingVirtualEdge(
                        fromNodeIndex = nodeIdx,
                        baseEdge = synth,
                        isBowlInteriorShortcut = true,
                        tStart = 0.0,
                        tEnd = 1.0,
                        geometry = geom,
                        lengthM = dist,
                        durationS = dur,
                        eleDeltaM = deltaEle
                    )
                )
                emitted++
            }
        }
        return virtualEdges to matchedBowls
    }

    private fun collectBowlNodeIndices(graph: SkiGraph, logicalEntityId: String): Set<Int> {
        val edgeIndices = graph.edgesByLogicalEntityId[logicalEntityId] ?: return emptySet()
        val set = LinkedHashSet<Int>()
        for (ei in edgeIndices) {
            val e = graph.edges[ei]
            if (e.fromIndex >= 0) {
                val k = graph.nodes[e.fromIndex].kind
                if (k == NodeKind.BOWL_PORTAL || k == NodeKind.BOWL_INTERIOR) set.add(e.fromIndex)
            }
            if (e.toIndex >= 0) {
                val k = graph.nodes[e.toIndex].kind
                if (k == NodeKind.BOWL_PORTAL || k == NodeKind.BOWL_INTERIOR) set.add(e.toIndex)
            }
        }
        return set
    }

    private fun interpolateEle(graph: SkiGraph, rankedNodes: List<Pair<Int, Double>>): Double {
        var weightedSum = 0.0
        var totalWeight = 0.0
        val count = min(3, rankedNodes.size)
        for (i in 0 until count) {
            val (idx, dist) = rankedNodes[i]
            val ele = graph.nodes[idx].eleM
            if (dist < 0.5) return ele
            val w = 1.0 / (dist * dist)
            weightedSum += w * ele
            totalWeight += w
        }
        return if (totalWeight > 0.0) weightedSum / totalWeight else graph.nodes[rankedNodes[0].first].eleM
    }

    private fun pisteSpeedMps(difficulty: RawDifficulty): Double = when (difficulty) {
        RawDifficulty.GREEN -> 6.5
        RawDifficulty.BLUE -> 9.0
        RawDifficulty.RED -> 10.5
        RawDifficulty.BLACK -> 11.5
        RawDifficulty.DOUBLE_BLACK -> 10.0
        else -> 8.5
    }

    private fun syntheticBowlEdge(
        graph: SkiGraph,
        bowl: BowlPolygon,
        fromIdx: Int,
        toIdx: Int,
        geom: List<GeoPoint>,
        distM: Double,
        durS: Double,
        eleDeltaM: Double
    ): GraphEdge = GraphEdge(
        edgeId = -1L - bowl.bowlId,
        fromNode = if (fromIdx >= 0) graph.nodes[fromIdx].nodeId else -1L,
        toNode = if (toIdx >= 0) graph.nodes[toIdx].nodeId else -2L,
        fromIndex = fromIdx,
        toIndex = toIdx,
        logicalEntityId = bowl.logicalEntityId,
        edgeKind = EdgeKind.BOWL_EDGE,
        name = bowl.name,
        pisteRef = "",
        difficulty = bowl.difficulty,
        baseDurationS = durS,
        lengthM = distM,
        eleDeltaM = eleDeltaM,
        avgGrade = eleDeltaM / max(distM, 1.0),
        isCatwalk = false,
        isSurfaceLift = false,
        allowDownload = false,
        coords = geom,
        isMogul = bowl.isMogul,
        isGladed = bowl.isGladed
    )
}
