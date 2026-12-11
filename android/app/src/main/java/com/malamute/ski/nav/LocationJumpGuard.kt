package com.malamute.ski.nav

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.malamute.ski.routing.GeoMath

enum class JumpRejectionReason {
    INVALID_COORDINATES,
    NETWORK_PROVIDER_DISALLOWED,
    MISSING_ACCURACY,
    POOR_ACCURACY,
    MISSING_ELAPSED_TIME,
    STALE_FIX,
    FUTURE_ELAPSED_TIME,
    NON_MONOTONIC_ELAPSED_TIME,
    UNCORROBORATED_JUMP
}

data class LocationJumpEvent(
    val reason: JumpRejectionReason,
    val lat: Double,
    val lon: Double,
    val provider: String?,
    val accuracyM: Float?,
    val ageMs: Long,
    val distanceFromAnchorM: Double? = null,
    val impliedSpeedMps: Double? = null
)

sealed interface LocationGuardDecision {
    data class Accepted(
        val location: Location,
        val reanchored: Boolean = false
    ) : LocationGuardDecision

    data class Rejected(
        val event: LocationJumpEvent
    ) : LocationGuardDecision
}

/**
 * Stateful GPS jump and fix-hygiene guard upstream of [SkiLocationProvider] consumers and
 * [BreadcrumbTracker].
 *
 * Enforces:
 * 1. Valid finite coordinates and non-`NETWORK_PROVIDER`.
 * 2. Present accuracy with `accuracy <= 35f` m.
 * 3. Monotonic `elapsedRealtimeNanos` max-age (`<= 15_000 ms`) and strict chronological ordering.
 * 4. Suppression of uncorroborated `> 250 m` jumps at `> 42 m/s` within `<= 30 s`, re-anchoring
 *    only once corroborated by 2 consecutive consistent fixes (`<= 120 m` apart).
 */
class LocationJumpGuard(
    private val maxAccuracyM: Float = DEFAULT_MAX_ACCURACY_M,
    private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    private val minJumpDistanceM: Double = DEFAULT_MIN_JUMP_DISTANCE_M,
    private val maxPlausibleSpeedMps: Double = DEFAULT_MAX_PLAUSIBLE_SPEED_MPS,
    private val jumpWindowMs: Long = DEFAULT_JUMP_WINDOW_MS,
    private val reanchorConsistencyM: Double = DEFAULT_REANCHOR_CONSISTENCY_M,
    private val nowElapsedNanosProvider: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val onJumpRejected: ((LocationJumpEvent) -> Unit)? = null
) {
    private data class AnchorFix(
        val lat: Double,
        val lon: Double,
        val elapsedNanos: Long
    )

    private val lock = Any()
    private var lastAccepted: AnchorFix? = null
    private var pendingReanchor: AnchorFix? = null

    @Volatile
    private var dynamicJumpRejectedCallback: ((LocationJumpEvent) -> Unit)? = null

    fun setOnJumpRejectedListener(listener: ((LocationJumpEvent) -> Unit)?) {
        dynamicJumpRejectedCallback = listener
    }

    fun hasOnJumpRejectedListener(): Boolean =
        onJumpRejected != null || dynamicJumpRejectedCallback != null

    fun reset() {
        synchronized(lock) {
            lastAccepted = null
            pendingReanchor = null
        }
    }

    fun accept(location: Location): Boolean = evaluate(location) is LocationGuardDecision.Accepted

    fun evaluate(location: Location): LocationGuardDecision {
        val lat = location.latitude
        val lon = location.longitude
        val provider = location.provider
        val hasAcc = location.hasAccuracy()
        val acc = if (hasAcc) location.accuracy else null

        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.INVALID_COORDINATES,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = 0L
                ),
                notifyCallback = false
            )
        }

        if (provider == LocationManager.NETWORK_PROVIDER) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.NETWORK_PROVIDER_DISALLOWED,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = 0L
                ),
                notifyCallback = false
            )
        }

        if (!hasAcc || acc == null || !acc.isFinite() || acc < 0f) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.MISSING_ACCURACY,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = 0L
                ),
                notifyCallback = false
            )
        }

        if (acc > maxAccuracyM) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.POOR_ACCURACY,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = 0L
                ),
                notifyCallback = false
            )
        }

        val elapsedNanos = location.elapsedRealtimeNanos
        if (elapsedNanos <= 0L) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.MISSING_ELAPSED_TIME,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = Long.MAX_VALUE
                ),
                notifyCallback = false
            )
        }

        val nowNanos = nowElapsedNanosProvider()
        val ageMs = (nowNanos - elapsedNanos) / 1_000_000L
        if (ageMs > maxAgeMs) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.STALE_FIX,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = ageMs
                ),
                notifyCallback = false
            )
        }
        if (ageMs < -MAX_CLOCK_AHEAD_TOLERANCE_MS) {
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.FUTURE_ELAPSED_TIME,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = ageMs
                ),
                notifyCallback = false
            )
        }

        synchronized(lock) {
            val anchor = lastAccepted
            if (anchor == null) {
                lastAccepted = AnchorFix(lat, lon, elapsedNanos)
                pendingReanchor = null
                return LocationGuardDecision.Accepted(location)
            }

            if (elapsedNanos <= anchor.elapsedNanos) {
                return reject(
                    LocationJumpEvent(
                        reason = JumpRejectionReason.NON_MONOTONIC_ELAPSED_TIME,
                        lat = lat,
                        lon = lon,
                        provider = provider,
                        accuracyM = acc,
                        ageMs = ageMs
                    ),
                    notifyCallback = false
                )
            }

            val dtMs = (elapsedNanos - anchor.elapsedNanos) / 1_000_000.0
            val distM = GeoMath.haversineMeters(anchor.lat, anchor.lon, lat, lon)
            val impliedSpeedMps = if (dtMs > 0.0) distM / (dtMs / 1000.0) else Double.POSITIVE_INFINITY

            val isSuspiciousJump = dtMs <= jumpWindowMs.toDouble() &&
                distM > minJumpDistanceM &&
                impliedSpeedMps > maxPlausibleSpeedMps

            if (!isSuspiciousJump) {
                lastAccepted = AnchorFix(lat, lon, elapsedNanos)
                pendingReanchor = null
                return LocationGuardDecision.Accepted(location)
            }

            val pending = pendingReanchor
            if (pending != null &&
                elapsedNanos > pending.elapsedNanos &&
                (elapsedNanos - pending.elapsedNanos) <= jumpWindowMs * 1_000_000L &&
                GeoMath.haversineMeters(pending.lat, pending.lon, lat, lon) <= reanchorConsistencyM
            ) {
                lastAccepted = AnchorFix(lat, lon, elapsedNanos)
                pendingReanchor = null
                return LocationGuardDecision.Accepted(location, reanchored = true)
            }

            if (pending == null || elapsedNanos > pending.elapsedNanos) {
                pendingReanchor = AnchorFix(lat, lon, elapsedNanos)
            }
            return reject(
                LocationJumpEvent(
                    reason = JumpRejectionReason.UNCORROBORATED_JUMP,
                    lat = lat,
                    lon = lon,
                    provider = provider,
                    accuracyM = acc,
                    ageMs = ageMs,
                    distanceFromAnchorM = distM,
                    impliedSpeedMps = impliedSpeedMps
                ),
                notifyCallback = true
            )
        }
    }

    private fun reject(
        event: LocationJumpEvent,
        notifyCallback: Boolean
    ): LocationGuardDecision.Rejected {
        if (notifyCallback) {
            onJumpRejected?.invoke(event)
            dynamicJumpRejectedCallback?.invoke(event)
        }
        return LocationGuardDecision.Rejected(event)
    }

    companion object {
        const val DEFAULT_MAX_ACCURACY_M = 35.0f
        const val DEFAULT_MAX_AGE_MS = 15_000L
        const val DEFAULT_MIN_JUMP_DISTANCE_M = 250.0
        const val DEFAULT_MAX_PLAUSIBLE_SPEED_MPS = 42.0
        const val DEFAULT_JUMP_WINDOW_MS = 30_000L
        const val DEFAULT_REANCHOR_CONSISTENCY_M = 120.0
        private const val MAX_CLOCK_AHEAD_TOLERANCE_MS = 5_000L
    }
}
