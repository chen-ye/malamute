package com.malamute.ski.graph

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin ISO WKB reader supporting 2D LineString, Polygon (with holes), and MultiPolygon
 * produced by Shapely `wkb.dumps(...)`, with tolerance for EWKB SRID or Z/M dimensions.
 */
object WkbReader {
    private const val WKB_LINE_STRING = 2
    private const val WKB_POLYGON = 3
    private const val WKB_MULTI_POLYGON = 6

    private const val EWKB_Z_FLAG = 0x80000000.toInt()
    private const val EWKB_M_FLAG = 0x40000000
    private const val EWKB_SRID_FLAG = 0x20000000

    fun readLineString(bytes: ByteArray): List<GeoPoint> {
        if (bytes.isEmpty()) return emptyList()
        val buf = ByteBuffer.wrap(bytes)
        return readLineString(buf)
    }

    fun readPolygonOrMultiPolygon(bytes: ByteArray): List<PolygonWithHoles> {
        if (bytes.isEmpty()) return emptyList()
        val buf = ByteBuffer.wrap(bytes)
        return readGeometryPolygons(buf)
    }

    private fun readLineString(buf: ByteBuffer): List<GeoPoint> {
        val header = readHeader(buf)
        require(header.baseType == WKB_LINE_STRING) {
            "Expected WKB LineString (2), got ${header.baseType}"
        }
        val numPoints = buf.int
        require(numPoints >= 0) { "Negative WKB point count: $numPoints" }
        val bytesPerPoint = 16 + (if (header.hasZ) 8 else 0) + (if (header.hasM) 8 else 0)
        val safeCap = minOf(numPoints, buf.remaining() / bytesPerPoint).coerceAtLeast(0)
        val points = ArrayList<GeoPoint>(safeCap)
        for (i in 0 until numPoints) {
            val lon = buf.double
            val lat = buf.double
            if (header.hasZ) buf.double
            if (header.hasM) buf.double
            points.add(GeoPoint(lat = lat, lon = lon))
        }
        return points
    }

    private fun readGeometryPolygons(buf: ByteBuffer): List<PolygonWithHoles> {
        val header = readHeader(buf)
        return when (header.baseType) {
            WKB_POLYGON -> listOf(readPolygonBody(buf, header))
            WKB_MULTI_POLYGON -> {
                val count = buf.int
                require(count >= 0) { "Negative WKB polygon count: $count" }
                val safeCap = minOf(count, buf.remaining() / 9).coerceAtLeast(0)
                val list = ArrayList<PolygonWithHoles>(safeCap)
                for (i in 0 until count) {
                    val subHeader = readHeader(buf)
                    require(subHeader.baseType == WKB_POLYGON) {
                        "Expected Polygon inside MultiPolygon, got ${subHeader.baseType}"
                    }
                    list.add(readPolygonBody(buf, subHeader))
                }
                list
            }
            else -> throw IllegalArgumentException("Expected Polygon (3) or MultiPolygon (6), got ${header.baseType}")
        }
    }

    private fun readPolygonBody(buf: ByteBuffer, header: WkbHeader): PolygonWithHoles {
        val numRings = buf.int
        if (numRings <= 0) {
            return PolygonWithHoles(emptyList(), emptyList())
        }
        val exterior = readRing(buf, header)
        val holes = if (numRings > 1) {
            val safeCap = minOf(numRings - 1, buf.remaining() / 4).coerceAtLeast(0)
            ArrayList<List<GeoPoint>>(safeCap).apply {
                for (r in 1 until numRings) {
                    add(readRing(buf, header))
                }
            }
        } else {
            emptyList()
        }
        return PolygonWithHoles(exterior = exterior, holes = holes)
    }

    private fun readRing(buf: ByteBuffer, header: WkbHeader): List<GeoPoint> {
        val numPoints = buf.int
        require(numPoints >= 0) { "Negative WKB ring point count: $numPoints" }
        val bytesPerPoint = 16 + (if (header.hasZ) 8 else 0) + (if (header.hasM) 8 else 0)
        val safeCap = minOf(numPoints, buf.remaining() / bytesPerPoint).coerceAtLeast(0)
        val points = ArrayList<GeoPoint>(safeCap)
        for (i in 0 until numPoints) {
            val lon = buf.double
            val lat = buf.double
            if (header.hasZ) buf.double
            if (header.hasM) buf.double
            points.add(GeoPoint(lat = lat, lon = lon))
        }
        return points
    }

    private data class WkbHeader(val baseType: Int, val hasZ: Boolean, val hasM: Boolean)

    private fun readHeader(buf: ByteBuffer): WkbHeader {
        val byteOrder = buf.get().toInt() and 0xFF
        buf.order(if (byteOrder == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        val rawType = buf.int
        val hasSrid = (rawType and EWKB_SRID_FLAG) != 0
        var hasZ = (rawType and EWKB_Z_FLAG) != 0
        var hasM = (rawType and EWKB_M_FLAG) != 0
        var baseType = rawType and 0x0FFFFFFF
        if (baseType >= 3000) {
            hasZ = true
            hasM = true
            baseType -= 3000
        } else if (baseType >= 2000) {
            hasM = true
            baseType -= 2000
        } else if (baseType >= 1000) {
            hasZ = true
            baseType -= 1000
        }
        if (hasSrid) {
            buf.int // consume SRID
        }
        return WkbHeader(baseType = baseType, hasZ = hasZ, hasM = hasM)
    }
}
