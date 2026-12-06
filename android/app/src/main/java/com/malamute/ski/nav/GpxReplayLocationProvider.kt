package com.malamute.ski.nav

import android.location.Location
import android.os.Build
import android.os.SystemClock
import com.malamute.ski.routing.GeoMath
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import org.w3c.dom.Element
import java.io.InputStream
import java.time.Instant
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class GpxTrackPoint(
    val lat: Double,
    val lon: Double,
    val eleM: Double? = null,
    val timeMs: Long,
    val speedMps: Float? = null,
    val bearingDeg: Float? = null,
    val accuracyM: Float = 6.0f
)

object GpxParser {
    fun parse(xmlText: String, defaultStartMs: Long = 1_735_000_000_000L): List<GpxTrackPoint> {
        return xmlText.byteInputStream().use { parse(it, defaultStartMs) }
    }

    fun parse(stream: InputStream, defaultStartMs: Long = 1_735_000_000_000L): List<GpxTrackPoint> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { isExpandEntityReferences = false }
            runCatching { isXIncludeAware = false }
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = factory.newDocumentBuilder().parse(stream)
        val trkpts = doc.getElementsByTagName("trkpt")
        val nodes = if (trkpts.length > 0) trkpts else doc.getElementsByTagName("wpt")
        val out = ArrayList<GpxTrackPoint>(nodes.length)

        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val lat = el.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = el.getAttribute("lon").toDoubleOrNull() ?: continue
            val eleM = childText(el, "ele")?.toDoubleOrNull()
            val timeIso = childText(el, "time")
            val timeMs = if (!timeIso.isNullOrBlank()) {
                runCatching { Instant.parse(timeIso).toEpochMilli() }.getOrElse { defaultStartMs + i * 1000L }
            } else {
                defaultStartMs + i * 1000L
            }
            val speed = childText(el, "speed")?.toFloatOrNull()
            val bearing = childText(el, "course")?.toFloatOrNull()
                ?: childText(el, "bearing")?.toFloatOrNull()
            val acc = childText(el, "hdop")?.toFloatOrNull()?.times(4.0f)?.coerceIn(3f, 25f) ?: 6.0f
            out.add(
                GpxTrackPoint(
                    lat = lat,
                    lon = lon,
                    eleM = eleM,
                    timeMs = timeMs,
                    speedMps = speed,
                    bearingDeg = bearing,
                    accuracyM = acc
                )
            )
        }
        return out
    }

    private fun childText(parent: Element, tagName: String): String? {
        val list = parent.getElementsByTagName(tagName)
        if (list.length == 0) return null
        return list.item(0)?.textContent?.trim()
    }
}

/**
 * Deterministic accelerated GPX/fixture location replay provider implementing Ferrostar's
 * [com.stadiamaps.ferrostar.core.location.NavigationLocationProviding].
 *
 * Explicitly synthesizes `speedAccuracyMetersPerSecond` on API 26+ so Ferrostar's
 * `Location.toUserLocation()` preserves speed during replay, while preserving simulated GPX
 * `time` timestamps for accurate finite-difference velocity calculation.
 */
class GpxReplayLocationProvider(
    private val points: List<GpxTrackPoint>,
    private val speedMultiplier: Double = 25.0,
    private val minTickDelayMs: Long = 20L,
    private val maxTickDelayMs: Long = 150L,
    private val synthesizeSpeedAccuracy: Boolean = true,
    private val synthesizeMissingSpeed: Boolean = true,
    private val speedMultiplierProvider: () -> Double = { speedMultiplier },
    private val isPausedProvider: () -> Boolean = { false }
) : com.stadiamaps.ferrostar.core.location.NavigationLocationProviding {

    private val _completed = MutableStateFlow(points.isEmpty())
    val completed: StateFlow<Boolean> = _completed.asStateFlow()

    @Volatile
    private var lastEmitted: Location? = points.firstOrNull()?.let { buildLocation(0, it) }

    override suspend fun lastLocation(): Location? = lastEmitted?.let { Location(it) }

    override fun locationUpdates(intervalMillis: Long): Flow<Location> = flow {
        _completed.value = false
        for (i in points.indices) {
            if (i > 0) {
                val dtSimMs = (points[i].timeMs - points[i - 1].timeMs).coerceAtLeast(100L)
                waitResponsive(dtSimMs)
            } else {
                while (isPausedProvider()) {
                    delay(50L)
                }
            }
            val loc = buildLocation(i, points[i])
            lastEmitted = loc
            emit(loc)
        }
        _completed.value = true
    }

    private suspend fun waitResponsive(dtSimMs: Long) {
        var remainingSimMs = dtSimMs.toDouble()
        var wallElapsedMs = 0L
        while (remainingSimMs > 0.0 || wallElapsedMs < minTickDelayMs) {
            while (isPausedProvider()) {
                delay(50L)
            }
            val mult = speedMultiplierProvider().coerceAtLeast(0.1)
            val estRemainingWallMs = (remainingSimMs / mult).toLong()
            val neededWallMs = maxOf(estRemainingWallMs, minTickDelayMs - wallElapsedMs)
            if (neededWallMs <= 0L) break
            if (wallElapsedMs >= maxTickDelayMs) break

            val stepWallMs = neededWallMs
                .coerceAtMost(maxTickDelayMs - wallElapsedMs)
                .coerceAtMost(50L)
                .coerceAtLeast(1L)
            delay(stepWallMs)
            wallElapsedMs += stepWallMs
            remainingSimMs -= stepWallMs * mult
            if (wallElapsedMs >= maxTickDelayMs) break
        }
        while (isPausedProvider()) {
            delay(50L)
        }
    }

    fun buildLocation(index: Int, pt: GpxTrackPoint): Location {
        val prev = points.getOrNull(index - 1)
        val next = points.getOrNull(index + 1)
        val loc = Location("gpx-replay").apply {
            latitude = pt.lat
            longitude = pt.lon
            time = pt.timeMs
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            accuracy = pt.accuracyM
            if (pt.eleM != null) {
                altitude = pt.eleM
            }
        }

        val computedBearing: Float? = when {
            pt.bearingDeg != null -> normalizeBearing(pt.bearingDeg)
            prev != null && (prev.lat != pt.lat || prev.lon != pt.lon) ->
                normalizeBearing(GeoMath.bearingDegrees(prev.lat, prev.lon, pt.lat, pt.lon).toFloat())
            next != null && (next.lat != pt.lat || next.lon != pt.lon) ->
                normalizeBearing(GeoMath.bearingDegrees(pt.lat, pt.lon, next.lat, next.lon).toFloat())
            else -> null
        }
        if (computedBearing != null) {
            loc.bearing = computedBearing
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                loc.bearingAccuracyDegrees = 5.0f
            }
        }

        val resolvedSpeed: Float? = when {
            pt.speedMps != null -> pt.speedMps.coerceAtLeast(0f)
            synthesizeMissingSpeed && prev != null -> {
                val dtS = ((pt.timeMs - prev.timeMs).coerceAtLeast(100L)) / 1000.0
                val distM = GeoMath.haversineMeters(prev.lat, prev.lon, pt.lat, pt.lon)
                (distM / dtS).toFloat().coerceIn(0f, SkiCueScheduler.MAX_PLAUSIBLE_SPEED_MPS.toFloat())
            }
            else -> null
        }
        if (resolvedSpeed != null) {
            loc.speed = resolvedSpeed
            if (synthesizeSpeedAccuracy) {
                loc.withSynthesizedSpeedAccuracy(0.5f)
            }
        }
        return loc
    }
}
