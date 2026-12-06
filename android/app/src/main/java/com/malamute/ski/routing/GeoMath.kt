package com.malamute.ski.routing

import com.malamute.ski.graph.GeoPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class PolylineProjection(
    val distanceM: Double,
    val fractionT: Double,
    val projectedPoint: GeoPoint,
    val segmentBearingDeg: Double
)

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLam = Math.toRadians(lon2 - lon1)
        val a = sin(dPhi * 0.5) * sin(dPhi * 0.5) +
            cos(phi1) * cos(phi2) * sin(dLam * 0.5) * sin(dLam * 0.5)
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLam = Math.toRadians(lon2 - lon1)
        val y = sin(dLam) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLam)
        val deg = Math.toDegrees(atan2(y, x))
        return ((deg % 360.0) + 360.0) % 360.0
    }

    /**
     * Signed turn angle from [fromDeg] to [toDeg] in (-180.0, 180.0].
     * Positive = clockwise / right; negative = counter-clockwise / left.
     */
    fun signedAngleDiffDegrees(fromDeg: Double, toDeg: Double): Double {
        var diff = ((toDeg - fromDeg) % 360.0 + 540.0) % 360.0 - 180.0
        if (diff == -180.0) diff = 180.0
        return diff
    }

    fun absAngleDiffDegrees(aDeg: Double, bDeg: Double): Double =
        abs(signedAngleDiffDegrees(aDeg, bDeg))

    fun projectPointOntoPolyline(lat: Double, lon: Double, coords: List<GeoPoint>): PolylineProjection {
        if (coords.isEmpty()) {
            return PolylineProjection(Double.POSITIVE_INFINITY, 0.0, GeoPoint(lat, lon), 0.0)
        }
        if (coords.size == 1) {
            val p = coords[0]
            return PolylineProjection(haversineMeters(lat, lon, p.lat, p.lon), 0.0, p, 0.0)
        }

        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(1e-6)
        val mPerDegLat = Math.toRadians(1.0) * EARTH_RADIUS_M
        val mPerDegLon = mPerDegLat * cosLat

        val segLengths = DoubleArray(coords.size - 1)
        var totalLen = 0.0
        for (i in 0 until coords.size - 1) {
            val len = haversineMeters(coords[i].lat, coords[i].lon, coords[i + 1].lat, coords[i + 1].lon)
            segLengths[i] = len
            totalLen += len
        }

        if (totalLen <= 1e-6) {
            val p = coords[0]
            return PolylineProjection(haversineMeters(lat, lon, p.lat, p.lon), 0.0, p, 0.0)
        }

        var bestDistSq = Double.POSITIVE_INFINITY
        var bestFrac = 0.0
        var bestProj = coords[0]
        var bestBearing = 0.0
        var cumLen = 0.0

        for (i in 0 until coords.size - 1) {
            val a = coords[i]
            val b = coords[i + 1]
            val ax = (a.lon - lon) * mPerDegLon
            val ay = (a.lat - lat) * mPerDegLat
            val bx = (b.lon - lon) * mPerDegLon
            val by = (b.lat - lat) * mPerDegLat

            val dx = bx - ax
            val dy = by - ay
            val denom = dx * dx + dy * dy
            val segT = if (denom <= 1e-12) {
                0.0
            } else {
                (-(ax * dx + ay * dy) / denom).coerceIn(0.0, 1.0)
            }
            val px = ax + segT * dx
            val py = ay + segT * dy
            val distSq = px * px + py * py
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestProj = GeoPoint(
                    lat = a.lat + segT * (b.lat - a.lat),
                    lon = a.lon + segT * (b.lon - a.lon)
                )
                bestFrac = ((cumLen + segT * segLengths[i]) / totalLen).coerceIn(0.0, 1.0)
                bestBearing = bearingDegrees(a.lat, a.lon, b.lat, b.lon)
            }
            cumLen += segLengths[i]
        }

        return PolylineProjection(
            distanceM = sqrt(bestDistSq),
            fractionT = bestFrac,
            projectedPoint = bestProj,
            segmentBearingDeg = bestBearing
        )
    }

    fun slicePolyline(coords: List<GeoPoint>, tStart: Double, tEnd: Double): List<GeoPoint> {
        if (coords.isEmpty()) return emptyList()
        if (coords.size == 1) return listOf(coords[0], coords[0])

        val s = tStart.coerceIn(0.0, 1.0)
        val e = tEnd.coerceIn(s, 1.0)

        val segLengths = DoubleArray(coords.size - 1)
        var totalLen = 0.0
        for (i in 0 until coords.size - 1) {
            val len = haversineMeters(coords[i].lat, coords[i].lon, coords[i + 1].lat, coords[i + 1].lon)
            segLengths[i] = len
            totalLen += len
        }
        if (totalLen <= 1e-6) {
            return listOf(coords.first(), coords.last())
        }

        val startDist = s * totalLen
        val endDist = e * totalLen
        val out = ArrayList<GeoPoint>(coords.size)
        var cum = 0.0
        var addedStart = false

        for (i in 0 until coords.size - 1) {
            val a = coords[i]
            val b = coords[i + 1]
            val len = segLengths[i]
            val segEnd = cum + len

            if (!addedStart && (startDist <= segEnd + 1e-9 || i == coords.size - 2)) {
                val frac = if (len <= 1e-9) 0.0 else ((startDist - cum) / len).coerceIn(0.0, 1.0)
                out.add(interpolate(a, b, frac))
                addedStart = true
            }

            if (addedStart && segEnd > startDist + 1e-9 && segEnd < endDist - 1e-9) {
                out.add(b)
            }

            if (endDist <= segEnd + 1e-9 || i == coords.size - 2) {
                val frac = if (len <= 1e-9) 1.0 else ((endDist - cum) / len).coerceIn(0.0, 1.0)
                val endPt = interpolate(a, b, frac)
                if (out.isEmpty() || out.last() != endPt) {
                    out.add(endPt)
                }
                break
            }

            cum = segEnd
        }

        if (out.size == 1) {
            out.add(out[0])
        }
        return out
    }

    fun polylineLengthMeters(coords: List<GeoPoint>): Double {
        var total = 0.0
        for (i in 0 until coords.size - 1) {
            total += haversineMeters(coords[i].lat, coords[i].lon, coords[i + 1].lat, coords[i + 1].lon)
        }
        return total
    }

    fun pointInRing(lat: Double, lon: Double, ring: List<GeoPoint>): Boolean =
        pointInRing(lat, lon, ring, includeBoundary = true)

    fun pointStrictlyInRing(lat: Double, lon: Double, ring: List<GeoPoint>): Boolean =
        pointInRing(lat, lon, ring, includeBoundary = false)

    private fun pointInRing(
        lat: Double,
        lon: Double,
        ring: List<GeoPoint>,
        includeBoundary: Boolean
    ): Boolean {
        if (ring.size < 3) return false
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val yi = ring[i].lat
            val xi = ring[i].lon
            val yj = ring[j].lat
            val xj = ring[j].lon

            if (isPointOnSegment(lon, lat, xi, yi, xj, yj)) return includeBoundary

            val intersects = ((yi > lat) != (yj > lat)) &&
                (lon < (xj - xi) * (lat - yi) / (yj - yi) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    fun segmentCrossesRingInterior(a: GeoPoint, b: GeoPoint, ring: List<GeoPoint>): Boolean {
        if (ring.size < 3) return false
        for (t in doubleArrayOf(0.25, 0.5, 0.75)) {
            val mLat = a.lat + t * (b.lat - a.lat)
            val mLon = a.lon + t * (b.lon - a.lon)
            if (pointStrictlyInRing(mLat, mLon, ring)) return true
        }
        val n = ring.size
        val limit = if (ring.first() == ring.last()) n - 1 else n
        for (i in 0 until limit) {
            val c = ring[i]
            val d = ring[(i + 1) % n]
            val o1 = orient(a.lon, a.lat, b.lon, b.lat, c.lon, c.lat)
            val o2 = orient(a.lon, a.lat, b.lon, b.lat, d.lon, d.lat)
            val o3 = orient(c.lon, c.lat, d.lon, d.lat, a.lon, a.lat)
            val o4 = orient(c.lon, c.lat, d.lon, d.lat, b.lon, b.lat)
            if (o1 * o2 < 0 && o3 * o4 < 0) return true
        }
        return false
    }

    fun segmentStrictlyCrossesRing(a: GeoPoint, b: GeoPoint, ring: List<GeoPoint>): Boolean {
        if (ring.size < 3) return false
        val n = ring.size
        val limit = if (ring.first() == ring.last()) n - 1 else n
        for (i in 0 until limit) {
            val c = ring[i]
            val d = ring[(i + 1) % n]
            val o1 = orient(a.lon, a.lat, b.lon, b.lat, c.lon, c.lat)
            val o2 = orient(a.lon, a.lat, b.lon, b.lat, d.lon, d.lat)
            val o3 = orient(c.lon, c.lat, d.lon, d.lat, a.lon, a.lat)
            val o4 = orient(c.lon, c.lat, d.lon, d.lat, b.lon, b.lat)
            if (o1 * o2 < 0 && o3 * o4 < 0) return true
        }
        return false
    }

    private fun interpolate(a: GeoPoint, b: GeoPoint, t: Double): GeoPoint =
        GeoPoint(
            lat = a.lat + t * (b.lat - a.lat),
            lon = a.lon + t * (b.lon - a.lon)
        )

    private fun isPointOnSegment(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Boolean {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-24) {
            return abs(px - ax) <= 1e-12 && abs(py - ay) <= 1e-12
        }
        val len = sqrt(lenSq)
        val cross = (py - ay) * dx - (px - ax) * dy
        // Perpendicular distance <= 1e-9 degrees (~0.1 mm)
        if (abs(cross) > 1e-9 * len) return false
        val dot = (px - ax) * dx + (py - ay) * dy
        val tol = 1e-9 * len
        return dot >= -tol && dot <= lenSq + tol
    }

    private fun segmentsIntersect(
        ax: Double, ay: Double, bx: Double, by: Double,
        cx: Double, cy: Double, dx: Double, dy: Double
    ): Boolean {
        val o1 = orient(ax, ay, bx, by, cx, cy)
        val o2 = orient(ax, ay, bx, by, dx, dy)
        val o3 = orient(cx, cy, dx, dy, ax, ay)
        val o4 = orient(cx, cy, dx, dy, bx, by)
        if (o1 != o2 && o3 != o4) return true
        if (o1 == 0 && isPointOnSegment(cx, cy, ax, ay, bx, by)) return true
        if (o2 == 0 && isPointOnSegment(dx, dy, ax, ay, bx, by)) return true
        if (o3 == 0 && isPointOnSegment(ax, ay, cx, cy, dx, dy)) return true
        if (o4 == 0 && isPointOnSegment(bx, by, cx, cy, dx, dy)) return true
        return false
    }

    private fun orient(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Int {
        val v = (by - ay) * (cx - bx) - (bx - ax) * (cy - by)
        return when {
            v > 1e-13 -> 1
            v < -1e-13 -> -1
            else -> 0
        }
    }
}
