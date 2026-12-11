package com.malamute.ski.nav

import android.location.Location
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.map.TerrainDemSampler
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RouteOrigin
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class MotionDirectionState {
    INDETERMINATE,
    MOVING
}

data class LiftMatchResult(
    val liftEntityId: String,
    val rideEdgeId: Long,
    val liftName: String,
    val fractionT: Double,
    val crossTrackM: Double,
    val rmsCrossTrackM: Double,
    val speedMps: Double,
    val longitudinalProgressM: Double,
    val isDownload: Boolean,
    val isStickyFallback: Boolean,
    val linkedLiftEntityIds: List<String>
)

data class MotionSnapshot(
    val directionState: MotionDirectionState = MotionDirectionState.INDETERMINATE,
    val latestLat: Double? = null,
    val latestLon: Double? = null,
    val latestEleM: Double? = null,
    val latestTimeMs: Long? = null,
    val netDisplacementM: Double = 0.0,
    val horizontalSpeedMps: Double = 0.0,
    val bearingDeg: Double? = null,
    val unitEast: Double? = null,
    val unitNorth: Double? = null,
    val deltaZM: Double? = null,
    val deltaZFromDem: Boolean = false,
    val isActiveDescent: Boolean = false,
    val matchedLift: LiftMatchResult? = null
)

/**
 * Sliding-window (`8-12 s`) rider kinematics & direction-vector lift matcher.
 *
 * - Rejects fixes with missing or `> 35 m` horizontal accuracy.
 * - Suppresses stationary queue jitter (`netDisplacement < 12 m` or `speed < 1.0 m/s`) as
 *   [MotionDirectionState.INDETERMINATE] (`bearingDeg = null`).
 * - Computes displacement unit vector, horizontal speed, and DEM-preferred `deltaZ`.
 * - Matches against [SkiGraph.liftRideEdgeIndices] using cross-track (`<= 30 m`), local
 *   sub-segment tangent cosine alignment (`>= cos(35 deg)`), positive longitudinal progress
 *   (`>= 10 m`), lift speed compatibility, uphill `deltaZ` (or `allowDownload` reverse),
 *   multi-fix RMS + speed + station proximity for parallel lifts, and `35 s` sticky mid-station
 *   continuity with prompt summit exit detection.
 */
class RiderMotionTracker(
    private val windowDurationMs: Long = DEFAULT_WINDOW_DURATION_MS,
    private val maxWindowDurationMs: Long = DEFAULT_MAX_WINDOW_DURATION_MS,
    private val maxAccuracyM: Float = DEFAULT_MAX_ACCURACY_M,
    private val minNetDisplacementM: Double = DEFAULT_MIN_DISPLACEMENT_M,
    private val minMovingSpeedMps: Double = DEFAULT_MIN_SPEED_MPS,
    private val stickyLiftTimeoutMs: Long = DEFAULT_STICKY_LIFT_TIMEOUT_MS,
    private val elevationProvider: ((lat: Double, lon: Double) -> Double?)? = null
) {
    private data class CleanFix(
        val lat: Double,
        val lon: Double,
        val monoMs: Long,
        val demEleM: Double?,
        val altEleM: Double?,
        val speedMps: Float?
    )

    private data class StickyLiftState(
        val rideEdgeId: Long,
        val liftEntityId: String,
        val lastConfirmedMs: Long
    )

    private data class ScoredLiftCandidate(
        val edge: GraphEdge,
        val latestFractionT: Double,
        val latestDistM: Double,
        val rmsCrossTrackM: Double,
        val longitudinalProgressM: Double,
        val nominalSpeedMps: Double,
        val isDownload: Boolean,
        val score: Double
    )

    private val lock = Any()
    private val fixes = ArrayDeque<CleanFix>(16)
    private var stickyLift: StickyLiftState? = null

    @Volatile
    private var demSampler: TerrainDemSampler? = null

    fun setDemSampler(sampler: TerrainDemSampler?) {
        demSampler = sampler
    }

    fun reset() {
        synchronized(lock) {
            fixes.clear()
            stickyLift = null
        }
    }

    fun onLocation(location: Location, graph: SkiGraph? = null): MotionSnapshot {
        val sample = location.toSkiLocationSample()
        val useSampleTime = location.provider == "gpx-replay" || location.provider == "malamute-step-skip"
        val elapsedNanos = location.elapsedRealtimeNanos.takeIf { it > 0L }
        return onLocationSample(
            sample = sample,
            elapsedNanos = elapsedNanos,
            useSampleTime = useSampleTime,
            graph = graph
        )
    }

    fun onLocationSample(
        sample: SkiLocationSample,
        elapsedNanos: Long? = null,
        useSampleTime: Boolean = false,
        graph: SkiGraph? = null
    ): MotionSnapshot {
        if (!sample.lat.isFinite() || !sample.lon.isFinite() ||
            sample.lat !in -90.0..90.0 || sample.lon !in -180.0..180.0
        ) {
            return snapshot(graph)
        }
        val acc = sample.horizontalAccuracyM
        if (acc == null || !acc.isFinite() || acc < 0f || acc > maxAccuracyM) {
            return snapshot(graph)
        }
        val monoMs = if (!useSampleTime && elapsedNanos != null && elapsedNanos > 0L) {
            elapsedNanos / 1_000_000L
        } else {
            sample.timeMs
        }

        val demEle = sampleElevationFromDem(sample.lat, sample.lon)
        val altEle = sample.altitudeM?.takeIf { it.isFinite() }

        synchronized(lock) {
            if (fixes.isNotEmpty()) {
                val prevMono = fixes.last().monoMs
                if (monoMs < prevMono - CLOCK_RESET_BACKWARD_THRESHOLD_MS) {
                    fixes.clear()
                    stickyLift = null
                } else if (monoMs <= prevMono) {
                    return evaluateLocked(graph)
                }
            }

            fixes.addLast(
                CleanFix(
                    lat = sample.lat,
                    lon = sample.lon,
                    monoMs = monoMs,
                    demEleM = demEle,
                    altEleM = altEle,
                    speedMps = sample.speedMps?.takeIf { it.isFinite() && it >= 0f }
                )
            )
            pruneWindowLocked(monoMs)
            return evaluateLocked(graph)
        }
    }

    fun snapshot(graph: SkiGraph? = null): MotionSnapshot = synchronized(lock) {
        evaluateLocked(graph)
    }

    fun resolveRouteOrigin(
        graph: SkiGraph,
        fallbackLat: Double = graph.manifest.centerLat,
        fallbackLon: Double = graph.manifest.centerLon,
        fallbackBearingDeg: Double? = null,
        fallbackEleM: Double? = null
    ): RouteOrigin {
        val snap = snapshot(graph)
        val matched = snap.matchedLift
        if (matched != null) {
            return RouteOrigin.MidLift(
                liftEntityId = matched.liftEntityId,
                rideEdgeId = matched.rideEdgeId,
                lat = snap.latestLat,
                lon = snap.latestLon,
                liftEntityIds = matched.linkedLiftEntityIds
            )
        }
        val hasFix = snap.latestLat != null && snap.latestLon != null
        return RouteOrigin.SurfacePoint(
            lat = snap.latestLat ?: fallbackLat,
            lon = snap.latestLon ?: fallbackLon,
            bearingDeg = if (hasFix) snap.bearingDeg else fallbackBearingDeg,
            eleM = snap.latestEleM ?: fallbackEleM,
            isActiveDescent = snap.isActiveDescent
        )
    }

    private fun sampleElevationFromDem(lat: Double, lon: Double): Double? {
        val custom = elevationProvider
        if (custom != null) {
            return runCatching { custom(lat, lon) }.getOrNull()?.takeIf { it.isFinite() }
        }
        return runCatching { demSampler?.sampleBlocking(lat, lon)?.elevationM }
            .getOrNull()
            ?.takeIf { it.isFinite() }
    }

    private fun pruneWindowLocked(latestMonoMs: Long) {
        val safeMax = maxWindowDurationMs.coerceAtLeast(windowDurationMs)
        while (fixes.size > 2) {
            val oldestAge = latestMonoMs - fixes.first().monoMs
            val secondAge = latestMonoMs - fixes[1].monoMs
            if (oldestAge > safeMax || secondAge >= windowDurationMs) {
                fixes.removeFirst()
            } else {
                break
            }
        }
    }

    private fun evaluateLocked(graph: SkiGraph?): MotionSnapshot {
        if (fixes.isEmpty()) {
            return MotionSnapshot()
        }
        val oldest = fixes.first()
        val newest = fixes.last()
        val dtS = (newest.monoMs - oldest.monoMs) / 1000.0
        val netDisplacementM = GeoMath.haversineMeters(oldest.lat, oldest.lon, newest.lat, newest.lon)
        val horizontalSpeedMps = if (fixes.size >= 2 && dtS > 0.25) {
            netDisplacementM / dtS
        } else {
            newest.speedMps?.toDouble() ?: 0.0
        }

        val isMoving = fixes.size >= 2 &&
            dtS >= MIN_WINDOW_SPAN_S &&
            netDisplacementM >= minNetDisplacementM &&
            horizontalSpeedMps >= minMovingSpeedMps

        val directionState = if (isMoving) MotionDirectionState.MOVING else MotionDirectionState.INDETERMINATE
        val bearingDeg = if (isMoving) {
            GeoMath.bearingDegrees(oldest.lat, oldest.lon, newest.lat, newest.lon)
        } else {
            null
        }
        val unitEast = bearingDeg?.let { sin(Math.toRadians(it)) }
        val unitNorth = bearingDeg?.let { cos(Math.toRadians(it)) }

        val (deltaZM, deltaZFromDem) = if (fixes.size >= 2) {
            val oDem = oldest.demEleM
            val nDem = newest.demEleM
            if (oDem != null && nDem != null) {
                (nDem - oDem) to true
            } else {
                val oAlt = oldest.altEleM
                val nAlt = newest.altEleM
                if (oAlt != null && nAlt != null) {
                    (nAlt - oAlt) to false
                } else {
                    null to false
                }
            }
        } else {
            null to false
        }

        val latestEleM = newest.demEleM ?: newest.altEleM

        val matchedLift = if (graph != null) {
            evaluateLiftMatchLocked(
                graph = graph,
                oldest = oldest,
                newest = newest,
                directionState = directionState,
                netDisplacementM = netDisplacementM,
                horizontalSpeedMps = horizontalSpeedMps,
                bearingDeg = bearingDeg,
                deltaZM = deltaZM,
                deltaZFromDem = deltaZFromDem
            )
        } else {
            null
        }

        val descentDeltaCutoff = if (deltaZFromDem) -1.5 else -2.5
        val isActiveDescent = directionState == MotionDirectionState.MOVING &&
            matchedLift == null &&
            (
                (deltaZM != null && deltaZM <= descentDeltaCutoff) ||
                    (deltaZM == null && horizontalSpeedMps >= 3.5)
                )

        return MotionSnapshot(
            directionState = directionState,
            latestLat = newest.lat,
            latestLon = newest.lon,
            latestEleM = latestEleM,
            latestTimeMs = newest.monoMs,
            netDisplacementM = netDisplacementM,
            horizontalSpeedMps = horizontalSpeedMps,
            bearingDeg = bearingDeg,
            unitEast = unitEast,
            unitNorth = unitNorth,
            deltaZM = deltaZM,
            deltaZFromDem = deltaZFromDem,
            isActiveDescent = isActiveDescent,
            matchedLift = matchedLift
        )
    }

    private fun evaluateLiftMatchLocked(
        graph: SkiGraph,
        oldest: CleanFix,
        newest: CleanFix,
        directionState: MotionDirectionState,
        netDisplacementM: Double,
        horizontalSpeedMps: Double,
        bearingDeg: Double?,
        deltaZM: Double?,
        deltaZFromDem: Boolean
    ): LiftMatchResult? {
        if (graph.liftRideEdgeIndices.isEmpty()) {
            stickyLift = null
            return null
        }

        // 1. Validate existing sticky state & check prompt summit / downhill exit
        stickyLift?.let { sticky ->
            val stickyEdge = graph.edgeById(sticky.rideEdgeId)
            val ageMs = newest.monoMs - sticky.lastConfirmedMs
            if (stickyEdge == null || ageMs > stickyLiftTimeoutMs) {
                stickyLift = null
            } else {
                val projSticky = GeoMath.projectPointOntoPolyline(newest.lat, newest.lon, stickyEdge.coords)
                val departedCorridor = projSticky.distanceM > MAX_STICKY_CROSS_TRACK_M
                val reversedDirection = bearingDeg != null &&
                    GeoMath.absAngleDiffDegrees(bearingDeg, projSticky.segmentBearingDeg) > 95.0
                val downhillContradiction = stickyEdge.eleDeltaM >= -2.0 &&
                    deltaZM != null &&
                    deltaZM <= (if (deltaZFromDem) -1.5 else -2.5)
                val summitExited = projSticky.fractionT >= SUMMIT_EXIT_FRACTION_T &&
                    (
                        (projSticky.distanceM > 18.0 &&
                            bearingDeg != null &&
                            GeoMath.absAngleDiffDegrees(bearingDeg, projSticky.segmentBearingDeg) > 45.0) ||
                            (projSticky.fractionT >= 0.98 &&
                                netDisplacementM >= minNetDisplacementM &&
                                projSticky.distanceM > 12.0)
                        )
                if (departedCorridor || reversedDirection || downhillContradiction || summitExited) {
                    stickyLift = null
                }
            }
        }

        // 2. Score fresh LIFT_RIDE candidates when actively moving >= 12m & >= 1.0 m/s
        var bestCandidate: ScoredLiftCandidate? = null
        if (directionState == MotionDirectionState.MOVING && bearingDeg != null) {
            val degLatPad = 0.00055 // ~60 m pre-filter around edge bbox
            val degLonPad = 0.00095
            for (ei in graph.liftRideEdgeIndices) {
                if (newest.lat < graph.edgeMinLat[ei] - degLatPad ||
                    newest.lat > graph.edgeMaxLat[ei] + degLatPad ||
                    newest.lon < graph.edgeMinLon[ei] - degLonPad ||
                    newest.lon > graph.edgeMaxLon[ei] + degLonPad
                ) {
                    continue
                }
                val edge = graph.edges[ei]
                if (edge.coords.size < 2) continue

                val projNewest = GeoMath.projectPointOntoPolyline(newest.lat, newest.lon, edge.coords)
                if (projNewest.distanceM > MAX_LIFT_CROSS_TRACK_M) continue

                val projOldest = GeoMath.projectPointOntoPolyline(oldest.lat, oldest.lon, edge.coords)
                val polyLenM = max(edge.lengthM, GeoMath.polylineLengthMeters(edge.coords))
                val progressM = (projNewest.fractionT - projOldest.fractionT) * polyLenM
                if (progressM < MIN_LONGITUDINAL_PROGRESS_M) continue

                // Curved lift support: use secant along projected points when polyline bends between oldest & newest
                val bendDeg = GeoMath.absAngleDiffDegrees(projOldest.segmentBearingDeg, projNewest.segmentBearingDeg)
                val cosAlign = if (bendDeg > 10.0) {
                    val chordDeg = GeoMath.bearingDegrees(
                        projOldest.projectedPoint.lat,
                        projOldest.projectedPoint.lon,
                        projNewest.projectedPoint.lat,
                        projNewest.projectedPoint.lon
                    )
                    val cChord = cos(Math.toRadians(GeoMath.absAngleDiffDegrees(bearingDeg, chordDeg)))
                    val cTan = cos(Math.toRadians(GeoMath.absAngleDiffDegrees(bearingDeg, projNewest.segmentBearingDeg)))
                    max(cChord, cTan)
                } else {
                    cos(Math.toRadians(GeoMath.absAngleDiffDegrees(bearingDeg, projNewest.segmentBearingDeg)))
                }
                if (cosAlign < COS_35_DEG) continue

                // Speed compatibility with edge.lengthM / edge.baseDurationS
                val nominalSpeed = if (edge.baseDurationS > 0.0 && edge.lengthM > 0.0) {
                    (edge.lengthM / edge.baseDurationS).coerceIn(0.8, 12.0)
                } else {
                    4.5
                }
                val minCompatSpeed = max(0.85, nominalSpeed * 0.40)
                val maxCompatSpeed = max(nominalSpeed * 1.35, nominalSpeed + 1.8)
                if (horizontalSpeedMps !in minCompatSpeed..maxCompatSpeed) continue

                // Elevation deltaZ check (uphill OR allowDownload reverse edge)
                val isDownloadEdge = edge.eleDeltaM < -5.0
                if (isDownloadEdge) {
                    if (!edge.allowDownload) continue
                    if (deltaZM != null && deltaZM > (if (deltaZFromDem) 1.0 else 2.5)) continue
                } else if (deltaZM != null) {
                    val minTolerance = if (deltaZFromDem) -0.5 else -2.0
                    if (deltaZM < minTolerance) continue
                    if (edge.avgGrade >= 0.05 && netDisplacementM >= 20.0) {
                        val minClimb = if (deltaZFromDem) 0.5 else -1.5
                        if (deltaZM < minClimb) continue
                    }
                }

                // Multi-fix RMS cross-track error for parallel dual lift disambiguation
                var sumSqDist = 0.0
                for (fix in fixes) {
                    val d = GeoMath.projectPointOntoPolyline(fix.lat, fix.lon, edge.coords).distanceM
                    sumSqDist += d * d
                }
                val rmsCrossTrackM = sqrt(sumSqDist / fixes.size.coerceAtLeast(1))

                val speedPenalty = abs(horizontalSpeedMps - nominalSpeed) * 4.0
                val directionPenalty = (1.0 - cosAlign.coerceIn(0.0, 1.0)) * 30.0
                val stationBonus = computeStationProximityBonus(graph, edge, oldest, newest)
                val stickyBonus = if (stickyLift?.rideEdgeId == edge.edgeId) 4.0 else 0.0
                val score = rmsCrossTrackM + speedPenalty + directionPenalty - stationBonus - stickyBonus

                if (bestCandidate == null || score < bestCandidate.score) {
                    bestCandidate = ScoredLiftCandidate(
                        edge = edge,
                        latestFractionT = projNewest.fractionT,
                        latestDistM = projNewest.distanceM,
                        rmsCrossTrackM = rmsCrossTrackM,
                        longitudinalProgressM = progressM,
                        nominalSpeedMps = nominalSpeed,
                        isDownload = isDownloadEdge,
                        score = score
                    )
                }
            }
        }

        if (bestCandidate != null) {
            val winEdge = bestCandidate.edge
            stickyLift = StickyLiftState(
                rideEdgeId = winEdge.edgeId,
                liftEntityId = winEdge.logicalEntityId,
                lastConfirmedMs = newest.monoMs
            )
            return LiftMatchResult(
                liftEntityId = winEdge.logicalEntityId,
                rideEdgeId = winEdge.edgeId,
                liftName = winEdge.name,
                fractionT = bestCandidate.latestFractionT,
                crossTrackM = bestCandidate.latestDistM,
                rmsCrossTrackM = bestCandidate.rmsCrossTrackM,
                speedMps = horizontalSpeedMps,
                longitudinalProgressM = bestCandidate.longitudinalProgressM,
                isDownload = bestCandidate.isDownload,
                isStickyFallback = false,
                linkedLiftEntityIds = collectLinkedLiftEntityIds(graph, winEdge)
            )
        }

        // 3. Sticky mid-station / brief pause continuity (up to 35 s)
        val activeSticky = stickyLift ?: return null
        val stickyEdge = graph.edgeById(activeSticky.rideEdgeId) ?: return null
        val projSticky = GeoMath.projectPointOntoPolyline(newest.lat, newest.lon, stickyEdge.coords)
        if (projSticky.distanceM > MAX_STICKY_CROSS_TRACK_M) {
            stickyLift = null
            return null
        }

        // Check mid-station transition onto connected upper LIFT_RIDE leg when passing cabin station
        if (projSticky.fractionT >= 0.85) {
            val nextLeg = findStayOnContinuationEdge(graph, stickyEdge)
            if (nextLeg != null) {
                val projNext = GeoMath.projectPointOntoPolyline(newest.lat, newest.lon, nextLeg.coords)
                if (projNext.distanceM <= MAX_LIFT_CROSS_TRACK_M && projNext.distanceM + 2.0 < projSticky.distanceM) {
                    stickyLift = StickyLiftState(
                        rideEdgeId = nextLeg.edgeId,
                        liftEntityId = nextLeg.logicalEntityId,
                        lastConfirmedMs = newest.monoMs
                    )
                    return LiftMatchResult(
                        liftEntityId = nextLeg.logicalEntityId,
                        rideEdgeId = nextLeg.edgeId,
                        liftName = nextLeg.name,
                        fractionT = projNext.fractionT,
                        crossTrackM = projNext.distanceM,
                        rmsCrossTrackM = projNext.distanceM,
                        speedMps = horizontalSpeedMps,
                        longitudinalProgressM = 0.0,
                        isDownload = nextLeg.eleDeltaM < -5.0,
                        isStickyFallback = true,
                        linkedLiftEntityIds = collectLinkedLiftEntityIds(graph, nextLeg)
                    )
                }
            }
        }

        return LiftMatchResult(
            liftEntityId = stickyEdge.logicalEntityId,
            rideEdgeId = stickyEdge.edgeId,
            liftName = stickyEdge.name,
            fractionT = projSticky.fractionT,
            crossTrackM = projSticky.distanceM,
            rmsCrossTrackM = projSticky.distanceM,
            speedMps = horizontalSpeedMps,
            longitudinalProgressM = 0.0,
            isDownload = stickyEdge.eleDeltaM < -5.0,
            isStickyFallback = true,
            linkedLiftEntityIds = collectLinkedLiftEntityIds(graph, stickyEdge)
        )
    }

    private fun computeStationProximityBonus(
        graph: SkiGraph,
        edge: GraphEdge,
        oldest: CleanFix,
        newest: CleanFix
    ): Double {
        var minDistM = Double.POSITIVE_INFINITY
        val fromNode = graph.nodes.getOrNull(edge.fromIndex)
        if (fromNode != null) {
            minDistM = min(minDistM, GeoMath.haversineMeters(oldest.lat, oldest.lon, fromNode.lat, fromNode.lon))
            minDistM = min(minDistM, GeoMath.haversineMeters(newest.lat, newest.lon, fromNode.lat, fromNode.lon))
        }
        val entityEdges = graph.edgesByLogicalEntityId[edge.logicalEntityId]
        if (entityEdges != null) {
            for (ei in entityEdges) {
                val e = graph.edges[ei]
                if (e.edgeKind == EdgeKind.LIFT_BOARD) {
                    val boardFrom = graph.nodes.getOrNull(e.fromIndex)
                    if (boardFrom != null && boardFrom.kind == NodeKind.GROUND_STATION) {
                        minDistM = min(minDistM, GeoMath.haversineMeters(oldest.lat, oldest.lon, boardFrom.lat, boardFrom.lon))
                    }
                }
            }
        }
        return if (minDistM <= 60.0) {
            ((60.0 - minDistM) * 0.15).coerceIn(0.0, 8.0)
        } else {
            0.0
        }
    }

    private fun findStayOnContinuationEdge(graph: SkiGraph, edge: GraphEdge): GraphEdge? {
        val cabinIdx = edge.toIndex
        if (cabinIdx !in graph.outgoingEdgeIndices.indices) return null
        for (ei in graph.outgoingEdgeIndices[cabinIdx]) {
            val cand = graph.edges[ei]
            if (cand.edgeKind == EdgeKind.LIFT_RIDE && cand.edgeId != edge.edgeId) {
                return cand
            }
            if (cand.edgeKind == EdgeKind.LIFT_STAY_ON && cand.toIndex in graph.outgoingEdgeIndices.indices) {
                for (ei2 in graph.outgoingEdgeIndices[cand.toIndex]) {
                    val upper = graph.edges[ei2]
                    if (upper.edgeKind == EdgeKind.LIFT_RIDE) {
                        return upper
                    }
                }
            }
        }
        return null
    }

    private fun collectLinkedLiftEntityIds(graph: SkiGraph, seed: GraphEdge): List<String> {
        val collected = LinkedHashSet<String>()
        collected.add(seed.logicalEntityId)
        val visitedNodes = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        if (seed.fromIndex >= 0 && visitedNodes.add(seed.fromIndex)) queue.addLast(seed.fromIndex)
        if (seed.toIndex >= 0 && visitedNodes.add(seed.toIndex)) queue.addLast(seed.toIndex)

        var steps = 0
        while (queue.isNotEmpty() && steps < 24) {
            steps++
            val nodeIdx = queue.removeFirst()
            if (nodeIdx in graph.outgoingEdgeIndices.indices) {
                for (ei in graph.outgoingEdgeIndices[nodeIdx]) {
                    val e = graph.edges[ei]
                    if (e.edgeKind == EdgeKind.LIFT_RIDE || e.edgeKind == EdgeKind.LIFT_STAY_ON) {
                        if (e.edgeKind == EdgeKind.LIFT_RIDE) collected.add(e.logicalEntityId)
                        if (e.toIndex >= 0 && visitedNodes.add(e.toIndex)) queue.addLast(e.toIndex)
                    }
                }
            }
            if (nodeIdx in graph.incomingEdgeIndices.indices) {
                for (ei in graph.incomingEdgeIndices[nodeIdx]) {
                    val e = graph.edges[ei]
                    if (e.edgeKind == EdgeKind.LIFT_RIDE || e.edgeKind == EdgeKind.LIFT_STAY_ON) {
                        if (e.edgeKind == EdgeKind.LIFT_RIDE) collected.add(e.logicalEntityId)
                        if (e.fromIndex >= 0 && visitedNodes.add(e.fromIndex)) queue.addLast(e.fromIndex)
                    }
                }
            }
        }
        return collected.toList()
    }

    companion object {
        const val DEFAULT_WINDOW_DURATION_MS = 10_000L
        const val DEFAULT_MAX_WINDOW_DURATION_MS = 12_000L
        const val DEFAULT_MAX_ACCURACY_M = 35.0f
        const val DEFAULT_MIN_DISPLACEMENT_M = 12.0
        const val DEFAULT_MIN_SPEED_MPS = 1.0
        const val DEFAULT_STICKY_LIFT_TIMEOUT_MS = 35_000L
        const val MAX_LIFT_CROSS_TRACK_M = 30.0
        const val MAX_STICKY_CROSS_TRACK_M = 45.0
        const val MIN_LONGITUDINAL_PROGRESS_M = 10.0
        private const val MIN_WINDOW_SPAN_S = 1.5
        private const val SUMMIT_EXIT_FRACTION_T = 0.90
        private const val CLOCK_RESET_BACKWARD_THRESHOLD_MS = 5_000L
        private val COS_35_DEG = cos(Math.toRadians(35.0))
    }
}
