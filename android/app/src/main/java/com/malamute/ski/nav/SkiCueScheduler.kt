package com.malamute.ski.nav

import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Host-owned ski turn-by-turn audio & Garmin-ready cue scheduler.
 *
 * Replaces Ferrostar's `spokenInstructionObserver` (which stays `null`) so Malamute owns
 * asymmetric speed smoothing, 1.2s TTS wake lookahead, stopped-mid-run suppression,
 * chairlift quiet mode + 100-140 m pre-bullwheel unload cues, and unnamed-trail lookahead.
 */
class SkiCueScheduler(
    private val cueSink: CueSink? = null,
    private val cueSpeaker: CueSpeaker? = null,
    private var gradingSystem: GradingSystem = GradingSystem.NA,
    private var unitSystem: UnitSystem = UnitSystem.METRIC
) {
    companion object {
        const val ALPHA_UP = 0.45
        const val ALPHA_DOWN = 0.20
        const val TTS_WAKE_LOOKAHEAD_S = 1.2

        const val T_ADVANCE_S = 12.0
        const val D_ADVANCE_MIN_M = 90.0
        const val D_ADVANCE_MAX_M = 320.0

        const val T_ACTION_S = 3.0
        const val D_ACTION_MIN_M = 40.0
        const val D_ACTION_MAX_M = 110.0

        const val STOPPED_SPEED_THRESHOLD_MPS = 0.8
        const val STOPPED_MIN_DIST_M = 35.0

        const val LIFT_UNLOAD_LOOKAHEAD_S = 30.0
        const val LIFT_UNLOAD_MIN_M = 100.0
        const val LIFT_UNLOAD_MAX_M = 140.0

        const val FINITE_DIFF_TARGET_MS = 3000L
        const val FINITE_DIFF_MIN_MS = 1000L
        const val FINITE_DIFF_MAX_MS = 6000L
        const val MAX_PLAUSIBLE_SPEED_MPS = 40.0

        const val GARMIN_TITLE_MAX = 26
        const val GARMIN_BODY_MAX = 55

        private val METRIC_SPOKEN_BUCKETS = intArrayOf(50, 75, 100, 150, 200, 250, 300, 400, 500)
        private val IMPERIAL_SPOKEN_BUCKETS = intArrayOf(150, 250, 300, 500, 650, 800, 1000, 1300, 1600)
    }

    private data class PosFix(val lat: Double, val lon: Double, val timeMs: Long)
    private data class LatestNavContext(
        val routeUuid: String,
        val remainingSteps: List<SkiStepMeta>,
        val distanceToNextManeuverM: Double,
        val durationToNextManeuverS: Double? = null
    )

    private val posHistory = ArrayDeque<PosFix>(16)
    private var hasInitializedEma = false
    private var latestContext: LatestNavContext? = null

    var smoothedSpeedMps: Double = 0.0
        private set

    private val highestFiredStage = HashMap<Pair<String, String>, CueStage>()
    private val firedLiftBoarding = HashSet<Pair<String, String>>()
    private val firedArrivals = HashSet<String>()
    private var suppressArrivalCues = false

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _cueEvents = MutableSharedFlow<CueEvent>(replay = 0, extraBufferCapacity = 32)
    val cueEvents: SharedFlow<CueEvent> = _cueEvents.asSharedFlow()

    private val _lastCue = MutableStateFlow<CueEvent?>(null)
    val lastCue: StateFlow<CueEvent?> = _lastCue.asStateFlow()

    @Synchronized
    fun configurePreferences(gradingSystem: GradingSystem, unitSystem: UnitSystem) {
        this.gradingSystem = gradingSystem
        this.unitSystem = unitSystem
    }

    @Synchronized
    fun configureLapMode(suppressArrival: Boolean) {
        this.suppressArrivalCues = suppressArrival
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) {
            cueSpeaker?.stop()
        }
    }

    fun toggleMute(playEarcon: Boolean = false): Boolean {
        val next = !_isMuted.value
        setMuted(next)
        if (playEarcon) {
            cueSpeaker?.playMuteEarcon(next)
        }
        return next
    }

    @Synchronized
    fun resetSession() {
        posHistory.clear()
        hasInitializedEma = false
        smoothedSpeedMps = 0.0
        latestContext = null
        highestFiredStage.clear()
        firedLiftBoarding.clear()
        firedArrivals.clear()
        suppressArrivalCues = false
        _lastCue.value = null
        cueSpeaker?.stop()
    }

    @Synchronized
    fun highestStageFor(routeUuid: String, stepUuid: String): CueStage =
        highestFiredStage[routeUuid to stepUuid] ?: CueStage.NONE

    fun currentAdvanceThresholdMeters(): Double =
        (smoothedSpeedMps * (T_ADVANCE_S + TTS_WAKE_LOOKAHEAD_S)).coerceIn(D_ADVANCE_MIN_M, D_ADVANCE_MAX_M)

    fun currentActionThresholdMeters(): Double =
        (smoothedSpeedMps * (T_ACTION_S + TTS_WAKE_LOOKAHEAD_S)).coerceIn(D_ACTION_MIN_M, D_ACTION_MAX_M)

    fun currentLiftUnloadThresholdMeters(): Double =
        (smoothedSpeedMps * LIFT_UNLOAD_LOOKAHEAD_S).coerceIn(LIFT_UNLOAD_MIN_M, LIFT_UNLOAD_MAX_M)

    /**
     * Updates the asymmetric EMA speed estimate from a raw location fix.
     * Uses `sample.speedMps` directly when present (even if Android dropped `speedAccuracy`),
     * and falls back to a ~3s finite-difference velocity when `speedMps == null`.
     */
    @Synchronized
    fun onLocationSample(sample: SkiLocationSample) {
        val vRaw: Double? = if (sample.speedMps != null && sample.speedMps.isFinite() && sample.speedMps >= 0f) {
            sample.speedMps.toDouble().coerceIn(0.0, MAX_PLAUSIBLE_SPEED_MPS)
        } else {
            estimateFiniteDifferenceSpeed(sample)
        }

        // Maintain position window up to ~7s for finite-difference fallback
        if (posHistory.isNotEmpty() && sample.timeMs < posHistory.last().timeMs - 5_000L) {
            posHistory.clear()
        }
        if (posHistory.isEmpty() || sample.timeMs > posHistory.last().timeMs) {
            posHistory.addLast(PosFix(sample.lat, sample.lon, sample.timeMs))
            while (posHistory.size > 1 && sample.timeMs - posHistory.first().timeMs > 7000L) {
                if (posHistory.size > 2 && sample.timeMs - posHistory[1].timeMs >= FINITE_DIFF_TARGET_MS) {
                    posHistory.removeFirst()
                } else {
                    break
                }
            }
        }

        if (vRaw == null) return

        if (!hasInitializedEma) {
            smoothedSpeedMps = vRaw
            hasInitializedEma = true
        } else {
            val alpha = if (vRaw > smoothedSpeedMps) ALPHA_UP else ALPHA_DOWN
            smoothedSpeedMps = alpha * vRaw + (1.0 - alpha) * smoothedSpeedMps
        }
    }

    private fun estimateFiniteDifferenceSpeed(sample: SkiLocationSample): Double? {
        if (posHistory.isEmpty()) return null
        var bestAnchor: PosFix? = null
        var bestScore = Long.MAX_VALUE
        for (fix in posHistory) {
            val dt = sample.timeMs - fix.timeMs
            if (dt in FINITE_DIFF_MIN_MS..FINITE_DIFF_MAX_MS) {
                val diffFrom3s = kotlin.math.abs(dt - FINITE_DIFF_TARGET_MS)
                if (diffFrom3s < bestScore) {
                    bestScore = diffFrom3s
                    bestAnchor = fix
                }
            }
        }
        val anchor = bestAnchor ?: return null
        val dtSec = (sample.timeMs - anchor.timeMs) / 1000.0
        if (dtSec <= 0.0) return null
        val distM = GeoMath.haversineMeters(anchor.lat, anchor.lon, sample.lat, sample.lon)
        return (distM / dtSec).coerceIn(0.0, MAX_PLAUSIBLE_SPEED_MPS)
    }

    /**
     * Evaluates the current navigation progress and emits monotonic [CueEvent]s as thresholds
     * are crossed.
     */
    @Synchronized
    fun onNavigationTick(
        routeUuid: String,
        remainingSteps: List<SkiStepMeta>,
        distanceToNextManeuverM: Double,
        isOffRoute: Boolean,
        timestampMs: Long,
        durationToNextManeuverS: Double? = null
    ): CueEvent? {
        val current = remainingSteps.firstOrNull() ?: return null
        latestContext = LatestNavContext(routeUuid, remainingSteps, distanceToNextManeuverM, durationToNextManeuverS)
        val key = routeUuid to current.stepId
        val next = remainingSteps.getOrNull(1)

        if (current.kind == StepKind.ARRIVE) {
            if (suppressArrivalCues) {
                return null
            }
            if (firedArrivals.add(routeUuid)) {
                val target = current.destinationLabel.ifBlank { current.name }
                val evt = CueEvent(
                    routeUuid = routeUuid,
                    stepUuid = current.stepId,
                    type = CueType.ARRIVE,
                    spokenText = "You've arrived at $target.",
                    garminTitle = null,
                    garminBody = null,
                    distanceMeters = 0.0,
                    targetName = target,
                    timestampMs = timestampMs
                )
                highestFiredStage[key] = CueStage.ACTION
                emitEvent(evt)
                return evt
            }
            return null
        }

        // Lift Quiet Mode: one boarding summary + pre-bullwheel unload cue 100-140 m before unload
        if (current.kind == StepKind.LIFT) {
            val dUnload = currentLiftUnloadThresholdMeters()
            if (distanceToNextManeuverM <= dUnload && highestStageFor(routeUuid, current.stepId) < CueStage.ACTION) {
                highestFiredStage[key] = CueStage.ACTION
                firedLiftBoarding.add(key)
                val unloadTarget = resolveTargetDisplay(current, next, remainingSteps)
                val isUnnamedWalkNext = next != null &&
                    next.kind == StepKind.WALK &&
                    RouteStepBuilder.isUnnamedEntity(next.name)
                val unloadDiff = when {
                    next?.kind == StepKind.ARRIVE || next?.kind == StepKind.LIFT -> null
                    isUnnamedWalkNext ->
                        current.lookahead?.targetDifficulty ?: findLookaheadDifficultyFromRemaining(remainingSteps)
                    else ->
                        next?.takeIf { it.kind != StepKind.ARRIVE && it.kind != StepKind.LIFT }?.difficulty
                            ?: current.maneuver.nextDifficulty
                }
                val unloadDiffLabel = difficultyParenthetical(unloadDiff)
                val sideWord = unloadSideWord(current.maneuver.modifier)
                val sidePhrase = unloadSidePhrase(current.maneuver.modifier)
                val distLabel = formatDistShort(distanceToNextManeuverM)
                val gTitle = formatGarminTitle("$sideWord · $distLabel")
                val gBody = formatGarminBody(
                    buildString {
                        append(unloadTarget)
                        if (!unloadDiffLabel.isNullOrBlank()) append(" ($unloadDiffLabel)")
                        append(" · Summit ahead")
                    }
                )
                val spoken = "Approaching summit. Unload $sidePhrase onto $unloadTarget."
                val evt = CueEvent(
                    routeUuid = routeUuid,
                    stepUuid = current.stepId,
                    type = CueType.LIFT_UNLOAD,
                    spokenText = spoken,
                    garminTitle = gTitle,
                    garminBody = gBody,
                    distanceMeters = distanceToNextManeuverM,
                    targetName = unloadTarget,
                    timestampMs = timestampMs,
                    targetDifficulty = unloadDiff
                )
                emitEvent(evt)
                return evt
            }

            if (highestStageFor(routeUuid, current.stepId) == CueStage.NONE && firedLiftBoarding.add(key)) {
                val liftDisplay = RouteStepBuilder.formatEntityDisplayName(
                    name = current.name,
                    difficulty = current.difficulty,
                    isLift = true,
                    gradingSystem = gradingSystem
                )
                val evt = CueEvent(
                    routeUuid = routeUuid,
                    stepUuid = current.stepId,
                    type = CueType.LIFT_BOARDING,
                    spokenText = "Riding on $liftDisplay.",
                    garminTitle = null,
                    garminBody = null,
                    distanceMeters = distanceToNextManeuverM,
                    targetName = liftDisplay,
                    timestampMs = timestampMs
                )
                emitEvent(evt)
                return evt
            }
            return null
        }

        // Suppress normal run cues while completely off-route
        if (isOffRoute) return null

        val dAction = currentActionThresholdMeters()
        val dAdvance = currentAdvanceThresholdMeters()
        val currentHighest = highestStageFor(routeUuid, current.stepId)

        val targetName = resolveTargetDisplay(current, next, remainingSteps)
        val isTowardLookahead = next != null && RouteStepBuilder.isUnnamedEntity(next.name) &&
            (current.lookahead != null || findLookaheadFromRemaining(remainingSteps) != null)
        val isNamedSameRunContinue = current.maneuver.isSameRunContinuation &&
            !RouteStepBuilder.isUnnamedEntity(current.name)
        val isAmbiguousYFork = isAmbiguousYFork(current)

        // 1. ACTION stage check (takes precedence over ADVANCE so short steps suppress ADVANCE)
        if (distanceToNextManeuverM <= dAction && currentHighest < CueStage.ACTION) {
            if (isNamedSameRunContinue && !isAmbiguousYFork) {
                return null
            }
            // Stopped-mid-run ACTION suppression: hold ACTION while stationary > 35m away
            if (smoothedSpeedMps < STOPPED_SPEED_THRESHOLD_MPS && distanceToNextManeuverM > STOPPED_MIN_DIST_M) {
                return null
            }
            highestFiredStage[key] = CueStage.ACTION
            val spoken = buildActionSpoken(current, targetName, isTowardLookahead)
            val distShort = formatDistShort(distanceToNextManeuverM)
            val resolvedTargetDiff = if (isTowardLookahead) {
                current.lookahead?.targetDifficulty ?: findLookaheadDifficultyFromRemaining(remainingSteps)
            } else {
                next?.difficulty ?: current.maneuver.nextDifficulty
            }
            val diffLabel = difficultyParenthetical(resolvedTargetDiff)
            val afterName = findNextDistinctNamedAfter(remainingSteps, targetName)
            val gTitle = formatGarminTitle("${garminActionVerb(current.maneuver.type, current.maneuver.modifier)} · $distShort")
            val gBody = formatGarminBody(
                buildString {
                    append(targetName)
                    if (!diffLabel.isNullOrBlank()) append(" ($diffLabel)")
                    if (!afterName.isNullOrBlank()) append(" · Next: $afterName")
                }
            )
            val evt = CueEvent(
                routeUuid = routeUuid,
                stepUuid = current.stepId,
                type = CueType.ACTION,
                spokenText = spoken,
                garminTitle = gTitle,
                garminBody = gBody,
                distanceMeters = distanceToNextManeuverM,
                targetName = targetName,
                timestampMs = timestampMs,
                targetDifficulty = resolvedTargetDiff,
                nextAfterName = afterName
            )
            emitEvent(evt)
            return evt
        }

        // 2. ADVANCE stage check (suppressed automatically on short steps where d <= D_ACTION or total step <= D_ACTION,
        //    and suppressed on same-run splits to avoid early double-nag)
        val stepTooShortForAdvance = current.distanceMeters <= dAction || current.maneuver.isSameRunContinuation
        if (!stepTooShortForAdvance &&
            distanceToNextManeuverM > dAction &&
            distanceToNextManeuverM <= dAdvance &&
            currentHighest < CueStage.ADVANCE
        ) {
            highestFiredStage[key] = CueStage.ADVANCE
            val spoken = buildAdvanceSpoken(current, distanceToNextManeuverM, targetName, isTowardLookahead)
            val evt = CueEvent(
                routeUuid = routeUuid,
                stepUuid = current.stepId,
                type = CueType.ADVANCE,
                spokenText = spoken,
                garminTitle = null,
                garminBody = null,
                distanceMeters = distanceToNextManeuverM,
                targetName = targetName,
                timestampMs = timestampMs
            )
            emitEvent(evt)
            return evt
        }

        return null
    }

    @Synchronized
    fun onRerouted(
        routeUuid: String,
        closedTrailName: String?,
        bypassTrailName: String?,
        deltaMinutes: Int?,
        timestampMs: Long,
        isLiveClosure: Boolean = false
    ): CueEvent {
        val gTitle = when {
            !closedTrailName.isNullOrBlank() && isLiveClosure -> formatGarminTitle("CLOSED: $closedTrailName")
            !closedTrailName.isNullOrBlank() -> formatGarminTitle("AVOID: $closedTrailName")
            else -> "REROUTED"
        }
        val deltaStr = when {
            deltaMinutes != null && deltaMinutes > 0 -> " (+${deltaMinutes}m)"
            deltaMinutes != null && deltaMinutes < 0 -> " (${deltaMinutes}m)"
            else -> ""
        }
        val bypass = bypassTrailName?.takeIf { it.isNotBlank() } ?: "alternate path"
        val gBody = formatGarminBody("Via $bypass$deltaStr")
        val spoken = when {
            !closedTrailName.isNullOrBlank() && isLiveClosure -> "$closedTrailName closed. Rerouted via $bypass."
            !closedTrailName.isNullOrBlank() -> "Avoiding $closedTrailName. Rerouted via $bypass."
            else -> "Off route. Rerouted via $bypass."
        }
        val evt = CueEvent(
            routeUuid = routeUuid,
            stepUuid = "reroute-$timestampMs",
            type = CueType.REROUTED,
            spokenText = spoken,
            garminTitle = gTitle,
            garminBody = gBody,
            distanceMeters = 0.0,
            targetName = bypass,
            timestampMs = timestampMs,
            closedTrailName = closedTrailName,
            bypassTrailName = bypass,
            rerouteDeltaMinutes = deltaMinutes,
            isLiveClosure = isLiveClosure
        )
        emitEvent(evt)
        return evt
    }

    @Synchronized
    fun repeatCurrentOrLastCue(timestampMs: Long = System.currentTimeMillis()): CueEvent? {
        val ctx = latestContext
        val current = ctx?.remainingSteps?.firstOrNull()
        val prev = _lastCue.value

        val repeated: CueEvent? = when {
            current != null -> {
                val next = ctx.remainingSteps.getOrNull(1)
                val targetName = resolveTargetDisplay(current, next, ctx.remainingSteps)
                val isTowardLookahead = next != null && RouteStepBuilder.isUnnamedEntity(next.name) &&
                    (current.lookahead != null || findLookaheadFromRemaining(ctx.remainingSteps) != null)
                val (cueType, spoken, resolvedTarget) = when (current.kind) {
                    StepKind.ARRIVE -> {
                        val target = current.destinationLabel.ifBlank { current.name }
                        Triple(CueType.ARRIVE, "You've arrived at $target.", target)
                    }
                    StepKind.LIFT -> {
                        val sidePhrase = unloadSidePhrase(current.maneuver.modifier)
                        val minPart = ctx.durationToNextManeuverS
                            ?.takeIf { it >= 30.0 }
                            ?.let { sec ->
                                val mins = kotlin.math.ceil(sec / 60.0).toInt().coerceAtLeast(1)
                                if (mins == 1) ", 1 minute" else ", $mins minutes"
                            }
                            ?: ""
                        Triple(CueType.LIFT_UNLOAD, "Unload $sidePhrase onto $targetName$minPart.", targetName)
                    }
                    else -> {
                        val useAction = ctx.distanceToNextManeuverM <= 25.0 &&
                            !(current.maneuver.isSameRunContinuation && !isAmbiguousYFork(current))
                        if (useAction) {
                            Triple(CueType.ACTION, buildActionSpoken(current, targetName, isTowardLookahead), targetName)
                        } else {
                            Triple(
                                CueType.ADVANCE,
                                buildAdvanceSpoken(current, ctx.distanceToNextManeuverM, targetName, isTowardLookahead),
                                targetName
                            )
                        }
                    }
                }
                CueEvent(
                    routeUuid = ctx.routeUuid,
                    stepUuid = current.stepId,
                    type = cueType,
                    spokenText = spoken,
                    garminTitle = null,
                    garminBody = null,
                    distanceMeters = ctx.distanceToNextManeuverM,
                    targetName = resolvedTarget,
                    isRepeat = true,
                    timestampMs = timestampMs
                )
            }
            prev != null -> prev.copy(
                garminTitle = null,
                garminBody = null,
                isRepeat = true,
                timestampMs = timestampMs
            )
            else -> null
        }

        if (repeated != null) {
            _cueEvents.tryEmit(repeated)
            cueSink?.onCue(repeated)
            cueSpeaker?.speak(repeated.spokenText, "${repeated.stepUuid}-repeat-$timestampMs", urgent = true)
        }
        return repeated
    }

    private fun emitEvent(event: CueEvent) {
        _lastCue.value = event
        _cueEvents.tryEmit(event)
        cueSink?.onCue(event)
        if (!_isMuted.value) {
            val urgent = event.type == CueType.ACTION ||
                event.type == CueType.LIFT_UNLOAD ||
                event.type == CueType.REROUTED ||
                event.type == CueType.ARRIVE
            cueSpeaker?.speak(event.spokenText, "${event.routeUuid}:${event.stepUuid}:${event.type.name}", urgent = urgent)
        }
    }

    private fun resolveTargetDisplay(
        current: SkiStepMeta,
        next: SkiStepMeta?,
        remainingSteps: List<SkiStepMeta>
    ): String {
        if (current.maneuver.type == SkiManeuverType.ARRIVE || next?.kind == StepKind.ARRIVE) {
            return current.destinationLabel.ifBlank { current.maneuver.nextTitle ?: next?.name ?: "Destination" }
        }
        val directNext = current.maneuver.nextTitle ?: next?.name
        if (!directNext.isNullOrBlank() && !RouteStepBuilder.isUnnamedEntity(directNext)) {
            return directNext
        }
        current.lookahead?.let { if (it.targetName.isNotBlank()) return it.targetName }
        findLookaheadFromRemaining(remainingSteps)?.let { return it }

        val diff = next?.difficulty ?: current.maneuver.nextDifficulty ?: current.difficulty
        return when {
            next?.kind == StepKind.LIFT || current.maneuver.nextIsLift -> "lift"
            diff == RawDifficulty.WALK -> "connector"
            else -> "${diff.toRiderTier(gradingSystem).displayLabel.lowercase()} run"
        }
    }

    private fun findLookaheadFromRemaining(remainingSteps: List<SkiStepMeta>): String? {
        var cumDist = 0.0
        val maxIdx = minOf(remainingSteps.lastIndex, 3)
        for (i in 1..maxIdx) {
            if (cumDist > 400.0) break
            val s = remainingSteps[i]
            val namedArrive = s.kind == StepKind.ARRIVE &&
                s.name.isNotBlank() &&
                !s.name.equals("Pinned Location", ignoreCase = true)
            if ((s.kind != StepKind.ARRIVE && !RouteStepBuilder.isUnnamedEntity(s.name)) || namedArrive) {
                return s.name
            }
            cumDist += s.distanceMeters
        }
        return null
    }

    private fun findLookaheadDifficultyFromRemaining(remainingSteps: List<SkiStepMeta>): RawDifficulty? {
        var cumDist = 0.0
        val maxIdx = minOf(remainingSteps.lastIndex, 3)
        for (i in 1..maxIdx) {
            if (cumDist > 400.0) break
            val s = remainingSteps[i]
            if (s.kind != StepKind.ARRIVE && !RouteStepBuilder.isUnnamedEntity(s.name)) {
                return s.difficulty
            }
            cumDist += s.distanceMeters
        }
        return null
    }

    private fun findNextDistinctNamedAfter(remainingSteps: List<SkiStepMeta>, targetName: String): String? {
        for (i in 2 until remainingSteps.size) {
            val s = remainingSteps[i]
            if (s.kind == StepKind.ARRIVE) continue
            if (!RouteStepBuilder.isUnnamedEntity(s.name) && !s.name.equals(targetName, ignoreCase = true)) {
                return s.name
            }
        }
        return null
    }

    private fun isAmbiguousYFork(step: SkiStepMeta): Boolean =
        kotlin.math.abs(step.maneuver.turnAngleDeg) >= 18.0 ||
            step.maneuver.hasCompetingBranchWithin35Deg

    private fun firstDivergingBranchName(step: SkiStepMeta, targetName: String): String? =
        step.maneuver.divergingBranches
            .asSequence()
            .map { it.name.trim() }
            .firstOrNull { !RouteStepBuilder.isUnnamedEntity(it) && !it.equals(targetName, ignoreCase = true) }

    private fun buildAdvanceSpoken(
        step: SkiStepMeta,
        distM: Double,
        targetName: String,
        isTowardLookahead: Boolean
    ): String {
        val distSpoken = formatDistSpoken(distM)
        val prep = when {
            isTowardLookahead -> "toward"
            step.maneuver.isSameRunContinuation -> "on"
            else -> "onto"
        }
        val pastName = if (step.maneuver.type != SkiManeuverType.ARRIVE &&
            step.maneuver.type != SkiManeuverType.BOARD_LIFT
        ) {
            firstDivergingBranchName(step, targetName)
        } else {
            null
        }
        val pastClause = if (!pastName.isNullOrBlank()) ", past $pastName" else ""
        val base = when {
            step.maneuver.type == SkiManeuverType.ARRIVE -> "In $distSpoken, arrive at $targetName"
            step.maneuver.type == SkiManeuverType.BOARD_LIFT -> "In $distSpoken, board $targetName"
            step.maneuver.isSameRunContinuation || step.maneuver.type == SkiManeuverType.FORK ->
                "In $distSpoken, ${forkSpokenPrefix(step.maneuver.modifier).lowercase()} $prep $targetName$pastClause"
            step.maneuver.type == SkiManeuverType.CONTINUE -> "In $distSpoken, continue $prep $targetName$pastClause"
            else -> "In $distSpoken, ${modifierPhrase(step.maneuver.modifier)} $prep $targetName$pastClause"
        }
        return "$base."
    }

    private fun buildActionSpoken(
        step: SkiStepMeta,
        targetName: String,
        isTowardLookahead: Boolean
    ): String {
        val prep = when {
            isTowardLookahead -> "toward"
            step.maneuver.isSameRunContinuation -> "on"
            else -> "onto"
        }
        if (step.maneuver.type != SkiManeuverType.ARRIVE &&
            step.maneuver.type != SkiManeuverType.BOARD_LIFT &&
            (step.maneuver.isSameRunContinuation || step.maneuver.type == SkiManeuverType.FORK)
        ) {
            val prefix = forkSpokenPrefix(step.maneuver.modifier)
            return "$prefix $prep $targetName."
        }
        val base = when (step.maneuver.type) {
            SkiManeuverType.ARRIVE -> "Arriving at $targetName"
            SkiManeuverType.BOARD_LIFT -> "Board $targetName"
            SkiManeuverType.CONTINUE -> "Continue $prep $targetName"
            else -> "${modifierPhrase(step.maneuver.modifier).replaceFirstChar { it.uppercase() }} $prep $targetName"
        }
        return "$base."
    }

    private fun forkSpokenPrefix(mod: SkiManeuverModifier): String = when (mod) {
        SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "Keep right"
        SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.LEFT, SkiManeuverModifier.SHARP_LEFT -> "Keep left"
        SkiManeuverModifier.U_TURN -> "Turn around"
        SkiManeuverModifier.STRAIGHT -> "Stay straight"
    }

    private fun modifierPhrase(mod: SkiManeuverModifier): String = when (mod) {
        SkiManeuverModifier.STRAIGHT -> "continue straight"
        SkiManeuverModifier.SLIGHT_RIGHT -> "bear right"
        SkiManeuverModifier.RIGHT -> "turn right"
        SkiManeuverModifier.SHARP_RIGHT -> "sharp right"
        SkiManeuverModifier.U_TURN -> "turn around"
        SkiManeuverModifier.SHARP_LEFT -> "sharp left"
        SkiManeuverModifier.LEFT -> "turn left"
        SkiManeuverModifier.SLIGHT_LEFT -> "bear left"
    }

    private fun unloadSidePhrase(mod: SkiManeuverModifier): String = when (mod) {
        SkiManeuverModifier.LEFT, SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.SHARP_LEFT -> "left"
        SkiManeuverModifier.RIGHT, SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "right"
        else -> "at top"
    }

    private fun unloadSideWord(mod: SkiManeuverModifier): String = when (mod) {
        SkiManeuverModifier.LEFT, SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.SHARP_LEFT -> "UNLOAD LEFT"
        SkiManeuverModifier.RIGHT, SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "UNLOAD RIGHT"
        else -> "UNLOAD"
    }

    private fun garminActionVerb(type: SkiManeuverType, mod: SkiManeuverModifier): String = when (type) {
        SkiManeuverType.ARRIVE -> "ARRIVE"
        SkiManeuverType.BOARD_LIFT -> "BOARD"
        SkiManeuverType.UNLOAD_LIFT -> unloadSideWord(mod)
        SkiManeuverType.FORK -> when (mod) {
            SkiManeuverModifier.SLIGHT_RIGHT, SkiManeuverModifier.RIGHT, SkiManeuverModifier.SHARP_RIGHT -> "KEEP RIGHT"
            SkiManeuverModifier.SLIGHT_LEFT, SkiManeuverModifier.LEFT, SkiManeuverModifier.SHARP_LEFT -> "KEEP LEFT"
            SkiManeuverModifier.U_TURN -> "U-TURN"
            SkiManeuverModifier.STRAIGHT -> "STAY STRAIGHT"
        }
        else -> when (mod) {
            SkiManeuverModifier.STRAIGHT -> "STRAIGHT"
            SkiManeuverModifier.SLIGHT_RIGHT -> "BEAR RIGHT"
            SkiManeuverModifier.RIGHT -> "RIGHT"
            SkiManeuverModifier.SHARP_RIGHT -> "SHARP RIGHT"
            SkiManeuverModifier.U_TURN -> "U-TURN"
            SkiManeuverModifier.SHARP_LEFT -> "SHARP LEFT"
            SkiManeuverModifier.LEFT -> "LEFT"
            SkiManeuverModifier.SLIGHT_LEFT -> "BEAR LEFT"
        }
    }

    private fun difficultyParenthetical(diff: RawDifficulty?): String? = when (diff) {
        null, RawDifficulty.LIFT, RawDifficulty.WALK -> null
        else -> diff.toRiderTier(gradingSystem).displayLabel
    }

    private fun formatDistShort(meters: Double): String {
        val m = meters.coerceAtLeast(0.0)
        return when (unitSystem) {
            UnitSystem.METRIC -> {
                if (m >= 1000.0) String.format(java.util.Locale.US, "%.1fkm", m / 1000.0)
                else "${roundToStep(m, 10)}m"
            }
            UnitSystem.IMPERIAL -> {
                val ft = m * 3.28084
                if (ft >= 1000.0) String.format(java.util.Locale.US, "%.1fmi", m / 1609.344)
                else "${roundToStep(ft, 50)}ft"
            }
        }
    }

    private fun formatDistSpoken(meters: Double): String {
        val m = meters.coerceAtLeast(0.0)
        return when (unitSystem) {
            UnitSystem.METRIC -> when {
                m >= 1000.0 -> String.format(java.util.Locale.US, "%.1f kilometers", m / 1000.0)
                m >= 550.0 -> "${roundToStep(m, 100)} meters"
                else -> "${METRIC_SPOKEN_BUCKETS.minBy { kotlin.math.abs(m - it) }} meters"
            }
            UnitSystem.IMPERIAL -> {
                val ft = m * 3.28084
                if (ft >= 2000.0) String.format(java.util.Locale.US, "%.1f miles", m / 1609.344)
                else "${IMPERIAL_SPOKEN_BUCKETS.minBy { kotlin.math.abs(ft - it) }} feet"
            }
        }
    }

    private fun roundToStep(value: Double, step: Int): Int {
        val rounded = (value / step).roundToInt() * step
        return rounded.coerceAtLeast(step)
    }

    private fun formatGarminTitle(raw: String): String =
        sanitizeGarminText(raw).take(GARMIN_TITLE_MAX)

    private fun formatGarminBody(raw: String): String =
        sanitizeGarminText(raw).take(GARMIN_BODY_MAX)

    private fun sanitizeGarminText(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch in '\u0020'..'\u007E' || ch == '\u00B7' -> sb.append(ch)
                ch == '→' -> sb.append("->")
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim()
    }
}
