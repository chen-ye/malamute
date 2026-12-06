package com.malamute.ski.nav

import com.malamute.ski.routing.StepKind
import com.stadiamaps.ferrostar.core.CorrectiveAction
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.RouteDeviationHandler
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.TripState
import uniffi.ferrostar.Waypoint

/**
 * Reacts to [RouteDeviationHandler.correctiveActionForDeviation] callbacks from [FerrostarCore]:
 * - Returns [CorrectiveAction.DoNothing] on `StepKind.LIFT` (prevents mid-lift reroutes on chairlift sway).
 * - Returns [CorrectiveAction.DoNothing] on `DeviationKind.OffStepOnRoute` (let step-advance handle shortcuts).
 * - Triggers downhill-only auto-reroute (`GetNewRoutes`) ONLY on `DeviationKind.CompletelyOffRoute`
 *   during non-lift steps.
 */
class SkiRouteDeviationHandler(
    private val stepMetaLookup: (String) -> SkiStepMeta?,
    private val activeMetaFallback: () -> SkiStepMeta? = { null },
    private val onLiftDeviationIgnored: (String) -> Unit = {},
    private val onDownhillRerouteRequested: (DeviationKind.CompletelyOffRoute) -> Unit = {}
) : RouteDeviationHandler {

    override fun correctiveActionForDeviation(
        core: FerrostarCore,
        deviation: DeviationKind,
        remainingWaypoints: List<Waypoint>
    ): CorrectiveAction {
        if (deviation !is DeviationKind.CompletelyOffRoute) {
            return CorrectiveAction.DoNothing
        }

        val tripState = core.state.value.tripState as? TripState.Navigating
        val currentStep = tripState?.remainingSteps?.firstOrNull()
        val meta = SkiRouteAdapter.stepUuid(currentStep)?.let(stepMetaLookup) ?: activeMetaFallback()
            ?: return CorrectiveAction.DoNothing

        if (meta.kind == StepKind.LIFT) {
            onLiftDeviationIgnored(meta.primaryEntityId)
            return CorrectiveAction.DoNothing
        }

        onDownhillRerouteRequested(deviation)
        return CorrectiveAction.GetNewRoutes(remainingWaypoints)
    }
}
