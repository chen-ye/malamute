package com.malamute.ski.routing

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.pack.GradingSystem
import java.util.Arrays
import kotlin.math.max

/**
 * Admissible offline A* ski router over [SkiGraph] + [GraphOverlay],
 * producing up to 3 deduplicated trade-off route cards (Fastest, Easier, Fewest Lifts / No Flats).
 */
object SkiRouter {
    fun route(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination,
        profile: RiderProfile = RiderProfile(),
        overlay: GraphOverlay = GraphOverlay()
    ): RouteSearchResult {
        val split = VirtualEdgeSplitter.prepareSplitQuery(graph, origin, destination, overlay)
        if (split.failureReason != null) {
            return RouteSearchResult(routes = emptyList(), failureReason = split.failureReason)
        }

        val routes = ArrayList<SkiRoute>(3)
        val seenSignatures = HashSet<List<String>>()
        val strategies = listOf(
            RouteTradeOff.FASTEST,
            RouteTradeOff.EASIER,
            RouteTradeOff.FEWEST_LIFTS
        )

        for (tradeOff in strategies) {
            val segments = if (tradeOff == RouteTradeOff.EASIER) {
                solveLowestDifficultyStrategy(graph, split, profile, overlay)
            } else {
                solveSingleStrategy(graph, split, tradeOff, profile, overlay)
            } ?: continue
            val built = RouteStepBuilder.buildRoute(
                graph = graph,
                tradeOff = tradeOff,
                destinationLabel = split.destLabel,
                segments = segments,
                fallbackEndPoint = split.destPoint,
                profile = profile,
                overlay = overlay
            )
            if (seenSignatures.add(built.canonicalEntitySignature)) {
                routes.add(built)
            }
        }

        if (routes.isEmpty()) {
            return RouteSearchResult(
                routes = emptyList(),
                failureReason = "No open route within ${profile.maxDifficulty.displayLabel} difficulty cap"
            )
        }
        return RouteSearchResult(routes = routes)
    }

    /**
     * Exposes exact edge ETA and strategy cost for unit-test admissibility verification
     * and deterministic cost assertions. All multipliers are strictly >= 1.0.
     */
    fun computeEdgeEtaAndCost(
        graph: SkiGraph,
        edge: GraphEdge,
        tradeOff: RouteTradeOff,
        profile: RiderProfile,
        overlay: GraphOverlay,
        overrideDurationS: Double? = null
    ): Pair<Double, Double> {
        val baseDur = overrideDurationS ?: edge.baseDurationS
        val waitS = if (edge.edgeKind == EdgeKind.LIFT_BOARD) {
            overlay.effectiveQueueWaitSeconds(edge.logicalEntityId, profile.queueWaitPreset.waitSeconds).toDouble()
        } else {
            0.0
        }
        val etaS = baseDur + waitS
        val mult = costMultiplier(graph.manifest.grading_system, edge, tradeOff, profile)
        val liftBiasS = if (tradeOff == RouteTradeOff.FEWEST_LIFTS && edge.edgeKind == EdgeKind.LIFT_BOARD) {
            1800.0
        } else {
            0.0
        }
        return etaS to (etaS * mult + liftBiasS)
    }

    private fun costMultiplier(
        gradingSystem: GradingSystem,
        edge: GraphEdge,
        tradeOff: RouteTradeOff,
        profile: RiderProfile
    ): Double {
        var mult = 1.0

        if (edge.edgeKind == EdgeKind.RUN || edge.edgeKind == EdgeKind.BOWL_EDGE) {
            if (edge.isFlatOrCatwalk) {
                mult = max(
                    mult,
                    when {
                        tradeOff == RouteTradeOff.FEWEST_LIFTS && profile.riderType == RiderType.SNOWBOARDER -> 4.5
                        tradeOff == RouteTradeOff.FEWEST_LIFTS -> 3.0
                        profile.avoidCatwalks -> 2.5
                        profile.riderType == RiderType.SNOWBOARDER -> 1.4
                        else -> 1.0
                    }
                )
            }
            if (tradeOff == RouteTradeOff.EASIER) {
                val diffMult = when (edge.difficulty) {
                    RawDifficulty.GREEN -> 1.0
                    RawDifficulty.BLUE -> 1.35
                    RawDifficulty.SNOW_PARK -> 2.0
                    RawDifficulty.RED -> if (gradingSystem == GradingSystem.NA) 1.9 else 2.4
                    RawDifficulty.BLACK -> 5.0
                    RawDifficulty.DOUBLE_BLACK -> 10.0
                    else -> 1.0
                }
                mult *= diffMult
            }
        }

        if (edge.isSurfaceLift) {
            val surfMult = when {
                tradeOff == RouteTradeOff.FEWEST_LIFTS -> 6.0
                profile.avoidSurfaceLifts -> 5.0
                profile.riderType == RiderType.SNOWBOARDER -> 2.0
                else -> 1.0
            }
            mult *= surfMult
        }

        if (edge.edgeKind == EdgeKind.LIFT_BOARD && tradeOff == RouteTradeOff.FEWEST_LIFTS) {
            mult *= 3.0
        }

        if (edge.edgeKind == EdgeKind.WALK_CONNECTOR) {
            mult *= 1.05
        }

        // Strict admissibility guarantee: multiplier never drops below 1.0
        return max(1.0, mult)
    }

    /**
     * Finds the route with the lowest possible max trail difficulty up to [profile.maxDifficulty],
     * matching DESIGN.md ("Easier: lowest max difficulty available").
     */
    private fun solveLowestDifficultyStrategy(
        graph: SkiGraph,
        split: SplitGraphQuery,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): List<TraversedSegment>? {
        val candidateCaps = DifficultyTier.selectableFor(graph.manifest.grading_system)
            .filter { it.rank <= profile.maxDifficulty.rank }
            .sortedBy { it.rank }

        for (cap in candidateCaps) {
            val cappedProfile = profile.copy(maxDifficulty = cap)
            val segments = solveSingleStrategy(graph, split, RouteTradeOff.EASIER, cappedProfile, overlay)
            if (segments != null) return segments
        }
        return solveSingleStrategy(graph, split, RouteTradeOff.EASIER, profile, overlay)
    }

    private fun isEdgePermitted(
        graph: SkiGraph,
        edge: GraphEdge,
        profile: RiderProfile,
        overlay: GraphOverlay,
        forcedMidLiftCabinNodeIdx: Int?,
        forcedMidLiftEntityIds: Set<String>
    ): Boolean {
        val allowForcedAlight = forcedMidLiftCabinNodeIdx != null &&
            edge.edgeKind == EdgeKind.LIFT_ALIGHT &&
            edge.fromIndex == forcedMidLiftCabinNodeIdx &&
            edge.logicalEntityId in forcedMidLiftEntityIds

        if (!allowForcedAlight && overlay.isBlocked(edge.logicalEntityId)) {
            return false
        }

        if (edge.edgeKind == EdgeKind.RUN || edge.edgeKind == EdgeKind.BOWL_EDGE) {
            val tier = edge.difficulty.toRiderTier(graph.manifest.grading_system)
            if (tier.rank > profile.maxDifficulty.rank) {
                return false
            }
        }

        return true
    }

    private fun solveSingleStrategy(
        graph: SkiGraph,
        split: SplitGraphQuery,
        tradeOff: RouteTradeOff,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): List<TraversedSegment>? {
        val nCount = graph.nodeCount
        if (nCount == 0) return null

        // Check direct same-edge / same-bowl virtual paths first as candidate baseline
        var bestDirectCost = Double.POSITIVE_INFINITY
        var bestDirectEdge: DirectVirtualEdge? = null
        for (de in split.directEdges) {
            if (!isEdgePermitted(graph, de.baseEdge, profile, overlay, null, emptySet())) continue
            val (_, baseCost) = computeEdgeEtaAndCost(
                graph,
                de.baseEdge,
                tradeOff,
                profile,
                overlay,
                overrideDurationS = de.durationS
            )
            val totalCost = baseCost + de.snapPenaltyCostS
            if (totalCost < bestDirectCost) {
                bestDirectCost = totalCost
                bestDirectEdge = de
            }
        }

        // Handle exact node origin == exact node dest
        if (split.originNodeIndexExact != null && split.originNodeIndexExact == split.destNodeIndexExact) {
            val node = graph.nodes[split.originNodeIndexExact]
            val pt = com.malamute.ski.graph.GeoPoint(node.lat, node.lon)
            return listOf(
                TraversedSegment(
                    edgeId = -100L,
                    fromNode = node.nodeId,
                    toNode = node.nodeId,
                    fromIndex = split.originNodeIndexExact,
                    toIndex = split.originNodeIndexExact,
                    logicalEntityId = "arrived",
                    edgeKind = EdgeKind.WALK_CONNECTOR,
                    name = split.destLabel,
                    pisteRef = "",
                    difficulty = RawDifficulty.WALK,
                    lengthM = 0.0,
                    etaDurationS = 0.0,
                    liftWaitS = 0.0,
                    eleDeltaM = 0.0,
                    isSurfaceLift = false,
                    coords = listOf(pt, pt)
                )
            )
        }

        val vMax = graph.maxEdgeSpeedMps

        // Build incoming virtual destination map per node index + admissible heuristic slack
        val incomingByNode = HashMap<Int, MutableList<IncomingVirtualEdge>>()
        var maxDestHeuristicSlackS = 0.0
        for (iv in split.incomingToDest) {
            if (!isEdgePermitted(graph, iv.baseEdge, profile, overlay, null, emptySet())) continue
            incomingByNode.getOrPut(iv.fromNodeIndex) { ArrayList(2) }.add(iv)
            val (_, costS) = computeEdgeEtaAndCost(
                graph,
                iv.baseEdge,
                tradeOff,
                profile,
                overlay,
                overrideDurationS = iv.durationS
            )
            val n = graph.nodes[iv.fromNodeIndex]
            val rawH = GeoMath.haversineMeters(n.lat, n.lon, split.destPoint.lat, split.destPoint.lon) / vMax
            val slack = rawH - costS
            if (slack > maxDestHeuristicSlackS) maxDestHeuristicSlackS = slack
        }

        val gScore = DoubleArray(nCount)
        Arrays.fill(gScore, Double.POSITIVE_INFINITY)
        val cameFromNode = IntArray(nCount)
        Arrays.fill(cameFromNode, -1)
        val cameFromEdge = IntArray(nCount)
        Arrays.fill(cameFromEdge, -1) // -1 = from V_ORIG virtual edge
        val closed = BooleanArray(nCount)
        val originEdgeForNode = HashMap<Int, OutgoingVirtualEdge>()

        val heap = IntDoubleMinHeap(256)

        fun heuristic(nodeIdx: Int): Double {
            if (split.destNodeIndexExact == nodeIdx) return 0.0
            val n = graph.nodes[nodeIdx]
            val h = GeoMath.haversineMeters(n.lat, n.lon, split.destPoint.lat, split.destPoint.lon) / vMax
            return max(0.0, h - maxDestHeuristicSlackS)
        }

        // Seed A* from exact origin node or virtual outgoing edges
        if (split.originNodeIndexExact != null) {
            val sIdx = split.originNodeIndexExact
            gScore[sIdx] = 0.0
            heap.push(sIdx, heuristic(sIdx))
        } else {
            for (ov in split.outgoingFromOrigin) {
                val allowed = ov.isMidLiftRoot ||
                    isEdgePermitted(graph, ov.baseEdge, profile, overlay, null, emptySet())
                if (!allowed) continue

                val (_, baseCost) = computeEdgeEtaAndCost(
                    graph,
                    ov.baseEdge,
                    tradeOff,
                    profile,
                    overlay,
                    overrideDurationS = ov.durationS
                )
                val cost = baseCost + ov.snapPenaltyCostS
                val toIdx = ov.toNodeIndex
                if (cost < gScore[toIdx]) {
                    gScore[toIdx] = cost
                    cameFromNode[toIdx] = -1
                    cameFromEdge[toIdx] = -1
                    originEdgeForNode[toIdx] = ov
                    heap.push(toIdx, cost + heuristic(toIdx))
                }
            }
        }

        var bestGoalCost = bestDirectCost
        var bestGoalNodeIdx = -1
        var bestGoalIncomingEdge: IncomingVirtualEdge? = null
        var goalReachedViaDirect = bestDirectEdge != null

        while (!heap.isEmpty) {
            val fTop = heap.peekPriority()
            if (fTop >= bestGoalCost) break

            val u = heap.popNode()
            if (closed[u]) continue
            closed[u] = true
            val gU = gScore[u]

            // Check goal completion at exact node or via incoming virtual edges
            if (split.destNodeIndexExact == u) {
                if (gU < bestGoalCost) {
                    bestGoalCost = gU
                    bestGoalNodeIdx = u
                    bestGoalIncomingEdge = null
                    goalReachedViaDirect = false
                }
                break
            }

            incomingByNode[u]?.let { inEdges ->
                for (iv in inEdges) {
                    val (_, ivCost) = computeEdgeEtaAndCost(
                        graph,
                        iv.baseEdge,
                        tradeOff,
                        profile,
                        overlay,
                        overrideDurationS = iv.durationS
                    )
                    val total = gU + ivCost
                    if (total < bestGoalCost) {
                        bestGoalCost = total
                        bestGoalNodeIdx = u
                        bestGoalIncomingEdge = iv
                        goalReachedViaDirect = false
                    }
                }
            }

            // Expand outgoing graph edges
            val outIndices = graph.outgoingEdgeIndices[u]
            for (k in outIndices.indices) {
                val ei = outIndices[k]
                val edge = graph.edges[ei]
                val v = edge.toIndex
                if (v < 0 || closed[v]) continue
                if (!isEdgePermitted(
                        graph,
                        edge,
                        profile,
                        overlay,
                        split.forcedMidLiftCabinNodeIdx,
                        split.forcedMidLiftEntityIds
                    )
                ) {
                    continue
                }
                val (_, edgeCost) = computeEdgeEtaAndCost(graph, edge, tradeOff, profile, overlay)
                val tentativeG = gU + edgeCost
                if (tentativeG < gScore[v]) {
                    gScore[v] = tentativeG
                    cameFromNode[v] = u
                    cameFromEdge[v] = ei
                    heap.push(v, tentativeG + heuristic(v))
                }
            }
        }

        if (goalReachedViaDirect && bestDirectEdge != null) {
            val de = bestDirectEdge
            val (etaS, _) = computeEdgeEtaAndCost(
                graph,
                de.baseEdge,
                tradeOff,
                profile,
                overlay,
                overrideDurationS = de.durationS
            )
            return listOf(
                TraversedSegment(
                    edgeId = de.baseEdge.edgeId,
                    fromNode = -1L,
                    toNode = -2L,
                    fromIndex = -1,
                    toIndex = -2,
                    logicalEntityId = de.baseEdge.logicalEntityId,
                    edgeKind = de.baseEdge.edgeKind,
                    name = de.baseEdge.name,
                    pisteRef = de.baseEdge.pisteRef,
                    difficulty = de.baseEdge.difficulty,
                    lengthM = de.lengthM,
                    etaDurationS = etaS,
                    liftWaitS = 0.0,
                    eleDeltaM = de.eleDeltaM,
                    isSurfaceLift = false,
                    coords = de.geometry
                )
            )
        }

        if (bestGoalNodeIdx < 0) return null

        // Reconstruct path backwards
        val reversedGraphSegments = ArrayList<TraversedSegment>()
        var cur = bestGoalNodeIdx
        while (cameFromEdge[cur] >= 0) {
            val ei = cameFromEdge[cur]
            val e = graph.edges[ei]
            val waitS = if (e.edgeKind == EdgeKind.LIFT_BOARD) {
                overlay.effectiveQueueWaitSeconds(e.logicalEntityId, profile.queueWaitPreset.waitSeconds).toDouble()
            } else {
                0.0
            }
            reversedGraphSegments.add(
                TraversedSegment(
                    edgeId = e.edgeId,
                    fromNode = e.fromNode,
                    toNode = e.toNode,
                    fromIndex = e.fromIndex,
                    toIndex = e.toIndex,
                    logicalEntityId = e.logicalEntityId,
                    edgeKind = e.edgeKind,
                    name = e.name,
                    pisteRef = e.pisteRef,
                    difficulty = e.difficulty,
                    lengthM = e.lengthM,
                    etaDurationS = e.baseDurationS + waitS,
                    liftWaitS = waitS,
                    eleDeltaM = e.eleDeltaM,
                    isSurfaceLift = e.isSurfaceLift,
                    coords = e.coords
                )
            )
            cur = cameFromNode[cur]
        }

        val fullSegments = ArrayList<TraversedSegment>(reversedGraphSegments.size + 2)
        originEdgeForNode[cur]?.let { ov ->
            fullSegments.add(
                TraversedSegment(
                    edgeId = ov.baseEdge.edgeId,
                    fromNode = -1L,
                    toNode = ov.baseEdge.toNode,
                    fromIndex = -1,
                    toIndex = ov.toNodeIndex,
                    logicalEntityId = ov.baseEdge.logicalEntityId,
                    edgeKind = ov.baseEdge.edgeKind,
                    name = ov.baseEdge.name,
                    pisteRef = ov.baseEdge.pisteRef,
                    difficulty = ov.baseEdge.difficulty,
                    lengthM = ov.lengthM,
                    etaDurationS = ov.durationS,
                    liftWaitS = 0.0,
                    eleDeltaM = ov.eleDeltaM,
                    isSurfaceLift = ov.baseEdge.isSurfaceLift,
                    coords = ov.geometry
                )
            )
        }

        for (i in reversedGraphSegments.size - 1 downTo 0) {
            fullSegments.add(reversedGraphSegments[i])
        }

        bestGoalIncomingEdge?.let { iv ->
            fullSegments.add(
                TraversedSegment(
                    edgeId = iv.baseEdge.edgeId,
                    fromNode = iv.baseEdge.fromNode,
                    toNode = -2L,
                    fromIndex = iv.fromNodeIndex,
                    toIndex = -2,
                    logicalEntityId = iv.baseEdge.logicalEntityId,
                    edgeKind = iv.baseEdge.edgeKind,
                    name = iv.baseEdge.name,
                    pisteRef = iv.baseEdge.pisteRef,
                    difficulty = iv.baseEdge.difficulty,
                    lengthM = iv.lengthM,
                    etaDurationS = iv.durationS,
                    liftWaitS = 0.0,
                    eleDeltaM = iv.eleDeltaM,
                    isSurfaceLift = iv.baseEdge.isSurfaceLift,
                    coords = iv.geometry
                )
            )
        }

        return fullSegments
    }

    private class IntDoubleMinHeap(initialCapacity: Int) {
        private var nodes = IntArray(initialCapacity)
        private var priorities = DoubleArray(initialCapacity)
        var size = 0
            private set

        val isEmpty: Boolean get() = size == 0

        fun peekPriority(): Double = priorities[0]

        fun push(node: Int, priority: Double) {
            if (size == nodes.size) {
                nodes = nodes.copyOf(nodes.size * 2)
                priorities = priorities.copyOf(priorities.size * 2)
            }
            var idx = size++
            while (idx > 0) {
                val parent = (idx - 1) ushr 1
                if (priorities[parent] <= priority) break
                nodes[idx] = nodes[parent]
                priorities[idx] = priorities[parent]
                idx = parent
            }
            nodes[idx] = node
            priorities[idx] = priority
        }

        fun popNode(): Int {
            val top = nodes[0]
            val lastIdx = --size
            if (lastIdx > 0) {
                val n = nodes[lastIdx]
                val p = priorities[lastIdx]
                var idx = 0
                val half = size ushr 1
                while (idx < half) {
                    var child = (idx shl 1) + 1
                    val right = child + 1
                    if (right < size && priorities[right] < priorities[child]) {
                        child = right
                    }
                    if (p <= priorities[child]) break
                    nodes[idx] = nodes[child]
                    priorities[idx] = priorities[child]
                    idx = child
                }
                nodes[idx] = n
                priorities[idx] = p
            }
            return top
        }
    }
}
