package com.malamute.ski.nav

import android.location.Location
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn

/**
 * Location adapter bridging any upstream [com.stadiamaps.ferrostar.core.location.NavigationLocationProviding]
 * (or pushed fixes) to Ferrostar while exposing a raw [Location] tee that preserves `Location.speed`
 * (bypassing Ferrostar `UserLocation.kt` dropping `speed` when `!hasSpeedAccuracy()`).
 *
 * Normalizes every emitted bearing into `[0f, 360f)`, applies [LocationJumpGuard] upstream of
 * consumers, and starts/stops upstream collection lazily while active subscribers exist
 * (`SharingStarted.WhileSubscribed`).
 */
class SkiLocationProvider(
    private val upstream: com.stadiamaps.ferrostar.core.location.NavigationLocationProviding? = null,
    initialLocation: Location? = null,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    val jumpGuard: LocationJumpGuard = LocationJumpGuard()
) : com.stadiamaps.ferrostar.core.location.NavigationLocationProviding {

    private val _latestRawLocation = MutableStateFlow(initialLocation?.let(::sanitizedCopy))
    val latestRawLocation: StateFlow<Location?> = _latestRawLocation.asStateFlow()

    private val pushedLocations = MutableSharedFlow<Location>(
        replay = 1,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val permissionEpoch = MutableStateFlow(0)
    private val _upstreamSuppressed = MutableStateFlow(false)
    val isUpstreamSuppressed: StateFlow<Boolean> = _upstreamSuppressed.asStateFlow()

    init {
        if (initialLocation != null) {
            pushedLocations.tryEmit(sanitizedCopy(initialLocation))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val upstreamFlow: Flow<Location> = upstream?.let { source ->
        combine(_upstreamSuppressed, permissionEpoch) { suppressed, epoch -> suppressed to epoch }
            .flatMapLatest { (suppressed, _) ->
                if (suppressed) {
                    emptyFlow()
                } else {
                    source.locationUpdates(intervalMillis = 1000L)
                }
            }
            .map(::sanitizedCopy)
            .mapNotNull { loc ->
                if (loc.provider == "gpx-replay" || jumpGuard.accept(loc)) loc else null
            }
            .onEach { _latestRawLocation.value = it }
    } ?: emptyFlow()

    val rawLocationUpdates: SharedFlow<Location> = merge(pushedLocations, upstreamFlow)
        .shareIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(
                stopTimeoutMillis = 100L,
                replayExpirationMillis = 0L
            ),
            replay = 1
        )

    fun refreshPermissions() {
        jumpGuard.reset()
        permissionEpoch.value++
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun setUpstreamSuppressed(suppressed: Boolean) {
        val wasSuppressed = _upstreamSuppressed.value
        _upstreamSuppressed.value = suppressed
        if (wasSuppressed && !suppressed) {
            jumpGuard.reset()
            _latestRawLocation.value = null
            pushedLocations.resetReplayCache()
        }
    }

    fun emitLocation(raw: Location) {
        val normalized = sanitizedCopy(raw)
        _latestRawLocation.value = normalized
        pushedLocations.tryEmit(normalized)
    }

    fun close() {
        // Upstream flow automatically unsubscribes via WhileSubscribed once collectors cancel
    }

    override suspend fun lastLocation(): Location? {
        return if (_upstreamSuppressed.value) {
            _latestRawLocation.value?.let(::Location)
        } else {
            _latestRawLocation.value?.let(::Location) ?: upstream?.lastLocation()?.let(::sanitizedCopy)
        }
    }

    override fun locationUpdates(intervalMillis: Long): Flow<Location> {
        return rawLocationUpdates.map { Location(it) }
    }

    companion object {
        fun sanitizedCopy(source: Location): Location {
            val copy = Location(source)
            if (copy.hasBearing()) {
                copy.bearing = normalizeBearing(copy.bearing)
            }
            return copy
        }
    }
}
