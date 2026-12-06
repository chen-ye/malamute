package com.malamute.ski

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

object FixtureMbtilesBuilder {
    const val CENTER_LAT = 37.6308
    const val CENTER_LON = -119.0326

    fun buildDemMbtiles(outFile: File) {
        if (outFile.exists()) outFile.delete()
        outFile.parentFile?.mkdirs()

        val db = SQLiteDatabase.openOrCreateDatabase(outFile, null)
        db.use {
            it.execSQL("CREATE TABLE metadata (name TEXT, value TEXT);")
            it.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB);")
            it.execSQL("CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row);")

            val meta = mapOf(
                "name" to "terrain_dem",
                "format" to "png",
                "minzoom" to "10",
                "maxzoom" to "13",
                "bounds" to "-119.15,37.50,-118.90,37.75",
                "type" to "baselayer"
            )
            meta.forEach { (k, v) ->
                it.execSQL("INSERT INTO metadata (name, value) VALUES (?, ?)", arrayOf(k, v))
            }

            val pngBytes = createTerrariumSlopePng(256)
            for (z in 10..13) {
                val (cx, cy) = latLonToTile(CENTER_LAT, CENTER_LON, z)
                for (dx in -1..1) {
                    for (dy in -1..1) {
                        val x = cx + dx
                        val yXyz = cy + dy
                        val tmsRow = (1 shl z) - 1 - yXyz
                        it.execSQL(
                            "INSERT OR REPLACE INTO tiles (zoom_level, tile_column, tile_row, tile_data) VALUES (?, ?, ?, ?)",
                            arrayOf(z, x, tmsRow, pngBytes)
                        )
                    }
                }
            }
        }
    }

    fun buildVectorMbtiles(outFile: File) {
        if (outFile.exists()) outFile.delete()
        outFile.parentFile?.mkdirs()

        val db = SQLiteDatabase.openOrCreateDatabase(outFile, null)
        db.use {
            it.execSQL("CREATE TABLE metadata (name TEXT, value TEXT);")
            it.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB);")
            it.execSQL("CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row);")

            val vectorJson = """{"vector_layers":[{"id":"contours"},{"id":"runs"},{"id":"lifts"},{"id":"pois"}]}"""
            val meta = mapOf(
                "name" to "ski-vector",
                "format" to "pbf",
                "minzoom" to "12",
                "maxzoom" to "13",
                "bounds" to "-119.15,37.50,-118.90,37.75",
                "json" to vectorJson
            )
            meta.forEach { (k, v) ->
                it.execSQL("INSERT INTO metadata (name, value) VALUES (?, ?)", arrayOf(k, v))
            }

            val pbfBytes = gzip(buildMinimalMvtTile())
            for (z in 12..13) {
                val (cx, cy) = latLonToTile(CENTER_LAT, CENTER_LON, z)
                for (dx in -1..1) {
                    for (dy in -1..1) {
                        val x = cx + dx
                        val yXyz = cy + dy
                        val tmsRow = (1 shl z) - 1 - yXyz
                        it.execSQL(
                            "INSERT OR REPLACE INTO tiles (zoom_level, tile_column, tile_row, tile_data) VALUES (?, ?, ?, ?)",
                            arrayOf(z, x, tmsRow, pbfBytes)
                        )
                    }
                }
            }
        }
    }

    private fun createTerrariumSlopePng(size: Int): ByteArray {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val ridge = kotlin.math.sin(x * 0.05) * 280.0 + kotlin.math.cos(y * 0.05) * 220.0
                val ele = 2100.0 + x * 4.5 + y * 3.0 + ridge
                val v = ele + 32768.0
                val r = floor(v / 256.0).toInt().coerceIn(0, 255)
                val g = (floor(v).toInt() % 256).coerceIn(0, 255)
                val b = floor((v - floor(v)) * 256.0).toInt().coerceIn(0, 255)
                pixels[y * size + x] = Color.rgb(r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    private fun latLonToTile(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
        val n = 1 shl zoom
        val x = floor((lon + 180.0) / 360.0 * n).toInt()
        val latRad = Math.toRadians(lat)
        val y = floor((1.0 - ln(tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / PI) / 2.0 * n).toInt()
        return x to y
    }

    private fun gzip(data: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(data) }
        return baos.toByteArray()
    }

    /**
     * Encodes a minimal valid Mapbox Vector Tile v2 with layers `contours`, `runs`, `lifts`, and `pois`
     * including `name`, `piste_ref`, `difficulty`, `ele`, `is_major`, and `category` attributes.
     */
    private fun buildMinimalMvtTile(): ByteArray {
        val tileOut = ByteArrayOutputStream()

        // Layer 1: contours (12 lines across tile; every 3rd is major for contours-labels)
        val contourFeatures = (1..12).map { i ->
            val y0 = i * 310
            val y1 = (y0 + 380).coerceAtMost(4096)
            val isMajorValIdx = if (i % 3 == 0) 1 else 0
            encodeLineFeature(
                id = i,
                tags = listOf(0, isMajorValIdx, 1, 2),
                points = listOf(0 to y0, 4096 to y1)
            )
        }
        val contourLayer = encodeLayer(
            name = "contours",
            keys = listOf("is_major", "ele"),
            values = listOf(false, true, 2650L),
            features = contourFeatures
        )
        writeBytesField(tileOut, 3, contourLayer)

        // Layer 2: runs (difficulty + name + piste_ref)
        val runsLayer = encodeLayer(
            name = "runs",
            keys = listOf("difficulty", "name", "piste_ref"),
            values = listOf(
                "blue",
                "green",
                "double_black",
                "Broadway",
                "Meadowlark",
                "Cornice Bowl",
                "SM",
                ""
            ),
            features = listOf(
                encodeLineFeature(id = 10, tags = listOf(0, 0, 1, 3, 2, 6), points = listOf(600 to 400, 2200 to 2100, 3500 to 3700)),
                encodeLineFeature(id = 11, tags = listOf(0, 1, 1, 4, 2, 7), points = listOf(1200 to 300, 1600 to 2000, 2400 to 3600)),
                encodeLineFeature(id = 12, tags = listOf(0, 2, 1, 5, 2, 7), points = listOf(400 to 1200, 1800 to 2400, 3200 to 3400))
            )
        )
        writeBytesField(tileOut, 3, runsLayer)

        // Layer 3: lifts
        val liftsLayer = encodeLayer(
            name = "lifts",
            keys = listOf("name", "aerialway"),
            values = listOf("Panorama Express", "chair_lift"),
            features = listOf(
                encodeLineFeature(id = 20, tags = listOf(0, 0, 1, 1), points = listOf(2048 to 3800, 2048 to 400))
            )
        )
        writeBytesField(tileOut, 3, liftsLayer)

        // Layer 4: pois
        val poisLayer = encodeLayer(
            name = "pois",
            keys = listOf("name", "category"),
            values = listOf("Main Lodge", "restaurant"),
            features = listOf(
                encodePointFeature(id = 30, tags = listOf(0, 0, 1, 1), x = 2048, y = 2048)
            )
        )
        writeBytesField(tileOut, 3, poisLayer)

        return tileOut.toByteArray()
    }

    private fun encodeLayer(
        name: String,
        keys: List<String>,
        values: List<Any>,
        features: List<ByteArray>
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 15, 2) // version = 2
        writeStringField(out, 1, name)
        features.forEach { writeBytesField(out, 2, it) }
        keys.forEach { writeStringField(out, 3, it) }
        values.forEach { v ->
            val valMsg = ByteArrayOutputStream()
            when (v) {
                is String -> writeStringField(valMsg, 1, v)
                is Long -> writeVarintField(valMsg, 4, v.toInt())
                is Int -> writeVarintField(valMsg, 4, v)
                is Boolean -> writeVarintField(valMsg, 7, if (v) 1 else 0)
                else -> writeStringField(valMsg, 1, v.toString())
            }
            writeBytesField(out, 4, valMsg.toByteArray())
        }
        writeVarintField(out, 5, 4096) // extent = 4096
        return out.toByteArray()
    }

    private fun encodePointFeature(id: Int, tags: List<Int>, x: Int, y: Int): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, id)
        if (tags.isNotEmpty()) {
            val tagBytes = ByteArrayOutputStream()
            tags.forEach { writeVarint(tagBytes, it) }
            writeBytesField(out, 2, tagBytes.toByteArray())
        }
        writeVarintField(out, 3, 1) // type = POINT (1)

        val geomBytes = ByteArrayOutputStream()
        writeVarint(geomBytes, 9) // MoveTo(1)
        writeVarint(geomBytes, zigzag(x))
        writeVarint(geomBytes, zigzag(y))
        writeBytesField(out, 4, geomBytes.toByteArray())
        return out.toByteArray()
    }

    private fun encodeLineFeature(id: Int, tags: List<Int>, points: List<Pair<Int, Int>>): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, id)
        if (tags.isNotEmpty()) {
            val tagBytes = ByteArrayOutputStream()
            tags.forEach { writeVarint(tagBytes, it) }
            writeBytesField(out, 2, tagBytes.toByteArray())
        }
        writeVarintField(out, 3, 2) // type = LINESTRING (2)

        val geomBytes = ByteArrayOutputStream()
        // MoveTo(1) = (1 & 0x7) | (1 << 3) = 9
        writeVarint(geomBytes, 9)
        writeVarint(geomBytes, zigzag(points.first().first))
        writeVarint(geomBytes, zigzag(points.first().second))

        val lineCount = points.size - 1
        // LineTo(lineCount) = (2 & 0x7) | (lineCount << 3)
        writeVarint(geomBytes, 2 or (lineCount shl 3))
        var prevX = points.first().first
        var prevY = points.first().second
        for (i in 1 until points.size) {
            val (px, py) = points[i]
            writeVarint(geomBytes, zigzag(px - prevX))
            writeVarint(geomBytes, zigzag(py - prevY))
            prevX = px
            prevY = py
        }
        writeBytesField(out, 4, geomBytes.toByteArray())
        return out.toByteArray()
    }

    private fun zigzag(n: Int): Int = (n shl 1) xor (n shr 31)

    private fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
        writeBytesField(out, fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, bytes: ByteArray) {
        writeVarint(out, (fieldNumber shl 3) or 2)
        writeVarint(out, bytes.size)
        out.write(bytes)
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Int) {
        writeVarint(out, fieldNumber shl 3)
        writeVarint(out, value)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }
}
