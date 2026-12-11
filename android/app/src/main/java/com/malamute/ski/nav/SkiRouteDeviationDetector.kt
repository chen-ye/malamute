package com.malamute.ski.nav

import com.malamute.ski.graph.BowlPolygon
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.PolylineProjection
import com.malamute.ski.routing.StepKind
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteDeviationDetector
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripState
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure, side-effect-free Ferrostar [RouteDeviationDetector].
 *
 * CRITICAL: Never calls `ferrostarCore.advanceToNextStep()` synchronously inside
 * [checkRouteDeviation], because doing so during `onLocationUpdated` would clobber
 * the in-flight `NavState`. Instead, bowl exits and mid-run shortcuts onto a future step
 * detected for 2 consecutive ticks emit a [StepAdvanceTrigger] to [stepAdvanceTriggers]
 * for an async coroutine collector.
 */
class SkiRouteDeviationDetector(
    private val stepMetaLookup: (String) -> SkiStepMeta?,
    private val bowlLookup: (String) -> BowlPolygon?,
    private val config: SkiNavigationConfig = SkiNavigationConfig(),
    private val motionSnapshotProvider: (() -> MotionSnapshot?)? = null
) : RouteDeviationDetector {

    private data class ConsecutiveStepMatchState(
        val fromStepId: String = "",
        val targetStepId: String = "",
        val consecutiveTicks: Int = 0
    )

    private val matchState = AtomicReference(ConsecutiveStepMatchState())

    private val _stepAdvanceTriggers = Channel<StepAdvanceTrigger>(
        capacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val stepAdvanceTriggers: Flow<StepAdvanceTrigger> = _stepAdvanceTriggers.receiveAsFlow()

    override fun checkRouteDeviation(route: Route, tripState: TripState): RouteDeviation {
        if (tripState !is TripState.Navigating) {
            resetMatchState()
            return RouteDeviation.NoDeviation
        }

        val userLoc = tripState.userLocation
        if (userLoc.horizontalAccuracy > config.minHorizontalAccuracyM) {
            return RouteDeviation.NoDeviation
        }

        val remainingSteps = tripState.remainingSteps
        val currentStep = remainingSteps.firstOrNull() ?: return RouteDeviation.NoDeviation
        val currentStepId = SkiRouteAdapter.stepUuid(currentStep) ?: ""
        val currentMeta = stepMetaLookup(currentStepId)
        val lat = userLoc.coordinates.lat
        val lon = userLoc.coordinates.lng
        val userBearingDeg = userLoc.courseOverGround?.degrees?.toDouble()

        if (currentMeta?.kind == StepKind.BOWL) {
            return evaluateBowlDeviation(
                lat = lat,
                lon = lon,
                currentStep = currentStep,
                currentStepId = currentStepId,
                currentMeta = currentMeta,
                remainingSteps = remainingSteps
            )
        }

        val projCurrent = projectToStep(lat, lon, currentStep)
        val distToCurrent = projCurrent.distanceM
        val threshold = when (currentMeta?.kind) {
            StepKind.LIFT -> config.offRouteThresholdLiftM
            else -> config.offRouteThresholdRunM
        }

        if (currentMeta?.kind == StepKind.LIFT) {
            return evaluateLiftDeviation(
                lat = lat,
                lon = lon,
                userBearingDeg = userBearingDeg,
                userSpeedMps = userLoc.speed?.value,
                projCurrent = projCurrent,
                currentStep = currentStep,
                currentStepId = currentStepId,
                currentMeta = currentMeta,
                remainingSteps = remainingSteps,
                threshold = threshold
            )
        }

        if (distToCurrent <= threshold) {
            resetMatchState()
            return RouteDeviation.NoDeviation
        }

        // Detect course-aligned shortcuts onto any future non-ARRIVE step
        val futureMatch = findBestAlignedFutureMatch(
            lat = lat,
            lon = lon,
            userBearingDeg = userBearingDeg,
            remainingSteps = remainingSteps,
            maxDistM = config.shortcutStepMatchM,
            maxBearingDiffDeg = config.shortcutMaxBearingDiffDeg
        )
        if (futureMatch != null) {
            val (targetIdx, targetStepId, _) = futureMatch
            recordConsecutiveMatchAndMaybeEmit(currentStepId, targetStepId, targetIdx)
            return RouteDeviation.Deviation(
                DeviationKind.OffStepOnRoute(deviationFromStepLine = distToCurrent)
            )
        }

        resetMatchState()
        return RouteDeviation.Deviation(
            DeviationKind.CompletelyOffRoute(deviationFromRouteLine = distToCurrent)
        )
    }

    private fun evaluateLiftDeviation(
        lat: Double,
        lon: Double,
        userBearingDeg: Double?,
        userSpeedMps: Double?,
        projCurrent: PolylineProjection,
        currentStep: RouteStep,
        currentStepId: String,
        currentMeta: SkiStepMeta,
        remainingSteps: List<RouteStep>,
        threshold: Double
    ): RouteDeviation {
        val distToCurrent = projCurrent.distanceM
        val motion = motionSnapshotProvider?.invoke()
        val matchedLift = motion?.matchedLift
        val effectiveBearing = motion?.bearingDeg ?: userBearingDeg
        val angleDiffFromLift = effectiveBearing?.let {
            GeoMath.absAngleDiffDegrees(it, projCurrent.segmentBearingDeg)
        }
        val matchesMetaEntity = matchedLift != null && (
            matchedLift.liftEntityId == currentMeta.primaryEntityId ||
                matchedLift.liftEntityId in currentMeta.logicalEntityIds ||
                matchedLift.linkedLiftEntityIds.any {
                    it == currentMeta.primaryEntityId || it in currentMeta.logicalEntityIds
                }
            )
        val sameLiftDirection = matchedLift != null &&
            ((currentMeta.eleDeltaMeters < -5.0) == matchedLift.isDownload)
        val wrongLiftContradiction = matchedLift != null && (!matchesMetaEntity || !sameLiftDirection)
        if (wrongLiftContradiction) {
            resetMatchState()
            return RouteDeviation.Deviation(
                DeviationKind.CompletelyOffRoute(deviationFromRouteLine = distToCurrent)
            )
        }
        val isRidingThisLift = matchedLift != null &&
            matchesMetaEntity &&
            sameLiftDirection &&
            (angleDiffFromLift == null || angleDiffFromLift <= 75.0)

        val downhillContradiction = !isRidingThisLift && (
            (motion != null && motion.directionState == MotionDirectionState.MOVING &&
                (motion.isActiveDescent || (angleDiffFromLift != null && angleDiffFromLift > 75.0))) ||
                (userSpeedMps != null && userSpeedMps >= 8.5 && angleDiffFromLift != null && angleDiffFromLift > 95.0)
            )

        val summitPt = currentStep.geometry.lastOrNull()
        val distToSummitM = summitPt?.let { GeoMath.haversineMeters(lat, lon, it.lat, it.lng) } ?: Double.POSITIVE_INFINITY
        val inSummitExitZone = projCurrent.fractionT >= 0.85 || distToSummitM <= 45.0

        // Prompt summit exit or downhill shortcut onto the post-lift trail
        if (inSummitExitZone || downhillContradiction || distToCurrent > threshold) {
            val futureMatch = findBestAlignedFutureMatch(
                lat = lat,
                lon = lon,
                userBearingDeg = effectiveBearing,
                remainingSteps = remainingSteps,
                maxDistM = maxOf(config.shortcutStepMatchM, config.bowlNextStepMatchM),
                maxBearingDiffDeg = config.shortcutMaxBearingDiffDeg
            )
            if (futureMatch != null) {
                val (targetIdx, targetStepId, futureDist) = futureMatch
                val isSummitStepAdvance = inSummitExitZone && targetIdx == 1 &&
                    (!isRidingThisLift || (projCurrent.fractionT >= 0.90 && futureDist + 3.0 < distToCurrent))
                if (isSummitStepAdvance || downhillContradiction || distToCurrent > threshold) {
                    recordConsecutiveMatchAndMaybeEmit(currentStepId, targetStepId, targetIdx)
                    return if (distToCurrent <= threshold && !downhillContradiction) {
                        RouteDeviation.NoDeviation
                    } else {
                        RouteDeviation.Deviation(
                            DeviationKind.OffStepOnRoute(deviationFromStepLine = distToCurrent)
                        )
                    }
                }
            }
        }

        if (downhillContradiction) {
            resetMatchState()
            return RouteDeviation.Deviation(
                DeviationKind.CompletelyOffRoute(deviationFromRouteLine = distToCurrent)
            )
        }

        if (distToCurrent <= threshold) {
            resetMatchState()
            return RouteDeviation.NoDeviation
        }

        resetMatchState()
        return RouteDeviation.Deviation(
            DeviationKind.CompletelyOffRoute(deviationFromRouteLine = distToCurrent)
        )
    }

    private fun evaluateBowlDeviation(
        lat: Double,
        lon: Double,
        currentStep: RouteStep,
        currentStepId: String,
        currentMeta: SkiStepMeta,
        remainingSteps: List<RouteStep>
    ): RouteDeviation {
        val bowl = bowlLookup(currentMeta.primaryEntityId)
        val insideBowl = bowl?.contains(lat, lon) == true
        val distToCurrent = projectToStep(lat, lon, currentStep).distanceM

        var bestIdx = -1
        var bestId: String? = null
        var bestDist = Double.MAX_VALUE
        for (i in 1 until remainingSteps.size) {
            val step = remainingSteps[i]
            val sid = SkiRouteAdapter.stepUuid(step) ?: continue
            if (sid.isBlank()) continue
            val meta = stepMetaLookup(sid)
            if (meta?.kind == StepKind.ARRIVE) continue
            val dist = projectToStep(lat, lon, step).distanceM
            val qualifies = dist <= config.bowlNextStepMatchM &&
                (!insideBowl || dist + 5.0 < distToCurrent)
            if (qualifies && dist < bestDist) {
                bestDist = dist
                bestIdx = i
                bestId = sid
            }
        }

        if (bestIdx >= 1 && bestId != null) {
            recordConsecutiveMatchAndMaybeEmit(currentStepId, bestId, bestIdx)
            // Suppress reroute churn while async advance coroutine catches up
            return RouteDeviation.NoDeviation
        }

        resetMatchState()

        if (insideBowl || distToCurrent <= config.offRouteThresholdBowlM) {
            return RouteDeviation.NoDeviation
        }

        // Fallback future-step check outside bowl boundary
        val futureMatch = findBestAlignedFutureMatch(
            lat = lat,
            lon = lon,
            userBearingDeg = null,
            remainingSteps = remainingSteps,
            maxDistM = config.shortcutStepMatchM,
            maxBearingDiffDeg = 180.0
        )
        if (futureMatch != null) {
            val (targetIdx, targetStepId, _) = futureMatch
            recordConsecutiveMatchAndMaybeEmit(currentStepId, targetStepId, targetIdx)
            return RouteDeviation.Deviation(
                DeviationKind.OffStepOnRoute(deviationFromStepLine = distToCurrent)
            )
        }

        return RouteDeviation.Deviation(
            DeviationKind.CompletelyOffRoute(deviationFromRouteLine = distToCurrent)
        )
    }

    private fun findBestAlignedFutureMatch(
        lat: Double,
        lon: Double,
        userBearingDeg: Double?,
        remainingSteps: List<RouteStep>,
        maxDistM: Double,
        maxBearingDiffDeg: Double
    ): Triple<Int, String, Double>? {
        var bestIdx = -1
        var bestId = ""
        var bestDist = Double.MAX_VALUE
        for (i in 1 until remainingSteps.size) {
            val step = remainingSteps[i]
            val sid = SkiRouteAdapter.stepUuid(step) ?: continue
            if (sid.isBlank()) continue
            val meta = stepMetaLookup(sid)
            if (meta?.kind == StepKind.ARRIVE) continue
            val proj = projectToStep(lat, lon, step)
            if (proj.distanceM > maxDistM) continue
            if (userBearingDeg != null &&
                GeoMath.absAngleDiffDegrees(userBearingDeg, proj.segmentBearingDeg) > maxBearingDiffDeg
            ) {
                continue
            }
            if (proj.distanceM < bestDist) {
                bestDist = proj.distanceM
                bestIdx = i
                bestId = sid
            }
        }
        return if (bestIdx >= 1) Triple(bestIdx, bestId, bestDist) else null
    }

    private fun recordConsecutiveMatchAndMaybeEmit(
        currentStepId: String,
        targetStepId: String,
        stepsToAdvance: Int
    ) {
        val updated = matchState.updateAndGet { prev ->
            if (prev.fromStepId == currentStepId && prev.targetStepId == targetStepId) {
                prev.copy(consecutiveTicks = prev.consecutiveTicks + 1)
            } else {
                ConsecutiveStepMatchState(
                    fromStepId = currentStepId,
                    targetStepId = targetStepId,
                    consecutiveTicks = 1
                )
            }
        }
        if (updated.consecutiveTicks >= 2) {
            _stepAdvanceTriggers.trySend(
                StepAdvanceTrigger(
                    fromStepId = currentStepId,
                    targetStepId = targetStepId,
                    stepsToAdvance = stepsToAdvance
                )
            )
        }
    }

    fun reset() {
        resetMatchState()
        while (_stepAdvanceTriggers.tryReceive().isSuccess) {
            // Drain any stale queued triggers from previous session
        }
    }

    private fun resetMatchState() {
        matchState.set(ConsecutiveStepMatchState())
    }

    companion object {
        fun distanceToStepMeters(lat: Double, lon: Double, step: RouteStep): Double =
            projectToStep(lat, lon, step).distanceM

        fun projectToStep(lat: Double, lon: Double, step: RouteStep): PolylineProjection {
            if (step.geometry.isEmpty()) {
                return PolylineProjection(Double.POSITIVE_INFINITY, 0.0, GeoPoint(lat, lon), 0.0)
            }
            val pts = step.geometry.map { GeoPoint(it.lat, it.lng) }
            return GeoMath.projectPointOntoPolyline(lat, lon, pts)
        }
    }
}
