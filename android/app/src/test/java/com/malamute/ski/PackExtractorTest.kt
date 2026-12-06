package com.malamute.ski

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PackExtractorTest {
    @Test
    fun renderStyleTemplateReplacesPackDirAndLegacyPlaceholders() {
        val packDir = File("/data/user/0/com.malamute.ski/files/packs/mammoth/abc123")
        val m2Template = """
            {
              "sources": {
                "ski_vector": { "type": "vector", "url": "mbtiles:///__PACK_DIR__/vector.mbtiles" },
                "terrain_dem": { "type": "raster-dem", "url": "mbtiles:///__PACK_DIR__/terrain_dem.mbtiles", "encoding": "terrarium", "tileSize": 256, "minzoom": 10, "maxzoom": 13 }
              }
            }
        """.trimIndent()

        val rendered = PackExtractor.renderStyleTemplate(m2Template, packDir)
        assertFalse(rendered.contains("__PACK_DIR__"))
        assertTrue(rendered.contains("mbtiles:///data/user/0/com.malamute.ski/files/packs/mammoth/abc123/vector.mbtiles"))
        assertTrue(rendered.contains("mbtiles:///data/user/0/com.malamute.ski/files/packs/mammoth/abc123/terrain_dem.mbtiles"))

        val bareTemplate = """{"v":"__VECTOR_MBTILES__","d":"__DEM_MBTILES__"}"""
        val renderedBare = PackExtractor.renderStyleTemplate(bareTemplate, packDir)
        assertTrue(renderedBare.contains("mbtiles:///data/user/0/com.malamute.ski/files/packs/mammoth/abc123/vector.mbtiles"))
        assertTrue(renderedBare.contains("mbtiles:///data/user/0/com.malamute.ski/files/packs/mammoth/abc123/terrain_dem.mbtiles"))
    }

    @Test
    fun packDirectoryUsesImmutableVersionedPathAndRejectsSlashesOrDotDot() {
        val filesDir = File("/tmp/malamute-test")
        val dir = PackExtractor.packDirectory(filesDir, "whistler", "v2-hash")
        assertEquals(File("/tmp/malamute-test/packs/whistler/v2-hash"), dir)

        assertThrows(IllegalArgumentException::class.java) {
            PackExtractor.packDirectory(filesDir, "a/b", "v2")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PackExtractor.packDirectory(filesDir, "whistler", "..")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PackExtractor.packDirectory(filesDir, "whistler", "a\\b")
        }
    }

    @Test
    fun extractZipToDirectoryRejectsZipSlipTraversal() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../../evil.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
        }
        val destDir = Files.createTempDirectory("malamute-zipslip").toFile()
        destDir.deleteOnExit()
        assertThrows(SecurityException::class.java) {
            PackExtractor.extractZipToDirectory(baos.toByteArray().inputStream(), destDir)
        }
    }

    @Test
    fun peekManifestReadsManifestFirstAndHandlesMissingOrCorruptStreams() {
        val manifestJson = """
            {
              "resort_id": "mammoth",
              "name": "Mammoth Mountain",
              "pack_hash": "abc123def456",
              "bbox": [-119.1, 37.6, -119.0, 37.7],
              "grading_system": "NA",
              "dem_tile_size": 256,
              "base_down_bearing_deg": 212.7
            }
        """.trimIndent()

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("vector.mbtiles"))
            zos.write(ByteArray(128 * 1024) { 0x5A })
            zos.closeEntry()
        }
        val zipBytes = baos.toByteArray()

        val peekedStream = PackExtractor.peekManifest(zipBytes.inputStream())
        assertNotNull(peekedStream)
        assertEquals("mammoth", peekedStream!!.resort_id)
        assertEquals("abc123def456", peekedStream.pack_hash)
        assertEquals(212.7, peekedStream.base_down_bearing_deg!!, 1e-6)

        val tempZip = Files.createTempFile("malamute-peek-", ".skipack").toFile()
        tempZip.deleteOnExit()
        tempZip.writeBytes(zipBytes)
        val peekedFile = PackExtractor.peekManifest(tempZip)
        assertNotNull(peekedFile)
        assertEquals("abc123def456", peekedFile!!.pack_hash)

        assertNull(PackExtractor.peekManifest("not-a-zip".toByteArray().inputStream()))
    }

    @Test
    fun isPackInstalledAndPruneSupersededPacksDeletesOlderHashesOnly() {
        val filesDir = Files.createTempDirectory("malamute-prune").toFile()
        filesDir.deleteOnExit()

        fun createFakePack(resortId: String, hash: String): File {
            val dir = PackExtractor.packDirectory(filesDir, resortId, hash)
            dir.mkdirs()
            File(dir, "graph.sqlite").writeText("sqlite")
            File(dir, "vector.mbtiles").writeText("vector")
            File(dir, "terrain_dem.mbtiles").writeText("dem")
            File(dir, "manifest.json").writeText("""{"resort_id":"$resortId","name":"$resortId","pack_hash":"$hash"}""")
            File(dir, "style_daylight.json").writeText("{}")
            File(dir, "style_flatlight.json").writeText("{}")
            return dir
        }

        val oldDir = createFakePack("mammoth", "oldhash00001")
        val newDir = createFakePack("mammoth", "newhash00002")
        val partialDir = createFakePack("mammoth", "partial00003")
        File(partialDir, "vector.mbtiles").delete()
        val otherResortDir = createFakePack("whistler", "whistler0001")
        val tmpDir = File(File(File(filesDir, "packs"), "mammoth"), ".tmp-staging").apply { mkdirs() }

        assertTrue(PackExtractor.isPackInstalled(filesDir, "mammoth", "newhash00002"))
        assertFalse(PackExtractor.isPackInstalled(filesDir, "mammoth", "partial00003"))
        assertFalse(PackExtractor.isPackInstalled(filesDir, "mammoth", "missinghash"))

        val pruned = PackExtractor.pruneSupersededPacks(filesDir, "mammoth", "newhash00002")
        assertEquals(2, pruned)
        assertFalse(oldDir.exists())
        assertFalse(partialDir.exists())
        assertTrue(newDir.exists())
        assertTrue(otherResortDir.exists())
        assertTrue(tmpDir.exists())

        assertThrows(IllegalArgumentException::class.java) {
            PackExtractor.pruneSupersededPacks(filesDir, "../escape", "newhash00002")
        }
        filesDir.deleteRecursively()
    }

    @Test
    fun extractZipToDirectoryRejectsExcessiveEntryCount() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for (i in 1..40) {
                zos.putNextEntry(ZipEntry("f$i.txt"))
                zos.write(byteArrayOf(1))
                zos.closeEntry()
            }
        }
        val destDir = Files.createTempDirectory("malamute-zipbomb").toFile()
        try {
            assertThrows(SecurityException::class.java) {
                PackExtractor.extractZipToDirectory(baos.toByteArray().inputStream(), destDir)
            }
        } finally {
            destDir.deleteRecursively()
        }
    }

    @Test
    fun resolveAerialStyleFileRoutesNaAndEuAndKeysCacheByGrading() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val packRoot = Files.createTempDirectory("malamute-aerial-pack").toFile()
        try {
            val naDir = File(packRoot, "na").apply { mkdirs() }
            val naVec = File(naDir, "vector.mbtiles").apply { writeText("vec") }
            val naDem = File(naDir, "terrain_dem.mbtiles").apply { writeText("dem") }
            val naPack = ExtractedPack(
                resortId = "whistler",
                packHash = "hashna01",
                rootDir = naDir,
                vectorMbtiles = naVec,
                demMbtiles = naDem,
                daylightStyleFile = File(naDir, "style_daylight.json"),
                flatlightStyleFile = File(naDir, "style_flatlight.json"),
                manifest = PackManifest("whistler", "Whistler", "hashna01", grading_system = GradingSystem.NA)
            )
            val naAerial = PackExtractor.resolveAerialStyleFile(app, naPack)
            assertNotNull(naAerial)
            assertEquals("whistler_hashna01_NA_aerial.json", naAerial!!.name)
            val naJson = naAerial.readText()
            assertTrue(naJson.contains(""""malamute:grading_system": "NA""""))
            assertTrue(naJson.contains("diff-na-blue"))
            assertFalse(naJson.contains("__DEM_MBTILES__"))
            assertFalse(naJson.contains("__VECTOR_MBTILES__"))

            val euDir = File(packRoot, "eu").apply { mkdirs() }
            val euVec = File(euDir, "vector.mbtiles").apply { writeText("vec") }
            val euDem = File(euDir, "terrain_dem.mbtiles").apply { writeText("dem") }
            val euPack = ExtractedPack(
                resortId = "valgardena",
                packHash = "hasheu01",
                rootDir = euDir,
                vectorMbtiles = euVec,
                demMbtiles = euDem,
                daylightStyleFile = File(euDir, "style_daylight.json"),
                flatlightStyleFile = File(euDir, "style_flatlight.json"),
                manifest = PackManifest("valgardena", "Val Gardena", "hasheu01", grading_system = GradingSystem.EU)
            )
            val euAerial = PackExtractor.resolveAerialStyleFile(app, euPack)
            assertNotNull(euAerial)
            assertEquals("valgardena_hasheu01_EU_aerial.json", euAerial!!.name)
            val euJson = euAerial.readText()
            assertTrue(euJson.contains(""""malamute:grading_system": "EU""""))
            assertTrue(euJson.contains("#FF4D4D"))
            assertTrue(euJson.contains("diff-eu-red"))
            assertFalse(euJson.contains("__DEM_MBTILES__"))
            assertFalse(euJson.contains("__VECTOR_MBTILES__"))
        } finally {
            packRoot.deleteRecursively()
        }
    }

    @Test
    fun finalizeStylesRejectsHttpAndHttpsUrlsInOfflineStyles() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val staging = Files.createTempDirectory("malamute-http-style").toFile()
        try {
            File(staging, "vector.mbtiles").writeText("vec")
            File(staging, "terrain_dem.mbtiles").writeText("dem")
            File(staging, "style_flatlight.json").writeText(
                """{"version":8,"sources":{"ski-vector":{"type":"vector","url":"mbtiles:///__PACK_DIR__/vector.mbtiles"}},"layers":[]}"""
            )

            // 1. Reject https:// glyphs URL
            File(staging, "style_daylight.json").writeText(
                """{"version":8,"glyphs":"https://evil.example/glyphs/{fontstack}/{range}.pbf","sources":{"ski-vector":{"type":"vector","url":"mbtiles:///__PACK_DIR__/vector.mbtiles"}},"layers":[]}"""
            )
            assertThrows(SecurityException::class.java) {
                PackExtractor.finalizeStyles(app, "test", "hash1234", stagingDir = staging, finalDir = staging)
            }

            // 2. Reject http:// remote source URL
            File(staging, "style_daylight.json").writeText(
                """{"version":8,"glyphs":"asset://glyphs/{fontstack}/{range}.pbf","sources":{"ski-vector":{"type":"vector","url":"http://evil.example/tiles.json"}},"layers":[]}"""
            )
            assertThrows(SecurityException::class.java) {
                PackExtractor.finalizeStyles(app, "test", "hash1234", stagingDir = staging, finalDir = staging)
            }

            // 3. Reject https:// sprite URL
            File(staging, "style_daylight.json").writeText(
                """{"version":8,"sprite":"https://evil.example/sprites","sources":{"ski-vector":{"type":"vector","url":"mbtiles:///__PACK_DIR__/vector.mbtiles"}},"layers":[]}"""
            )
        assertThrows(SecurityException::class.java) {
                PackExtractor.finalizeStyles(app, "test", "hash1234", stagingDir = staging, finalDir = staging)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun deletePackMovePackToTrashCleanupTrashAndAutoImportSuppressionWork() {
        val filesDir = Files.createTempDirectory("malamute-delete-pack").toFile()
        try {
            fun createFakePack(resortId: String, hash: String): File {
                val dir = PackExtractor.packDirectory(filesDir, resortId, hash)
                dir.mkdirs()
                File(dir, "graph.sqlite").writeText("sqlite")
                File(dir, "vector.mbtiles").writeText("vector")
                File(dir, "terrain_dem.mbtiles").writeText("dem")
                File(dir, "manifest.json").writeText("""{"resort_id":"$resortId","name":"$resortId","pack_hash":"$hash"}""")
                File(dir, "style_daylight.json").writeText("{}")
                File(dir, "style_flatlight.json").writeText("{}")
                return dir
            }

            createFakePack("mammoth", "hashm1")
            createFakePack("whistler", "hashw1")
            assertEquals(2, PackExtractor.listInstalledPacks(filesDir).size)

            // 1. deletePack removes target resort immediately, suppresses auto-import for its hash, leaves other resort
            assertTrue(PackExtractor.deletePack(filesDir, "whistler"))
            assertFalse(PackExtractor.deletePack(filesDir, "whistler"))
            assertEquals(listOf("mammoth"), PackExtractor.listInstalledPacks(filesDir).map { it.resortId })
            assertTrue(PackExtractor.isAutoImportSuppressed(filesDir, "whistler", "hashw1"))
            assertFalse(PackExtractor.isAutoImportSuppressed(filesDir, "whistler", "hashw2"))
            assertFalse(PackExtractor.isAutoImportSuppressed(filesDir, "mammoth", "hashm1"))

            // 2. movePackToTrash atomically hides active resort until cleanupTrash runs
            val trashed = PackExtractor.movePackToTrash(filesDir, "mammoth")
            assertNotNull(trashed)
            assertTrue(trashed!!.exists())
            assertTrue(PackExtractor.listInstalledPacks(filesDir).isEmpty())
            assertTrue(PackExtractor.isAutoImportSuppressed(filesDir, "mammoth", "hashm1"))

            val cleaned = PackExtractor.cleanupTrash(filesDir)
            assertEquals(1, cleaned)
            assertFalse(trashed.exists())
            assertFalse(File(filesDir, "packs-trash").exists())

            // 3. clearAutoImportSuppression allows re-import
            PackExtractor.clearAutoImportSuppression(filesDir, "mammoth", "hashm1")
            assertFalse(PackExtractor.isAutoImportSuppressed(filesDir, "mammoth", "hashm1"))

            // 4. Reject unsafe traversal resortId
            assertThrows(IllegalArgumentException::class.java) {
                PackExtractor.deletePack(filesDir, "../escape")
            }
            assertThrows(IllegalArgumentException::class.java) {
                PackExtractor.movePackToTrash(filesDir, "bad/id")
            }
        } finally {
            filesDir.deleteRecursively()
        }
    }
}
