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
import androidx.core.content.ContextCompat
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filter

/**
 * Platform [LocationManager] implementation of Ferrostar's [NavigationLocationProviding]
 * gated strictly by runtime location permissions (`ACCESS_FINE_LOCATION` or `ACCESS_COARSE_LOCATION`).
 */
class HardwareLocationDataSource(
    context: Context
) : NavigationLocationProviding {

    private val appContext = context.applicationContext
    private val locationManager: LocationManager? =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    @SuppressLint("MissingPermission")
    override suspend fun lastLocation(): Location? {
        if (!hasLocationPermission(appContext)) return null
        val lm = locationManager ?: return null

        val candidates = mutableListOf<Location>()
        for (provider in candidateProviders()) {
            runCatching { lm.getLastKnownLocation(provider) }
                .getOrNull()
                ?.let { candidates += SkiLocationProvider.sanitizedCopy(it) }
        }
        if (candidates.isEmpty()) return null

        return candidates.maxWithOrNull { a, b ->
            val dt = a.time - b.time
            when {
                dt > 15_000L -> 1
                dt < -15_000L -> -1
                a.provider == LocationManager.GPS_PROVIDER && b.provider != LocationManager.GPS_PROVIDER -> 1
                b.provider == LocationManager.GPS_PROVIDER && a.provider != LocationManager.GPS_PROVIDER -> -1
                else -> dt.compareTo(0L)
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

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                trySend(SkiLocationProvider.sanitizedCopy(location))
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        val minTimeMs = intervalMillis.coerceIn(500L, 5000L)
        var registeredAny = false
        for (provider in candidateProviders()) {
            val enabled = runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
            if (!enabled) continue
            runCatching {
                lm.requestLocationUpdates(
                    provider,
                    minTimeMs,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                registeredAny = true
            }
        }
        if (!registeredAny) {
            // Fall back to GPS_PROVIDER registration directly if providers report disabled initially
            runCatching {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    minTimeMs,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                registeredAny = true
            }
        }

        awaitClose {
            if (registeredAny) {
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }

    private fun candidateProviders(): List<String> = buildList {
        add(LocationManager.GPS_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(LocationManager.FUSED_PROVIDER)
        }
        add(LocationManager.NETWORK_PROVIDER)
    }

    companion object {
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
 * Wraps [upstream] and forwards fixes only when within [paddingDegrees] (~50 km) of the active
 * resort bounding box so out-of-resort desktop or emulator testing does not jump to Mountain View.
 */
class ResortBoundedLocationSource(
    private val upstream: NavigationLocationProviding,
    private val bboxProvider: () -> List<Double>?,
    private val paddingDegrees: Double = 0.45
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
