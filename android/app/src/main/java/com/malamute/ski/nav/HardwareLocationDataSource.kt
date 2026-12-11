package com.malamute.ski.nav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Platform [LocationManager] implementation of Ferrostar's [NavigationLocationProviding]
 * gated strictly by runtime location permissions (`ACCESS_FINE_LOCATION` or `ACCESS_COARSE_LOCATION`).
 *
 * Uses [LocationManager.GPS_PROVIDER] as primary and gates [LocationManager.FUSED_PROVIDER]
 * (API 31+) strictly behind an 8-second clean-GNSS timeout, never collecting [LocationManager.NETWORK_PROVIDER].
 */
class HardwareLocationDataSource(
    context: Context,
    private val fusedFallbackDelayMs: Long = DEFAULT_FUSED_FALLBACK_DELAY_MS,
    private val nowElapsedNanosProvider: () -> Long = SystemClock::elapsedRealtimeNanos
) : NavigationLocationProviding {

    private val appContext = context.applicationContext
    private val locationManager: LocationManager? =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    @SuppressLint("MissingPermission")
    override suspend fun lastLocation(): Location? {
        if (!hasLocationPermission(appContext)) return null
        val lm = locationManager ?: return null

        val nowNanos = nowElapsedNanosProvider()
        val candidates = mutableListOf<Location>()
        for (provider in candidateLastLocationProviders()) {
            val raw = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (isValidLastLocation(raw, nowNanos)) {
                candidates += SkiLocationProvider.sanitizedCopy(raw)
            }
        }
        if (candidates.isEmpty()) return null

        return candidates.maxWithOrNull { a, b ->
            val dtMs = (a.elapsedRealtimeNanos - b.elapsedRealtimeNanos) / 1_000_000L
            when {
                dtMs > 15_000L -> 1
                dtMs < -15_000L -> -1
                a.provider == LocationManager.GPS_PROVIDER && b.provider != LocationManager.GPS_PROVIDER -> 1
                b.provider == LocationManager.GPS_PROVIDER && a.provider != LocationManager.GPS_PROVIDER -> -1
                else -> a.elapsedRealtimeNanos.compareTo(b.elapsedRealtimeNanos)
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun locationUpdates(intervalMillis: Long): Flow<Location> = callbackFlow {
        if (!hasLocationPermission(appContext)) {
            close()
            return@callbackFlow
        }
        val lm = locationManager
        if (lm == null) {
            close()
            return@callbackFlow
        }

        val minTimeMs = intervalMillis.coerceIn(500L, 5000L)
        val fallbackWindowNanos = fusedFallbackDelayMs.coerceAtLeast(0L) * 1_000_000L
        val listenerLock = Any()
        var lastCleanGnssElapsedNanos = Long.MIN_VALUE
        var gpsRegistered = false
        var fusedRegistered = false
        var fusedWatchdogJob: Job? = null

        lateinit var fusedListener: LocationListener

        fun unregisterFusedLocked() {
            if (fusedRegistered) {
                runCatching { lm.removeUpdates(fusedListener) }
                fusedRegistered = false
            }
        }

        fun armFusedFallbackWatchdog() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            fusedWatchdogJob?.cancel()
            fusedWatchdogJob = launch {
                while (isActive) {
                    val waitMs = synchronized(listenerLock) {
                        val nowNanos = nowElapsedNanosProvider()
                        if (lastCleanGnssElapsedNanos == Long.MIN_VALUE) {
                            fusedFallbackDelayMs
                        } else {
                            val elapsedMs = ((nowNanos - lastCleanGnssElapsedNanos) / 1_000_000L).coerceAtLeast(0L)
                            (fusedFallbackDelayMs - elapsedMs).coerceAtLeast(0L)
                        }
                    }
                    if (waitMs > 0L) {
                        delay(waitMs)
                    }
                    if (!isActive) break
                    val shouldEnableFused = synchronized(listenerLock) {
                        val nowNanos = nowElapsedNanosProvider()
                        val gnssStale = lastCleanGnssElapsedNanos == Long.MIN_VALUE ||
                            (nowNanos - lastCleanGnssElapsedNanos) >= fallbackWindowNanos
                        if (gnssStale && !fusedRegistered) {
                            val enabled = runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }
                                .getOrDefault(false)
                            if (enabled) {
                                runCatching {
                                    lm.requestLocationUpdates(
                                        LocationManager.FUSED_PROVIDER,
                                        minTimeMs,
                                        0f,
                                        fusedListener,
                                        Looper.getMainLooper()
                                    )
                                    fusedRegistered = true
                                }
                            }
                        }
                        !fusedRegistered
                    }
                    if (!shouldEnableFused) break
                    delay(1_000L)
                }
            }
        }

        fusedListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (location.provider == LocationManager.NETWORK_PROVIDER) return
                val allowFused = synchronized(listenerLock) {
                    val nowNanos = nowElapsedNanosProvider()
                    lastCleanGnssElapsedNanos == Long.MIN_VALUE ||
                        (nowNanos - lastCleanGnssElapsedNanos) >= fallbackWindowNanos
                }
                if (!allowFused) return
                trySend(SkiLocationProvider.sanitizedCopy(location))
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        val gpsListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (location.provider == LocationManager.NETWORK_PROVIDER) return
                if (isCleanGnssFix(location, nowElapsedNanosProvider())) {
                    synchronized(listenerLock) {
                        lastCleanGnssElapsedNanos = nowElapsedNanosProvider()
                        unregisterFusedLocked()
                    }
                    armFusedFallbackWatchdog()
                }
                trySend(SkiLocationProvider.sanitizedCopy(location))
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        runCatching {
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                minTimeMs,
                0f,
                gpsListener,
                Looper.getMainLooper()
            )
            gpsRegistered = true
        }
        armFusedFallbackWatchdog()

        awaitClose {
            fusedWatchdogJob?.cancel()
            fusedWatchdogJob = null
            synchronized(listenerLock) {
                if (gpsRegistered) {
                    runCatching { lm.removeUpdates(gpsListener) }
                    gpsRegistered = false
                }
                unregisterFusedLocked()
            }
        }
    }

    private fun candidateLastLocationProviders(): List<String> = buildList {
        add(LocationManager.GPS_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(LocationManager.FUSED_PROVIDER)
        }
    }

    private fun isValidLastLocation(loc: Location, nowNanos: Long): Boolean {
        if (loc.provider == LocationManager.NETWORK_PROVIDER) return false
        if (!loc.latitude.isFinite() || !loc.longitude.isFinite()) return false
        if (!loc.hasAccuracy() || !loc.accuracy.isFinite() || loc.accuracy < 0f || loc.accuracy > MAX_ACCURACY_M) {
            return false
        }
        if (loc.elapsedRealtimeNanos <= 0L) return false
        val ageMs = (nowNanos - loc.elapsedRealtimeNanos) / 1_000_000L
        return ageMs in -5_000L..LAST_LOCATION_MAX_AGE_MS
    }

    private fun isCleanGnssFix(loc: Location, nowNanos: Long): Boolean {
        if (loc.provider != null && loc.provider != LocationManager.GPS_PROVIDER) return false
        if (!loc.latitude.isFinite() || !loc.longitude.isFinite()) return false
        if (!loc.hasAccuracy() || !loc.accuracy.isFinite() || loc.accuracy < 0f || loc.accuracy > MAX_ACCURACY_M) {
            return false
        }
        if (loc.elapsedRealtimeNanos <= 0L) return false
        val ageMs = (nowNanos - loc.elapsedRealtimeNanos) / 1_000_000L
        return ageMs in -5_000L..LocationJumpGuard.DEFAULT_MAX_AGE_MS
    }

    companion object {
        const val DEFAULT_FUSED_FALLBACK_DELAY_MS = 8_000L
        const val LAST_LOCATION_MAX_AGE_MS = 120_000L
        const val MAX_ACCURACY_M = 35.0f

        fun hasLocationPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }
    }
}

/**
 * Wraps [upstream] and forwards fixes only when within [paddingDegrees] (~16 km) of the active
 * resort bounding box so out-of-resort desktop or emulator testing does not jump to Mountain View.
 */
class ResortBoundedLocationSource(
    private val upstream: NavigationLocationProviding,
    private val bboxProvider: () -> List<Double>?,
    private val paddingDegrees: Double = 0.15
) : NavigationLocationProviding {

    private fun isInsideResortBounds(loc: Location): Boolean {
        val bbox = bboxProvider() ?: return true
        if (bbox.size < 4) return true
        val minLon = bbox[0] - paddingDegrees
        val minLat = bbox[1] - paddingDegrees
        val maxLon = bbox[2] + paddingDegrees
        val maxLat = bbox[3] + paddingDegrees
        return loc.latitude in minLat..maxLat && loc.longitude in minLon..maxLon
    }

    override suspend fun lastLocation(): Location? {
        val loc = upstream.lastLocation() ?: return null
        return if (isInsideResortBounds(loc)) loc else null
    }

    override fun locationUpdates(intervalMillis: Long): Flow<Location> =
        upstream.locationUpdates(intervalMillis).filter(::isInsideResortBounds)
}
