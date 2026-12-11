package com.malamute.ski.nav

import android.location.Location
import android.os.Build
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.routing.LookaheadTarget
import com.malamute.ski.routing.SkiManeuver
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.StepKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Raw location sample decoupled from Android framework [Location] stubs so
 * [SkiCueScheduler] and speed estimation can be unit-tested on pure JVM.
 */
data class SkiLocationSample(
    val lat: Double,
    val lon: Double,
    val speedMps: Float? = null,
    val bearingDeg: Float? = null,
    val altitudeM: Double? = null,
    val horizontalAccuracyM: Float? = null,
    val timeMs: Long = 0L
)

fun Location.toSkiLocationSample(): SkiLocationSample {
    val normBearing = if (hasBearing()) normalizeBearing(bearing) else null
    val rawSpeed = if (hasSpeed() && speed.isFinite() && speed >= 0f) speed else null
    val acc = if (hasAccuracy() && accuracy.isFinite()) accuracy else null
    val alt = if (hasAltitude() && altitude.isFinite()) altitude else null
    return SkiLocationSample(
        lat = latitude,
        lon = longitude,
        speedMps = rawSpeed,
        bearingDeg = normBearing,
        altitudeM = alt,
        horizontalAccuracyM = acc,
        timeMs = time
    )
}

/**
 * Normalizes any bearing into the half-open interval `[0f, 360f)`.
 */
fun normalizeBearing(rawBearing: Float): Float {
    if (!rawBearing.isFinite()) return 0f
    val mod = ((rawBearing % 360f) + 360f) % 360f
    return if (mod >= 360f) 0f else mod
}

/**
 * Synthesizes `speedAccuracyMetersPerSecond` on Android API 26+ when absent
 * (required so Ferrostar `UserLocation.kt` does not drop `Location.speed`).
 */
fun Location.withSynthesizedSpeedAccuracy(defaultSpeedAccuracyMps: Float = 0.5f): Location {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && hasSpeed() && !hasSpeedAccuracy()) {
        speedAccuracyMetersPerSecond = defaultSpeedAccuracyMps
    }
    return this
}

/**
 * Ski-specific step metadata stored in a Kotlin side-table keyed by step UUID (`annotations`).
 */
data class SkiStepMeta(
    val stepId: String,
    val routeUuid: String,
    val kind: StepKind,
    val primaryEntityId: String,
    val logicalEntityIds: List<String>,
    val name: String,
    val pisteRef: String,
    val difficulty: RawDifficulty,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val eleDeltaMeters: Double,
    val maneuver: SkiManeuver,
    val lookahead: LookaheadTarget? = null,
    val liftWaitSeconds: Double = 0.0,
    val liftRideSeconds: Double = 0.0,
    val isSurfaceLift: Boolean = false,
    val upcomingCabinNodeIds: List<Long> = emptyList(),
    val destinationLabel: String = ""
)

data class StepAdvanceTrigger(
    val fromStepId: String,
    val targetStepId: String,
    val stepsToAdvance: Int = 1
)

typealias BowlExitTrigger = StepAdvanceTrigger

enum class NavSessionMode {
    LIVE,
    STEP_PREVIEW,
    HIGH_FIDELITY_SIM
}

enum class CueStage(val rank: Int) {
    NONE(0),
    ADVANCE(1),
    ACTION(2)
}

enum class CueType {
    ADVANCE,
    ACTION,
    LIFT_BOARDING,
    LIFT_UNLOAD,
    REROUTED,
    ARRIVE
}

data class CueEvent(
    val routeUuid: String,
    val stepUuid: String,
    val type: CueType,
    val spokenText: String,
    val garminTitle: String?,
    val garminBody: String?,
    val distanceMeters: Double,
    val targetName: String,
    val isRepeat: Boolean = false,
    val timestampMs: Long,
    val targetDifficulty: RawDifficulty? = null,
    val nextAfterName: String? = null,
    val closedTrailName: String? = null,
    val bypassTrailName: String? = null,
    val rerouteDeltaMinutes: Int? = null,
    val isLiveClosure: Boolean = false
)

fun interface CueSink {
    fun onCue(event: CueEvent)
}

interface CueSpeaker {
    fun speak(text: String, utteranceId: String)
    fun speak(text: String, utteranceId: String, urgent: Boolean) {
        speak(text, utteranceId)
    }
    fun playMuteEarcon(muted: Boolean) {}
    fun stop()
}

data class SkiNavigationConfig(
    val offRouteThresholdRunM: Double = 55.0,
    val offRouteThresholdLiftM: Double = 25.0,
    val offRouteThresholdBowlM: Double = 250.0,
    val bowlNextStepMatchM: Double = 35.0,
    val shortcutStepMatchM: Double = 30.0,
    val shortcutMaxBearingDiffDeg: Double = 75.0,
    val minHorizontalAccuracyM: Double = 50.0,
    val minimumTimeBeforeRecalculation: Duration = 5.seconds,
    val minimumMovementBeforeRecalculationM: Double = 50.0
)

data class ActiveNavUiSnapshot(
    val isNavigating: Boolean = false,
    val isComplete: Boolean = false,
    val routeUuid: String? = null,
    val activeSkiRoute: SkiRoute? = null,
    val currentStepMeta: SkiStepMeta? = null,
    val nextStepMeta: SkiStepMeta? = null,
    val visualInstruction: uniffi.ferrostar.VisualInstruction? = null,
    val remainingFerrostarSteps: List<uniffi.ferrostar.RouteStep> = emptyList(),
    val distanceToNextManeuverM: Double = 0.0,
    val durationToNextManeuverS: Double = 0.0,
    val distanceRemainingM: Double = 0.0,
    val durationRemainingS: Double = 0.0,
    val isChairliftQuietMode: Boolean = false,
    val isOffRoute: Boolean = false,
    val isRecalculating: Boolean = false,
    val isMuted: Boolean = false,
    val userGeoPoint: GeoPoint? = null,
    val userBearingDeg: Double? = null,
    val lastCue: CueEvent? = null,
    val destinationLabel: String = "",
    val isLapMode: Boolean = false,
    val lapLiftName: String = "",
    val isOnLappedLiftChain: Boolean = false,
    val isQuietLineSwitchActive: Boolean = false,
    val lapRolloverCount: Int = 0
)
