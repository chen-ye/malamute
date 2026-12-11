package com.malamute.ski.routing

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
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
    private const val MODE_SKI = 0
    private const val MODE_WALK = 1
    private const val UNCLIP_PENALTY_S = 25.0
    private const val CLIP_IN_PENALTY_S = 20.0
    private const val UPHILL_WALK_PENALTY_PER_M_S = 8.0
    private const val RUN_SWITCH_PENALTY_S = 6.0
    private const val LIFT_APRON_MAX_LEN_M = 35.0
    fun route(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination,
        profile: RiderProfile = RiderProfile(),
        overlay: GraphOverlay = GraphOverlay()
    ): RouteSearchResult {
        if (destination is RouteDestination.LiftLapTarget) {
            return routeLiftLap(graph, origin, destination, profile, overlay)
        }

        val split = VirtualEdgeSplitter.prepareSplitQuery(graph, origin, destination, overlay)
        if (split.failureReason != null) {
            return RouteSearchResult(routes = emptyList(), failureReason = split.failureReason)
        }

        val routesBySemanticKey = LinkedHashMap<List<String>, SkiRoute>(3)
        val orderedKeys = ArrayList<List<String>>(3)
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
            val key = built.semanticRouteSignature
            val existing = routesBySemanticKey[key]
            if (existing == null) {
                routesBySemanticKey[key] = built.copy(matchedTradeOffs = listOf(tradeOff))
                orderedKeys.add(key)
            } else {
                val mergedMatched = (existing.matchedTradeOffs + tradeOff).distinct()
                routesBySemanticKey[key] = existing.copy(matchedTradeOffs = mergedMatched)
            }
        }
        val routes = orderedKeys.mapNotNull { routesBySemanticKey[it] }

        if (routes.isEmpty()) {
            return RouteSearchResult(
                routes = emptyList(),
                failureReason = diagnoseEmptyRouteReason(graph, origin, destination, split, profile, overlay)
            )
        }
        return RouteSearchResult(routes = routes)
    }

    private fun routeLiftLap(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination.LiftLapTarget,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): RouteSearchResult {
        val endpoints = VirtualEdgeSplitter.resolveLiftLapEndpoints(graph, destination.liftEntityId)
            ?: return RouteSearchResult(
                routes = emptyList(),
                failureReason = "Destination ${destination.label} has no routable graph node"
            )
        val blockedId = endpoints.chainEntityIds.firstOrNull { overlay.isBlocked(it) }
        if (blockedId != null) {
            val reason = if (overlay.isLiveClosed(blockedId)) {
                "${destination.label} is closed by resort"
            } else {
                "${destination.label} is currently avoided"
            }
            return RouteSearchResult(routes = emptyList(), failureReason = reason)
        }

        val summitNodeIdx = endpoints.summitNodeIndex
        val baseNodeIdx = endpoints.baseNodeIndex
        if (summitNodeIdx == baseNodeIdx) {
            return RouteSearchResult(
                routes = emptyList(),
                failureReason = "No connected route available to ${destination.label}"
            )
        }

        val leg1Split = VirtualEdgeSplitter.prepareSplitQueryToNodeIndex(
            graph = graph,
            origin = origin,
            destNodeIndex = summitNodeIdx,
            destLabel = destination.label,
            overlay = overlay
        )
        if (leg1Split.failureReason != null) {
            return RouteSearchResult(routes = emptyList(), failureReason = leg1Split.failureReason)
        }

        val summitNode = graph.nodes[summitNodeIdx]
        val baseNode = graph.nodes[baseNodeIdx]
        val leg2Split = VirtualEdgeSplitter.prepareSplitQueryToNodeIndex(
            graph = graph,
            origin = RouteOrigin.GraphNodeOrigin(summitNode.nodeId),
            destNodeIndex = baseNodeIdx,
            destLabel = destination.label,
            overlay = overlay
        )
        if (leg2Split.failureReason != null) {
            return RouteSearchResult(routes = emptyList(), failureReason = leg2Split.failureReason)
        }

        val routesBySemanticKey = LinkedHashMap<List<String>, SkiRoute>(3)
        val orderedKeys = ArrayList<List<String>>(3)
        val strategies = listOf(
            RouteTradeOff.FASTEST,
            RouteTradeOff.EASIER,
            RouteTradeOff.FEWEST_LIFTS
        )

        for (tradeOff in strategies) {
            val combined = solveLapCompositeForStrategy(
                graph = graph,
                leg1Split = leg1Split,
                leg2Split = leg2Split,
                tradeOff = tradeOff,
                profile = profile,
                overlay = overlay,
                forbiddenDescentLiftEntityIds = endpoints.chainEntityIds
            ) ?: continue

            val built = RouteStepBuilder.buildRoute(
                graph = graph,
                tradeOff = tradeOff,
                destinationLabel = destination.label,
                segments = combined,
                fallbackEndPoint = com.malamute.ski.graph.GeoPoint(baseNode.lat, baseNode.lon),
                profile = profile,
                overlay = overlay
            )
            val key = built.semanticRouteSignature
            val existing = routesBySemanticKey[key]
            if (existing == null) {
                routesBySemanticKey[key] = built.copy(matchedTradeOffs = listOf(tradeOff))
                orderedKeys.add(key)
            } else {
                val mergedMatched = (existing.matchedTradeOffs + tradeOff).distinct()
                routesBySemanticKey[key] = existing.copy(matchedTradeOffs = mergedMatched)
            }
        }
        val routes = orderedKeys.mapNotNull { routesBySemanticKey[it] }
        if (routes.isEmpty()) {
            return RouteSearchResult(
                routes = emptyList(),
                failureReason = diagnoseEmptyLiftLapReason(
                    graph = graph,
                    origin = origin,
                    destination = destination,
                    endpoints = endpoints,
                    leg1Split = leg1Split,
                    leg2Split = leg2Split,
                    profile = profile,
                    overlay = overlay
                )
            )
        }
        return RouteSearchResult(routes = routes)
    }

    private fun solveLapCompositeForStrategy(
        graph: SkiGraph,
        leg1Split: SplitGraphQuery,
        leg2Split: SplitGraphQuery,
        tradeOff: RouteTradeOff,
        profile: RiderProfile,
        overlay: GraphOverlay,
        forbiddenDescentLiftEntityIds: Set<String>
    ): List<TraversedSegment>? {
        val summitIdx = leg1Split.destNodeIndexExact
        val alreadyAtSummit = summitIdx != null && leg1Split.originNodeIndexExact == summitIdx

        if (tradeOff == RouteTradeOff.EASIER) {
            val candidateCaps = DifficultyTier.selectableFor(graph.manifest.grading_system)
                .filter { it.rank <= profile.maxDifficulty.rank }
                .sortedBy { it.rank }
            for (cap in candidateCaps) {
                val capped = profile.copy(maxDifficulty = cap)
                val leg1 = if (alreadyAtSummit) {
                    emptyList()
                } else {
                    solveSingleStrategy(graph, leg1Split, RouteTradeOff.EASIER, capped, overlay) ?: continue
                }
                val leg2 = solveSingleStrategy(
                    graph,
                    leg2Split,
                    RouteTradeOff.EASIER,
                    capped,
                    overlay,
                    forbiddenLiftEntityIds = forbiddenDescentLiftEntityIds
                ) ?: continue
                return leg1 + leg2
            }
        }

        val leg1 = if (alreadyAtSummit) {
            emptyList()
        } else {
            solveSingleStrategy(graph, leg1Split, tradeOff, profile, overlay) ?: return null
        }
        val leg2 = solveSingleStrategy(
            graph,
            leg2Split,
            tradeOff,
            profile,
            overlay,
            forbiddenLiftEntityIds = forbiddenDescentLiftEntityIds
        ) ?: return null
        return leg1 + leg2
    }

    private fun diagnoseEmptyLiftLapReason(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination.LiftLapTarget,
        endpoints: VirtualEdgeSplitter.LiftLapEndpoints,
        leg1Split: SplitGraphQuery,
        leg2Split: SplitGraphQuery,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): String {
        val uncappedProfile = profile.copy(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        if (profile.maxDifficulty != DifficultyTier.DOUBLE_BLACK &&
            solveLapCompositeForStrategy(
                graph, leg1Split, leg2Split, RouteTradeOff.FASTEST, uncappedProfile, overlay, endpoints.chainEntityIds
            ) != null
        ) {
            val effectiveCap = if (profile.maxDifficulty == DifficultyTier.RED &&
                graph.manifest.grading_system == GradingSystem.NA
            ) {
                DifficultyTier.BLUE
            } else {
                profile.maxDifficulty
            }
            return "No open route within ${effectiveCap.displayLabel} difficulty cap"
        }

        if (overlay.avoidedEntityIds.isNotEmpty()) {
            val noAvoidsOverlay = overlay.withoutAllAvoided()
            val blockedAfter = endpoints.chainEntityIds.any { noAvoidsOverlay.isBlocked(it) }
            if (!blockedAfter) {
                val s1 = VirtualEdgeSplitter.prepareSplitQueryToNodeIndex(
                    graph, origin, endpoints.summitNodeIndex, destination.label, noAvoidsOverlay
                )
                val s2 = VirtualEdgeSplitter.prepareSplitQueryToNodeIndex(
                    graph, RouteOrigin.GraphNodeOrigin(graph.nodes[endpoints.summitNodeIndex].nodeId),
                    endpoints.baseNodeIndex, destination.label, noAvoidsOverlay
                )
                if (s1.failureReason == null && s2.failureReason == null) {
                    if (solveLapCompositeForStrategy(
                            graph, s1, s2, RouteTradeOff.FASTEST, profile, noAvoidsOverlay, endpoints.chainEntityIds
                        ) != null ||
                        (profile.maxDifficulty != DifficultyTier.DOUBLE_BLACK &&
                            solveLapCompositeForStrategy(
                                graph, s1, s2, RouteTradeOff.FASTEST, uncappedProfile, noAvoidsOverlay, endpoints.chainEntityIds
                            ) != null)
                    ) {
                        return "No open route with current avoided runs"
                    }
                }
            }
        }

        if (overlay.liveClosedEntityIds.isNotEmpty()) {
            val clearOverlay = GraphOverlay()
            val s1 = VirtualEdgeSplitter.prepareSplitQueryToNodeIndex(
                graph, origin, endpoints.summitNodeIndex, destination.label, clearOverlay
            )
            val s2 = VirtualEdgeSplitter.prepareSplitQueryToNodeIndex(
                graph, RouteOrigin.GraphNodeOrigin(graph.nodes[endpoints.summitNodeIndex].nodeId),
                endpoints.baseNodeIndex, destination.label, clearOverlay
            )
            if (s1.failureReason == null && s2.failureReason == null) {
                if (solveLapCompositeForStrategy(
                        graph, s1, s2, RouteTradeOff.FASTEST, profile, clearOverlay, endpoints.chainEntityIds
                    ) != null ||
                    (profile.maxDifficulty != DifficultyTier.DOUBLE_BLACK &&
                        solveLapCompositeForStrategy(
                            graph, s1, s2, RouteTradeOff.FASTEST, uncappedProfile, clearOverlay, endpoints.chainEntityIds
                        ) != null)
                ) {
                    return "No open route due to resort closures"
                }
            }
        }

        val label = destination.label.ifBlank { "destination" }
        return "No connected route available to $label"
    }

    private fun diagnoseEmptyRouteReason(
        graph: SkiGraph,
        origin: RouteOrigin,
        destination: RouteDestination,
        split: SplitGraphQuery,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): String {
        val uncappedProfile = profile.copy(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        if (profile.maxDifficulty != DifficultyTier.DOUBLE_BLACK &&
            solveSingleStrategy(graph, split, RouteTradeOff.FASTEST, uncappedProfile, overlay) != null
        ) {
            val effectiveCap = if (profile.maxDifficulty == DifficultyTier.RED &&
                graph.manifest.grading_system == GradingSystem.NA
            ) {
                DifficultyTier.BLUE
            } else {
                profile.maxDifficulty
            }
            return "No open route within ${effectiveCap.displayLabel} difficulty cap"
        }

        if (overlay.avoidedEntityIds.isNotEmpty()) {
            val noAvoidsOverlay = overlay.withoutAllAvoided()
            val noAvoidsSplit = VirtualEdgeSplitter.prepareSplitQuery(graph, origin, destination, noAvoidsOverlay)
            if (noAvoidsSplit.failureReason == null) {
                if (solveSingleStrategy(graph, noAvoidsSplit, RouteTradeOff.FASTEST, profile, noAvoidsOverlay) != null ||
                    (profile.maxDifficulty != DifficultyTier.DOUBLE_BLACK &&
                        solveSingleStrategy(graph, noAvoidsSplit, RouteTradeOff.FASTEST, uncappedProfile, noAvoidsOverlay) != null)
                ) {
                    return "No open route with current avoided runs"
                }
            }
        }

        if (overlay.liveClosedEntityIds.isNotEmpty()) {
            val clearOverlay = GraphOverlay()
            val clearSplit = VirtualEdgeSplitter.prepareSplitQuery(graph, origin, destination, clearOverlay)
            if (clearSplit.failureReason == null) {
                if (solveSingleStrategy(graph, clearSplit, RouteTradeOff.FASTEST, profile, clearOverlay) != null ||
                    (profile.maxDifficulty != DifficultyTier.DOUBLE_BLACK &&
                        solveSingleStrategy(graph, clearSplit, RouteTradeOff.FASTEST, uncappedProfile, clearOverlay) != null)
                ) {
                    return "No open route due to resort closures"
                }
            }
        }

        val label = split.destLabel.ifBlank { "destination" }
        return "No connected route available to $label"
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
                        tradeOff == RouteTradeOff.FEWEST_LIFTS && profile.avoidCatwalks -> 4.5
                        tradeOff == RouteTradeOff.FEWEST_LIFTS -> 3.0
                        profile.avoidCatwalks -> 2.5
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
            if (profile.avoidMoguls && edge.isMogul) {
                mult *= 4.0
            }
            if (profile.avoidGlades && edge.isGladed) {
                mult *= 4.0
            }
        }

        if (edge.isSurfaceLift) {
            val surfMult = when {
                tradeOff == RouteTradeOff.FEWEST_LIFTS -> 6.0
                profile.avoidSurfaceLifts -> 5.0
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
        forcedMidLiftEntityIds: Set<String>,
        forbiddenLiftEntityIds: Set<String> = emptySet()
    ): Boolean {
        if (forbiddenLiftEntityIds.isNotEmpty() &&
            edge.edgeKind.isLiftFamily &&
            edge.logicalEntityId in forbiddenLiftEntityIds
        ) {
            return false
        }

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

    private data class TransitionAdjustment(
        val nextMode: Int,
        val penaltyCostS: Double
    )

    private fun computeTransitionAdjustment(
        graph: SkiGraph,
        prevEdge: GraphEdge?,
        uMode: Int,
        edge: GraphEdge,
        eleDeltaM: Double = edge.eleDeltaM,
        isExactDest: Boolean = false
    ): TransitionAdjustment {
        val prevWasAlight = prevEdge?.edgeKind == EdgeKind.LIFT_ALIGHT
        return when {
            edge.edgeKind == EdgeKind.RUN || edge.edgeKind == EdgeKind.BOWL_EDGE -> {
                val clipIn = if (uMode == MODE_WALK && !prevWasAlight) CLIP_IN_PENALTY_S else 0.0
                val switchPenalty = if (prevEdge != null &&
                    (prevEdge.edgeKind == EdgeKind.RUN || prevEdge.edgeKind == EdgeKind.BOWL_EDGE) &&
                    !RouteStepBuilder.isUnnamedEntity(prevEdge.name) &&
                    !RouteStepBuilder.isUnnamedEntity(edge.name) &&
                    !prevEdge.name.equals(edge.name, ignoreCase = true)
                ) {
                    RUN_SWITCH_PENALTY_S
                } else {
                    0.0
                }
                TransitionAdjustment(MODE_SKI, clipIn + switchPenalty)
            }

            edge.edgeKind == EdgeKind.WALK_CONNECTOR -> {
                val isLiftUnloadApron = prevWasAlight &&
                    edge.logicalEntityId.startsWith("walk:") &&
                    edge.lengthM < LIFT_APRON_MAX_LEN_M &&
                    eleDeltaM <= 0.5
                val nextMode = if (isLiftUnloadApron) MODE_SKI else MODE_WALK
                val toKind = graph.nodes.getOrNull(edge.toIndex)?.kind
                val boardingOrArrivingPoi = edge.isPoiWalk ||
                    toKind == NodeKind.POI ||
                    toKind == NodeKind.GROUND_STATION ||
                    toKind == NodeKind.HUB_PLAZA ||
                    isExactDest
                val unclip = if (uMode == MODE_SKI && nextMode == MODE_WALK && !boardingOrArrivingPoi && !prevWasAlight) {
                    UNCLIP_PENALTY_S
                } else {
                    0.0
                }
                val uphill = if (eleDeltaM > 0.5) UPHILL_WALK_PENALTY_PER_M_S * eleDeltaM else 0.0
                TransitionAdjustment(nextMode, unclip + uphill)
            }

            else -> TransitionAdjustment(MODE_SKI, 0.0)
        }
    }

    private fun solveSingleStrategy(
        graph: SkiGraph,
        split: SplitGraphQuery,
        tradeOff: RouteTradeOff,
        profile: RiderProfile,
        overlay: GraphOverlay,
        forbiddenLiftEntityIds: Set<String> = emptySet()
    ): List<TraversedSegment>? {
        val nCount = graph.nodeCount
        if (nCount == 0) return null

        // Check direct same-edge / same-bowl virtual paths first as candidate baseline
        var bestDirectCost = Double.POSITIVE_INFINITY
        var bestDirectEdge: DirectVirtualEdge? = null
        for (de in split.directEdges) {
            if (!isEdgePermitted(graph, de.baseEdge, profile, overlay, null, emptySet(), forbiddenLiftEntityIds)) continue
            val (_, baseCost) = computeEdgeEtaAndCost(
                graph,
                de.baseEdge,
                tradeOff,
                profile,
                overlay,
                overrideDurationS = de.durationS
            )
            val uphillWalk = if (de.baseEdge.edgeKind == EdgeKind.WALK_CONNECTOR && de.eleDeltaM > 0.5) {
                UPHILL_WALK_PENALTY_PER_M_S * de.eleDeltaM
            } else {
                0.0
            }
            val totalCost = baseCost + de.snapPenaltyCostS + uphillWalk
            if (totalCost < bestDirectCost) {
                bestDirectCost = totalCost
                bestDirectEdge = de
            }
        }

        // Handle exact node origin == exact node dest
        if (split.originNodeIndexExact != null && split.isExactDestNode(split.originNodeIndexExact)) {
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
        val poiEntryNodesForDest = HashSet<Int>()
        if (split.destNodeIndexExact != null) {
            val dIdx = split.destNodeIndexExact
            if (graph.nodes.getOrNull(dIdx)?.kind == NodeKind.POI && dIdx in graph.incomingEdgeIndices.indices) {
                for (ei in graph.incomingEdgeIndices[dIdx]) {
                    val e = graph.edges[ei]
                    if (e.isPoiWalk && e.fromIndex >= 0) {
                        poiEntryNodesForDest.add(e.fromIndex)
                    }
                }
            }
        }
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
            val rawDist = GeoMath.haversineMeters(n.lat, n.lon, split.destPoint.lat, split.destPoint.lon)
            val rawH = max(0.0, rawDist - split.destGoalRadiusM) / vMax
            val slack = rawH - costS
            if (slack > maxDestHeuristicSlackS) maxDestHeuristicSlackS = slack
        }

        // 2-mode A* state space: state = nodeIdx * 2 + modeBit (0 = MODE_SKI, 1 = MODE_WALK)
        val totalStates = nCount * 2
        val gScore = DoubleArray(totalStates)
        Arrays.fill(gScore, Double.POSITIVE_INFINITY)
        val cameFromState = IntArray(totalStates)
        Arrays.fill(cameFromState, -1)
        val cameFromEdge = IntArray(totalStates)
        Arrays.fill(cameFromEdge, -1) // -1 = root/unset, -2 = from V_ORIG virtual edge
        val closed = BooleanArray(totalStates)
        val originEdgeForState = HashMap<Int, OutgoingVirtualEdge>()

        val heap = IntDoubleMinHeap(256)

        fun heuristic(nodeIdx: Int): Double {
            if (split.isExactDestNode(nodeIdx)) return 0.0
            val n = graph.nodes[nodeIdx]
            val rawDist = GeoMath.haversineMeters(n.lat, n.lon, split.destPoint.lat, split.destPoint.lon)
            val distM = max(0.0, rawDist - split.destGoalRadiusM)
            val h = distM / vMax
            return max(0.0, h - maxDestHeuristicSlackS)
        }

        // Seed A* from exact origin node or virtual outgoing edges
        if (split.originNodeIndexExact != null) {
            val sIdx = split.originNodeIndexExact
            val startMode = when (graph.nodes[sIdx].kind) {
                NodeKind.POI, NodeKind.HUB_PLAZA, NodeKind.GROUND_STATION -> MODE_WALK
                else -> MODE_SKI
            }
            val startState = sIdx * 2 + startMode
            gScore[startState] = 0.0
            heap.push(startState, heuristic(sIdx))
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
                val ovMode = if (!ov.isMidLiftRoot && ov.baseEdge.edgeKind == EdgeKind.WALK_CONNECTOR) {
                    MODE_WALK
                } else {
                    MODE_SKI
                }
                val uphillWalk = if (ov.baseEdge.edgeKind == EdgeKind.WALK_CONNECTOR && ov.eleDeltaM > 0.5) {
                    UPHILL_WALK_PENALTY_PER_M_S * ov.eleDeltaM
                } else {
                    0.0
                }
                val cost = baseCost + ov.snapPenaltyCostS + uphillWalk
                val toIdx = ov.toNodeIndex
                val toState = toIdx * 2 + ovMode
                if (cost < gScore[toState]) {
                    gScore[toState] = cost
                    cameFromState[toState] = -1
                    cameFromEdge[toState] = -2
                    originEdgeForState[toState] = ov
                    heap.push(toState, cost + heuristic(toIdx))
                }
            }
        }

        var bestGoalCost = bestDirectCost
        var bestGoalState = -1
        var bestGoalIncomingEdge: IncomingVirtualEdge? = null
        var goalReachedViaDirect = bestDirectEdge != null

        while (!heap.isEmpty) {
            val fTop = heap.peekPriority()
            if (fTop >= bestGoalCost) break

            val uState = heap.popNode()
            if (closed[uState]) continue
            closed[uState] = true
            val u = uState ushr 1
            val uMode = uState and 1
            val gU = gScore[uState]
            val prevEi = cameFromEdge[uState]
            val prevEdge: GraphEdge? = when {
                prevEi >= 0 -> graph.edges[prevEi]
                prevEi == -2 -> originEdgeForState[uState]?.baseEdge
                else -> null
            }

            // Check goal completion at exact node or via incoming virtual edges
            if (split.isExactDestNode(u)) {
                if (gU < bestGoalCost) {
                    bestGoalCost = gU
                    bestGoalState = uState
                    bestGoalIncomingEdge = null
                    goalReachedViaDirect = false
                }
                break
            }

            incomingByNode[u]?.let { inEdges ->
                for (iv in inEdges) {
                    val (_, ivBaseCost) = computeEdgeEtaAndCost(
                        graph,
                        iv.baseEdge,
                        tradeOff,
                        profile,
                        overlay,
                        overrideDurationS = iv.durationS
                    )
                    val adj = computeTransitionAdjustment(
                        graph = graph,
                        prevEdge = prevEdge,
                        uMode = uMode,
                        edge = iv.baseEdge,
                        eleDeltaM = iv.eleDeltaM,
                        isExactDest = false
                    )
                    val total = gU + ivBaseCost + adj.penaltyCostS
                    if (total < bestGoalCost) {
                        bestGoalCost = total
                        bestGoalState = uState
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
                if (v < 0) continue
                if (edge.edgeKind == EdgeKind.WALK_CONNECTOR &&
                    prevEdge?.edgeKind == EdgeKind.WALK_CONNECTOR &&
                    v == prevEdge.fromIndex
                ) {
                    continue
                }
                if (!isEdgePermitted(
                        graph,
                        edge,
                        profile,
                        overlay,
                        split.forcedMidLiftCabinNodeIdx,
                        split.forcedMidLiftEntityIds,
                        forbiddenLiftEntityIds
                    )
                ) {
                    continue
                }
                val adj = computeTransitionAdjustment(
                    graph = graph,
                    prevEdge = prevEdge,
                    uMode = uMode,
                    edge = edge,
                    eleDeltaM = edge.eleDeltaM,
                    isExactDest = split.isExactDestNode(v) || v in poiEntryNodesForDest
                )
                val vState = v * 2 + adj.nextMode
                if (closed[vState]) continue
                val (_, edgeCost) = computeEdgeEtaAndCost(graph, edge, tradeOff, profile, overlay)
                val tentativeG = gU + edgeCost + adj.penaltyCostS
                if (tentativeG < gScore[vState]) {
                    gScore[vState] = tentativeG
                    cameFromState[vState] = uState
                    cameFromEdge[vState] = ei
                    heap.push(vState, tentativeG + heuristic(v))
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

        if (bestGoalState < 0) return null

        // Reconstruct path backwards
        val reversedGraphSegments = ArrayList<TraversedSegment>()
        var cur = bestGoalState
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
            cur = cameFromState[cur]
        }

        val fullSegments = ArrayList<TraversedSegment>(reversedGraphSegments.size + 2)
        originEdgeForState[cur]?.let { ov ->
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
