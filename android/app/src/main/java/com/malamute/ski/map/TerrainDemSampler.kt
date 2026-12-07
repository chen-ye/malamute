package com.malamute.ski.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.SqliteDriverAdapter
import com.malamute.ski.graph.SqliteQueryConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

data class DemSample(
    val elevationM: Double,
    val slopeDeg: Double,
    val slopePct: Double,
    val aspectDeg: Double,
    val aspectLabel: String
)

/**
 * Samples elevation, Horn 3x3 slope, and downhill aspect from an offline pack's
 * `terrain_dem.mbtiles` (Terrarium RGB PNG tiles, preferring z13 with z12..z8 fallback)
 * using a 4-tile LRU cache and `Dispatchers.IO`.
 */
class TerrainDemSampler(
    private val demMbtilesFile: File,
    private val driver: SqliteDriverAdapter = SkiGraphStore.defaultDriver(),
    private val tileDecoder: (ByteArray) -> DoubleArray? = ::decodeTerrariumPng
) {
    private data class TileKey(val z: Int, val x: Int, val tmsY: Int)

    private val cacheLock = Any()
    private val lruCache = object : LinkedHashMap<TileKey, DoubleArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TileKey, DoubleArray>?): Boolean =
            size > MAX_CACHED_TILES
    }
    private val missingTiles = object : LinkedHashMap<TileKey, Boolean>(MAX_MISSING_TILES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TileKey, Boolean>?): Boolean =
            size > MAX_MISSING_TILES
    }

    suspend fun sample(lat: Double, lon: Double): DemSample? = withContext(Dispatchers.IO) {
        sampleBlocking(lat, lon)
    }

    fun sampleBlocking(lat: Double, lon: Double): DemSample? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (!demMbtilesFile.isFile || !demMbtilesFile.canRead()) return null
        val clampedLat = lat.coerceIn(-85.0511, 85.0511)
        val wrappedLon = (((lon + 180.0) % 360.0 + 360.0) % 360.0) - 180.0
        val latRad = Math.toRadians(clampedLat)
        val fyUnit = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0
        val fxUnit = (wrappedLon + 180.0) / 360.0

        var openConn: SqliteQueryConnection? = null
        try {
            for (z in 13 downTo 8) {
                val n = 1 shl z
                val fx = (fxUnit * n).coerceIn(0.0, n.toDouble() - 1e-9)
                val fy = (fyUnit * n).coerceIn(0.0, n.toDouble() - 1e-9)
                val tx = floor(fx).toInt().coerceIn(0, n - 1)
                val tyXyz = floor(fy).toInt().coerceIn(0, n - 1)
                val tmsRow = (n - 1) - tyXyz
                val key = TileKey(z, tx, tmsRow)

                val cachedTile = synchronized(cacheLock) {
                    if (key in missingTiles) null else lruCache[key]
                }
                val tileEle = cachedTile ?: run {
                    val alreadyMissing = synchronized(cacheLock) { key in missingTiles }
                    if (alreadyMissing) {
                        null
                    } else {
                        val conn = openConn ?: runCatching {
                            driver.openReadOnly(demMbtilesFile)
                        }.getOrNull()?.also { openConn = it } ?: return null
                        loadTileWithConnection(conn, key)
                    }
                } ?: continue

                val px = ((fx - tx) * TILE_SIZE).coerceIn(0.0, (TILE_SIZE - 1).toDouble())
                val py = ((fy - tyXyz) * TILE_SIZE).coerceIn(0.0, (TILE_SIZE - 1).toDouble())

                val x0 = floor(px).toInt().coerceIn(0, TILE_SIZE - 1)
                val y0 = floor(py).toInt().coerceIn(0, TILE_SIZE - 1)
                val x1 = (x0 + 1).coerceAtMost(TILE_SIZE - 1)
                val y1 = (y0 + 1).coerceAtMost(TILE_SIZE - 1)
                val dx = px - x0
                val dy = py - y0

                val v00 = tileEle[y0 * TILE_SIZE + x0]
                val v10 = tileEle[y0 * TILE_SIZE + x1]
                val v01 = tileEle[y1 * TILE_SIZE + x0]
                val v11 = tileEle[y1 * TILE_SIZE + x1]
                if (!v00.isFinite() || !v10.isFinite() || !v01.isFinite() || !v11.isFinite()) {
                    continue
                }
                val ele = v00 * (1.0 - dx) * (1.0 - dy) +
                    v10 * dx * (1.0 - dy) +
                    v01 * (1.0 - dx) * dy +
                    v11 * dx * dy
                if (!ele.isFinite() || ele < MIN_VALID_ELEVATION_M || ele > MAX_VALID_ELEVATION_M) {
                    continue
                }

                val ix = px.roundToInt().coerceIn(0, TILE_SIZE - 1)
                val iy = py.roundToInt().coerceIn(0, TILE_SIZE - 1)
                val cellSizeM = (EARTH_CIRCUMFERENCE_M * cos(latRad)) / (TILE_SIZE.toDouble() * n)
                val slopeAspect = computeHornSlopeAndAspect(
                    tileEle = tileEle,
                    ix = ix,
                    iy = iy,
                    cellSizeM = cellSizeM
                ) ?: continue
                return DemSample(
                    elevationM = ele,
                    slopeDeg = slopeAspect.slopeDeg,
                    slopePct = slopeAspect.slopePct,
                    aspectDeg = slopeAspect.aspectDeg,
                    aspectLabel = slopeAspect.aspectLabel
                )
            }
            return null
        } finally {
            runCatching { openConn?.close() }
        }
    }

    private fun loadTileWithConnection(conn: SqliteQueryConnection, key: TileKey): DoubleArray? {
        synchronized(cacheLock) {
            lruCache[key]?.let { return it }
            if (key in missingTiles) return null
        }
        val queryResult = runCatching {
            var found: ByteArray? = null
            val sql = "SELECT tile_data FROM tiles WHERE zoom_level = ${key.z} " +
                "AND tile_column = ${key.x} AND tile_row = ${key.tmsY} LIMIT 1"
            conn.query(sql) { row ->
                if (found == null) {
                    val blob = row.getBlob(0)
                    if (blob.isNotEmpty()) found = blob
                }
            }
            found
        }
        if (queryResult.isFailure) {
            return null
        }
        val bytes = queryResult.getOrNull()
        if (bytes == null) {
            synchronized(cacheLock) {
                missingTiles[key] = true
            }
            return null
        }
        val decoded = runCatching { tileDecoder(bytes) }.getOrNull() ?: return null
        if (decoded.size != TILE_SIZE * TILE_SIZE) return null
        synchronized(cacheLock) {
            lruCache[key] = decoded
        }
        return decoded
    }

    companion object {
        const val TILE_SIZE = 256
        private const val MAX_CACHED_TILES = 4
        private const val MAX_MISSING_TILES = 64
        private const val MIN_VALID_ELEVATION_M = -500.0
        private const val MAX_VALID_ELEVATION_M = 9000.0
        private const val EARTH_CIRCUMFERENCE_M = 40_075_016.68557849
        private val COMPASS_8 = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

        internal data class SlopeAspect(
            val slopeDeg: Double,
            val slopePct: Double,
            val aspectDeg: Double,
            val aspectLabel: String
        )

        internal fun computeHornSlopeAndAspect(
            tileEle: DoubleArray,
            ix: Int,
            iy: Int,
            cellSizeM: Double
        ): SlopeAspect? {
            val xm = (ix - 1).coerceAtLeast(0)
            val xp = (ix + 1).coerceAtMost(TILE_SIZE - 1)
            val ym = (iy - 1).coerceAtLeast(0)
            val yp = (iy + 1).coerceAtMost(TILE_SIZE - 1)

            val a = tileEle[ym * TILE_SIZE + xm]
            val b = tileEle[ym * TILE_SIZE + ix]
            val c = tileEle[ym * TILE_SIZE + xp]
            val d = tileEle[iy * TILE_SIZE + xm]
            val f = tileEle[iy * TILE_SIZE + xp]
            val g = tileEle[yp * TILE_SIZE + xm]
            val h = tileEle[yp * TILE_SIZE + ix]
            val i = tileEle[yp * TILE_SIZE + xp]
            if (!a.isFinite() || !b.isFinite() || !c.isFinite() || !d.isFinite() ||
                !f.isFinite() || !g.isFinite() || !h.isFinite() || !i.isFinite() ||
                !tileEle[iy * TILE_SIZE + ix].isFinite()
            ) {
                return null
            }

            val spanFactorX = (xp - xm).coerceAtLeast(1) / 2.0
            val spanFactorY = (yp - ym).coerceAtLeast(1) / 2.0
            val safeCell = cellSizeM.coerceAtLeast(1.0)
            val dzdx = ((c + 2.0 * f + i) - (a + 2.0 * d + g)) / (8.0 * safeCell * spanFactorX)
            val dzdy = ((g + 2.0 * h + i) - (a + 2.0 * b + c)) / (8.0 * safeCell * spanFactorY)

            val slopeRatio = hypot(dzdx, dzdy)
            if (!slopeRatio.isFinite()) return null
            val slopePct = slopeRatio * 100.0
            val slopeDeg = Math.toDegrees(atan(slopeRatio))
            if (!slopeDeg.isFinite()) return null
            if (slopeDeg < 2.0) {
                return SlopeAspect(
                    slopeDeg = slopeDeg,
                    slopePct = slopePct,
                    aspectDeg = 0.0,
                    aspectLabel = "Flat"
                )
            }
            // Image +x = East, +y = South; downhill vector is (-dz/dx East, +dz/dy North)
            val aspectDeg = ((Math.toDegrees(atan2(-dzdx, dzdy)) % 360.0) + 360.0) % 360.0
            val idx = (((aspectDeg + 22.5) / 45.0).toInt()) % 8
            return SlopeAspect(
                slopeDeg = slopeDeg,
                slopePct = slopePct,
                aspectDeg = aspectDeg,
                aspectLabel = COMPASS_8[idx]
            )
        }

        internal fun decodeTerrariumPng(bytes: ByteArray): DoubleArray? {
            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPremultiplied = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
                ?: return null
            return try {
                if (bmp.width != TILE_SIZE || bmp.height != TILE_SIZE) return null
                val pixels = IntArray(TILE_SIZE * TILE_SIZE)
                bmp.getPixels(pixels, 0, TILE_SIZE, 0, 0, TILE_SIZE, TILE_SIZE)
                DoubleArray(TILE_SIZE * TILE_SIZE) { idx ->
                    val argb = pixels[idx]
                    val alpha = (argb ushr 24) and 0xFF
                    if (alpha == 0) {
                        Double.NaN
                    } else {
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        val b = argb and 0xFF
                        val ele = (r * 256.0 + g + b / 256.0) - 32768.0
                        if (!ele.isFinite() || ele < MIN_VALID_ELEVATION_M || ele > MAX_VALID_ELEVATION_M) {
                            Double.NaN
                        } else {
                            ele
                        }
                    }
                }
            } finally {
                bmp.recycle()
            }
        }
    }
}
