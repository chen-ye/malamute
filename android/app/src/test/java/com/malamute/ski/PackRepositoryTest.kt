package com.malamute.ski

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackRepository
import com.malamute.ski.settings.MalamuteSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PackRepositoryTest {

    private class LocalHttpFixture(
        private val routes: Map<String, ResponseSpec>
    ) {
        data class ResponseSpec(
            val status: Int,
            val contentType: String = "application/octet-stream",
            val body: ByteArray = ByteArray(0),
            val headers: Map<String, String> = emptyMap()
        )

        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newCachedThreadPool()
        val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
        @Volatile
        private var running = true
        val port: Int get() = serverSocket.localPort

        fun start() {
            executor.submit {
                while (running) {
                    val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                    executor.submit {
                        client.use { sock ->
                            val reader = sock.getInputStream().bufferedReader(Charsets.US_ASCII)
                            val requestLine = reader.readLine() ?: return@submit
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val path = requestLine.split(" ").getOrNull(1).orEmpty()
                            requestCounts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
                            val spec = routes[path] ?: ResponseSpec(404, "text/plain", "Not Found".toByteArray())
                            val reason = when (spec.status) {
                                200 -> "OK"
                                302 -> "Found"
                                500 -> "Internal Server Error"
                                else -> "Not Found"
                            }
                            val out = sock.getOutputStream()
                            val hdr = buildString {
                                append("HTTP/1.1 ${spec.status} $reason\r\n")
                                append("Content-Type: ${spec.contentType}\r\n")
                                append("Content-Length: ${spec.body.size}\r\n")
                                append("Connection: close\r\n")
                                for ((k, v) in spec.headers) {
                                    append("$k: $v\r\n")
                                }
                                append("\r\n")
                            }
                            out.write(hdr.toByteArray(Charsets.US_ASCII))
                            if (spec.body.isNotEmpty()) {
                                out.write(spec.body)
                            }
                            out.flush()
                        }
                    }
                }
            }
        }

        fun stop() {
            running = false
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }
    }

    private lateinit var app: Application
    private lateinit var server: LocalHttpFixture
    private var port: Int = 0
    private lateinit var validArchiveBytes: ByteArray
    private lateinit var validPackHash: String
    private lateinit var validArchiveSha256: String

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "packs").deleteRecursively()

        val graphBytes = "SQLite format 3\u0000fixture".toByteArray()
        val vectorBytes = "vector-mbtiles-fixture".toByteArray()
        val demBytes = "terrain-dem-mbtiles-fixture".toByteArray()
        val dayStyle = """{"sources":{"ski_vector":{"url":"mbtiles:///__PACK_DIR__/vector.mbtiles"},"terrain_dem":{"url":"mbtiles:///__PACK_DIR__/terrain_dem.mbtiles"}}}""".toByteArray()
        val nightStyle = """{"sources":{"ski_vector":{"url":"mbtiles:///__PACK_DIR__/vector.mbtiles"},"terrain_dem":{"url":"mbtiles:///__PACK_DIR__/terrain_dem.mbtiles"}}}""".toByteArray()

        val contentDigest = MessageDigest.getInstance("SHA-256").apply {
            update(graphBytes)
            update(vectorBytes)
            update(demBytes)
            update(dayStyle)
            update(nightStyle)
        }.digest()
        validPackHash = contentDigest.joinToString("") { "%02x".format(it) }.take(12)

        val manifestJson = """
            {
              "resort_id": "mammoth",
              "name": "Mammoth Mountain",
              "pack_hash": "$validPackHash",
              "bbox": [-119.07, 37.61, -118.99, 37.665],
              "grading_system": "NA",
              "dem_tile_size": 256,
              "stats": {"nodes": 10, "edges": 20, "bowls": 0, "pois": 2}
            }
        """.trimIndent().toByteArray()

        validArchiveBytes = buildZipBytes(
            mapOf(
                "manifest.json" to manifestJson,
                "graph.sqlite" to graphBytes,
                "vector.mbtiles" to vectorBytes,
                "terrain_dem.mbtiles" to demBytes,
                "style_daylight.json" to dayStyle,
                "style_flatlight.json" to nightStyle
            )
        )
        validArchiveSha256 = MessageDigest.getInstance("SHA-256")
            .digest(validArchiveBytes)
            .joinToString("") { "%02x".format(it) }

        val tamperedBytes = buildZipBytes(
            mapOf(
                "manifest.json" to manifestJson,
                "graph.sqlite" to "TAMPERED_GRAPH".toByteArray(),
                "vector.mbtiles" to vectorBytes,
                "terrain_dem.mbtiles" to demBytes,
                "style_daylight.json" to dayStyle,
                "style_flatlight.json" to nightStyle
            )
        )
        val tamperedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(tamperedBytes)
            .joinToString("") { "%02x".format(it) }

        val catalogJson = """
            {
              "packs": [
                {
                  "resort_id": "mammoth",
                  "name": "Mammoth Mountain",
                  "pack_hash": "$validPackHash",
                  "bbox": [-119.07, 37.61, -118.99, 37.665],
                  "grading_system": "NA",
                  "dem_tile_size": 256,
                  "stats": {"nodes": 10, "edges": 20, "bowls": 0, "pois": 2},
                  "file": "mammoth.skipack",
                  "size_bytes": ${validArchiveBytes.size},
                  "sha256": "$validArchiveSha256"
                },
                {
                  "resort_id": "mammoth",
                  "name": "Tampered Pack",
                  "pack_hash": "$validPackHash",
                  "file": "tampered.skipack",
                  "size_bytes": ${tamperedBytes.size},
                  "sha256": "$tamperedSha256"
                }
              ]
            }
        """.trimIndent().toByteArray()

        server = LocalHttpFixture(
            mapOf(
                "/latest/manifest.json" to LocalHttpFixture.ResponseSpec(
                    status = 302,
                    headers = mapOf("Location" to "/releases/manifest.json")
                ),
                "/releases/manifest.json" to LocalHttpFixture.ResponseSpec(
                    status = 200,
                    contentType = "application/json",
                    body = catalogJson
                ),
                "/releases/mammoth.skipack" to LocalHttpFixture.ResponseSpec(
                    status = 200,
                    contentType = "application/zip",
                    body = validArchiveBytes
                ),
                "/releases/tampered.skipack" to LocalHttpFixture.ResponseSpec(
                    status = 200,
                    contentType = "application/zip",
                    body = tamperedBytes
                ),
                "/default/latest/download/manifest.json" to LocalHttpFixture.ResponseSpec(
                    status = 404,
                    contentType = "text/plain",
                    body = "Not Found".toByteArray()
                ),
                "/default/download/prerelease/manifest.json" to LocalHttpFixture.ResponseSpec(
                    status = 200,
                    contentType = "application/json",
                    body = catalogJson
                ),
                "/default/download/prerelease/mammoth.skipack" to LocalHttpFixture.ResponseSpec(
                    status = 200,
                    contentType = "application/zip",
                    body = validArchiveBytes
                ),
                "/default/error/manifest.json" to LocalHttpFixture.ResponseSpec(
                    status = 500,
                    contentType = "text/plain",
                    body = "Server Error".toByteArray()
                )
            )
        )
        port = server.port
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
        File(app.filesDir, "packs").deleteRecursively()
    }

    @Test
    fun fetchesCatalogOverRedirectAndDownloadsVerifiesAndExtractsSkipack() = runBlocking {
        withTimeout(10_000L) {
            val manifestUrl = "http://127.0.0.1:$port/latest/manifest.json"
            val entries = PackRepository.fetchCatalog(manifestUrl)
            assertEquals(2, entries.size)

            val mammothEntry = entries[0]
            assertEquals(
                "http://127.0.0.1:$port/latest/mammoth.skipack",
                PackRepository.resolveDownloadUrl(manifestUrl, mammothEntry)
            )

            val directManifestUrl = "http://127.0.0.1:$port/releases/manifest.json"
            val progressEvents = mutableListOf<Pair<Long, Long>>()
            val installed = PackRepository.downloadAndInstall(app, directManifestUrl, mammothEntry) { read, total ->
                progressEvents += read to total
            }

            assertEquals("mammoth", installed.resortId)
            assertEquals(validPackHash, installed.packHash)
            assertTrue(installed.graphSqliteFile.exists())
            assertTrue(installed.vectorMbtiles.exists())
            assertTrue(installed.demMbtiles.exists())
            assertTrue(installed.daylightStyleFile.readText().contains("mbtiles:///"))
            assertTrue(progressEvents.isNotEmpty())
            assertEquals(validArchiveBytes.size.toLong(), progressEvents.last().first)

            val listed = PackExtractor.listInstalledPacks(app.filesDir)
            assertEquals(1, listed.size)
            assertEquals(validPackHash, listed.first().packHash)
        }
    }

    @Test
    fun rejectsTamperedPayloadHashAndSizeMismatchWithoutInstalling() {
        val directManifestUrl = "http://127.0.0.1:$port/releases/manifest.json"
        val entries = runBlocking { withTimeout(5_000L) { PackRepository.fetchCatalog(directManifestUrl) } }

        val tamperedEntry = entries[1]
        assertThrows(SecurityException::class.java) {
            runBlocking {
                withTimeout(5_000L) {
                    PackRepository.downloadAndInstall(app, directManifestUrl, tamperedEntry)
                }
            }
        }
        assertTrue(PackExtractor.listInstalledPacks(app.filesDir).isEmpty())

        val wrongSizeEntry = entries[0].copy(size_bytes = 999L)
        assertThrows(IOException::class.java) {
            runBlocking {
                withTimeout(5_000L) {
                    PackRepository.downloadAndInstall(app, directManifestUrl, wrongSizeEntry)
                }
            }
        }
        assertTrue(PackExtractor.listInstalledPacks(app.filesDir).isEmpty())

        val wrongShaEntry = entries[0].copy(sha256 = "0000000000000000000000000000000000000000000000000000000000000000")
        assertThrows(SecurityException::class.java) {
            runBlocking {
                withTimeout(5_000L) {
                    PackRepository.downloadAndInstall(app, directManifestUrl, wrongShaEntry)
                }
            }
        }
        assertTrue(PackExtractor.listInstalledPacks(app.filesDir).isEmpty())

        for (badSha in listOf(null, "", "   ", "abc123", "z".repeat(64))) {
            val missingOrMalformedEntry = entries[0].copy(sha256 = badSha)
            assertThrows(SecurityException::class.java) {
                runBlocking {
                    withTimeout(5_000L) {
                        PackRepository.downloadAndInstall(app, directManifestUrl, missingOrMalformedEntry)
                    }
                }
            }
        }
        assertTrue(PackExtractor.listInstalledPacks(app.filesDir).isEmpty())
    }

    @Test
    fun rejectsUnsafeResortIdTraversalAndNonHttpSchemesBeforeNetwork() {
        val directManifestUrl = "http://127.0.0.1:$port/releases/manifest.json"
        val entries = runBlocking { withTimeout(5_000L) { PackRepository.fetchCatalog(directManifestUrl) } }

        val traversalEntry = entries[0].copy(resort_id = "../../evil")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                withTimeout(5_000L) {
                    PackRepository.downloadAndInstall(app, directManifestUrl, traversalEntry)
                }
            }
        }
        assertFalse(File(app.filesDir, ".tmp-dl-").exists())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                withTimeout(5_000L) {
                    PackRepository.fetchCatalog("file:///etc/passwd")
                }
            }
        }

        val httpDowngradeEntry = entries[0].copy(url = "http://127.0.0.1:$port/packs/mammoth.skipack")
        assertThrows(SecurityException::class.java) {
            runBlocking {
                withTimeout(5_000L) {
                    PackRepository.downloadAndInstall(app, "https://example.com/releases/manifest.json", httpDowngradeEntry)
                }
            }
        }
    }

    @Test
    fun defaultManifestUrl404FallsBackOnceToPrereleaseWhileCustomAndNon404ErrorsPreserveFailure() = runBlocking {
        withTimeout(10_000L) {
            assertEquals(
                "https://github.com/chen-ye/malamute/releases/latest/download/manifest.json",
                MalamuteSettings.DEFAULT_MANIFEST_URL
            )
            assertEquals(
                "https://github.com/chen-ye/malamute/releases/download/prerelease/manifest.json",
                PackRepository.PRERELEASE_MANIFEST_URL
            )

            val defaultUrl = "http://127.0.0.1:$port/default/latest/download/manifest.json"
            val prereleaseUrl = "http://127.0.0.1:$port/default/download/prerelease/manifest.json"
            val custom404Url = "http://127.0.0.1:$port/custom/missing/manifest.json"
            val error500Url = "http://127.0.0.1:$port/default/error/manifest.json"

            // 1. Default URL returning 404 falls back once to prerelease and resolves relative file URLs
            val entries = PackRepository.fetchCatalog(
                manifestUrl = defaultUrl,
                defaultManifestUrl = defaultUrl,
                prereleaseFallbackUrl = prereleaseUrl
            )
            assertEquals(2, entries.size)
            assertEquals(1, server.requestCounts["/default/latest/download/manifest.json"]?.get())
            assertEquals(1, server.requestCounts["/default/download/prerelease/manifest.json"]?.get())
            assertEquals(
                "http://127.0.0.1:$port/default/download/prerelease/mammoth.skipack",
                PackRepository.resolveDownloadUrl(defaultUrl, entries[0])
            )
            val installed = PackRepository.downloadAndInstall(app, defaultUrl, entries[0])
            assertEquals("mammoth", installed.resortId)

            // 2. Custom URL returning 404 does NOT fall back to prerelease
            var customErr: IOException? = null
            try {
                PackRepository.fetchCatalog(
                    manifestUrl = custom404Url,
                    defaultManifestUrl = defaultUrl,
                    prereleaseFallbackUrl = prereleaseUrl
                )
            } catch (e: IOException) {
                customErr = e
            }
            assertTrue(customErr?.message?.contains("HTTP 404") == true)
            assertEquals(1, server.requestCounts["/default/download/prerelease/manifest.json"]?.get())

            // 3. Default URL returning non-404 (HTTP 500) preserves HTTP 500 error and does NOT fall back
            var serverErr: IOException? = null
            try {
                PackRepository.fetchCatalog(
                    manifestUrl = error500Url,
                    defaultManifestUrl = error500Url,
                    prereleaseFallbackUrl = prereleaseUrl
                )
            } catch (e: IOException) {
                serverErr = e
            }
            assertTrue(serverErr?.message?.contains("HTTP 500") == true)
            assertEquals(1, server.requestCounts["/default/download/prerelease/manifest.json"]?.get())

            // 4. Default URL 404 + prerelease 404 throws HTTP 404 after single fallback attempt
            var both404Err: IOException? = null
            try {
                PackRepository.fetchCatalog(
                    manifestUrl = defaultUrl,
                    defaultManifestUrl = defaultUrl,
                    prereleaseFallbackUrl = custom404Url
                )
            } catch (e: IOException) {
                both404Err = e
            }
            assertTrue(both404Err?.message?.contains("HTTP 404") == true)
            assertEquals(2, server.requestCounts["/custom/missing/manifest.json"]?.get())
        }
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
