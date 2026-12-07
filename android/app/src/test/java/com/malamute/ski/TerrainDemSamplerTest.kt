package com.malamute.ski

import android.graphics.Bitmap
import android.graphics.Color
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.SqliteDriverAdapter
import com.malamute.ski.graph.SqliteQueryConnection
import com.malamute.ski.graph.SqliteRow
import com.malamute.ski.map.TerrainDemSampler
import com.malamute.ski.pack.PackExtractor
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TerrainDemSamplerTest {

    companion object {
        private lateinit var tempRoot: File
        private lateinit var mammothDir: File

        private fun locateSkipack(name: String): File {
            val candidates = listOf(
                File("../compiler/build/$name.skipack"),
                File("compiler/build/$name.skipack"),
                File("../../compiler/build/$name.skipack")
            )
            return candidates.firstOrNull { it.exists() }
                ?: error("Could not find $name.skipack")
        }

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            tempRoot = Files.createTempDirectory("malamute-dem-test").toFile()
            mammothDir = File(tempRoot, "mammoth")
            locateSkipack("mammoth").inputStream().use {
                PackExtractor.extractZipToDirectory(it, mammothDir)
            }
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun hornKernelComputesAccurateSlopeAndCardinalAspects() {
        val cellSize = 15.0
        val size = TerrainDemSampler.TILE_SIZE

        // 1. Flat plane -> "Flat" (< 2 deg)
        val flat = DoubleArray(size * size) { 2500.0 }
        val resFlat = TerrainDemSampler.computeHornSlopeAndAspect(flat, 128, 128, cellSize)!!
        assertEquals("Flat", resFlat.aspectLabel)
        assertEquals(0.0, resFlat.slopeDeg, 1e-4)

        // 2. Rises South (+y increases ele) -> downhill faces North (0 deg)
        val riseSouth = DoubleArray(size * size) { idx ->
            val y = idx / size
            2000.0 + y * cellSize * 0.5 // ~26.57 deg (50% grade)
        }
        val resNorth = TerrainDemSampler.computeHornSlopeAndAspect(riseSouth, 128, 128, cellSize)!!
        assertEquals("N", resNorth.aspectLabel)
        assertEquals(50.0, resNorth.slopePct, 0.5)
        assertEquals(26.57, resNorth.slopeDeg, 0.5)
        assertTrue("Expected aspect near 0/360, got ${resNorth.aspectDeg}", resNorth.aspectDeg < 2.0 || resNorth.aspectDeg > 358.0)

        // 3. Rises North (-y increases ele) -> downhill faces South (180 deg)
        val riseNorth = DoubleArray(size * size) { idx ->
            val y = idx / size
            3000.0 - y * cellSize * 0.3 // 30% grade
        }
        val resSouth = TerrainDemSampler.computeHornSlopeAndAspect(riseNorth, 128, 128, cellSize)!!
        assertEquals("S", resSouth.aspectLabel)
        assertEquals(180.0, resSouth.aspectDeg, 1.0)
        assertEquals(30.0, resSouth.slopePct, 0.5)

        // 4. Rises West (-x increases ele) -> downhill faces East (90 deg)
        val riseWest = DoubleArray(size * size) { idx ->
            val x = idx % size
            3000.0 - x * cellSize * 0.4
        }
        val resEast = TerrainDemSampler.computeHornSlopeAndAspect(riseWest, 128, 128, cellSize)!!
        assertEquals("E", resEast.aspectLabel)
        assertEquals(90.0, resEast.aspectDeg, 1.0)

        // 5. Rises East (+x increases ele) -> downhill faces West (270 deg)
        val riseEast = DoubleArray(size * size) { idx ->
            val x = idx % size
            2000.0 + x * cellSize * 0.4
        }
        val resWest = TerrainDemSampler.computeHornSlopeAndAspect(riseEast, 128, 128, cellSize)!!
        assertEquals("W", resWest.aspectLabel)
        assertEquals(270.0, resWest.aspectDeg, 1.0)
    }

    @Test
    fun samplesRealMammothTerrariumDemTilesAndReturnsNullOutOfBounds() {
        val demFile = File(mammothDir, "terrain_dem.mbtiles")
        assertTrue("Missing Mammoth terrain_dem.mbtiles", demFile.isFile)
        val mammothGraph = SkiGraphStore.load(mammothDir)
        val mainLodge = mammothGraph.pois.first { it.name == "Main Lodge" }
        val topPoi = mammothGraph.pois.first { it.name == "Top of the Sierra" }

        val sampler = TerrainDemSampler(demFile)
        val lodgeDem = sampler.sampleBlocking(mainLodge.lat, mainLodge.lon)
        assertNotNull("Expected DEM sample at Mammoth Main Lodge", lodgeDem)
        assertEquals(mainLodge.eleM ?: 2713.0, lodgeDem!!.elevationM, 25.0)
        assertTrue("Expected non-negative slope", lodgeDem.slopeDeg >= 0.0 && lodgeDem.slopePct >= 0.0)
        assertTrue("Expected valid aspect label", lodgeDem.aspectLabel in setOf("Flat", "N", "NE", "E", "SE", "S", "SW", "W", "NW"))

        val summitDem = sampler.sampleBlocking(topPoi.lat, topPoi.lon)
        assertNotNull("Expected DEM sample at Mammoth Top of the Sierra", summitDem)
        assertTrue("Expected summit (${summitDem!!.elevationM}) higher than Main Lodge (${lodgeDem.elevationM})", summitDem.elevationM > lodgeDem.elevationM + 400.0)

        // Out-of-bounds coordinates return null cleanly
        assertNull(sampler.sampleBlocking(0.0, 0.0))
        assertNull(sampler.sampleBlocking(Double.NaN, -119.0))
    }

    @Test
    fun terrariumPngEncodingRoundTripsThroughDecoderAndLruCacheEvictsCleanly() {
        // Synthetic Terrarium PNG tile at 256x256
        val size = TerrainDemSampler.TILE_SIZE
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val expectedCenterEle = 2345.625
        val v = expectedCenterEle + 32768.0
        val r = floor(v / 256.0).toInt().coerceIn(0, 255)
        val g = (floor(v).toInt() % 256).coerceIn(0, 255)
        val b = floor((v - floor(v)) * 256.0).toInt().coerceIn(0, 255)
        val pixel = Color.rgb(r, g, b)
        val pixels = IntArray(size * size) { pixel }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()

        val decoded = TerrainDemSampler.decodeTerrariumPng(baos.toByteArray())
        assertNotNull(decoded)
        assertEquals(size * size, decoded!!.size)
        assertEquals(expectedCenterEle, decoded[128 * size + 128], 0.05)

        // Exercise 4-tile LRU cache hits and 5th-tile eviction via counting tileDecoder spy
        val demFile = File(mammothDir, "terrain_dem.mbtiles")
        val decodeCalls = AtomicInteger(0)
        val sampler = TerrainDemSampler(demFile) { bytes ->
            decodeCalls.incrementAndGet()
            TerrainDemSampler.decodeTerrariumPng(bytes)
        }
        // Sample 5 distinct z13 tiles in Mammoth (exact tile grid: x in 1386..1388, y in 3172..3174)
        val fourTilePoints = listOf(
            37.655 to -119.060, // (1386, 3172)
            37.655 to -119.010, // (1387, 3172)
            37.630 to -119.060, // (1386, 3173)
            37.630 to -119.010  // (1387, 3173)
        )
        val firstPassSamples = fourTilePoints.map { (la, lo) -> sampler.sampleBlocking(la, lo) }
        assertTrue("Expected all 4 tile points to sample", firstPassSamples.all { it != null })
        assertEquals("Expected 4 distinct z13 tiles decoded", 4, decodeCalls.get())

        // Repeat sampling all 4 points -> 100% cache hit (0 extra tile decodes!)
        for ((la, lo) in fourTilePoints) {
            assertNotNull(sampler.sampleBlocking(la, lo))
        }
        assertEquals("4-tile LRU cache must serve repeated reads without re-decoding", 4, decodeCalls.get())

        // Touch tiles 1..3 again so tile 0 (37.655, -119.060) is the least-recently-used
        for ((la, lo) in fourTilePoints.drop(1)) {
            assertNotNull(sampler.sampleBlocking(la, lo))
        }
        assertEquals(4, decodeCalls.get())

        // Pick a 5th distinct z13 tile south of 37.6142 -> (1387, 3174)
        val fifthTilePoint = 37.612 to -119.010
        assertNotNull(sampler.sampleBlocking(fifthTilePoint.first, fifthTilePoint.second))
        assertEquals("Loading 5th tile should increment decodeCalls to 5", 5, decodeCalls.get())

        // Tile 3 (MRU) stays cached -> 0 extra decodes
        assertNotNull(sampler.sampleBlocking(fourTilePoints.last().first, fourTilePoints.last().second))
        assertEquals(5, decodeCalls.get())

        // Tile 0 (LRU) was evicted -> re-sampling triggers re-decode (6)
        assertNotNull(sampler.sampleBlocking(fourTilePoints.first().first, fourTilePoints.first().second))
        assertEquals("Evicted LRU tile must re-decode on next access", 6, decodeCalls.get())
    }

    @Test
    fun transparentAlphaZeroAndOutOfRangePixelsDecodeAsNaNAndReturnNull() {
        val size = TerrainDemSampler.TILE_SIZE
        // 1. Alpha == 0 transparent nodata pixel -> NaN
        val bmpAlpha0 = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val alpha0Pixels = IntArray(size * size) { Color.argb(0, 138, 0, 0) }
        bmpAlpha0.setPixels(alpha0Pixels, 0, size, 0, 0, size, size)
        val baos0 = ByteArrayOutputStream()
        bmpAlpha0.compress(Bitmap.CompressFormat.PNG, 100, baos0)
        bmpAlpha0.recycle()
        val decoded0 = TerrainDemSampler.decodeTerrariumPng(baos0.toByteArray())
        assertNotNull(decoded0)
        assertTrue(decoded0!!.all { it.isNaN() })

        // 2. Elevation < -500m (RGB 0,0,0 -> -32768m) or > 9000m (RGB 255,255,255 -> +32767m) -> NaN
        val bmpInvalidEle = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val half = size * size / 2
        val invalidPixels = IntArray(size * size) { idx ->
            if (idx < half) Color.argb(255, 0, 0, 0) else Color.argb(255, 255, 255, 255)
        }
        bmpInvalidEle.setPixels(invalidPixels, 0, size, 0, 0, size, size)
        val baosInv = ByteArrayOutputStream()
        bmpInvalidEle.compress(Bitmap.CompressFormat.PNG, 100, baosInv)
        bmpInvalidEle.recycle()
        val decodedInv = TerrainDemSampler.decodeTerrariumPng(baosInv.toByteArray())
        assertNotNull(decodedInv)
        assertTrue(decodedInv!!.all { it.isNaN() })

        // 3. Sampler using tileDecoder returning NaN-filled tile returns null cleanly (never -32768m)
        val demFile = File(mammothDir, "terrain_dem.mbtiles")
        val nanSampler = TerrainDemSampler(demFile) { DoubleArray(size * size) { Double.NaN } }
        assertNull(nanSampler.sampleBlocking(37.651, -119.036))
    }

    @Test
    fun clampedTileBordersSampleCleanlyAndTransientExceptionsDoNotPoisonMissingTiles() {
        val size = TerrainDemSampler.TILE_SIZE
        val cellSize = 15.0

        // 1. Clamped Horn 3x3 borders at (0, 0) and (255, 255) compute exact slope/aspect (spanFactor = 0.5)
        val ramp = DoubleArray(size * size) { idx ->
            val x = idx % size
            val y = idx / size
            2000.0 + (x + y) * cellSize * 0.25
        }
        val topLeft = TerrainDemSampler.computeHornSlopeAndAspect(ramp, 0, 0, cellSize)
        assertNotNull("Expected valid Horn result at (0, 0) border", topLeft)
        assertEquals("NW", topLeft!!.aspectLabel)
        assertTrue("Expected positive slope at (0, 0), got ${topLeft.slopeDeg}", topLeft.slopeDeg > 15.0)

        val botRight = TerrainDemSampler.computeHornSlopeAndAspect(ramp, size - 1, size - 1, cellSize)
        assertNotNull("Expected valid Horn result at (255, 255) border", botRight)
        assertEquals("NW", botRight!!.aspectLabel)
        assertEquals(topLeft.slopeDeg, botRight.slopeDeg, 0.05)

        // 2. Transient SQLite query exception does NOT poison missingTiles; genuinely absent tile DOES cache in missingTiles
        val demFile = File(mammothDir, "terrain_dem.mbtiles")
        val realDriver = SkiGraphStore.defaultDriver()
        val mammothGraph = SkiGraphStore.load(mammothDir)
        val mainLodge = mammothGraph.pois.first { it.name == "Main Lodge" }

        val queryAttempts = AtomicInteger(0)
        var failAllZooms = true
        val strictFlakyDriver = object : SqliteDriverAdapter {
            override fun openReadOnly(dbFile: File): SqliteQueryConnection {
                val delegate = realDriver.openReadOnly(dbFile)
                return object : SqliteQueryConnection {
                    override fun query(sql: String, onRow: (SqliteRow) -> Unit) {
                        queryAttempts.incrementAndGet()
                        if (failAllZooms) {
                            error("Transient SQLite I/O error")
                        }
                        delegate.query(sql, onRow)
                    }

                    override fun close() = delegate.close()
                }
            }
        }
        queryAttempts.set(0)
        val sqlSampler = TerrainDemSampler(demFile, driver = strictFlakyDriver)
        assertNull("All-zoom transient SQLite failure should return null", sqlSampler.sampleBlocking(mainLodge.lat, mainLodge.lon))
        failAllZooms = false
        val recoveredSql = sqlSampler.sampleBlocking(mainLodge.lat, mainLodge.lon)
        assertNotNull("Tile must NOT be cached in missingTiles after transient SQLite exception", recoveredSql)

        // Genuinely absent out-of-bounds tile queries once per zoom (6 zooms: z13..z8) and caches cleanly
        queryAttempts.set(0)
        assertNull(sqlSampler.sampleBlocking(0.0, 0.0))
        val firstMissQueries = queryAttempts.get()
        assertEquals(6, firstMissQueries)
        assertNull(sqlSampler.sampleBlocking(0.0, 0.0))
        assertEquals("Genuinely absent tiles must stay cached in missingTiles", firstMissQueries, queryAttempts.get())

        // 3. Transient decoder exception does NOT poison missingTiles
        var failDecode = true
        val decodeCalls = AtomicInteger(0)
        val decoderRetrySampler = TerrainDemSampler(demFile) { bytes ->
            decodeCalls.incrementAndGet()
            if (failDecode) {
                throw IllegalStateException("Transient decoder hiccup")
            }
            TerrainDemSampler.decodeTerrariumPng(bytes)
        }
        assertNull("Transient decoder exception should return null without crashing", decoderRetrySampler.sampleBlocking(mainLodge.lat, mainLodge.lon))
        assertTrue(decodeCalls.get() >= 1)
        failDecode = false
        val recoveredDecode = decoderRetrySampler.sampleBlocking(mainLodge.lat, mainLodge.lon)
        assertNotNull("Tile must NOT be poisoned in missingTiles after transient decoder exception", recoveredDecode)
    }
}
