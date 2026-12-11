package com.malamute.ski.nav

import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.StepKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToLong

data class SimulatedRouteTrack(
    val points: List<GpxTrackPoint>,
    val stepStartPointIndices: Map<String, Int>
)

/**
 * Converts a [SkiRoute] into interpolated [GpxTrackPoint]s with physically realistic ski/lift/walk
 * speeds (~12-15 m spacing) and supports mid-route slicing on `MARK CLOSED` / `Undo` reroutes.
 */
object SkiRouteSimulator {
    const val LIFT_SPEED_MPS = 4.5f
    const val RUN_SPEED_MPS = 10.0f
    const val WALK_SPEED_MPS = 2.0f
    const val DEFAULT_SPACING_M = 13.5

    fun speedForStepKind(kind: StepKind): Float = when (kind) {
        StepKind.LIFT -> LIFT_SPEED_MPS
        StepKind.RUN, StepKind.BOWL -> RUN_SPEED_MPS
        StepKind.WALK -> WALK_SPEED_MPS
        StepKind.ARRIVE -> 0.0f
    }

    fun buildTrackPoints(
        route: SkiRoute,
        startTimeMs: Long = System.currentTimeMillis(),
        spacingM: Double = DEFAULT_SPACING_M
    ): List<GpxTrackPoint> =
        buildTrackPointsWithStepIndices(route, startTimeMs = startTimeMs, spacingM = spacingM).points

    fun buildTrackPointsWithStepIndices(
        route: SkiRoute,
        startTimeMs: Long = System.currentTimeMillis(),
        spacingM: Double = DEFAULT_SPACING_M
    ): SimulatedRouteTrack {
        val out = ArrayList<GpxTrackPoint>()
        val stepStartIndices = LinkedHashMap<String, Int>()
        var curTimeMs = startTimeMs
        var lastAdded: GeoPoint? = null
        var lastBearing = 0.0f
        var lastTravelSpeed = RUN_SPEED_MPS

        val travelSteps = route.steps.filter { it.kind != StepKind.ARRIVE && it.geometry.size >= 2 }
        if (travelSteps.isEmpty()) {
            val geom = route.geometry
            if (geom.isEmpty()) return SimulatedRouteTrack(emptyList(), emptyMap())
            if (geom.size == 1) {
                val single = listOf(
                    GpxTrackPoint(
                        lat = geom[0].lat,
                        lon = geom[0].lon,
                        timeMs = startTimeMs,
                        speedMps = 0.0f,
                        bearingDeg = 0.0f,
                        accuracyM = 5.0f
                    )
                )
                route.steps.forEach { stepStartIndices[it.stepId] = 0 }
                return SimulatedRouteTrack(single, stepStartIndices)
            }
            val state = InterpolationState(curTimeMs, lastAdded, lastBearing)
            appendInterpolatedGeometry(
                coords = geom,
                speedMps = RUN_SPEED_MPS,
                spacingM = spacingM,
                out = out,
                state = state
            )
            curTimeMs = state.curTimeMs
            lastAdded = state.lastAdded
            lastBearing = state.lastBearing
        } else {
            val state = InterpolationState(curTimeMs, lastAdded, lastBearing)
            for (step in travelSteps) {
                stepStartIndices[step.stepId] = out.size
                val spd = speedForStepKind(step.kind)
                if (spd > 0f) lastTravelSpeed = spd
                appendInterpolatedGeometry(
                    coords = step.geometry,
                    speedMps = spd,
                    spacingM = spacingM,
                    out = out,
                    state = state
                )
            }
            curTimeMs = state.curTimeMs
            lastAdded = state.lastAdded
            lastBearing = state.lastBearing
        }

        val endPt = route.steps.lastOrNull { it.kind != StepKind.ARRIVE }?.geometry?.lastOrNull()
            ?: route.geometry.lastOrNull()
        if (endPt != null) {
            if (lastAdded == null) {
                out += GpxTrackPoint(
                    lat = endPt.lat,
                    lon = endPt.lon,
                    timeMs = curTimeMs,
                    speedMps = lastTravelSpeed,
                    bearingDeg = lastBearing,
                    accuracyM = 5.0f
                )
            } else {
                val distEnd = GeoMath.haversineMeters(lastAdded.lat, lastAdded.lon, endPt.lat, endPt.lon)
                if (distEnd >= 0.5) {
                    val dtMs = ((distEnd / lastTravelSpeed.coerceAtLeast(0.5f)) * 1000.0)
                        .roundToLong()
                        .coerceAtLeast(250L)
                    curTimeMs += dtMs
                    lastBearing = normalizeBearing(
                        GeoMath.bearingDegrees(lastAdded.lat, lastAdded.lon, endPt.lat, endPt.lon).toFloat()
                    )
                    out += GpxTrackPoint(
                        lat = endPt.lat,
                        lon = endPt.lon,
                        timeMs = curTimeMs,
                        speedMps = lastTravelSpeed,
                        bearingDeg = lastBearing,
                        accuracyM = 5.0f
                    )
                }
            }
            // Final stationary settle point to reliably trigger arrival completion
            out += GpxTrackPoint(
                lat = endPt.lat,
                lon = endPt.lon,
                timeMs = curTimeMs + 1000L,
                speedMps = 0.0f,
                bearingDeg = lastBearing,
                accuracyM = 5.0f
            )
        }

        if (out.isNotEmpty()) {
            val lastIdx = out.lastIndex
            var runningIdx = 0
            for (step in route.steps) {
                val existing = stepStartIndices[step.stepId]
                if (existing != null) {
                    runningIdx = existing.coerceIn(0, lastIdx)
                    stepStartIndices[step.stepId] = runningIdx
                } else if (step.kind == StepKind.ARRIVE) {
                    stepStartIndices[step.stepId] = lastIdx
                } else {
                    stepStartIndices[step.stepId] = runningIdx
                }
            }
        }

        return SimulatedRouteTrack(out, stepStartIndices)
    }

    /**
     * Slices [newRoute]'s simulated track starting near [currentPosition] so mid-simulation
     * `MARK CLOSED` / `Undo` reroutes continue smoothly without snapping back to route origin.
     */
    fun sliceTrackFromPosition(
        newRoute: SkiRoute,
        currentPosition: GeoPoint?,
        startTimeMs: Long = System.currentTimeMillis(),
        spacingM: Double = DEFAULT_SPACING_M
    ): List<GpxTrackPoint> = sliceTrackFromPositionWithStepIndices(
        newRoute = newRoute,
        currentPosition = currentPosition,
        startTimeMs = startTimeMs,
        spacingM = spacingM
    ).points

    fun sliceTrackFromPositionWithStepIndices(
        newRoute: SkiRoute,
        currentPosition: GeoPoint?,
        startTimeMs: Long = System.currentTimeMillis(),
        spacingM: Double = DEFAULT_SPACING_M
    ): SimulatedRouteTrack {
        val fullTrack = buildTrackPointsWithStepIndices(newRoute, startTimeMs = startTimeMs, spacingM = spacingM)
        val full = fullTrack.points
        if (currentPosition == null || full.size <= 1) return fullTrack

        val distToFirst = GeoMath.haversineMeters(
            currentPosition.lat,
            currentPosition.lon,
            full.first().lat,
            full.first().lon
        )
        val firstToLastDist = GeoMath.haversineMeters(
            full.first().lat,
            full.first().lon,
            full.last().lat,
            full.last().lon
        )
        val isLapCycleStart = newRoute.steps.firstOrNull()?.kind == StepKind.LIFT &&
            distToFirst <= 60.0 &&
            firstToLastDist <= 100.0

        var bestIdx = 0
        var bestDist = Double.POSITIVE_INFINITY
        if (!isLapCycleStart) {
            for (i in full.indices) {
                val d = GeoMath.haversineMeters(currentPosition.lat, currentPosition.lon, full[i].lat, full[i].lon)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
        }

        val startIdx = if (isLapCycleStart) {
            0
        } else if (bestIdx + 1 < full.size) {
            val dNext = GeoMath.haversineMeters(
                currentPosition.lat,
                currentPosition.lon,
                full[bestIdx + 1].lat,
                full[bestIdx + 1].lon
            )
            val segLen = GeoMath.haversineMeters(
                full[bestIdx].lat,
                full[bestIdx].lon,
                full[bestIdx + 1].lat,
                full[bestIdx + 1].lon
            )
            if (bestDist < spacingM * 0.6 || dNext < segLen) bestIdx + 1 else bestIdx
        } else {
            bestIdx
        }

        val targetSlice = full.subList(startIdx, full.size)
        val firstTarget = targetSlice.first()
        val joinDist = GeoMath.haversineMeters(
            currentPosition.lat,
            currentPosition.lon,
            firstTarget.lat,
            firstTarget.lon
        )
        val resultPoints: List<GpxTrackPoint>
        val bridgeOffset: Int
        if (joinDist > 25.0 && joinDist <= 2000.0) {
            val bridgeSpeed = firstTarget.speedMps?.takeIf { it > 0.5f }
                ?: if (bestIdx == 0) LIFT_SPEED_MPS else RUN_SPEED_MPS
            val bridgePts = ArrayList<GpxTrackPoint>()
            val state = InterpolationState(startTimeMs, null, 0.0f)
            appendInterpolatedGeometry(
                coords = listOf(currentPosition, GeoPoint(firstTarget.lat, firstTarget.lon)),
                speedMps = bridgeSpeed,
                spacingM = spacingM,
                out = bridgePts,
                state = state
            )
            val restStartMs = if (bridgePts.isNotEmpty()) state.curTimeMs + 250L else startTimeMs
            val retimedRest = retimePoints(targetSlice, restStartMs, bridgePts.lastOrNull())
            bridgeOffset = bridgePts.size
            resultPoints = bridgePts + retimedRest
        } else {
            bridgeOffset = 0
            resultPoints = retimePoints(targetSlice, startTimeMs, prevAnchor = null)
        }

        val maxIdx = (resultPoints.size - 1).coerceAtLeast(0)
        val adjustedIndices = LinkedHashMap<String, Int>(fullTrack.stepStartPointIndices.size)
        for ((stepId, origIdx) in fullTrack.stepStartPointIndices) {
            adjustedIndices[stepId] = (bridgeOffset + (origIdx - startIdx).coerceAtLeast(0)).coerceIn(0, maxIdx)
        }
        return SimulatedRouteTrack(resultPoints, adjustedIndices)
    }

    private fun retimePoints(
        slice: List<GpxTrackPoint>,
        startTimeMs: Long,
        prevAnchor: GpxTrackPoint?
    ): List<GpxTrackPoint> {
        if (slice.isEmpty()) return emptyList()
        val out = ArrayList<GpxTrackPoint>(slice.size)
        var t = startTimeMs
        var prev = prevAnchor
        for (i in slice.indices) {
            val pt = slice[i]
            if (i > 0 || prev != null) {
                val p = prev!!
                val dist = GeoMath.haversineMeters(p.lat, p.lon, pt.lat, pt.lon)
                val spd = (pt.speedMps?.takeIf { it > 0.2f } ?: RUN_SPEED_MPS)
                val dt = if (dist < 0.2) 500L else ((dist / spd) * 1000.0).roundToLong().coerceAtLeast(250L)
                t += dt
            }
            val updated = pt.copy(timeMs = t)
            out += updated
            prev = updated
        }
        return out
    }

    private class InterpolationState(
        var curTimeMs: Long,
        var lastAdded: GeoPoint?,
        var lastBearing: Float
    )

    private fun appendInterpolatedGeometry(
        coords: List<GeoPoint>,
        speedMps: Float,
        spacingM: Double,
        out: MutableList<GpxTrackPoint>,
        state: InterpolationState
    ) {
        if (coords.size < 2) return
        val safeSpacing = spacingM.coerceAtLeast(2.0)
        val safeSpeed = speedMps.coerceAtLeast(0.5f)
        for (segIdx in 0 until coords.size - 1) {
            val a = coords[segIdx]
            val b = coords[segIdx + 1]
            val segLen = GeoMath.haversineMeters(a.lat, a.lon, b.lat, b.lon)
            if (segLen < 0.1) continue
            val segBearing = normalizeBearing(
                GeoMath.bearingDegrees(a.lat, a.lon, b.lat, b.lon).toFloat()
            )
            val subCount = ceil(segLen / safeSpacing).toInt().coerceAtLeast(1)
            for (k in 0..subCount) {
                val frac = k.toDouble() / subCount.toDouble()
                val pt = GeoPoint(
                    lat = a.lat + frac * (b.lat - a.lat),
                    lon = a.lon + frac * (b.lon - a.lon)
                )
                val prev = state.lastAdded
                if (prev != null) {
                    val dist = GeoMath.haversineMeters(prev.lat, prev.lon, pt.lat, pt.lon)
                    if (dist < 0.5) continue
                    val dtMs = ((dist / safeSpeed) * 1000.0).roundToLong().coerceAtLeast(250L)
                    state.curTimeMs += dtMs
                    state.lastBearing = normalizeBearing(
                        GeoMath.bearingDegrees(prev.lat, prev.lon, pt.lat, pt.lon).toFloat()
                    )
                } else {
                    state.lastBearing = segBearing
                }
                out += GpxTrackPoint(
                    lat = pt.lat,
                    lon = pt.lon,
                    timeMs = state.curTimeMs,
                    speedMps = speedMps,
                    bearingDeg = state.lastBearing,
                    accuracyM = 5.0f
                )
                state.lastAdded = pt
            }
        }
    }
}

/**
 * Coordinates in-app simulated route and GPX playback using [GpxReplayLocationProvider] while
 * gating hardware GPS upstream in [SkiLocationProvider].
 */
class SkiRouteSimulationController(
    private val locationProvider: SkiLocationProvider,
    private val scope: CoroutineScope
) {
    private enum class SimulationMode {
        NONE,
        ROUTE,
        GPX
    }

    companion object {
        val SPEED_PRESETS = listOf(1.0, 3.0, 5.0)
    }

    private val _isSimulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = _isSimulating.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _speedMultiplier = MutableStateFlow(1.0)
    val speedMultiplier: StateFlow<Double> = _speedMultiplier.asStateFlow()

    @Volatile
    private var mode: SimulationMode = SimulationMode.NONE

    @Volatile
    private var activeRouteUuid: String? = null

    @Volatile
    private var activeFirstStepId: String? = null

    @Volatile
    private var activeSignature: List<String>? = null

    @Volatile
    private var lastSimulatedGeoPoint: GeoPoint? = null

    @Volatile
    private var lastSimulatedTimeMs: Long = 0L

    @Volatile
    private var currentTrack: SimulatedRouteTrack? = null

    internal val currentSimulatedTrack: SimulatedRouteTrack?
        get() = currentTrack

    @Volatile
    private var activeRoute: SkiRoute? = null

    @Volatile
    private var lastEmittedPointIndex: Int = 0

    @Volatile
    private var activeLapRolloverCount: Int = 0

    private val lock = Any()
    private var replayJob: Job? = null

    fun startRouteSimulation(
        route: SkiRoute,
        routeUuid: String?,
        startStepIndex: Int = 0,
        lapRolloverCount: Int = 0
    ) {
        synchronized(lock) {
            replayJob?.cancel()
            locationProvider.setUpstreamSuppressed(true)

            val now = System.currentTimeMillis()
            val track = SkiRouteSimulator.buildTrackPointsWithStepIndices(route, startTimeMs = now)
            val clampedStepIdx = if (route.steps.isNotEmpty()) startStepIndex.coerceIn(0, route.steps.lastIndex) else 0
            val startPtIdx = if (startStepIndex > 0 && route.steps.isNotEmpty()) {
                val step = route.steps[clampedStepIdx]
                track.stepStartPointIndices[step.stepId] ?: 0
            } else {
                0
            }.coerceIn(0, (track.points.size - 1).coerceAtLeast(0))

            mode = SimulationMode.ROUTE
            activeRouteUuid = routeUuid
            activeFirstStepId = route.steps.firstOrNull()?.stepId
            activeSignature = route.canonicalEntitySignature
            activeRoute = route
            currentTrack = track
            lastEmittedPointIndex = startPtIdx
            activeLapRolloverCount = lapRolloverCount
            val initialPt = track.points.getOrNull(startPtIdx)
            lastSimulatedGeoPoint = initialPt?.let { GeoPoint(it.lat, it.lon) }
                ?: route.geometry.firstOrNull()
            lastSimulatedTimeMs = initialPt?.timeMs ?: now
            _isPaused.value = false
            _isSimulating.value = true

            launchReplayLocked(track, startPointIndex = startPtIdx)
        }
    }

    fun startGpxReplay(points: List<GpxTrackPoint>) {
        if (points.isEmpty()) return
        synchronized(lock) {
            replayJob?.cancel()
            locationProvider.setUpstreamSuppressed(true)

            val track = SimulatedRouteTrack(points = points, stepStartPointIndices = emptyMap())
            mode = SimulationMode.GPX
            activeRouteUuid = null
            activeFirstStepId = null
            activeSignature = null
            activeRoute = null
            currentTrack = track
            lastEmittedPointIndex = 0
            lastSimulatedGeoPoint = GeoPoint(points.first().lat, points.first().lon)
            lastSimulatedTimeMs = points.first().timeMs
            _isPaused.value = false
            _isSimulating.value = true

            launchReplayLocked(track, startPointIndex = 0)
        }
    }

    /**
     * Observes route transitions during active route simulation (such as 1-tap `MARK CLOSED`
     * or `Undo`) and smoothly continues playback along the newly active path near the current
     * simulated position.
     */
    fun onActiveRouteUpdated(
        newRoute: SkiRoute?,
        newRouteUuid: String?,
        lapRolloverCount: Int = activeLapRolloverCount
    ) {
        synchronized(lock) {
            if (!_isSimulating.value || mode != SimulationMode.ROUTE || newRoute == null) return
            if (newRouteUuid != null && newRouteUuid == activeRouteUuid) return
            val newFirstStepId = newRoute.steps.firstOrNull()?.stepId
            if (newFirstStepId != null &&
                newFirstStepId == activeFirstStepId &&
                newRoute.canonicalEntitySignature == activeSignature
            ) {
                return
            }

            val isLapRollover = lapRolloverCount > activeLapRolloverCount
            activeLapRolloverCount = lapRolloverCount
            activeRouteUuid = newRouteUuid
            activeFirstStepId = newFirstStepId
            activeSignature = newRoute.canonicalEntitySignature
            activeRoute = newRoute

            val resumeTimeMs = maxOf(System.currentTimeMillis(), lastSimulatedTimeMs + 300L)
            val sliced = if (isLapRollover) {
                SkiRouteSimulator.buildTrackPointsWithStepIndices(
                    route = newRoute,
                    startTimeMs = resumeTimeMs
                )
            } else {
                SkiRouteSimulator.sliceTrackFromPositionWithStepIndices(
                    newRoute = newRoute,
                    currentPosition = lastSimulatedGeoPoint,
                    startTimeMs = resumeTimeMs
                )
            }
            if (sliced.points.isNotEmpty()) {
                currentTrack = sliced
                lastEmittedPointIndex = 0
                val pt0 = sliced.points[0]
                lastSimulatedGeoPoint = GeoPoint(pt0.lat, pt0.lon)
                lastSimulatedTimeMs = pt0.timeMs
                replayJob?.cancel()
                if (_isPaused.value) {
                    val loc = GpxReplayLocationProvider(sliced.points).buildLocation(0, pt0)
                    locationProvider.emitLocation(loc)
                }
                launchReplayLocked(sliced, startPointIndex = 0)
            }
        }
    }

    fun skipToStep(stepId: String): Boolean {
        synchronized(lock) {
            if (!_isSimulating.value || mode != SimulationMode.ROUTE) return false
            val track = currentTrack ?: return false
            val targetIdx = track.stepStartPointIndices[stepId] ?: return false
            return jumpToPointIndex(targetIdx)
        }
    }

    fun skipToNextStep(): Boolean {
        synchronized(lock) {
            if (!_isSimulating.value || mode != SimulationMode.ROUTE) return false
            val track = currentTrack ?: return false
            if (track.points.isEmpty()) return false
            val steps = activeRoute?.steps.orEmpty()
            if (steps.isNotEmpty()) {
                var curStepIdx = -1
                for (i in steps.indices) {
                    val idx = track.stepStartPointIndices[steps[i].stepId] ?: continue
                    if (idx <= lastEmittedPointIndex) {
                        curStepIdx = i
                    } else {
                        break
                    }
                }
                val nextStepIdx = curStepIdx + 1
                if (nextStepIdx < steps.size) {
                    val nextStep = steps[nextStepIdx]
                    val targetPtIdx = track.stepStartPointIndices[nextStep.stepId]
                        ?: if (nextStep.kind == StepKind.ARRIVE) track.points.lastIndex else return false
                    return jumpToPointIndex(targetPtIdx)
                }
                return false
            }
            val nextIdx = track.stepStartPointIndices.values
                .filter { it > lastEmittedPointIndex }
                .minOrNull()
                ?: return false
            return jumpToPointIndex(nextIdx)
        }
    }

    fun skipToEnd(): Boolean {
        synchronized(lock) {
            if (!_isSimulating.value || mode != SimulationMode.ROUTE) return false
            val track = currentTrack ?: return false
            if (track.points.isEmpty()) return false
            return jumpToPointIndex(track.points.lastIndex)
        }
    }

    private fun jumpToPointIndex(targetPtIdx: Int): Boolean {
        synchronized(lock) {
            val track = currentTrack ?: return false
            if (track.points.isEmpty()) return false
            val clampedIdx = targetPtIdx.coerceIn(0, track.points.lastIndex)
            replayJob?.cancel()
            lastEmittedPointIndex = clampedIdx
            val pt = track.points[clampedIdx]
            lastSimulatedGeoPoint = GeoPoint(pt.lat, pt.lon)
            lastSimulatedTimeMs = pt.timeMs
            if (_isPaused.value) {
                val loc = GpxReplayLocationProvider(track.points).buildLocation(clampedIdx, pt)
                locationProvider.emitLocation(loc)
            }
            launchReplayLocked(track, startPointIndex = clampedIdx)
            return true
        }
    }

    fun cycleSpeedMultiplier(): Double {
        synchronized(lock) {
            val cur = _speedMultiplier.value
            val curIdx = SPEED_PRESETS.indexOfFirst { kotlin.math.abs(it - cur) < 0.05 }
            val next = SPEED_PRESETS[(curIdx + 1) % SPEED_PRESETS.size]
            _speedMultiplier.value = next
            return next
        }
    }

    fun setSpeedMultiplier(multiplier: Double) {
        _speedMultiplier.value = multiplier.coerceAtLeast(0.5)
    }

    fun togglePause(): Boolean {
        synchronized(lock) {
            if (!_isSimulating.value) return false
            val next = !_isPaused.value
            _isPaused.value = next
            return next
        }
    }

    fun stop() {
        synchronized(lock) {
            replayJob?.cancel()
            replayJob = null
            mode = SimulationMode.NONE
            activeRouteUuid = null
            activeFirstStepId = null
            activeSignature = null
            activeRoute = null
            currentTrack = null
            lastEmittedPointIndex = 0
            activeLapRolloverCount = 0
            lastSimulatedGeoPoint = null
            lastSimulatedTimeMs = 0L
            _isPaused.value = false
            _isSimulating.value = false
            locationProvider.setUpstreamSuppressed(false)
        }
    }

    private fun launchReplayLocked(track: SimulatedRouteTrack, startPointIndex: Int = 0) {
        val points = track.points
        if (points.isEmpty()) return
        val clampedStart = startPointIndex.coerceIn(0, points.lastIndex)
        val subPoints = if (clampedStart > 0) points.subList(clampedStart, points.size) else points
        val provider = GpxReplayLocationProvider(
            points = subPoints,
            speedMultiplier = _speedMultiplier.value,
            minTickDelayMs = 20L,
            maxTickDelayMs = 5_000L,
            synthesizeSpeedAccuracy = true,
            synthesizeMissingSpeed = true,
            speedMultiplierProvider = { _speedMultiplier.value },
            isPausedProvider = { _isPaused.value }
        )
        replayJob = scope.launch {
            var emittedOffset = 0
            provider.locationUpdates(intervalMillis = 1000L).collect { loc ->
                val callerJob = currentCoroutineContext()[Job]
                val emitted = synchronized(lock) {
                    if (callerJob === replayJob) {
                        lastEmittedPointIndex = clampedStart + emittedOffset
                        emittedOffset++
                        lastSimulatedGeoPoint = GeoPoint(loc.latitude, loc.longitude)
                        lastSimulatedTimeMs = loc.time
                        locationProvider.emitLocation(loc)
                        true
                    } else {
                        false
                    }
                }
                if (!emitted) return@collect
            }
            val callerJob = currentCoroutineContext()[Job]
            synchronized(lock) {
                if (callerJob === replayJob) {
                    mode = SimulationMode.NONE
                    _isPaused.value = false
                    _isSimulating.value = false
                }
            }
        }
    }
}
