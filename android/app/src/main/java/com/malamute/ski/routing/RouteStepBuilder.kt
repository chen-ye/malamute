package com.malamute.ski.routing

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.isSyntheticEntityId
import com.malamute.ski.graph.isUnnamedSkiEntity
import com.malamute.ski.pack.GradingSystem
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class TraversedSegment(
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
    val lengthM: Double,
    val etaDurationS: Double,
    val liftWaitS: Double,
    val eleDeltaM: Double,
    val isSurfaceLift: Boolean,
    val coords: List<GeoPoint>
)

object RouteStepBuilder {
    private const val COMPETING_FORK_MARGIN_DEG = 20.0
    private const val INTER_RUN_DIVERGE_MAX_ANGLE_DEG = 75.0
    private const val NEARBY_FORK_DEDUP_METERS = 150.0
    private const val LOOKAHEAD_MAX_STEPS = 3
    private const val LOOKAHEAD_MAX_DIST_M = 400.0
    private const val LIFT_APRON_FOLD_MAX_M = 35.0
    private const val HUB_SLIVER_MAX_M = 35.0

    private fun isSyntheticSegmentEntity(logicalEntityId: String): Boolean =
        isSyntheticEntityId(logicalEntityId)

    fun isUnnamedEntity(name: String): Boolean = isUnnamedSkiEntity(name)

    fun formatEntityDisplayName(
        name: String,
        difficulty: RawDifficulty,
        isLift: Boolean,
        gradingSystem: GradingSystem,
        isWalk: Boolean = difficulty == RawDifficulty.WALK,
        lookaheadTargetName: String? = null
    ): String {
        val trimmed = name.trim()
        if (!isUnnamedEntity(trimmed)) return trimmed
        if (!lookaheadTargetName.isNullOrBlank() && !isUnnamedEntity(lookaheadTargetName)) {
            return "Toward ${lookaheadTargetName.trim()}"
        }
        return when {
            isLift -> "Ski Lift"
            isWalk -> "Connector"
            else -> "${difficulty.toRiderTier(gradingSystem).displayLabel} Run"
        }
    }

    fun formatStepDisplayName(
        step: SkiRouteStep,
        gradingSystem: GradingSystem,
        includeLookahead: Boolean = true
    ): String {
        if (step.kind == StepKind.ARRIVE) {
            return step.name.trim().ifBlank { "Arrive" }
        }
        if (step.kind == StepKind.WALK) {
            val target = step.maneuver.nextTitle?.trim()?.takeUnless { isUnnamedEntity(it) }
                ?: step.lookahead?.targetName?.trim()?.takeUnless { isUnnamedEntity(it) }
            val isHubPlazaWalk = step.logicalEntityIds.any {
                it.startsWith("plaza:") || it.startsWith("walk:")
            } || step.name.trim() in setOf("Plaza", "Lift Plaza")
            val endsAtPoiWalk = step.logicalEntityIds.lastOrNull()?.startsWith("poi_walk:") == true
            if (step.maneuver.type == SkiManeuverType.ARRIVE) {
                if (isHubPlazaWalk && !endsAtPoiWalk && !target.isNullOrBlank()) {
                    return "Walk across plaza toward $target"
                }
                val dest = step.maneuver.nextTitle?.trim()?.takeUnless { isUnnamedEntity(it) }
                    ?: step.name.trim().takeUnless { isUnnamedEntity(it) }
                if (!dest.isNullOrBlank() && !dest.equals("Pinned Location", ignoreCase = true)) {
                    return "Walk to $dest"
                }
            }
            if (!target.isNullOrBlank()) {
                if (isHubPlazaWalk) {
                    return "Walk across plaza toward $target"
                }
                if (includeLookahead || step.logicalEntityIds.any { it.startsWith("footway:") }) {
                    return if (includeLookahead) "Toward $target" else "Walk toward $target"
                }
            }
            if (!isUnnamedEntity(step.name)) {
                return step.name.trim()
            }
            return "Connector"
        }
        return formatEntityDisplayName(
            name = step.name,
            difficulty = step.difficulty,
            isLift = step.kind == StepKind.LIFT,
            gradingSystem = gradingSystem,
            isWalk = false,
            lookaheadTargetName = if (includeLookahead) step.lookahead?.targetName else null
        )
    }

    fun formatDivergingIntersectionText(branches: List<DivergingBranch>): String? {
        val named = branches
            .filter { !isUnnamedEntity(it.name) }
            .distinctBy { it.name.trim().lowercase() }
            .take(2)
        if (named.isEmpty()) return null
        if (named.size == 1) {
            val b = named[0]
            val cleanName = b.name.trim()
            return when (b.side) {
                BranchSide.LEFT -> "Past $cleanName (left)"
                BranchSide.RIGHT -> "Past $cleanName (right)"
                BranchSide.AHEAD -> "Past $cleanName"
            }
        }
        return "Past ${named[0].name.trim()}, ${named[1].name.trim()}"
    }

    private class PendingStep(
        var kind: StepKind,
        val segments: MutableList<TraversedSegment>,
        var name: String,
        var pisteRef: String,
        var difficulty: RawDifficulty,
        var distanceMeters: Double,
        var durationSeconds: Double,
        var eleDeltaMeters: Double,
        var liftWaitSeconds: Double,
        var liftRideSeconds: Double,
        var isSurfaceLift: Boolean,
        val upcomingCabinNodeIds: MutableList<Long>,
        var splitAtFork: Boolean = false,
        var forkedFromEntityIds: Set<String> = emptySet()
    ) {
        fun buildGeometry(): List<GeoPoint> {
            val out = ArrayList<GeoPoint>()
            for (seg in segments) {
                for (pt in seg.coords) {
                    if (out.isEmpty() || out.last() != pt) {
                        out.add(pt)
                    }
                }
            }
            if (out.size == 1) out.add(out[0])
            return out
        }
    }

    fun buildRoute(
        graph: SkiGraph,
        tradeOff: RouteTradeOff,
        destinationLabel: String,
        segments: List<TraversedSegment>,
        fallbackEndPoint: GeoPoint,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): SkiRoute {
        val pendingSteps = ArrayList<PendingStep>()
        var pendingBoardWaitS = 0.0
        var pendingBoardTotalS = 0.0
        var pendingBoardEntityId: String? = null
        var liftCount = 0

        var idx = 0
        while (idx < segments.size) {
            val seg = segments[idx]
            when (seg.edgeKind) {
                EdgeKind.LIFT_BOARD -> {
                    liftCount++
                    pendingBoardWaitS += seg.liftWaitS
                    pendingBoardTotalS += seg.etaDurationS
                    pendingBoardEntityId = seg.logicalEntityId
                    idx++
                }

                EdgeKind.LIFT_ALIGHT -> {
                    // Zero-length alight gadget absorbed into preceding lift step if present
                    val last = pendingSteps.lastOrNull()
                    if (last != null && last.kind == StepKind.LIFT) {
                        last.durationSeconds += seg.etaDurationS
                        last.segments.add(seg)
                    }
                    idx++
                }

                EdgeKind.LIFT_STAY_ON -> {
                    val last = pendingSteps.lastOrNull()
                    if (last != null && last.kind == StepKind.LIFT) {
                        last.durationSeconds += seg.etaDurationS
                        last.liftRideSeconds += seg.etaDurationS
                        last.segments.add(seg)
                    }
                    idx++
                }

                EdgeKind.LIFT_RIDE -> {
                    val attachWait = if (pendingBoardEntityId == seg.logicalEntityId || pendingBoardTotalS > 0.0) {
                        val w = pendingBoardWaitS
                        val tot = pendingBoardTotalS
                        pendingBoardWaitS = 0.0
                        pendingBoardTotalS = 0.0
                        pendingBoardEntityId = null
                        w to tot
                    } else {
                        0.0 to 0.0
                    }

                    val prev = pendingSteps.lastOrNull()
                    val bridgedByStayOn = prev != null &&
                        prev.kind == StepKind.LIFT &&
                        prev.segments.lastOrNull()?.edgeKind == EdgeKind.LIFT_STAY_ON

                    if (bridgedByStayOn) {
                        prev.segments.add(seg)
                        prev.distanceMeters += seg.lengthM
                        prev.durationSeconds += seg.etaDurationS + attachWait.second
                        prev.liftWaitSeconds += attachWait.first
                        prev.liftRideSeconds += seg.etaDurationS
                        prev.eleDeltaMeters += seg.eleDeltaM
                        prev.upcomingCabinNodeIds.add(seg.toNode)
                        if (seg.name.isNotBlank() && !isUnnamedEntity(seg.name) && !prev.name.contains(seg.name)) {
                            prev.name = "${prev.name} → ${seg.name}"
                        }
                    } else {
                        pendingSteps.add(
                            PendingStep(
                                kind = StepKind.LIFT,
                                segments = mutableListOf(seg),
                                name = seg.name,
                                pisteRef = seg.pisteRef,
                                difficulty = seg.difficulty,
                                distanceMeters = seg.lengthM,
                                durationSeconds = seg.etaDurationS + attachWait.second,
                                eleDeltaMeters = seg.eleDeltaM,
                                liftWaitSeconds = attachWait.first,
                                liftRideSeconds = seg.etaDurationS,
                                isSurfaceLift = seg.isSurfaceLift,
                                upcomingCabinNodeIds = mutableListOf(seg.toNode)
                            )
                        )
                    }
                    idx++
                }

                EdgeKind.RUN, EdgeKind.BOWL_EDGE, EdgeKind.WALK_CONNECTOR -> {
                    // Flush any leftover board time if path somehow terminated right after boarding
                    pendingBoardWaitS = 0.0
                    pendingBoardTotalS = 0.0
                    pendingBoardEntityId = null

                    val targetKind = stepKindFor(seg.edgeKind)
                    val prev = pendingSteps.lastOrNull()
                    var splitReasonFork = false
                    var splitForkEntityIds: Set<String> = emptySet()
                    val shouldCoalesce = if (prev != null && prev.kind == targetKind && prev.segments.isNotEmpty()) {
                        if (targetKind == StepKind.WALK) {
                            true
                        } else {
                            val prevSeg = prev.segments.last()
                            val coalesceCheck = evaluateCoalesce(graph, prevSeg, seg, profile, overlay)
                            when {
                                coalesceCheck.canCoalesce -> true
                                prev.splitAtFork &&
                                    prev.distanceMeters <= NEARBY_FORK_DEDUP_METERS &&
                                    coalesceCheck.blockedByCompetingFork &&
                                    coalesceCheck.forkEntityIds.isNotEmpty() &&
                                    coalesceCheck.forkEntityIds.all { it in prev.forkedFromEntityIds } -> true
                                else -> {
                                    splitReasonFork = coalesceCheck.blockedByCompetingFork
                                    splitForkEntityIds = coalesceCheck.forkEntityIds
                                    false
                                }
                            }
                        }
                    } else {
                        false
                    }

                    if (shouldCoalesce && prev != null) {
                        prev.segments.add(seg)
                        prev.distanceMeters += seg.lengthM
                        prev.durationSeconds += seg.etaDurationS
                        prev.eleDeltaMeters += seg.eleDeltaM
                        if ((seg.edgeKind == EdgeKind.RUN || seg.edgeKind == EdgeKind.BOWL_EDGE) &&
                            seg.difficulty.severityRank > prev.difficulty.severityRank
                        ) {
                            prev.difficulty = seg.difficulty
                        }
                        if (!isUnnamedEntity(seg.name) &&
                            (isUnnamedEntity(prev.name) || seg.logicalEntityId.startsWith("poi_walk:"))
                        ) {
                            prev.name = seg.name
                        }
                    } else {
                        pendingSteps.add(
                            PendingStep(
                                kind = targetKind,
                                segments = mutableListOf(seg),
                                name = seg.name,
                                pisteRef = seg.pisteRef,
                                difficulty = seg.difficulty,
                                distanceMeters = seg.lengthM,
                                durationSeconds = seg.etaDurationS,
                                eleDeltaMeters = seg.eleDeltaM,
                                liftWaitSeconds = 0.0,
                                liftRideSeconds = 0.0,
                                isSurfaceLift = false,
                                upcomingCabinNodeIds = mutableListOf(),
                                splitAtFork = splitReasonFork,
                                forkedFromEntityIds = splitForkEntityIds
                            )
                        )
                    }
                    idx++
                }
            }
        }

        // Absorb short < 40 m synthetic WALK_CONNECTOR steps (snap:*, walk:*) into adjacent
        // RUN/BOWL/LIFT steps and re-evaluate coalescing across bridged RUN segments.
        val normalizedSteps = normalizePendingSteps(graph, pendingSteps, profile, overlay)

        // Build geometry per pending step
        val stepGeoms = normalizedSteps.map { it.buildGeometry() }
        val endPoint = stepGeoms.lastOrNull()?.lastOrNull() ?: fallbackEndPoint

        val builtTravelSteps = ArrayList<SkiRouteStep>(normalizedSteps.size)
        for (i in normalizedSteps.indices) {
            val cur = normalizedSteps[i]
            val curGeom = stepGeoms[i]
            val bBefore = realEndBearing(cur, curGeom)
            val maneuver = if (i == normalizedSteps.lastIndex) {
                SkiManeuver(
                    type = if (cur.kind == StepKind.LIFT) SkiManeuverType.UNLOAD_LIFT else SkiManeuverType.ARRIVE,
                    modifier = SkiManeuverModifier.STRAIGHT,
                    turnAngleDeg = 0.0,
                    bearingBeforeDeg = bBefore,
                    bearingAfterDeg = bBefore,
                    nextTitle = destinationLabel,
                    nextDifficulty = null,
                    nextIsLift = false
                )
            } else {
                val nxt = normalizedSteps[i + 1]
                val nxtGeom = stepGeoms[i + 1]
                val bAfter = realStartBearing(nxt, nxtGeom)
                val signedTurn = GeoMath.signedAngleDiffDegrees(bBefore, bAfter)
                val modifier = classifyModifier(signedTurn)
                val curEntity = cur.segments.lastOrNull {
                    it.edgeKind != EdgeKind.WALK_CONNECTOR && !isSyntheticSegmentEntity(it.logicalEntityId)
                }?.logicalEntityId
                    ?: cur.segments.lastOrNull { it.edgeKind != EdgeKind.WALK_CONNECTOR }?.logicalEntityId
                    ?: cur.segments.lastOrNull()?.logicalEntityId.orEmpty()
                val nxtEntity = nxt.segments.firstOrNull {
                    it.edgeKind != EdgeKind.WALK_CONNECTOR && !isSyntheticSegmentEntity(it.logicalEntityId)
                }?.logicalEntityId
                    ?: nxt.segments.firstOrNull { it.edgeKind != EdgeKind.WALK_CONNECTOR }?.logicalEntityId
                    ?: nxt.segments.firstOrNull()?.logicalEntityId.orEmpty()
                val isSameRunContinuation = cur.kind == nxt.kind &&
                    (cur.kind == StepKind.RUN || cur.kind == StepKind.BOWL) &&
                    (curEntity == nxtEntity ||
                        (!isUnnamedEntity(cur.name) &&
                            cur.name.equals(nxt.name, ignoreCase = true) &&
                            cur.difficulty == nxt.difficulty))
                val diverged = if (cur.kind != StepKind.LIFT && nxt.kind != StepKind.LIFT) {
                    collectDivergingBranches(
                        graph = graph,
                        cur = cur,
                        nxt = nxt,
                        inBearing = bBefore,
                        outBearing = bAfter,
                        signedTurn = signedTurn,
                        isSameRunContinuation = isSameRunContinuation,
                        profile = profile,
                        overlay = overlay
                    )
                } else {
                    DivergingSummary(emptyList(), false)
                }
                val mType = when {
                    nxt.kind == StepKind.LIFT -> SkiManeuverType.BOARD_LIFT
                    cur.kind == StepKind.LIFT -> SkiManeuverType.UNLOAD_LIFT
                    nxt.splitAtFork && diverged.branches.isNotEmpty() && abs(signedTurn) < 35.0 -> SkiManeuverType.FORK
                    abs(signedTurn) < 20.0 -> SkiManeuverType.CONTINUE
                    else -> SkiManeuverType.TURN
                }
                SkiManeuver(
                    type = mType,
                    modifier = modifier,
                    turnAngleDeg = signedTurn,
                    bearingBeforeDeg = bBefore,
                    bearingAfterDeg = bAfter,
                    nextTitle = nxt.name,
                    nextDifficulty = nxt.difficulty,
                    nextIsLift = nxt.kind == StepKind.LIFT,
                    divergingBranches = diverged.branches,
                    isSameRunContinuation = isSameRunContinuation,
                    hasCompetingBranchWithin35Deg = diverged.hasCompetingWithin35Deg
                )
            }

            val stepId = UUID.randomUUID().toString()
            val annotations = List(curGeom.size) { stepId }
            val entityIds = cur.segments.map { it.logicalEntityId }.distinct()
            val primaryEntity = cur.segments.firstOrNull {
                !isSyntheticSegmentEntity(it.logicalEntityId)
            }?.logicalEntityId ?: cur.segments.first().logicalEntityId

            builtTravelSteps.add(
                SkiRouteStep(
                    stepId = stepId,
                    kind = cur.kind,
                    logicalEntityIds = entityIds,
                    primaryEntityId = primaryEntity,
                    name = cur.name,
                    pisteRef = cur.pisteRef,
                    difficulty = cur.difficulty,
                    distanceMeters = cur.distanceMeters,
                    durationSeconds = cur.durationSeconds,
                    eleDeltaMeters = cur.eleDeltaMeters,
                    geometry = curGeom,
                    annotationsPerVertex = annotations,
                    maneuver = maneuver,
                    lookahead = null,
                    liftWaitSeconds = cur.liftWaitSeconds,
                    liftRideSeconds = cur.liftRideSeconds,
                    isSurfaceLift = cur.isSurfaceLift,
                    upcomingCabinNodeIds = cur.upcomingCabinNodeIds.toList()
                )
            )
        }

        // Terminal Arrive step
        val arriveId = UUID.randomUUID().toString()
        val arriveGeom = listOf(endPoint)
        val lastRealEndBearing = if (normalizedSteps.isNotEmpty() && stepGeoms.isNotEmpty()) {
            realEndBearing(normalizedSteps.last(), stepGeoms.last())
        } else {
            0.0
        }
        val arriveStep = SkiRouteStep(
            stepId = arriveId,
            kind = StepKind.ARRIVE,
            logicalEntityIds = emptyList(),
            primaryEntityId = "arrive",
            name = destinationLabel,
            pisteRef = "",
            difficulty = RawDifficulty.WALK,
            distanceMeters = 0.0,
            durationSeconds = 0.0,
            eleDeltaMeters = 0.0,
            geometry = arriveGeom,
            annotationsPerVertex = listOf(arriveId),
            maneuver = SkiManeuver(
                type = SkiManeuverType.ARRIVE,
                modifier = SkiManeuverModifier.STRAIGHT,
                turnAngleDeg = 0.0,
                bearingBeforeDeg = lastRealEndBearing,
                bearingAfterDeg = lastRealEndBearing,
                nextTitle = destinationLabel,
                nextDifficulty = null,
                nextIsLift = false
            )
        )

        val allSteps = builtTravelSteps + arriveStep

        // Unnamed-trail lookahead (<= 3 steps AND <= 400 m)
        val enrichedSteps = allSteps.mapIndexed { i, step ->
            if (step.kind == StepKind.ARRIVE || i >= allSteps.lastIndex) {
                step
            } else {
                val nextStep = allSteps[i + 1]
                val needsLookahead = isUnnamedEntity(step.name) ||
                    (nextStep.kind != StepKind.ARRIVE && isUnnamedEntity(nextStep.name))
                if (!needsLookahead) {
                    step
                } else {
                    val lookahead = computeLookahead(allSteps, i)
                    step.copy(lookahead = lookahead)
                }
            }
        }

        // Aggregate route metrics & canonical signature
        val fullGeom = ArrayList<GeoPoint>()
        for (step in enrichedSteps) {
            if (step.kind == StepKind.ARRIVE) continue
            for (pt in step.geometry) {
                if (fullGeom.isEmpty() || fullGeom.last() != pt) {
                    fullGeom.add(pt)
                }
            }
        }
        if (fullGeom.isEmpty()) fullGeom.add(endPoint)

        val totalDurationS = enrichedSteps.sumOf { it.durationSeconds }
        val totalDistanceM = enrichedSteps.sumOf { it.distanceMeters }
        val verticalDropM = enrichedSteps
            .filter { it.kind == StepKind.RUN || it.kind == StepKind.BOWL }
            .sumOf { max(0.0, -it.eleDeltaMeters) }

        val skiSteps = enrichedSteps.filter { it.kind == StepKind.RUN || it.kind == StepKind.BOWL }
        val skiSegments = segments.filter { it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE }
        val rawMaxDiff = skiSegments.maxByOrNull { it.difficulty.severityRank }?.difficulty
            ?: skiSteps.maxByOrNull { it.difficulty.severityRank }?.difficulty
            ?: RawDifficulty.GREEN
        val maxTier = if (skiSegments.isNotEmpty()) {
            skiSegments
                .map { it.difficulty.toRiderTier(graph.manifest.grading_system) }
                .maxByOrNull { it.rank } ?: DifficultyTier.GREEN
        } else {
            skiSteps
                .map { it.difficulty.toRiderTier(graph.manifest.grading_system) }
                .maxByOrNull { it.rank } ?: DifficultyTier.GREEN
        }

        val signature = buildCanonicalSignature(graph, segments)
        val semanticSignature = buildSemanticSignature(graph, segments, signature)
        val ribbons = buildLegRibbons(enrichedSteps, graph.manifest.grading_system)
        val edgeIdsUsed = segments.map { it.edgeId }.filter { it > 0 }

        return SkiRoute(
            tradeOff = tradeOff,
            destinationLabel = destinationLabel,
            steps = enrichedSteps,
            geometry = fullGeom,
            canonicalEntitySignature = signature,
            totalDurationSeconds = totalDurationS,
            totalDistanceMeters = totalDistanceM,
            verticalDropMeters = verticalDropM,
            liftCount = liftCount,
            maxDifficulty = maxTier,
            rawMaxDifficulty = rawMaxDiff,
            legRibbons = ribbons,
            edgeIdsUsed = edgeIdsUsed,
            semanticRouteSignature = semanticSignature,
            matchedTradeOffs = listOf(tradeOff)
        )
    }

    private fun computeLookahead(steps: List<SkiRouteStep>, fromIndex: Int): LookaheadTarget? {
        var cumDistM = 0.0
        val maxJ = min(steps.lastIndex, fromIndex + LOOKAHEAD_MAX_STEPS)
        for (j in (fromIndex + 1)..maxJ) {
            if (cumDistM > LOOKAHEAD_MAX_DIST_M) break
            val cand = steps[j]
            val isNamedArrive = cand.kind == StepKind.ARRIVE &&
                cand.name.isNotBlank() &&
                !cand.name.equals("Pinned Location", ignoreCase = true)
            if ((cand.kind != StepKind.ARRIVE && !isUnnamedEntity(cand.name)) || isNamedArrive) {
                return LookaheadTarget(
                    targetName = cand.name,
                    targetDifficulty = if (cand.kind == StepKind.ARRIVE) null else cand.difficulty,
                    targetIsLift = cand.kind == StepKind.LIFT,
                    stepsAhead = j - fromIndex,
                    distanceMeters = cumDistM
                )
            }
            cumDistM += cand.distanceMeters
        }
        return null
    }

    private data class CoalesceEvaluation(
        val canCoalesce: Boolean,
        val blockedByCompetingFork: Boolean = false,
        val forkEntityIds: Set<String> = emptySet()
    )

    private data class CompetingCandidate(
        val edge: GraphEdge,
        val altBearing: Double,
        val inDiff: Double,
        val altTurn: Double
    )

    private data class DivergingSummary(
        val branches: List<DivergingBranch>,
        val hasCompetingWithin35Deg: Boolean
    )

    private fun isShortSyntheticConnectorStep(step: PendingStep): Boolean =
        (step.kind == StepKind.WALK || step.kind == StepKind.RUN) &&
            step.distanceMeters < 40.0 &&
            step.segments.all {
                it.logicalEntityId.startsWith("snap:") ||
                    it.logicalEntityId.startsWith("walk:") ||
                    it.logicalEntityId.startsWith("plaza:")
            }

    private fun appendPendingSegments(target: PendingStep, extra: PendingStep) {
        target.segments.addAll(extra.segments)
        target.distanceMeters += extra.distanceMeters
        target.durationSeconds += extra.durationSeconds
        target.eleDeltaMeters += extra.eleDeltaMeters
        if (target.kind == StepKind.RUN || target.kind == StepKind.BOWL) {
            val maxAddedDiff = extra.segments
                .filter { it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE }
                .maxByOrNull { it.difficulty.severityRank }
                ?.difficulty
            if (maxAddedDiff != null && maxAddedDiff.severityRank > target.difficulty.severityRank) {
                target.difficulty = maxAddedDiff
            }
        }
        if (target.kind != StepKind.LIFT && isUnnamedEntity(target.name) && !isUnnamedEntity(extra.name)) {
            target.name = extra.name
        }
    }

    private fun prependPendingSegments(target: PendingStep, prefix: PendingStep) {
        target.segments.addAll(0, prefix.segments)
        target.distanceMeters += prefix.distanceMeters
        target.durationSeconds += prefix.durationSeconds
        target.eleDeltaMeters += prefix.eleDeltaMeters
        if (target.kind == StepKind.RUN || target.kind == StepKind.BOWL) {
            val maxAddedDiff = prefix.segments
                .filter { it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE }
                .maxByOrNull { it.difficulty.severityRank }
                ?.difficulty
            if (maxAddedDiff != null && maxAddedDiff.severityRank > target.difficulty.severityRank) {
                target.difficulty = maxAddedDiff
            }
        }
    }

    private fun normalizePendingSteps(
        graph: SkiGraph,
        pendingSteps: List<PendingStep>,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): List<PendingStep> {
        if (pendingSteps.isEmpty()) return emptyList()
        val normalized = ArrayList<PendingStep>(pendingSteps.size)
        var pIdx = 0
        while (pIdx < pendingSteps.size) {
            val cur = pendingSteps[pIdx]
            if (isShortSyntheticConnectorStep(cur)) {
                val prev = normalized.lastOrNull()
                val next = pendingSteps.getOrNull(pIdx + 1)
                when {
                    prev != null && (prev.kind == StepKind.RUN || prev.kind == StepKind.BOWL) -> {
                        appendPendingSegments(prev, cur)
                        pIdx++
                        val afterBridge = pendingSteps.getOrNull(pIdx)
                        if (afterBridge != null && afterBridge.kind == prev.kind) {
                            val prevReal = prev.segments.lastOrNull {
                                (it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE) &&
                                    !isSyntheticSegmentEntity(it.logicalEntityId)
                            } ?: prev.segments.lastOrNull {
                                it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE
                            }
                            val nextReal = afterBridge.segments.firstOrNull {
                                (it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE) &&
                                    !isSyntheticSegmentEntity(it.logicalEntityId)
                            } ?: afterBridge.segments.firstOrNull {
                                it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE
                            }
                            if (prevReal != null && nextReal != null) {
                                val bridgeCoalesce = evaluateCoalesce(
                                    graph = graph,
                                    prev = prevReal,
                                    next = nextReal,
                                    profile = profile,
                                    overlay = overlay,
                                    bridgedViaConnector = true
                                )
                                val canMerge = bridgeCoalesce.canCoalesce || (
                                    prev.splitAtFork &&
                                        prev.distanceMeters <= NEARBY_FORK_DEDUP_METERS &&
                                        bridgeCoalesce.blockedByCompetingFork &&
                                        bridgeCoalesce.forkEntityIds.isNotEmpty() &&
                                        bridgeCoalesce.forkEntityIds.all { it in prev.forkedFromEntityIds }
                                    )
                                if (canMerge) {
                                    appendPendingSegments(prev, afterBridge)
                                    pIdx++
                                } else if (bridgeCoalesce.blockedByCompetingFork) {
                                    afterBridge.splitAtFork = true
                                    afterBridge.forkedFromEntityIds = bridgeCoalesce.forkEntityIds
                                }
                            }
                        }
                    }

                    prev != null && prev.kind == StepKind.LIFT && cur.kind == StepKind.WALK && cur.distanceMeters < LIFT_APRON_FOLD_MAX_M -> {
                        appendPendingSegments(prev, cur)
                        pIdx++
                    }

                    prev != null && prev.kind == StepKind.LIFT && next != null -> {
                        prependPendingSegments(next, cur)
                        pIdx++
                    }

                    prev != null && prev.kind == StepKind.LIFT -> {
                        appendPendingSegments(prev, cur)
                        pIdx++
                    }

                    next != null -> {
                        prependPendingSegments(next, cur)
                        pIdx++
                    }

                    else -> {
                        normalized.add(cur)
                        pIdx++
                    }
                }
            } else {
                val prev = normalized.lastOrNull()
                if (prev != null && prev.kind == cur.kind && (cur.kind == StepKind.RUN || cur.kind == StepKind.BOWL)) {
                    val prevReal = prev.segments.lastOrNull {
                        (it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE) &&
                            !isSyntheticSegmentEntity(it.logicalEntityId)
                    } ?: prev.segments.lastOrNull {
                        it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE
                    }
                    val curReal = cur.segments.firstOrNull {
                        (it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE) &&
                            !isSyntheticSegmentEntity(it.logicalEntityId)
                    } ?: cur.segments.firstOrNull {
                        it.edgeKind == EdgeKind.RUN || it.edgeKind == EdgeKind.BOWL_EDGE
                    }
                    if (prevReal != null && curReal != null) {
                        val bridged = prev.segments.lastOrNull() != prevReal || cur.segments.firstOrNull() != curReal
                        val check = evaluateCoalesce(
                            graph = graph,
                            prev = prevReal,
                            next = curReal,
                            profile = profile,
                            overlay = overlay,
                            bridgedViaConnector = bridged
                        )
                        val canMerge = check.canCoalesce || (
                            prev.splitAtFork &&
                                prev.distanceMeters <= NEARBY_FORK_DEDUP_METERS &&
                                check.blockedByCompetingFork &&
                                check.forkEntityIds.isNotEmpty() &&
                                check.forkEntityIds.all { it in prev.forkedFromEntityIds }
                            )
                        if (canMerge) {
                            appendPendingSegments(prev, cur)
                            pIdx++
                            continue
                        }
                    }
                }
                normalized.add(cur)
                pIdx++
            }
        }
        return normalized
    }

    private fun evaluateCoalesce(
        graph: SkiGraph,
        prev: TraversedSegment,
        next: TraversedSegment,
        profile: RiderProfile,
        overlay: GraphOverlay,
        bridgedViaConnector: Boolean = false
    ): CoalesceEvaluation {
        if (stepKindFor(prev.edgeKind) != stepKindFor(next.edgeKind)) {
            return CoalesceEvaluation(false)
        }
        val sameIdentity = prev.logicalEntityId == next.logicalEntityId ||
            (!isUnnamedEntity(prev.name) &&
                prev.name.equals(next.name, ignoreCase = true) &&
                prev.difficulty == next.difficulty)
        if (!sameIdentity) {
            return CoalesceEvaluation(false)
        }

        if (next.toNode == prev.fromNode) {
            return CoalesceEvaluation(false)
        }
        val inBearing = endBearing(prev.coords)
        val outBearing = startBearing(next.coords)
        val turnAngle = GeoMath.absAngleDiffDegrees(inBearing, outBearing)
        if (turnAngle >= 160.0) {
            return CoalesceEvaluation(false)
        }

        val currentNamedLower = next.name.trim().takeUnless { isUnnamedEntity(it) }?.lowercase()
            ?: prev.name.trim().takeUnless { isUnnamedEntity(it) }?.lowercase()

        // Collect all competing open outgoing named forks within +20 degrees at the shared node
        val primaryJunctionIdx = if (bridgedViaConnector && next.fromIndex >= 0) next.fromIndex else prev.toIndex
        val competingAlts = collectCompetingCandidatesAtJunction(
            graph = graph,
            junctionIdx = primaryJunctionIdx,
            prevFromNode = prev.fromNode,
            nextEdgeId = next.edgeId,
            nextEntityId = next.logicalEntityId,
            inBearing = inBearing,
            maxAltTurnDeg = turnAngle + COMPETING_FORK_MARGIN_DEG,
            profile = profile,
            overlay = overlay,
            excludedNamedLower = currentNamedLower
        ).toMutableList()
        if (bridgedViaConnector && prev.toIndex >= 0 && prev.toIndex != primaryJunctionIdx) {
            competingAlts += collectCompetingCandidatesAtJunction(
                graph = graph,
                junctionIdx = prev.toIndex,
                prevFromNode = prev.fromNode,
                nextEdgeId = next.edgeId,
                nextEntityId = next.logicalEntityId,
                inBearing = inBearing,
                maxAltTurnDeg = turnAngle + COMPETING_FORK_MARGIN_DEG,
                profile = profile,
                overlay = overlay,
                excludedNamedLower = currentNamedLower
            )
        }
        if (competingAlts.isNotEmpty()) {
            val forkEntityIds = competingAlts.mapNotNull { cand ->
                cand.edge.logicalEntityId.takeIf { it.isNotBlank() }
            }.toSet()
            return CoalesceEvaluation(
                canCoalesce = false,
                blockedByCompetingFork = true,
                forkEntityIds = forkEntityIds
            )
        }

        return CoalesceEvaluation(canCoalesce = true)
    }

    private fun collectCompetingCandidatesAtJunction(
        graph: SkiGraph,
        junctionIdx: Int,
        prevFromNode: Long,
        nextEdgeId: Long,
        nextEntityId: String,
        inBearing: Double,
        maxAltTurnDeg: Double,
        profile: RiderProfile,
        overlay: GraphOverlay,
        excludedNamedLower: String? = null
    ): List<CompetingCandidate> {
        if (junctionIdx !in graph.outgoingEdgeIndices.indices) return emptyList()
        val results = ArrayList<CompetingCandidate>()
        for (altIdx in graph.outgoingEdgeIndices[junctionIdx]) {
            val alt = graph.edges[altIdx]
            if (alt.edgeId == nextEdgeId) continue
            if (!alt.edgeKind.isSurface && alt.edgeKind != EdgeKind.LIFT_BOARD) continue
            if (alt.isPoiWalk || alt.isSyntheticConnector || alt.edgeKind == EdgeKind.WALK_CONNECTOR) continue
            if (isUnnamedEntity(alt.name)) continue
            if (excludedNamedLower != null && alt.name.trim().lowercase() == excludedNamedLower) continue
            if (alt.toNode == prevFromNode) continue
            if (overlay.isBlocked(alt.logicalEntityId)) continue
            if ((alt.edgeKind == EdgeKind.RUN || alt.edgeKind == EdgeKind.BOWL_EDGE) &&
                alt.difficulty.toRiderTier(graph.manifest.grading_system).rank > profile.maxDifficulty.rank
            ) {
                continue
            }
            if (alt.logicalEntityId == nextEntityId) continue

            val altBearing = resolveAltBearing(graph, alt) ?: continue
            val inDiff = GeoMath.signedAngleDiffDegrees(inBearing, altBearing)
            val altTurn = abs(inDiff)
            if (altTurn <= maxAltTurnDeg) {
                results.add(CompetingCandidate(alt, altBearing, inDiff, altTurn))
            }
        }
        return results
    }

    private fun collectDivergingBranches(
        graph: SkiGraph,
        cur: PendingStep,
        nxt: PendingStep,
        inBearing: Double,
        outBearing: Double,
        signedTurn: Double,
        isSameRunContinuation: Boolean,
        profile: RiderProfile,
        overlay: GraphOverlay
    ): DivergingSummary {
        val lastSeg = cur.segments.lastOrNull() ?: return DivergingSummary(emptyList(), false)
        val firstNxtSeg = nxt.segments.firstOrNull {
            it.edgeKind != EdgeKind.WALK_CONNECTOR && !isSyntheticSegmentEntity(it.logicalEntityId)
        }
            ?: nxt.segments.firstOrNull { it.edgeKind != EdgeKind.WALK_CONNECTOR }
            ?: nxt.segments.firstOrNull()
            ?: return DivergingSummary(emptyList(), false)
        val absTurn = abs(signedTurn)
        val maxAltTurn = if (isSameRunContinuation) {
            absTurn + COMPETING_FORK_MARGIN_DEG
        } else {
            max(absTurn + COMPETING_FORK_MARGIN_DEG, INTER_RUN_DIVERGE_MAX_ANGLE_DEG)
        }
        val junctionIdx = if (firstNxtSeg.fromIndex >= 0) firstNxtSeg.fromIndex else lastSeg.toIndex
        val competingAlts = collectCompetingCandidatesAtJunction(
            graph = graph,
            junctionIdx = junctionIdx,
            prevFromNode = lastSeg.fromNode,
            nextEdgeId = firstNxtSeg.edgeId,
            nextEntityId = firstNxtSeg.logicalEntityId,
            inBearing = inBearing,
            maxAltTurnDeg = maxAltTurn,
            profile = profile,
            overlay = overlay
        )
        if (competingAlts.isEmpty()) {
            return DivergingSummary(emptyList(), false)
        }

        val curNamedLower = cur.name.trim().takeUnless { isUnnamedEntity(it) }?.lowercase()
        val nxtNamedLower = nxt.name.trim().takeUnless { isUnnamedEntity(it) }?.lowercase()
        val seenEntityIds = HashSet<String>()
        val seenNamesLower = HashSet<String>()
        val namedWithTurn = ArrayList<Pair<DivergingBranch, Double>>(2)

        for (cand in competingAlts.sortedBy { it.altTurn }) {
            val alt = cand.edge
            val rawName = alt.name.trim()
            if (isUnnamedEntity(rawName)) continue
            val normName = rawName.lowercase()
            if (normName == curNamedLower || normName == nxtNamedLower) continue
            if (!seenEntityIds.add(alt.logicalEntityId)) continue
            if (!seenNamesLower.add(normName)) continue

            val relDiff = GeoMath.signedAngleDiffDegrees(outBearing, cand.altBearing)
            val side = when {
                abs(cand.inDiff) < 12.0 && absTurn >= 18.0 -> BranchSide.AHEAD
                relDiff < -8.0 -> BranchSide.LEFT
                relDiff > 8.0 -> BranchSide.RIGHT
                else -> BranchSide.AHEAD
            }
            namedWithTurn.add(
                DivergingBranch(
                    name = rawName,
                    pisteRef = alt.pisteRef,
                    difficulty = alt.difficulty,
                    isLift = alt.edgeKind.isLiftFamily,
                    side = side,
                    logicalEntityId = alt.logicalEntityId
                ) to cand.inDiff
            )
            if (namedWithTurn.size >= 2) break
        }

        val branches = namedWithTurn.map { it.first }
        val hasCompetingWithin35Deg = namedWithTurn.any { abs(it.second) <= 35.0 }
        return DivergingSummary(
            branches = branches,
            hasCompetingWithin35Deg = hasCompetingWithin35Deg
        )
    }

    private fun resolveAltBearing(graph: SkiGraph, alt: com.malamute.ski.graph.GraphEdge): Double? {
        if (alt.edgeKind == EdgeKind.LIFT_BOARD) {
            val cabinIdx = alt.toIndex
            if (cabinIdx !in graph.outgoingEdgeIndices.indices) return null
            for (ei in graph.outgoingEdgeIndices[cabinIdx]) {
                val e = graph.edges[ei]
                if (e.edgeKind == EdgeKind.LIFT_RIDE && e.coords.size >= 2) {
                    return startBearing(e.coords)
                }
            }
            return null
        }
        return if (alt.coords.size >= 2 && GeoMath.polylineLengthMeters(alt.coords) > 0.2) {
            startBearing(alt.coords)
        } else {
            null
        }
    }

    private fun realStartBearing(step: PendingStep, fallbackGeom: List<GeoPoint>): Double {
        val seg = if (step.kind == StepKind.LIFT) {
            step.segments.firstOrNull { it.edgeKind == EdgeKind.LIFT_RIDE && it.coords.size >= 2 }
        } else {
            step.segments.firstOrNull {
                it.edgeKind != EdgeKind.WALK_CONNECTOR &&
                    !isSyntheticSegmentEntity(it.logicalEntityId) &&
                    it.coords.size >= 2
            }
        }
        return if (seg != null) startBearing(seg.coords) else startBearing(fallbackGeom)
    }

    private fun realEndBearing(step: PendingStep, fallbackGeom: List<GeoPoint>): Double {
        val seg = if (step.kind == StepKind.LIFT) {
            step.segments.lastOrNull { it.edgeKind == EdgeKind.LIFT_RIDE && it.coords.size >= 2 }
        } else {
            step.segments.lastOrNull {
                it.edgeKind != EdgeKind.WALK_CONNECTOR &&
                    !isSyntheticSegmentEntity(it.logicalEntityId) &&
                    it.coords.size >= 2
            }
        }
        return if (seg != null) endBearing(seg.coords) else endBearing(fallbackGeom)
    }

    private fun isHubEndpointNode(graph: SkiGraph, nodeIdx: Int): Boolean {
        val k = graph.nodes.getOrNull(nodeIdx)?.kind ?: return false
        return k == NodeKind.GROUND_STATION || k == NodeKind.HUB_PLAZA
    }

    private fun isHubNeighborSegment(seg: TraversedSegment?): Boolean =
        seg != null && (seg.edgeKind == EdgeKind.WALK_CONNECTOR ||
            seg.edgeKind == EdgeKind.LIFT_ALIGHT ||
            seg.edgeKind == EdgeKind.LIFT_BOARD)

    private fun buildCanonicalSignature(graph: SkiGraph, segments: List<TraversedSegment>): List<String> {
        if (segments.isEmpty()) return emptyList()

        data class SegmentRunBlock(
            val entityId: String,
            val edgeKind: EdgeKind,
            val totalLengthM: Double,
            val startIdx: Int,
            val endIdx: Int
        )

        val blocks = ArrayList<SegmentRunBlock>()
        var bStart = 0
        while (bStart < segments.size) {
            val first = segments[bStart]
            var bEnd = bStart
            var lenSum = first.lengthM
            while (bEnd + 1 < segments.size &&
                segments[bEnd + 1].logicalEntityId == first.logicalEntityId &&
                segments[bEnd + 1].edgeKind == first.edgeKind
            ) {
                bEnd++
                lenSum += segments[bEnd].lengthM
            }
            blocks.add(SegmentRunBlock(first.logicalEntityId, first.edgeKind, lenSum, bStart, bEnd))
            bStart = bEnd + 1
        }

        val raw = ArrayList<String>()
        for (b in blocks) {
            if (b.entityId.startsWith("snap:") ||
                b.entityId.startsWith("walk:") ||
                b.entityId.startsWith("plaza:")
            ) {
                continue
            }
            if (b.edgeKind == EdgeKind.RUN && b.totalLengthM < HUB_SLIVER_MAX_M) {
                val prevSeg = segments.getOrNull(b.startIdx - 1)
                val nextSeg = segments.getOrNull(b.endIdx + 1)
                val firstSeg = segments[b.startIdx]
                val lastSeg = segments[b.endIdx]
                val hubAdjacent = isHubNeighborSegment(prevSeg) ||
                    isHubNeighborSegment(nextSeg) ||
                    isHubEndpointNode(graph, firstSeg.fromIndex) ||
                    isHubEndpointNode(graph, lastSeg.toIndex)
                if (hubAdjacent) continue
            }
            if (raw.isEmpty() || raw.last() != b.entityId) {
                raw.add(b.entityId)
            }
        }
        if (raw.isNotEmpty()) return raw
        val fallback = ArrayList<String>()
        for (seg in segments) {
            if (fallback.isEmpty() || fallback.last() != seg.logicalEntityId) {
                fallback.add(seg.logicalEntityId)
            }
        }
        return fallback
    }

    internal fun buildSemanticSignature(
        graph: SkiGraph,
        segments: List<TraversedSegment>,
        canonicalFallback: List<String> = buildCanonicalSignature(graph, segments)
    ): List<String> {
        if (segments.isEmpty()) return canonicalFallback

        data class SemanticBlock(
            val key: String,
            val isLift: Boolean,
            val totalLengthM: Double
        )

        val gradingSystem = graph.manifest.grading_system

        fun extractKeyAndKind(seg: TraversedSegment): Pair<String, Boolean>? {
            if (seg.edgeKind == EdgeKind.WALK_CONNECTOR ||
                seg.edgeKind == EdgeKind.LIFT_BOARD ||
                seg.edgeKind == EdgeKind.LIFT_ALIGHT ||
                seg.edgeKind == EdgeKind.LIFT_STAY_ON ||
                isSyntheticSegmentEntity(seg.logicalEntityId)
            ) {
                return null
            }
            val trimmedName = seg.name.trim()
            if (isUnnamedEntity(trimmedName)) return null
            val normName = trimmedName.lowercase()
            return if (seg.edgeKind == EdgeKind.LIFT_RIDE) {
                "lift:$normName" to true
            } else {
                val tier = seg.difficulty.toRiderTier(gradingSystem)
                "run:$normName:${tier.name}" to false
            }
        }

        val coalesced = ArrayList<SemanticBlock>()
        for (seg in segments) {
            val (key, isLift) = extractKeyAndKind(seg) ?: continue
            val prev = coalesced.lastOrNull()
            if (prev != null && prev.key == key && prev.isLift == isLift) {
                coalesced[coalesced.lastIndex] = prev.copy(totalLengthM = prev.totalLengthM + seg.lengthM)
            } else {
                coalesced.add(SemanticBlock(key = key, isLift = isLift, totalLengthM = seg.lengthM))
            }
        }

        val primary = ArrayList<String>(coalesced.size)
        for (block in coalesced) {
            if (!block.isLift && block.totalLengthM < 60.0) continue
            if (primary.isEmpty() || primary.last() != block.key) {
                primary.add(block.key)
            }
        }
        if (primary.isNotEmpty()) return primary

        val shortFallback = ArrayList<String>(coalesced.size)
        for (block in coalesced) {
            if (shortFallback.isEmpty() || shortFallback.last() != block.key) {
                shortFallback.add(block.key)
            }
        }
        if (shortFallback.isNotEmpty()) return shortFallback

        return canonicalFallback
    }

    private fun buildLegRibbons(
        steps: List<SkiRouteStep>,
        gradingSystem: GradingSystem
    ): List<RouteLegRibbon> {
        val travel = steps.filter { it.kind != StepKind.ARRIVE && it.durationSeconds > 0.0 }
        if (travel.isEmpty()) return emptyList()
        val meaningful = travel.filter {
            !(it.kind == StepKind.WALK && it.distanceMeters < 40.0) &&
                (it.kind == StepKind.LIFT || it.durationSeconds >= 12.0 || it.distanceMeters >= 60.0)
        }.ifEmpty {
            travel.filter { !(it.kind == StepKind.WALK && it.distanceMeters < 40.0) }
                .ifEmpty { travel }
        }
        val total = meaningful.sumOf { it.durationSeconds }.coerceAtLeast(1.0)
        val merged = ArrayList<RouteLegRibbon>()
        for (step in meaningful) {
            val isLift = step.kind == StepKind.LIFT
            val isWalk = step.kind == StepKind.WALK
            val diff = if (isWalk) RawDifficulty.WALK else step.difficulty
            val curTier = if (isLift || isWalk) null else diff.toRiderTier(gradingSystem)
            val frac = (step.durationSeconds / total).toFloat()
            val prev = merged.lastOrNull()
            val prevIsWalk = prev?.difficulty == RawDifficulty.WALK
            val prevTier = if (prev == null || prev.isLift || prevIsWalk) null else prev.difficulty.toRiderTier(gradingSystem)
            if (prev != null &&
                prev.isLift == isLift &&
                prevIsWalk == isWalk &&
                ((isLift && prev.logicalEntityId == step.primaryEntityId) ||
                    (!isLift && (isWalk || prevTier == curTier)))
            ) {
                merged[merged.lastIndex] = prev.copy(fraction = (prev.fraction + frac).coerceAtLeast(0.08f))
            } else {
                merged += RouteLegRibbon(
                    logicalEntityId = step.primaryEntityId,
                    isLift = isLift,
                    difficulty = diff,
                    fraction = frac.coerceAtLeast(0.08f)
                )
            }
        }
        if (merged.size <= 6) return merged
        // Keep the 6 most significant segments in route order so the 4dp ribbon stays legible
        val topIndices = merged.indices.sortedByDescending { merged[it].fraction }.take(6).sorted()
        return topIndices.map { merged[it] }
    }

    private fun stepKindFor(edgeKind: EdgeKind): StepKind = when (edgeKind) {
        EdgeKind.RUN -> StepKind.RUN
        EdgeKind.BOWL_EDGE -> StepKind.BOWL
        EdgeKind.WALK_CONNECTOR -> StepKind.WALK
        EdgeKind.LIFT_BOARD, EdgeKind.LIFT_RIDE, EdgeKind.LIFT_ALIGHT, EdgeKind.LIFT_STAY_ON -> StepKind.LIFT
    }

    private fun startBearing(coords: List<GeoPoint>): Double {
        if (coords.size < 2) return 0.0
        val a = coords[0]
        for (i in 1 until coords.size) {
            val b = coords[i]
            if (GeoMath.haversineMeters(a.lat, a.lon, b.lat, b.lon) > 0.05) {
                return GeoMath.bearingDegrees(a.lat, a.lon, b.lat, b.lon)
            }
        }
        return 0.0
    }

    private fun endBearing(coords: List<GeoPoint>): Double {
        if (coords.size < 2) return 0.0
        val b = coords.last()
        for (i in coords.size - 2 downTo 0) {
            val a = coords[i]
            if (GeoMath.haversineMeters(a.lat, a.lon, b.lat, b.lon) > 0.05) {
                return GeoMath.bearingDegrees(a.lat, a.lon, b.lat, b.lon)
            }
        }
        return 0.0
    }

    private fun classifyModifier(signedTurnDeg: Double): SkiManeuverModifier {
        val absDeg = abs(signedTurnDeg)
        return when {
            absDeg < 20.0 -> SkiManeuverModifier.STRAIGHT
            absDeg >= 165.0 -> SkiManeuverModifier.U_TURN
            signedTurnDeg > 0.0 -> when {
                signedTurnDeg < 55.0 -> SkiManeuverModifier.SLIGHT_RIGHT
                signedTurnDeg < 125.0 -> SkiManeuverModifier.RIGHT
                else -> SkiManeuverModifier.SHARP_RIGHT
            }
            else -> when {
                signedTurnDeg > -55.0 -> SkiManeuverModifier.SLIGHT_LEFT
                signedTurnDeg > -125.0 -> SkiManeuverModifier.LEFT
                else -> SkiManeuverModifier.SHARP_LEFT
            }
        }
    }
}
